package io.github.mangi.eta.agent.terminal.linux

import io.github.mangi.eta.core.logFailure

import android.content.Context
import android.os.Build
import io.github.mangi.eta.agent.terminal.TerminalEnvironment
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.file.Files
import java.security.DigestInputStream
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
    @Volatile private var installationError: String? = null

    fun lastErrorMessage(): String? = installationError

    fun status(): UbuntuEnvironmentStatus = UbuntuEnvironmentStatus(
        baseReady = File(rootfs, UbuntuEnvironmentPaths.READY_MARKER).isFile,
        toolsReady = File(rootfs, UbuntuEnvironmentPaths.TOOLS_MARKER).isFile,
        desktopReady = File(rootfs, UbuntuEnvironmentPaths.DESKTOP_MARKER).isFile,
    )

    suspend fun installBase(
        onProgress: suspend (UbuntuInstallProgress) -> Unit = {},
    ): Boolean = installMutex.withLockIo {
        installationError = null
        if (status().baseReady) return@withLockIo true
        if (!Build.SUPPORTED_ABIS.contains("arm64-v8a")) {
            installationError = "Ubuntu 26.04.1 requires a 64-bit ARM (arm64-v8a) Android device."
            return@withLockIo false
        }
        if (!ProotCommandBuilder.available()) {
            installationError = "The PRoot runtime is missing from this CNAI APK. Install a complete ARM64 release build."
            return@withLockIo false
        }

        // AAPT strips the ".gz" suffix from packaged Android assets.
        // The APK therefore stores this gzip stream under a neutral ".rootfs"
        // extension so AssetManager returns the original gzip bytes unchanged.
        val embeddedArchive = "ubuntu/ubuntu-26.04.1-arm64-rootfs.rootfs"
        val embeddedChecksum = "ubuntu/ubuntu-26.04.1-arm64-rootfs.rootfs.sha256"
        val environmentDir = rootfs.parentFile
        val staging = File(environmentDir, "rootfs.installing")
        try {
            // Remove a possible interrupted-install cache copy left by older CNAI builds.
            val legacyArchiveCopy = File(
                context.cacheDir,
                "ubuntu-base-26.04.1-base-arm64.tar.gz.download",
            )
            if (legacyArchiveCopy.exists() && !legacyArchiveCopy.delete()) {
                throw RootlessInstallFailure(
                    "LEGACY_CACHE_CLEANUP_FAILED",
                    "CNAI could not remove an old temporary Ubuntu archive. Clear the app cache and retry.",
                )
            }
            if (environmentDir == null || (!environmentDir.mkdirs() && !environmentDir.isDirectory)) {
                throw RootlessInstallFailure(
                    "INSTALL_DIRECTORY_UNAVAILABLE",
                    "CNAI could not create its private Ubuntu directory. Check internal storage permissions and free space.",
                )
            }
            if (staging.exists() && !staging.deleteRecursively()) {
                throw RootlessInstallFailure(
                    "STAGING_CLEANUP_FAILED",
                    "CNAI could not remove a previous incomplete Ubuntu extraction. Restart the app and retry.",
                )
            }
            if (!staging.mkdirs() && !staging.isDirectory) {
                throw RootlessInstallFailure(
                    "INSTALL_DIRECTORY_UNAVAILABLE",
                    "CNAI could not create the temporary Ubuntu extraction directory. Check internal storage.",
                )
            }

            onProgress(UbuntuInstallProgress("Checking the embedded Ubuntu 26.04.1 ARM64 image"))
            val expectedSha256 = context.assets.open(embeddedChecksum)
                .bufferedReader(Charsets.UTF_8)
                .use { it.readText().trim().split(Regex("\\s+")).firstOrNull().orEmpty() }
            if (!expectedSha256.matches(Regex("[0-9a-fA-F]{64}"))) {
                throw RootlessInstallFailure(
                    "BUNDLED_CHECKSUM_INVALID",
                    "The Ubuntu checksum file inside this CNAI APK is missing or invalid.",
                )
            }

            onProgress(
                UbuntuInstallProgress(
                    "Unpacking the Ubuntu desktop directly from the APK (no OS download)",
                ),
            )
            val digest = MessageDigest.getInstance("SHA-256")
            val embeddedInput = try {
                context.assets.open(embeddedArchive)
            } catch (_: FileNotFoundException) {
                throw RootlessInstallFailure(
                    "BUNDLED_ARCHIVE_MISSING",
                    "This CNAI APK does not contain the embedded Ubuntu image. Install a complete APK from a successful CNAI release.",
                )
            }
            embeddedInput.use { input ->
                RootlessLinuxInstaller.extract(
                    input = DigestInputStream(input, digest),
                    destination = staging,
                    xz = false,
                )
            }
            val actualSha256 = digest.digest()
                .joinToString("") { "%02x".format(it.toInt() and 0xff) }
            if (!actualSha256.equals(expectedSha256, ignoreCase = true)) {
                throw RootlessInstallFailure(
                    "BUNDLED_ARCHIVE_CHECKSUM_MISMATCH",
                    "The embedded Ubuntu image failed its SHA-256 integrity check. Re-download and reinstall CNAI.",
                )
            }

            listOf(
                "proc", "sys", "dev", "dev/shm", "workspace", "storage/emulated/0",
                "tmp", "root/.vnc", "usr/local/bin", "etc/apt/apt.conf.d",
            ).forEach { File(staging, it).mkdirs() }
            File(staging, "tmp").setWritable(true, false)
            File(staging, "tmp").setExecutable(true, false)
            File(staging, "tmp").setReadable(true, false)
            runCatching {
                Files.setPosixFilePermissions(
                    File(staging, "tmp").toPath(),
                    setOf(
                        java.nio.file.attribute.PosixFilePermission.OWNER_READ,
                        java.nio.file.attribute.PosixFilePermission.OWNER_WRITE,
                        java.nio.file.attribute.PosixFilePermission.OWNER_EXECUTE,
                        java.nio.file.attribute.PosixFilePermission.GROUP_READ,
                        java.nio.file.attribute.PosixFilePermission.GROUP_WRITE,
                        java.nio.file.attribute.PosixFilePermission.GROUP_EXECUTE,
                        java.nio.file.attribute.PosixFilePermission.OTHERS_READ,
                        java.nio.file.attribute.PosixFilePermission.OTHERS_WRITE,
                        java.nio.file.attribute.PosixFilePermission.OTHERS_EXECUTE,
                    ),
                )
            }.logFailure("UbuntuEnvironmentInstaller", "Files.setPosixFilePermissions(")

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
            if (check.exitCode != 0) {
                throw RootlessInstallFailure(
                    "PROOT_START_FAILED",
                    "Ubuntu was unpacked, but its first PRoot startup check failed (exit code ${check.exitCode}).",
                )
            }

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
            if (rootfs.exists()) {
                throw RootlessInstallFailure(
                    "ENVIRONMENT_ALREADY_EXISTS",
                    "A separate Ubuntu rootfs directory already exists. Restart CNAI and retry the installation.",
                )
            }
            if (!staging.renameTo(rootfs)) {
                throw RootlessInstallFailure(
                    "ENVIRONMENT_ACTIVATION_FAILED",
                    "Ubuntu was unpacked but CNAI could not activate the private rootfs. Check free internal storage and retry.",
                )
            }
            onProgress(UbuntuInstallProgress("The embedded Ubuntu desktop is ready"))
            true
        } catch (failure: RootlessInstallFailure) {
            installationError = when (failure.code) {
                "INSUFFICIENT_STORAGE" ->
                    "Not enough free internal storage to unpack the embedded Ubuntu desktop. Free up storage and retry; Ubuntu is already inside the APK."
                "BUNDLED_ARCHIVE_MISSING", "BUNDLED_CHECKSUM_INVALID" ->
                    failure.message
                "BUNDLED_ARCHIVE_CHECKSUM_MISMATCH" ->
                    failure.message
                else -> failure.message
            }
            false
        } catch (failure: FileNotFoundException) {
            installationError =
                "A required Ubuntu file is missing from this CNAI APK: ${failure.message ?: "asset not found"}."
            false
        } catch (failure: IOException) {
            installationError =
                "CNAI could not read or unpack the embedded Ubuntu image: ${failure.message ?: failure.javaClass.simpleName}."
            false
        } catch (failure: IllegalArgumentException) {
            installationError =
                "The embedded Ubuntu archive is invalid or contains an unsupported entry: ${failure.message ?: "invalid archive"}."
            false
        } catch (failure: SecurityException) {
            installationError =
                "Android denied access to CNAI's private Ubuntu storage. Check available internal storage and app storage permissions."
            false
        } finally {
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
