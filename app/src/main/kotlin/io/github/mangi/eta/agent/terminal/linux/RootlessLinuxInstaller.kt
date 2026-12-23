package io.github.mangi.eta.agent.terminal.linux

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.tukaani.xz.XZInputStream
import kotlin.coroutines.coroutineContext
import io.github.mangi.eta.agent.terminal.LinuxDistribution
import io.github.mangi.eta.agent.terminal.terminalEnvironment

internal class RootlessInstallFailure(val code: String, override val message: String) : IOException(message)

/** rootfs 的归属始终是 App UID；解包不创建设备节点，也不跟随归档中的链接写文件。 */
internal object RootlessLinuxInstaller {
    private const val MAX_EXPANDED_BYTES = 3L * 1024 * 1024 * 1024
    private const val MAX_ENTRIES = 200_000

    suspend fun extract(archive: File, destination: File, xz: Boolean, stripComponents: Int = 0) {
        archive.inputStream().use { input ->
            extract(input, destination, xz, stripComponents)
        }
    }

    /**
     * Extract directly from the supplied stream. Ubuntu uses this overload to read its
     * large rootfs from APK assets without first making another 300+ MB cache copy.
     */
    suspend fun extract(
        input: java.io.InputStream,
        destination: File,
        xz: Boolean,
        stripComponents: Int = 0,
    ) {
        require(destination.mkdirs() || destination.isDirectory)
        val root = destination.canonicalFile
        val links = mutableListOf<Triple<File, String, Boolean>>()
        var bytes = 0L
        var entries = 0
        input.buffered().use { raw ->
            val compressed = if (xz) XZInputStream(raw, 128 * 1024) else GZIPInputStream(raw)
            try {
                TarArchiveInputStream(compressed).use { tar ->
                    while (true) {
                        coroutineContext.ensureActive()
                        val entry = tar.nextEntry ?: break
                        require(++entries <= MAX_ENTRIES) { "归档条目过多" }
                        val path = withArchiveEntryContext(entry.name, entry) {
                            normalizedArchivePath(entry.name, stripComponents)
                        } ?: continue
                        val target = withArchiveEntryContext(path, entry) { safePath(root, path) }
                        withArchiveEntryContext(path, entry) {
                            require(entry.size >= 0 && entry.size <= MAX_EXPANDED_BYTES - bytes) {
                                "expanded archive size exceeds the 3 GiB safety limit"
                            }
                            bytes += entry.size
                            when {
                                entry.isDirectory -> require(target.mkdirs() || target.isDirectory) {
                                    "could not create directory"
                                }
                                entry.isSymbolicLink || entry.isLink -> links += Triple(target, entry.linkName, entry.isLink)
                                entry.isFile -> {
                                    require(target.parentFile!!.mkdirs() || target.parentFile!!.isDirectory) {
                                        "could not create parent directory"
                                    }
                                    require(!Files.isSymbolicLink(target.toPath())) {
                                        "file path is already a symbolic link"
                                    }
                                    val available = root.usableSpace
                                    if (available > 0 && entry.size + 16L * 1024 * 1024 > available) {
                                        throw RootlessInstallFailure(
                                            "INSUFFICIENT_STORAGE",
                                            "Not enough free internal storage to continue extracting Ubuntu.",
                                        )
                                    }
                                    target.outputStream().use { output ->
                                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                                        var remaining = entry.size
                                        while (remaining > 0) {
                                            coroutineContext.ensureActive()
                                            val count = tar.read(
                                                buffer,
                                                0,
                                                minOf(buffer.size.toLong(), remaining).toInt(),
                                            )
                                            if (count < 0) throw IOException("archive entry data ended unexpectedly")
                                            output.write(buffer, 0, count)
                                            remaining -= count
                                        }
                                    }
                                    require(target.setReadable(true, true) && target.setWritable(true, true)) {
                                        "could not apply readable/writable permissions"
                                    }
                                    if (entry.mode and 0b001001001 != 0) {
                                        require(target.setExecutable(true, false)) { "could not apply executable permission" }
                                    }
                                }
                                entry.isCharacterDevice || entry.isBlockDevice || entry.isFIFO -> Unit
                                else -> throw IOException("unsupported TAR entry type")
                            }
                        }
                    }

                    // Consume the gzip trailer and any trailing archive padding. This is
                    // also important when the caller hashes the complete embedded asset.
                    val drainBuffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (compressed.read(drainBuffer) != -1) {
                        coroutineContext.ensureActive()
                    }
                }
            } finally {
                compressed.close()
            }
        }
        // 链接最后落盘；归档后续条目无法借链接覆盖环境外的文件。
        val pendingHardlinks = links.filter { it.third }.toMutableList()
        while (pendingHardlinks.isNotEmpty()) {
            var resolved = false
            val iterator = pendingHardlinks.iterator()
            while (iterator.hasNext()) {
                coroutineContext.ensureActive()
                val (target, linkName) = iterator.next()
                val archivePath = root.toPath().relativize(target.toPath()).toString()
                try {
                    val sourcePath = requireNotNull(normalizedArchivePath(linkName, stripComponents)) {
                        "hardlink target path is empty"
                    }
                    val source = safePath(root, sourcePath)
                    if (!source.isFile || Files.isSymbolicLink(source.toPath())) continue
                    require(target.parentFile!!.mkdirs() || target.parentFile!!.isDirectory) {
                        "could not create hardlink parent directory"
                    }
                    require(!Files.exists(target.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                        "hardlink destination already exists"
                    }
                    createHardLinkOrCopy(target.toPath(), source.toPath())
                    iterator.remove()
                    resolved = true
                } catch (failure: CancellationException) {
                    throw failure
                } catch (failure: Exception) {
                    throw RootlessInstallFailure(
                        "ARCHIVE_HARDLINK_FAILED",
                        "Could not create Ubuntu hardlink '$archivePath' -> '$linkName': " +
                            "${failure.javaClass.simpleName}: ${failure.message ?: "no additional detail"}",
                    )
                }
            }
            if (!resolved) {
                val unresolved = pendingHardlinks.joinToString { (target, linkName, _) ->
                    "'${root.toPath().relativize(target.toPath())}' -> '$linkName'"
                }
                throw RootlessInstallFailure(
                    "ARCHIVE_HARDLINK_UNRESOLVED",
                    "Ubuntu archive contains unresolved hardlink(s): $unresolved",
                )
            }
        }
        links.filterNot { it.third }.forEach { (target, linkName) ->
            coroutineContext.ensureActive()
            val archivePath = root.toPath().relativize(target.toPath()).toString()
            try {
                require('\u0000' !in linkName && linkName.isNotEmpty()) { "empty or invalid symlink target" }
                val source = if (linkName.startsWith('/')) {
                    File(root, linkName.removePrefix("/"))
                } else {
                    File(target.parentFile, linkName)
                }
                val normalized = source.toPath().normalize()
                require(normalized.startsWith(root.toPath())) {
                    "symlink target escapes the root filesystem"
                }
                require(target.parentFile!!.mkdirs() || target.parentFile!!.isDirectory) {
                    "could not create symlink parent directory"
                }
                removeExistingArchivePathForSymlink(target)
                val relativeTarget = target.parentFile!!.toPath().relativize(normalized)
                // An empty relative Path means the link points to its parent directory.
                // Store "." explicitly; an empty symlink target is dangling on POSIX.
                val storedTarget = if (relativeTarget.toString().isEmpty()) {
                    target.parentFile!!.toPath().fileSystem.getPath(".")
                } else {
                    relativeTarget
                }
                Files.createSymbolicLink(target.toPath(), storedTarget)
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                throw RootlessInstallFailure(
                    "ARCHIVE_SYMLINK_FAILED",
                    "Could not create Ubuntu symlink '$archivePath' -> '$linkName': " +
                        "${failure.javaClass.simpleName}: ${failure.message ?: "no additional detail"}",
                )
            }
        }
    }

    /**
     * Android app-private filesystems do not consistently permit hard-link creation.
     * A copied regular file has the same runtime behavior for a rootfs hard-link entry,
     * and avoids aborting the complete Ubuntu installation on that filesystem limitation.
     */
    internal fun createHardLinkOrCopy(
        target: Path,
        source: Path,
        createLink: (Path, Path) -> Path = { link, existing -> Files.createLink(link, existing) },
    ) {
        try {
            val link = createLink(target, source)
            check(link == target) { "Hard link created at unexpected path: $link" }
        } catch (linkFailure: IOException) {
            copyHardLinkFallback(target, source, linkFailure)
        } catch (linkFailure: UnsupportedOperationException) {
            copyHardLinkFallback(target, source, linkFailure)
        } catch (linkFailure: SecurityException) {
            copyHardLinkFallback(target, source, linkFailure)
        }
    }

    private fun copyHardLinkFallback(target: Path, source: Path, linkFailure: Exception) {
        try {
            Files.copy(source, target)
            val copiedFile = target.toFile()
            // Owner-only permissions: never expose copied rootfs files to other users.
            if (!copiedFile.setReadable(true, true) || !copiedFile.setWritable(true, true)) {
                throw IOException("Could not set permissions on copied hard-link target: $target")
            }
            if (source.toFile().canExecute() && !copiedFile.setExecutable(true, true)) {
                throw IOException("Could not preserve executable permission on copied hard-link target: $target")
            }
        } catch (copyFailure: Exception) {
            copyFailure.addSuppressed(linkFailure)
            throw copyFailure
        }
    }

    /**
     * Some archives represent a path as an empty directory placeholder before its
     * final symlink entry. Replace only an empty directory; never remove user data.
     */
    private inline fun <T> withArchiveEntryContext(
        path: String,
        entry: TarArchiveEntry,
        block: () -> T,
    ): T = try {
        block()
    } catch (failure: RootlessInstallFailure) {
        throw failure
    } catch (failure: CancellationException) {
        throw failure
    } catch (failure: Exception) {
        val type = when {
            entry.isDirectory -> "directory"
            entry.isSymbolicLink -> "symlink -> '${entry.linkName}'"
            entry.isLink -> "hardlink -> '${entry.linkName}'"
            entry.isFile -> "file"
            entry.isCharacterDevice -> "character-device"
            entry.isBlockDevice -> "block-device"
            entry.isFIFO -> "fifo"
            else -> "unknown(typeflag=${entry.linkFlag})"
        }
        throw RootlessInstallFailure(
            "ARCHIVE_ENTRY_FAILED",
            "Could not extract Ubuntu archive entry '$path' (type=$type, size=${entry.size}): " +
                "${failure.javaClass.simpleName}: ${failure.message ?: "no additional detail"}",
        )
    }

    private fun removeExistingArchivePathForSymlink(target: File) {
        val path = target.toPath()
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return
        if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
            throw IOException("Symlink archive entry conflicts with an existing non-directory path: $path")
        }
        Files.newDirectoryStream(path).use { entries ->
            if (entries.iterator().hasNext()) {
                throw IOException("Symlink archive entry conflicts with non-empty directory: $path")
            }
        }
        Files.delete(path)
    }

    private fun normalizedArchivePath(raw: String, strip: Int): String? {
        require(!raw.startsWith('/') && '\u0000' !in raw) { "归档路径无效" }
        val segments = raw.split('/').filter { it.isNotEmpty() && it != "." }
        require(segments.none { it == ".." }) { "归档路径越界" }
        return segments.drop(strip).joinToString("/").takeIf { it.isNotEmpty() }
    }

    private fun safePath(root: File, relative: String): File {
        val path = File(root, relative).canonicalFile
        require(path.toPath().startsWith(root.toPath()) && path != root) { "归档路径越界" }
        return path
    }

    suspend fun installBase(artifact: VerifiedArtifact, archive: File, rootfs: File, distribution: LinuxDistribution): Boolean {
        val staging = File(rootfs.parentFile, "rootfs.installing")
        try {
            if (!staging.parentFile!!.mkdirs() && !staging.parentFile!!.isDirectory) throw RootlessInstallFailure("INSTALL_DIRECTORY_UNAVAILABLE", "无法创建环境目录，请检查内部存储")
            val available = staging.parentFile!!.usableSpace
            if (available in 1 until 512L * 1024 * 1024) throw RootlessInstallFailure("INSUFFICIENT_STORAGE", "安装 Linux 至少需要 512 MB 可用内部存储，请清理后重试")
            if (staging.exists() && !staging.deleteRecursively()) throw RootlessInstallFailure("STAGING_CLEANUP_FAILED", "无法清理未完成安装，请重启 Eta 后重试")
            extract(archive, staging, xz = distribution == LinuxDistribution.DEBIAN, stripComponents = if (distribution == LinuxDistribution.DEBIAN) 1 else 0)
            listOf("proc", "sys", "dev", "dev/shm", "workspace", "storage/emulated/0", "tmp", "usr/local/bin", "root").forEach { File(staging, it).mkdirs() }
            File(staging, "etc/resolv.conf").apply {
                Files.deleteIfExists(toPath())
                writeText("nameserver 223.5.5.5\nnameserver 119.29.29.29\nnameserver 1.1.1.1\n")
            }
            val helper = when (distribution) {
                LinuxDistribution.ALPINE -> {
                    File(staging, "etc/apk/repositories").writeText(AlpineEnvironmentInstaller.APK_MIRROR_BASE_URLS.first().let { "$it/v3.24/main\n$it/v3.24/community\n" })
                    "eta-apk" to AlpineEnvironmentInstaller.apkMirrorScript()
                }
                LinuxDistribution.DEBIAN -> {
                    val mirror = DebianEnvironmentInstaller.APT_MIRRORS.first()
                    File(staging, "etc/apt/sources.list").writeText("deb ${mirror.archiveBaseUrl} trixie main\ndeb ${mirror.archiveBaseUrl} trixie-updates main\ndeb ${mirror.securityBaseUrl} trixie-security main\n")
                    File(staging, "etc/apt/apt.conf.d").mkdirs()
                    File(staging, "etc/apt/apt.conf.d/99eta-rootless").writeText("APT::Sandbox::User \"root\";\nAcquire::Retries \"2\";\n")
                    File(staging, "usr/sbin/policy-rc.d").apply { writeText("#!/bin/sh\nexit 101\n"); setExecutable(true, false) }
                    "eta-apt" to DebianEnvironmentInstaller.aptMirrorScript()
                }
                LinuxDistribution.UBUNTU -> throw RootlessInstallFailure(
                    "BUNDLED_UBUNTU_REQUIRED",
                    "Ubuntu 26.04.1 is bundled with CNAI Agent; use the bundled Ubuntu environment installer.",
                )
            }
            File(staging, "usr/local/bin/${helper.first}").apply { writeText(helper.second + "\n"); setExecutable(true, false) }
            val result = InstallerShellRunner.run("/bin/sh -c ':'", 20, distribution.terminalEnvironment, staging.absolutePath)
            if (result.exitCode != 0) throw RootlessInstallFailure("PROOT_START_FAILED", "免 Root Linux 无法启动（退出码 ${result.exitCode}），请确认使用受支持的 64 位设备并重试")
            File(staging, LinuxEnvironmentPaths.READY_MARKER).writeText("version=${artifact.version}\nsha256=${artifact.sha256}\nbackend=proot\n")
            if (rootfs.exists()) throw RootlessInstallFailure("ENVIRONMENT_ALREADY_EXISTS", "已保留原环境目录，无法覆盖；请先导出所需文件再处理未完成的环境")
            if (!staging.renameTo(rootfs)) throw RootlessInstallFailure("ENVIRONMENT_ACTIVATION_FAILED", "无法启用新环境，请检查内部存储空间后重试")
            return true
        } finally {
            if (staging.exists()) staging.deleteRecursively()
        }
    }
}
