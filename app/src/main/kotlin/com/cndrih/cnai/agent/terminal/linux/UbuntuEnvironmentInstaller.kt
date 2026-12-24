package com.cndrih.cnai.agent.terminal.linux

import com.cndrih.cnai.core.logFailure

import android.content.Context
import android.os.Build
import com.cndrih.cnai.agent.terminal.TerminalEnvironment
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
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
        toolsReady = markerMatches(File(rootfs, UbuntuEnvironmentPaths.TOOLS_MARKER), "toolset", TOOLSET_REVISION) &&
            BUNDLED_TOOL_PATHS.all { hasRootfsEntry(it) },
        desktopReady = markerMatches(File(rootfs, UbuntuEnvironmentPaths.DESKTOP_MARKER), "version", DESKTOP_REVISION) &&
            BUNDLED_DESKTOP_PATHS.all { hasRootfsEntry(it) },
    )

    private fun markerMatches(file: File, key: String, expected: String): Boolean =
        file.isFile && runCatching { file.useLines { lines -> lines.any { it.trim() == "$key=$expected" } } }
            .getOrDefault(false)

    // Android host path resolution must not follow absolute Linux symlinks out of this rootfs.
    private fun hasRootfsEntry(relativePath: String): Boolean =
        Files.exists(File(rootfs, relativePath).toPath(), LinkOption.NOFOLLOW_LINKS)

    private fun writeRuntimeHelpers(targetRoot: File) {
        writeExecutable(targetRoot, "usr/local/bin/cn-apt", aptHelperScript())
        writeExecutable(targetRoot, "usr/local/bin/cn-ps", """
            #!/bin/sh
            printf '%-7s %-7s %-12s %s\n' PID PPID STATE NAME
            for status_file in /proc/[0-9]*/status; do
              [ -r "¤status_file" ] || continue
              awk '
                /^Name:/ { name=substr(¤0, 7) }
                /^Pid:/ { pid=¤2 }
                /^PPid:/ { ppid=¤2 }
                /^State:/ { state=substr(¤0, 8) }
                END {
                  if (pid != "") printf "%-7s %-7s %-12s %s\n", pid, ppid, state, name
                }
              ' "¤status_file" 2>/dev/null
            done
        """.replace('¤', 36.toChar()))
        writeExecutable(targetRoot, "usr/local/bin/cnai-checkout", """
            #!/bin/sh
            set -eu
            target=/workspace/cnai
            repo=https://github.com/cndrihN/cnai.git
            mkdir -p /workspace
            if [ -d "¤target/.git" ]; then
              git -C "¤target" pull --ff-only origin main
            elif [ -e "¤target" ]; then
              echo "Refusing to overwrite ¤target because it is not a Git checkout." >&2
              exit 73
            else
              git clone --depth 1 --single-branch --branch main "¤repo" "¤target"
            fi
            printf 'CNAI source is ready at %s\n' "¤target"
        """.replace('¤', 36.toChar()))
        writeExecutable(targetRoot, "usr/local/bin/cnai-install-gradle", OFFLINE_GRADLE_INSTALLER_SCRIPT)

        writeExecutable(targetRoot, "usr/local/bin/cnai-install-kotlin", OFFLINE_KOTLIN_INSTALLER_SCRIPT)

        writeExecutable(targetRoot, "usr/local/bin/cn-android-build", ANDROID_BUILD_NOTICE)
    }

    private fun writeExecutable(targetRoot: File, relativePath: String, script: String) {
        File(targetRoot, relativePath).apply {
            parentFile?.mkdirs()
            writeText(script.trimIndent() + "\n")
            setExecutable(true, false)
        }
    }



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

            // Seed a resolvable local hostname for TigerVNC; the launcher refreshes the
            // mapping on every start to also cover the PRoot-visible Android hostname.
            File(staging, "etc/hostname").writeText("cnai-ubuntu\n")
            File(staging, "etc/hosts").writeText(
                "127.0.0.1 localhost\n" +
                    "127.0.1.1 cnai-ubuntu.localdomain cnai-ubuntu\n",
            )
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
            File(staging, "usr/local/bin/cn-apt").apply {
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

            writeRuntimeHelpers(staging)
            File(staging, UbuntuEnvironmentPaths.READY_MARKER).writeText(
                "version=${UbuntuEnvironmentPaths.VERSION}\n" +
                    "architecture=arm64\n" +
                    "source=embedded Ubuntu desktop rootfs\nsha256=$actualSha256\n",
            )
            File(staging, UbuntuEnvironmentPaths.TOOLS_MARKER).writeText(
                "distribution=ubuntu\nversion=${UbuntuEnvironmentPaths.VERSION}\ntoolset=$TOOLSET_REVISION\n",
            )
            File(staging, UbuntuEnvironmentPaths.DESKTOP_MARKER).writeText(
                "desktop=xfce4\ndisplay=tigervnc+novnc\nversion=$DESKTOP_REVISION\n",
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

        // Every standard Ubuntu tool is already inside the rootfs shipped in the APK.
        // This repair path only verifies local files and writes a marker: it never
        // invokes APT, the network, or a second compiler download.
        onProgress(UbuntuInstallProgress("Verifying Ubuntu tools bundled in CNAI (offline)"))
        writeRuntimeHelpers(rootfs)
        val missing = BUNDLED_TOOL_PATHS.filterNot(::hasRootfsEntry)
        if (missing.isNotEmpty()) {
            installationError = buildString {
                append("The embedded Ubuntu image is missing bundled tools: ")
                append(missing.take(12).joinToString(", "))
                if (missing.size > 12) append(" and ").append(missing.size - 12).append(" more")
                append(". No packages were downloaded. Install a complete CNAI APK containing the Ubuntu toolchain.")
            }
            return@withLockIo false
        }

        File(rootfs, UbuntuEnvironmentPaths.TOOLS_MARKER).writeText(
            "distribution=ubuntu\\nversion=${UbuntuEnvironmentPaths.VERSION}\\ntoolset=$TOOLSET_REVISION\\n",
        )
        onProgress(UbuntuInstallProgress("All bundled Ubuntu command-line tools are ready (offline)"))
        true
    }

    suspend fun installDesktop(
        onProgress: suspend (UbuntuInstallProgress) -> Unit = {},
    ): Boolean = installMutex.withLockIo {
        if (!status().baseReady || !status().toolsReady) return@withLockIo false
        if (status().desktopReady) return@withLockIo true

        // XFCE, TigerVNC and noVNC are embedded in the same APK rootfs.
        onProgress(UbuntuInstallProgress("Verifying the Ubuntu desktop bundled in CNAI (offline)"))
        val missing = BUNDLED_DESKTOP_PATHS.filterNot(::hasRootfsEntry)
        if (missing.isNotEmpty()) {
            installationError = "The embedded Ubuntu image is missing desktop components: ${missing.joinToString(", ")}. No packages were downloaded."
            return@withLockIo false
        }

        File(rootfs, "root/.vnc/xstartup").apply {
            parentFile?.mkdirs()
            writeText(
                "#!/bin/sh\\n" +
                    "unset SESSION_MANAGER\\n" +
                    "unset DBUS_SESSION_BUS_ADDRESS\\n" +
                    "exec dbus-launch --exit-with-session startxfce4 >>/root/.vnc/xfce.log 2>&1\\n",
            )
            setExecutable(true, false)
        }
        File(rootfs, UbuntuEnvironmentPaths.DESKTOP_MARKER).writeText(
            "desktop=xfce4\\ndisplay=tigervnc+novnc\\nversion=$DESKTOP_REVISION\\n",
        )
        onProgress(UbuntuInstallProgress("Bundled Ubuntu desktop is ready (offline)"))
        true
    }

    private fun aptHelperScript(): String = """
        #!/bin/sh
        set -eu
        export LC_ALL=C.UTF-8 DEBIAN_FRONTEND=noninteractive
        # Earlier embedded images removed the apt source file after package installation.
        # Recreate Ubuntu 26.04 ARM64 ports sources so existing installs can be upgraded.
        if [ ! -s /etc/apt/sources.list.d/ubuntu.sources ] && [ ! -s /etc/apt/sources.list ]; then
          . /etc/os-release
          suite="§{VERSION_CODENAME:-resolute}"
          mkdir -p /etc/apt/sources.list.d
          cat > /etc/apt/sources.list.d/ubuntu.sources <<SOURCES
        Types: deb
        URIs: http://ports.ubuntu.com/ubuntu-ports
        Suites: §suite §suite-updates §suite-security
        Components: main universe restricted multiverse
        Signed-By: /usr/share/keyrings/ubuntu-archive-keyring.gpg
        SOURCES
        fi
        case "§{1:-}" in
          install)
            shift
            [ "§#" -gt 0 ] || exit 64
            apt-get -o Acquire::Retries=2 update
            apt-get -o Acquire::Retries=2 install -y --no-install-recommends "§@"
            ;;
          install-gh)
            mkdir -p /etc/apt/keyrings /etc/apt/sources.list.d
            curl -fsSL --retry 3 --retry-delay 2 https://cli.github.com/packages/githubcli-archive-keyring.gpg \
              -o /etc/apt/keyrings/githubcli-archive-keyring.gpg
            chmod 0644 /etc/apt/keyrings/githubcli-archive-keyring.gpg
            printf 'deb [arch=%s signed-by=/etc/apt/keyrings/githubcli-archive-keyring.gpg] https://cli.github.com/packages stable main\n' "$(dpkg --print-architecture)" \
              > /etc/apt/sources.list.d/github-cli.list
            apt-get -o Acquire::Retries=2 update
            apt-get install -y --no-install-recommends gh
            ;;
          update)
            apt-get -o Acquire::Retries=2 update
            ;;
          *)
            echo "usage: cn-apt install PACKAGE... | install-gh | update" >&2
            exit 64
            ;;
        esac
    """.trimIndent().replace('§', 36.toChar()) + "\n"
    companion object {
        const val VERSION_LABEL = UbuntuEnvironmentPaths.VERSION
        internal const val ANDROID_BUILD_NOTICE = """
            #!/bin/sh
            cat <<'NOTICE'
            CNAI's embedded Ubuntu includes the Android SDK command-line build chain:
              ANDROID_HOME=/opt/android-sdk
              sdkmanager, aapt, aapt2, aidl, zipalign, apksigner, d8, android.jar (API 37.2)
              GitHub CLI (gh) from GitHub's official APT repository
              OpenJDK 21 (ARM64), Gradle 9.9.4 and Kotlin CLI 2.4.21 (kotlinc/kotlin/kapt)
              Office files: DOC/DOCX/ODT/RTF, XLS/XLSX/XLSM/ODS/CSV and PPT/PPTX/ODP
              Office tooling: LibreOffice Writer/Calc/Impress/Base and Python docx/openpyxl/xlrd/pptx/odf/pandas
              Access MDB: mdbtools (mdb-tables/schema/export/json/sql/import; import support is format-limited)
              Media: FFmpeg/ffprobe, MediaInfo, SoX, FLAC, Ogg/Vorbis, Opus and MP3 tools
              File tools: 7z, file, jq/yq, XMLStarlet, PDF utilities, qpdf, tar/zip and compression tools
              apt-file package ownership search; SSH/SCP/SFTP, FTP/FTPS, SMB/CIFS and network diagnostic clients

            Google's Linux build-tools binaries are x86-64 only, so native tools are run
            through qemu-user on ARM64. Java tools (sdkmanager, apksigner, d8,
            Gradle, Kotlin) run natively on ARM64.

            Build an APK from a Gradle project:
              cd /workspace/<project> && ./gradlew assembleDebug
              apksigner verify --verbose app/build/outputs/apk/debug/app-debug.apk

            Install additional SDK components (for example an NDK or another platform):
              sdkmanager "ndk;27.2.12479018"

            Source checkout helper: run cnai-checkout for the CNAI repository.
            NOTICE
        """.trimIndent() + "\n"
        private const val TOOLSET_REVISION = "7"
        private const val DESKTOP_REVISION = "2"
        internal val BUNDLED_TOOL_PATHS = listOf(
            "usr/bin/apt-file", "usr/bin/soffice",
            "usr/bin/mdb-tables", "usr/bin/mdb-schema", "usr/bin/mdb-export",
            "usr/bin/mdb-json", "usr/bin/mdb-sql", "usr/bin/mdb-import",
            "usr/bin/ffmpeg", "usr/bin/ffprobe", "usr/bin/mediainfo",
            "usr/bin/sox", "usr/bin/flac", "usr/bin/metaflac", "usr/bin/oggenc",
            "usr/bin/oggdec", "usr/bin/opusenc", "usr/bin/opusdec", "usr/bin/lame",
            "usr/lib/python3/dist-packages/docx",
            "usr/lib/python3/dist-packages/openpyxl",
            "usr/lib/python3/dist-packages/xlrd", "usr/lib/python3/dist-packages/xlwt",
            "usr/lib/python3/dist-packages/odf", "usr/lib/python3/dist-packages/pandas",
            "usr/bin/java", "usr/bin/javac",
            "usr/lib/jvm/java-21-openjdk-arm64/bin/java",
            "usr/lib/jvm/java-21-openjdk-arm64/bin/javac",
            "usr/local/bin/gradle", "opt/gradle-9.9.4/bin/gradle",
            "usr/local/bin/kotlinc", "usr/local/bin/kotlin", "usr/local/bin/kapt",
            "opt/kotlin-compiler-2.4.21/kotlinc/bin/kotlinc",
            "opt/kotlin-compiler-2.4.21/kotlinc/lib/kotlin-compiler.jar",
            "usr/bin/git", "usr/bin/node", "usr/bin/gcc", "usr/bin/g++", "usr/bin/clang",
            "usr/bin/cmake", "usr/bin/ninja", "usr/bin/adb", "usr/bin/apktool",
            "usr/bin/dig", "usr/bin/ping", "usr/bin/lsof", "usr/bin/nc", "usr/bin/socat",
            "usr/bin/tree", "usr/bin/htop", "usr/bin/strace", "usr/bin/tcpdump",
            "usr/bin/gh", "usr/bin/ssh", "usr/bin/sftp", "usr/bin/ftp", "usr/bin/lftp",
            "usr/bin/smbclient", "usr/sbin/mount.cifs", "usr/bin/nmap", "usr/bin/mtr",
            "usr/bin/iperf3",
            "usr/bin/7z", "usr/bin/pdfinfo", "usr/bin/pdftotext", "usr/bin/pdftoppm",
            "usr/bin/qpdf", "usr/bin/gs", "usr/bin/yq", "usr/bin/xmlstarlet",
            "usr/bin/dos2unix", "usr/bin/lz4", "usr/bin/brotli", "usr/bin/pigz",
            "usr/bin/cpio", "usr/bin/sponge", "usr/bin/xxd",
            "usr/bin/qemu-x86_64", "usr/x86_64-linux-gnu/lib/ld-linux-x86-64.so.2",
            "usr/local/bin/aapt", "usr/local/bin/aapt2", "usr/local/bin/aidl",
            "usr/local/bin/zipalign", "usr/local/bin/apksigner", "usr/local/bin/d8",
            "usr/local/bin/sdkmanager",
            "opt/android-sdk/build-tools/37.0.0/aapt2",
            "opt/android-sdk/build-tools/37.0.0/source.properties",
            "opt/android-sdk/platforms/android-37.2/android.jar",
            "opt/android-sdk/platforms/android-37.2/source.properties",
            "opt/android-sdk/cmdline-tools/latest/bin/sdkmanager",
        )
        internal val BUNDLED_DESKTOP_PATHS = listOf(
            "usr/bin/tigervncserver", "usr/bin/websockify",
            "usr/bin/startxfce4", "usr/bin/dbus-launch",
        )
        internal val OFFLINE_GRADLE_INSTALLER_SCRIPT = """
            #!/bin/sh
            set -eu
            version=9.9.4
            gradle="¤/opt/gradle-¤version/bin/gradle"
            if [ ! -x "¤gradle" ]; then
              echo "Bundled Gradle ¤version is missing. Reinstall a complete CNAI APK; runtime downloads are disabled." >&2
              exit 69
            fi
            ln -sfn "¤gradle" /usr/local/bin/gradle
            exec "¤gradle" --version
        """.trimIndent().replace('¤', 36.toChar())
        internal val OFFLINE_KOTLIN_INSTALLER_SCRIPT = """
            #!/bin/sh
            set -eu
            version=2.4.21
            install_root="¤/opt/kotlin-compiler-¤version"
            compiler_home="¤install_root/kotlinc"
            if [ ! -x "¤compiler_home/bin/kotlinc" ] || [ ! -f "¤compiler_home/lib/kotlin-compiler.jar" ]; then
              echo "Bundled Kotlin CLI ¤version is missing. Reinstall a complete CNAI APK; runtime downloads are disabled." >&2
              exit 69
            fi
            ln -sfn "¤compiler_home/bin/kotlinc" /usr/local/bin/kotlinc
            ln -sfn "¤compiler_home/bin/kotlin" /usr/local/bin/kotlin
            ln -sfn "¤compiler_home/bin/kapt" /usr/local/bin/kapt
            ln -sfn "¤compiler_home/bin/kotlinc-js" /usr/local/bin/kotlinc-js
            ln -sfn "¤compiler_home/bin/kotlin-dce-js" /usr/local/bin/kotlin-dce-js
            ln -sfn "¤compiler_home/bin/kotlinp" /usr/local/bin/kotlinp
            exec "¤compiler_home/bin/kotlinc" -version
        """.trimIndent().replace('¤', 36.toChar())
        private val installMutex = Mutex()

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
