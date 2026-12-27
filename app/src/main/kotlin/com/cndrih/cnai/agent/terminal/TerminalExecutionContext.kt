package com.cndrih.cnai.agent.terminal

import android.content.Context
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import org.json.JSONObject
import com.cndrih.cnai.agent.terminal.linux.LinuxEnvironmentPaths
import com.cndrih.cnai.agent.terminal.linux.LinuxPackageProfiles
import com.cndrih.cnai.agent.terminal.linux.SharedFolderMount
import com.cndrih.cnai.agent.terminal.linux.SharedFolderMounts
import com.cndrih.cnai.agent.terminal.linux.linuxApkAnalysisReady
import com.cndrih.cnai.agent.terminal.linux.linuxPackageProfileReady
import com.cndrih.cnai.data.repository.LinuxEnvironmentSettingsRepository

/** 同一次运行固定目录和 Linux 环境；Android 默认身份根据已确认的授权选择。 */
internal data class TerminalExecutionContext(
    val linuxEnvironment: TerminalEnvironment,
    val linuxRootfsPath: String?,
    val userWorkspacePath: String = TerminalRuntime.userWorkspacePath,
    val sharedMounts: List<SharedFolderMount> = emptyList(),
    val projectAndroidCwd: String? = null,
    val projectLinuxCwd: String? = null,
    /** 所有文件访问权限；null 表示按当前系统授权实时判断，只在换算 PRoot 共享存储路径时读取。 */
    val publicStorageGranted: Boolean? = null,
    /** Rootfs path per distro, including ready alternatives that are not the saved default. */
    val linuxRootfsPaths: Map<TerminalEnvironment, String> = emptyMap(),
) {
    init {
        require(linuxEnvironment.isLinux)
    }

    val linuxBackend: LinuxExecutionBackend
        get() = LinuxEnvironmentPaths.backendOf(rootfsPathFor(linuxEnvironment))

    fun rootfsPathFor(environment: TerminalEnvironment): String? {
        if (!environment.isLinux) return null
        return linuxRootfsPaths[environment]
            ?: linuxRootfsPath.takeIf { environment == linuxEnvironment }
    }

    fun isLinuxEnvironmentReady(environment: TerminalEnvironment): Boolean =
        LinuxEnvironmentPaths.rootfsReady(rootfsPathFor(environment))

    val anyLinuxEnvironmentReady: Boolean
        get() = LinuxDistribution.entries.any { isLinuxEnvironmentReady(it.terminalEnvironment) }

    val linuxIdentity: String
        get() = if (linuxBackend == LinuxExecutionBackend.PROOT) "user" else "root"

    val linuxWorkspacePath: String
        get() = TerminalRuntime.LINUX_WORKSPACE_PATH

    /** Linux 中能否看到宿主共享存储：chroot 始终挂载，PRoot 仅在授予所有文件访问权限后挂载。 */
    val sharedStorageVisible: Boolean
        get() = linuxBackend == LinuxExecutionBackend.CHROOT || (publicStorageGranted ?: TerminalRuntime.publicStorageGranted)

    val effectiveLinuxCwd: String
        get() = projectLinuxCwd?.takeIf { it.isNotBlank() } ?: linuxWorkspacePath

    /** Linux /workspace 绑定的宿主物理目录：chroot 为 Root 工作区，PRoot 或未配置 Linux 时为 App 私有工作区。 */
    val linuxHostWorkspacePath: String
        get() = if (linuxBackend == LinuxExecutionBackend.CHROOT && !linuxRootfsPath.isNullOrBlank()) {
            TerminalRuntime.ROOT_WORKSPACE_PATH
        } else {
            userWorkspacePath
        }

    /**
     * Android Shell 的默认工作区。Root 身份与 Linux /workspace 共用同一物理目录，
     * 两个环境始终看到同一份文件；App 身份无权访问 Root 工作区，只能使用私有工作区。
     */
    fun androidWorkspaceFor(identity: String): String =
        if (identity == "root") linuxHostWorkspacePath else userWorkspacePath

    fun androidCwdFor(identity: String): String =
        projectAndroidCwd?.takeIf { it.isNotBlank() } ?: androidWorkspaceFor(identity)

    val linuxReady: Boolean
        get() = isLinuxEnvironmentReady(linuxEnvironment)

    val linuxCommonToolsReady: Boolean
        get() = LinuxEnvironmentPaths.commonToolsReady(rootfsPathFor(linuxEnvironment))

    val linuxInstalledProfiles: List<String>
        get() {
            val rootfsPath = rootfsPathFor(linuxEnvironment)
            if (!linuxReady || rootfsPath.isNullOrBlank()) return emptyList()
            val rootfs = File(rootfsPath)
            return buildList {
                LinuxPackageProfiles.ALL.forEach { profile ->
                    if (linuxPackageProfileReady(rootfs, profile)) add(profile.id)
                }
                if (linuxApkAnalysisReady(rootfs)) add(APK_ANALYSIS_PROFILE_ID)
            }
        }

    /**
     * Report only files verified in the selected Ubuntu rootfs. These paths describe the
     * bundled Android SDK; Android shells and other Linux distributions do not inherit it.
     */
    private fun androidBuildToolchainDescription(): String? {
        if (linuxEnvironment != TerminalEnvironment.UBUNTU || !linuxReady || linuxRootfsPath.isNullOrBlank()) {
            return null
        }
        val rootfs = File(linuxRootfsPath)
        fun exists(relativePath: String): Boolean =
            Files.exists(File(rootfs, relativePath).toPath(), LinkOption.NOFOLLOW_LINKS)

        val commandPaths = linkedMapOf(
            "java" to "usr/bin/java",
            "javac" to "usr/bin/javac",
            "gradle" to "usr/local/bin/gradle",
            "kotlinc" to "usr/local/bin/kotlinc",
            "kotlin" to "usr/local/bin/kotlin",
            "kapt" to "usr/local/bin/kapt",
            "sdkmanager" to "usr/local/bin/sdkmanager",
            "aapt" to "usr/local/bin/aapt",
            "aapt2" to "usr/local/bin/aapt2",
            "aidl" to "usr/local/bin/aidl",
            "zipalign" to "usr/local/bin/zipalign",
            "apksigner" to "usr/local/bin/apksigner",
            "d8" to "usr/local/bin/d8",
        )
        val available = commandPaths.filterValues(::exists).keys.toList()
        val missing = commandPaths.filterValues { !exists(it) }.keys.toMutableList()
        val sdkPresent = exists("opt/android-sdk")
        val qemuPresent = exists("usr/bin/qemu-x86_64")
        val sdkWrapperPresent = exists("usr/local/bin/cnai-android-sdk-tool")
        val buildTools = File(rootfs, "opt/android-sdk/build-tools").listFiles()
            ?.filter { it.isDirectory }?.maxByOrNull { it.name }?.name
        val platform = File(rootfs, "opt/android-sdk/platforms").listFiles()
            ?.filter { it.isDirectory }?.maxByOrNull { it.name }?.name
        val platformJarPresent = platform != null &&
            exists("opt/android-sdk/platforms/$platform/android.jar")
        val openJdk21Present = exists("usr/lib/jvm/java-21-openjdk-arm64/bin/java") &&
            exists("usr/lib/jvm/java-21-openjdk-arm64/bin/javac")
        val gradle994Present = exists("opt/gradle-9.9.4/bin/gradle")
        val kotlin2421Present = exists("opt/kotlin-compiler-2.4.21/kotlinc/lib/kotlin-compiler.jar")

        if (!sdkPresent) missing += "ANDROID_HOME"
        if (buildTools == null) missing += "build-tools"
        if (platform == null) missing += "platform"
        if (!qemuPresent) missing += "qemu-x86_64"
        if (!sdkWrapperPresent) missing += "cnai-android-sdk-tool"
        if (!platformJarPresent) missing += "android.jar"
        if (!openJdk21Present) missing += "OpenJDK 21"
        if (!gradle994Present) missing += "Gradle 9.9.4"
        if (!kotlin2421Present) missing += "Kotlin CLI 2.4.21"

        val ready = missing.isEmpty() && buildTools != null && platform != null
        return buildString {
            append("android_build_toolchain: status=").append(if (ready) "ready" else "partial")
            append(", android_home=").append(if (sdkPresent) "/opt/android-sdk" else "missing")
            append(", build_tools=").append(buildTools ?: "missing")
            append(", platform=").append(platform ?: "missing")
            append(", jdk=").append(if (openJdk21Present) "OpenJDK 21" else "missing")
            append(", gradle=").append(if (gradle994Present) "9.9.4" else "missing")
            append(", kotlin_cli=").append(if (kotlin2421Present) "2.4.21" else "missing")
            append(", commands=").append(available.joinToString(",").ifBlank { "none" })
            append(", missing=").append(missing.ifEmpty { listOf("none") }.joinToString(","))
            append(", exports=ANDROID_HOME=/opt/android-sdk; ANDROID_SDK_ROOT=/opt/android-sdk; ANDROID_BUILD_TOOLS=")
                .append(buildTools ?: "missing")
                .append("; ANDROID_PLATFORM=")
                .append(platform ?: "missing")
                .append("; REPO_OS_OVERRIDE=linux")
        }
    }

    fun identityFor(environment: TerminalEnvironment, rootAvailable: Boolean): String =
        if (environment.isLinux) {
            if (LinuxEnvironmentPaths.backendOf(rootfsPathFor(environment)) == LinuxExecutionBackend.PROOT) "user" else "root"
        } else if (rootAvailable) "root" else "user"

    /**
     * Advertise only command paths verified in this selected rootfs. This reports
     * installed command availability, not service reachability or granted privileges.
     */
    private fun linuxCliToolingDescription(): String? {
        val rootfsPath = rootfsPathFor(linuxEnvironment)
        if (!linuxReady || rootfsPath.isNullOrBlank()) return null
        val rootfs = File(rootfsPath)
        val groups = linkedMapOf(
            "source_control" to linkedMapOf(
                "git" to "usr/bin/git", "git-lfs" to "usr/bin/git-lfs", "gh" to "usr/bin/gh",
            ),
            "remote_access" to linkedMapOf(
                "ssh" to "usr/bin/ssh", "scp" to "usr/bin/scp", "sftp" to "usr/bin/sftp",
                "ftp" to "usr/bin/ftp", "lftp" to "usr/bin/lftp", "telnet" to "usr/bin/telnet",
            ),
            "file_sharing" to linkedMapOf(
                "smbclient" to "usr/bin/smbclient", "smbget" to "usr/bin/smbget",
                "mount.cifs" to "usr/sbin/mount.cifs", "showmount" to "usr/sbin/showmount",
                "nfsstat" to "usr/sbin/nfsstat",
            ),
            "network_diagnostics" to linkedMapOf(
                "curl" to "usr/bin/curl", "wget" to "usr/bin/wget", "ip" to "usr/sbin/ip",
                "ss" to "usr/bin/ss", "ping" to "usr/bin/ping", "dig" to "usr/bin/dig",
                "nslookup" to "usr/bin/nslookup", "host" to "usr/bin/host", "nc" to "usr/bin/nc",
                "socat" to "usr/bin/socat", "nmap" to "usr/bin/nmap", "mtr" to "usr/bin/mtr",
                "iperf3" to "usr/bin/iperf3", "tcpdump" to "usr/bin/tcpdump",
                "traceroute" to "usr/bin/traceroute", "whois" to "usr/bin/whois",
                "rsync" to "usr/bin/rsync", "lsof" to "usr/bin/lsof",
            ),
            "development" to linkedMapOf(
                "python3" to "usr/bin/python3", "pip3" to "usr/bin/pip3",
                "php" to "usr/bin/php", "php8.3" to "usr/bin/php8.3", "php8.4" to "usr/bin/php8.4",
                "composer" to "usr/bin/composer",
                "node" to "usr/bin/node", "npm" to "usr/bin/npm", "yarn" to "usr/bin/yarn",
                "java" to "usr/bin/java", "javac" to "usr/bin/javac",
                "gradle" to "usr/local/bin/gradle", "kotlinc" to "usr/local/bin/kotlinc",
                "kotlin" to "usr/local/bin/kotlin", "kapt" to "usr/local/bin/kapt",
                "gcc" to "usr/bin/gcc", "g++" to "usr/bin/g++", "clang" to "usr/bin/clang",
                "cmake" to "usr/bin/cmake", "ninja" to "usr/bin/ninja",
                "jadx" to "usr/local/bin/jadx",
                "adb" to "usr/bin/adb", "apktool" to "usr/bin/apktool",
            ),
            "file_processing" to linkedMapOf(
                "file" to "usr/bin/file", "find" to "usr/bin/find", "rg" to "usr/bin/rg",
                "apt-file" to "usr/bin/apt-file",
                "jq" to "usr/bin/jq", "yq" to "usr/bin/yq", "xmlstarlet" to "usr/bin/xmlstarlet",
                "pdfinfo" to "usr/bin/pdfinfo", "pdftotext" to "usr/bin/pdftotext",
                "pdftoppm" to "usr/bin/pdftoppm", "qpdf" to "usr/bin/qpdf",
                "ghostscript" to "usr/bin/gs", "7zip" to "usr/bin/7z",
                "tar" to "usr/bin/tar", "zip" to "usr/bin/zip", "unzip" to "usr/bin/unzip",
                "gzip" to "usr/bin/gzip", "bzip2" to "usr/bin/bzip2", "xz" to "usr/bin/xz",
                "zstd" to "usr/bin/zstd", "lz4" to "usr/bin/lz4", "brotli" to "usr/bin/brotli",
                "pigz" to "usr/bin/pigz", "cpio" to "usr/bin/cpio",
                "dos2unix" to "usr/bin/dos2unix", "rename" to "usr/bin/rename",
                "sponge" to "usr/bin/sponge", "xxd" to "usr/bin/xxd",
            ),
            "office_processing" to linkedMapOf(
                "LibreOffice" to "usr/bin/soffice",
                "python-docx" to "usr/lib/python3/dist-packages/docx",
                "openpyxl" to "usr/lib/python3/dist-packages/openpyxl",
                "xlrd" to "usr/lib/python3/dist-packages/xlrd",
                "xlwt" to "usr/lib/python3/dist-packages/xlwt",
                "odfpy" to "usr/lib/python3/dist-packages/odf",
                "pandas" to "usr/lib/python3/dist-packages/pandas",
            ),
            "web_services" to linkedMapOf(
                "apache2ctl" to "usr/sbin/apache2ctl", "apache2" to "usr/sbin/apache2",
                "mysqld" to "usr/sbin/mysqld", "mysql" to "usr/bin/mysql",
                "mysqladmin" to "usr/bin/mysqladmin",
                "php-fpm8.3" to "usr/sbin/php-fpm8.3", "php-fpm8.4" to "usr/sbin/php-fpm8.4",
            ),
            "database_processing" to linkedMapOf(
                "mdb-tables" to "usr/bin/mdb-tables", "mdb-schema" to "usr/bin/mdb-schema",
                "mdb-export" to "usr/bin/mdb-export", "mdb-json" to "usr/bin/mdb-json",
                "mdb-sql" to "usr/bin/mdb-sql", "mdb-import" to "usr/bin/mdb-import",
                "sqlite3" to "usr/bin/sqlite3",
            ),
            "media_processing" to linkedMapOf(
                "ffmpeg" to "usr/bin/ffmpeg", "ffprobe" to "usr/bin/ffprobe",
                "mediainfo" to "usr/bin/mediainfo", "sox" to "usr/bin/sox",
                "flac" to "usr/bin/flac", "metaflac" to "usr/bin/metaflac",
                "oggenc" to "usr/bin/oggenc", "oggdec" to "usr/bin/oggdec",
                "opusenc" to "usr/bin/opusenc", "opusdec" to "usr/bin/opusdec",
                "lame" to "usr/bin/lame",
            ),
            "android_sdk" to linkedMapOf(
                "sdkmanager" to "usr/local/bin/sdkmanager", "aapt" to "usr/local/bin/aapt",
                "aapt2" to "usr/local/bin/aapt2", "aidl" to "usr/local/bin/aidl",
                "zipalign" to "usr/local/bin/zipalign", "apksigner" to "usr/local/bin/apksigner",
                "d8" to "usr/local/bin/d8",
            ),
        )
        val available = groups.mapNotNull { (group, commands) ->
            val found = commands.filterValues { relative ->
                Files.exists(File(rootfs, relative).toPath(), LinkOption.NOFOLLOW_LINKS)
            }.keys
            if (found.isEmpty()) null else "$group=${found.joinToString(",")}"
        }
        if (available.isEmpty()) return null
        return buildString {
            appendLine("linux_cli_paths_present: the following expected paths exist in the selected rootfs; this does not prove launchability or dependencies. Commands still require per-use exit-code checks. This does not imply service reachability, authentication or mount/packet-capture privileges.")
            available.forEach { appendLine(it) }
        }.trim()
    }

    /**
     * Report only enabled/ready rootfs environments and a bounded command inventory.
     * This lets the model route a task to an existing distro without changing the user's
     * persisted default selection or assuming that a missing rootfs can be bootstrapped.
     */
    private fun linuxEnvironmentInventoryDescription(rootAvailable: Boolean): String = buildString {
        appendLine("linux_environment_inventory: explicit terminal environment values are ubuntu, debian and alpine; only usable=true environments may be selected. A chroot environment requires host Root; a PRoot environment uses the app UID.")
        LinuxDistribution.entries.forEach { distribution ->
            val environment = distribution.terminalEnvironment
            val rootfsPath = rootfsPathFor(environment)
            val ready = LinuxEnvironmentPaths.rootfsReady(rootfsPath)
            val backendValue = rootfsPath?.let(LinuxEnvironmentPaths::backendOf)
            val backend = backendValue?.wireName ?: "not_configured"
            val usable = ready && (backendValue == LinuxExecutionBackend.PROOT || rootAvailable)
            val commands = if (!usable || rootfsPath == null) {
                emptyList()
            } else {
                val rootfs = File(rootfsPath)
                listOf(
                    "git" to "usr/bin/git", "python3" to "usr/bin/python3",
                    "ssh" to "usr/bin/ssh", "curl" to "usr/bin/curl", "wget" to "usr/bin/wget",
                    "java" to "usr/bin/java", "gradle" to "usr/local/bin/gradle",
                    "php" to "usr/bin/php", "php8.3" to "usr/bin/php8.3", "php8.4" to "usr/bin/php8.4",
                    "composer" to "usr/bin/composer", "node" to "usr/bin/node", "npm" to "usr/bin/npm",
                    "yarn" to "usr/bin/yarn", "apache2ctl" to "usr/sbin/apache2ctl",
                    "mysqld" to "usr/sbin/mysqld", "mysql" to "usr/bin/mysql",
                    "ffmpeg" to "usr/bin/ffmpeg", "cmake" to "usr/bin/cmake", "jadx" to "usr/local/bin/jadx",
                ).filter { (_, path) ->
                    Files.exists(File(rootfs, path).toPath(), LinkOption.NOFOLLOW_LINKS)
                }.map { (name, _) -> name }
            }
            appendLine(environment.wireName + ": ready=" + ready + " usable=" + usable + " backend=" + backend +
                " commands=" + commands.ifEmpty { listOf("none") }.joinToString(",") +
                if (ready && !usable) " reason=root_required" else "")
        }
        appendLine("Route to a usable alternative by passing its exact environment name to terminal/terminal_job/terminal_daemon; this does not change the saved default.")
    }.trim()

    fun description(rootAvailable: Boolean): String = buildString {
        val androidIdentity = identityFor(TerminalEnvironment.ANDROID, rootAvailable)
        val androidCwd = androidCwdFor(androidIdentity)
        val profiles = linuxInstalledProfiles.ifEmpty { listOf("none") }.joinToString("/")
        appendLine("<execution_context>")
        append("linux: ")
            .append(linuxEnvironment.wireName)
            .append(" (backend=").append(linuxBackend.wireName)
            .append(", identity=").append(linuxIdentity)
            .append(", ready=").append(linuxReady)
            .append(", common_tools=").append(linuxCommonToolsReady)
            .append(", profiles=").append(profiles)
            .append(", cwd=").append(JSONObject.quote(effectiveLinuxCwd))
            .also { if (!projectLinuxCwd.isNullOrBlank()) it.append(" [project]") }
            .appendLine(")")
        appendLine(linuxEnvironmentInventoryDescription(rootAvailable))
        linuxCliToolingDescription()?.let { appendLine(it) }
        androidBuildToolchainDescription()?.let { appendLine(it) }
        append("android (host-only): identity=")
            .append(androidIdentity)
            .append(", cwd=").append(JSONObject.quote(androidCwd))
            .also { if (!projectAndroidCwd.isNullOrBlank()) it.append(" [project]") }
            .appendLine()
        append("workspace_bind: Linux ")
            .append(JSONObject.quote(linuxWorkspacePath))
            .append(" <-> Android ")
            .append(JSONObject.quote(linuxHostWorkspacePath))
        if (linuxHostWorkspacePath != userWorkspacePath) {
            append(" (Android Root; identity=user uses private ")
                .append(JSONObject.quote(userWorkspacePath))
                .append(")")
        }
        appendLine()
        if (sharedMounts.isEmpty()) {
            appendLine("shared_mounts: none")
        } else {
            append("shared_mounts: ")
            appendLine(
                sharedMounts.joinToString(", ") { mount ->
                    "${JSONObject.quote("${SharedFolderMounts.LINUX_MOUNTS_ROOT}/${mount.name}")} <-> ${JSONObject.quote(mount.sourcePath)}"
                },
            )
        }
        if (linuxBackend == LinuxExecutionBackend.CHROOT) {
            appendLine("host_storage_in_linux: \"/storage/emulated/0\" (symlink \"/sdcard\") and \"/data/local/tmp\" mounted at same paths")
        } else {
            appendLine("host_storage_in_linux: \"/storage/emulated/0\" mounted at same path when all-files permission is granted")
        }
        append("</execution_context>")
    }

    companion object {
        private const val APK_ANALYSIS_PROFILE_ID = "apk_analysis"

        fun capture(context: Context): TerminalExecutionContext {
            val appContext = context.applicationContext
            val environment = LinuxEnvironmentSettingsRepository.current(appContext).terminalEnvironment
            return TerminalExecutionContext(
                linuxEnvironment = environment,
                linuxRootfsPath = LinuxEnvironmentPaths.rootfsDir(
                    appContext,
                    checkNotNull(environment.linuxDistribution),
                ).absolutePath,
                sharedMounts = SharedFolderMounts.current(),
                linuxRootfsPaths = LinuxDistribution.entries.associate { distribution ->
                    distribution.terminalEnvironment to LinuxEnvironmentPaths.rootfsDir(appContext, distribution).absolutePath
                },
            )
        }
    }
}
