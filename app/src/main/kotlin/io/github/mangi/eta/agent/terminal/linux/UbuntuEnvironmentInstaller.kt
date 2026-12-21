package io.github.mangi.eta.agent.terminal.linux

import android.content.Context
import android.os.Build
import io.github.mangi.eta.agent.terminal.TerminalEnvironment
import io.github.mangi.eta.agent.terminal.TerminalRuntime
import io.github.mangi.eta.agent.terminal.shellQuote
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

internal data class UbuntuEnvironmentStatus(
    val baseReady: Boolean,
    val toolsReady: Boolean,
    val desktopReady: Boolean,
)

internal data class UbuntuInstallProgress(
    val stage: String,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
)

internal class UbuntuEnvironmentInstaller(
    private val context: Context,
) {
    private val rootfs = UbuntuEnvironmentPaths.rootfsDir(context)

    fun status(): UbuntuEnvironmentStatus = UbuntuEnvironmentStatus(
        baseReady = File(rootfs, UbuntuEnvironmentPaths.READY_MARKER).isFile,
        toolsReady = File(rootfs, UbuntuEnvironmentPaths.TOOLS_MARKER).isFile,
        desktopReady = File(rootfs, UbuntuEnvironmentPaths.DESKTOP_MARKER).isFile,
    )

    suspend fun installBase(
        onProgress: suspend (UbuntuInstallProgress) -> Unit = {},
    ): Boolean = installMutex.withLockIo {
        if (status().baseReady) return@withLockIo true
        if (!Build.SUPPORTED_ABIS.contains("arm64-v8a")) return@withLockIo false
        if (!ProotCommandBuilder.available()) return@withLockIo false

        val artifact = ubuntuBaseArtifact()
        val archive = File(context.cacheDir, artifact.fileName + ".download")
        val staging = File(rootfs.parentFile, "rootfs.installing")
        try {
            onProgress(UbuntuInstallProgress("Loading the embedded Ubuntu 26.04.1 ARM64 desktop"))
            val embeddedArchive = "ubuntu/ubuntu-26.04.1-arm64-rootfs.tar.gz"
            val embeddedChecksum = "ubuntu/ubuntu-26.04.1-arm64-rootfs.tar.gz.sha256"
            context.assets.open(embeddedArchive).use { input ->
                archive.outputStream().buffered().use { output -> input.copyTo(output) }
            }
            val expectedSha256 = context.assets.open(embeddedChecksum)
                .bufferedReader(Charsets.UTF_8).use { it.readText().trim().substringBefore(" ") }
            val digest = MessageDigest.getInstance("SHA-256")
            archive.inputStream().buffered().use { input ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            val actualSha256 = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
            if (expectedSha256.length != 64 || actualSha256 != expectedSha256) {
                throw IOException("Embedded Ubuntu root filesystem checksum mismatch")
            }

            onProgress(UbuntuInstallProgress("Extracting the embedded Ubuntu desktop"))
            if (staging.exists() && !staging.deleteRecursively()) return@withLockIo false
            if (!staging.mkdirs() && !staging.isDirectory) return@withLockIo false
            RootlessLinuxInstaller.extract(archive, staging, xz = false)

            listOf(
                "proc", "sys", "dev", "dev/shm", "workspace", "storage/emulated/0",
                "tmp", "root/.vnc", "usr/local/bin", "etc/apt/apt.conf.d",
            ).forEach { File(staging, it).mkdirs() }
            File(staging, "tmp").setWritable(true, false)
            File(staging, "tmp").setExecutable(true, false)
            File(staging, "tmp").setReadable(true, false)
            runCatching { Files.setPosixFilePermissions(File(staging, "tmp").toPath(), setOf(
                java.nio.file.attribute.PosixFilePermission.OWNER_READ,
                java.nio.file.attribute.PosixFilePermission.OWNER_WRITE,
                java.nio.file.attribute.PosixFilePermission.OWNER_EXECUTE,
                java.nio.file.attribute.PosixFilePermission.GROUP_READ,
                java.nio.file.attribute.PosixFilePermission.GROUP_WRITE,
                java.nio.file.attribute.PosixFilePermission.GROUP_EXECUTE,
                java.nio.file.attribute.PosixFilePermission.OTHERS_READ,
                java.nio.file.attribute.PosixFilePermission.OTHERS_WRITE,
                java.nio.file.attribute.PosixFilePermission.OTHERS_EXECUTE,
            )) }

            val resolv = File(staging, "etc/resolv.conf")
            Files.deleteIfExists(resolv.toPath())
            resolv.writeText("nameserver 1.1.1.1\nnameserver 8.8.8.8\n")
            File(staging, "etc/apt/sources.list").writeText(
                "deb http://ports.ubuntu.com/ubuntu-ports resolute main restricted universe multiverse\n" +
                    "deb http://ports.ubuntu.com/ubuntu-ports resolute-updates main restricted universe multiverse\n" +
                    "deb http://ports.ubuntu.com/ubuntu-ports resolute-backports main restricted universe multiverse\n" +
                    "deb http://ports.ubuntu.com/ubuntu-ports resolute-security main restricted universe multiverse\n",
            )
            File(staging, "etc/apt/apt.conf.d/99cnai-rootless").writeText(
                "APT::Sandbox::User \"root\";\nAcquire::Retries \"2\";\nAcquire::http::Pipeline-Depth \"0\";\n",
            )
            File(staging, "usr/sbin/policy-rc.d").apply {
                parentFile?.mkdirs()
                writeText("#!/bin/sh\nexit 101\n")
                setExecutable(true, false)
            }
            File(staging, "usr/local/bin/eta-apt").apply {
                writeText(aptHelperScript())
                setExecutable(true, false)
            }

            onProgress(UbuntuInstallProgress("Checking that the embedded Ubuntu desktop starts under PRoot"))
            val check = InstallerShellRunner.run(
                command = "/bin/sh -c ':'",
                timeoutSeconds = 30,
                environment = TerminalEnvironment.UBUNTU,
                linuxRootfsPath = staging.absolutePath,
            )
            if (check.exitCode != 0) return@withLockIo false

            File(staging, UbuntuEnvironmentPaths.READY_MARKER).writeText(
                "version=${UbuntuEnvironmentPaths.VERSION}\n" +
                    "architecture=arm64\n" +
                    "source=embedded Ubuntu desktop rootfs\nsha256=$actualSha256\n",
            )
            File(staging, UbuntuEnvironmentPaths.TOOLS_MARKER).writeText(
                "distribution=ubuntu\nversion=${UbuntuEnvironmentPaths.VERSION}\ntoolset=prebundled\n",
            )
            File(staging, UbuntuEnvironmentPaths.DESKTOP_MARKER).writeText(
                "desktop=xfce4\ndisplay=tigervnc+novnc\nversion=prebundled\n",
            )
            if (rootfs.exists()) return@withLockIo false
            if (!staging.renameTo(rootfs)) return@withLockIo false
            onProgress(UbuntuInstallProgress("Embedded Ubuntu desktop is ready"))
            true
        } catch (_: RootlessInstallFailure) {
            false
        } catch (_: IOException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        } finally {
            archive.delete()
            if (staging.exists()) staging.deleteRecursively()
        }
    }

    suspend fun installTools(
        onProgress: suspend (UbuntuInstallProgress) -> Unit = {},
    ): Boolean = installMutex.withLockIo {
        if (!status().baseReady) return@withLockIo false
        if (status().toolsReady) return@withLockIo true
        onProgress(UbuntuInstallProgress("Installing Ubuntu command-line tools"))
        val command = "/usr/local/bin/eta-apt install " + AGENT_PACKAGES.joinToString(" ")
        val result = InstallerShellRunner.run(
            command = command,
            timeoutSeconds = 1_200,
            environment = TerminalEnvironment.UBUNTU,
            linuxRootfsPath = rootfs.absolutePath,
        )
        if (result.exitCode != 0) return@withLockIo false
        File(rootfs, UbuntuEnvironmentPaths.TOOLS_MARKER).writeText(
            "distribution=ubuntu\nversion=${UbuntuEnvironmentPaths.VERSION}\ntoolset=1\n",
        )
        onProgress(UbuntuInstallProgress("Ubuntu command-line tools are ready"))
        true
    }

    suspend fun installDesktop(
        onProgress: suspend (UbuntuInstallProgress) -> Unit = {},
    ): Boolean = installMutex.withLockIo {
        if (!status().toolsReady) return@withLockIo false
        if (status().desktopReady) return@withLockIo true
        onProgress(UbuntuInstallProgress("Installing XFCE, TigerVNC and noVNC"))
        val result = InstallerShellRunner.run(
            command = "/usr/local/bin/eta-apt install " + DESKTOP_PACKAGES.joinToString(" "),
            timeoutSeconds = 2_400,
            environment = TerminalEnvironment.UBUNTU,
            linuxRootfsPath = rootfs.absolutePath,
        )
        if (result.exitCode != 0) return@withLockIo false

        File(rootfs, "root/.vnc/xstartup").apply {
            parentFile?.mkdirs()
            writeText(
                "#!/bin/sh\n" +
                    "unset SESSION_MANAGER\n" +
                    "unset DBUS_SESSION_BUS_ADDRESS\n" +
                    "exec dbus-launch --exit-with-session startxfce4\n",
            )
            setExecutable(true, false)
        }
        File(rootfs, UbuntuEnvironmentPaths.DESKTOP_MARKER).writeText(
            "desktop=xfce4\ndisplay=tigervnc+novnc\nversion=1\n",
        )
        onProgress(UbuntuInstallProgress("Ubuntu XFCE desktop is ready"))
        true
    }

    private fun aptHelperScript(): String = """
        #!/bin/sh
        set -eu
        export LC_ALL=C.UTF-8 DEBIAN_FRONTEND=noninteractive
        case "${'$'}{1:-}" in
          install)
            shift
            [ "${'$'}#" -gt 0 ] || exit 64
            apt-get -o Acquire::Retries=2 update
            apt-get -o Acquire::Retries=2 install -y --no-install-recommends "${'$'}@"
            ;;
          update)
            apt-get -o Acquire::Retries=2 update
            ;;
          *)
            echo "usage: eta-apt install PACKAGE... | update" >&2
            exit 64
            ;;
        esac
    """.trimIndent() + "\n"

    private fun ubuntuBaseArtifact(): VerifiedArtifact = VerifiedArtifact(
        id = "ubuntu-base-26.04.1-arm64",
        version = UbuntuEnvironmentPaths.VERSION,
        fileName = "ubuntu-base-26.04.1-base-arm64.tar.gz",
        url = "https://download.cdimage.ubuntu.com/ubuntu-base/releases/26.04.1/release/ubuntu-base-26.04.1-base-arm64.tar.gz",
        sha256 = "5a1906794ced63a71a8119c3f211ef5f0bbe0a243001b4bbd41fdf80c5b219fd",
        sizeBytes = 0L,
    )

    companion object {
        const val VERSION_LABEL = UbuntuEnvironmentPaths.VERSION
        private val installMutex = Mutex()
        private val AGENT_PACKAGES = listOf(
            "bash", "ca-certificates", "coreutils", "curl", "diffutils", "fd-find", "file",
            "findutils", "gawk", "git", "grep", "gzip", "jq", "less", "openssh-client",
            "patch", "procps", "ripgrep", "rsync", "sed", "sqlite3", "tar", "unzip",
            "util-linux", "wget", "xz-utils", "zip", "zstd", "python3", "python3-venv",
            "python3-pip", "nodejs", "npm",
        )
        private val DESKTOP_PACKAGES = listOf(
            "xfce4", "xfce4-terminal", "dbus-x11", "tigervnc-standalone-server",
            "novnc", "websockify", "xfonts-base", "fonts-dejavu-core", "x11-xserver-utils",
        )
    }
}

private suspend inline fun <T> Mutex.withLockIo(crossinline block: suspend () -> T): T {
    lock()
    return try {
        withContext(Dispatchers.IO) { block() }
    } finally {
        unlock()
    }
}
