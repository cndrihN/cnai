package com.cndrih.cnai.agent.terminal.linux

import android.content.Context
import android.os.Build
import com.cndrih.cnai.R
import com.cndrih.cnai.core.AndroidAgentLogger
import java.io.File
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import com.cndrih.cnai.agent.terminal.LinuxDistribution
import com.cndrih.cnai.agent.terminal.LinuxExecutionBackend
import com.cndrih.cnai.agent.terminal.TerminalEnvironment
import com.cndrih.cnai.agent.terminal.TerminalRuntime
import com.cndrih.cnai.agent.terminal.shellQuote

internal enum class DebianEnvironmentState {
    NOT_INSTALLED,
    BASE_READY,
    READY,
}

internal data class DebianEnvironmentStatus(
    val state: DebianEnvironmentState,
    val version: String? = null,
)

internal data class DebianAptMirror(
    val id: String,
    val archiveBaseUrl: String,
    val securityBaseUrl: String,
)

internal enum class DebianInstallStage {
    CHECKING,
    DOWNLOADING,
    EXTRACTING,
    INSTALLING_TOOLS,
    COMPLETE,
}

internal data class DebianInstallProgress(
    val stage: DebianInstallStage,
    val downloadedBytes: Long = 0,
    val totalBytes: Long = 0,
)

internal sealed interface DebianInstallResult {
    data object AlreadyReady : DebianInstallResult
    data class BaseInstalled(val version: String) : DebianInstallResult
    data class ToolsInstalled(val version: String) : DebianInstallResult
    data object BaseNotInstalled : DebianInstallResult
    data class UnsupportedAbi(val abi: String) : DebianInstallResult
    data object RootUnavailable : DebianInstallResult
    data object BusyBoxUnavailable : DebianInstallResult
    data object EnvironmentUnavailable : DebianInstallResult
    data class Failed(val stage: DebianInstallStage, val code: String? = null, val message: String? = null) : DebianInstallResult
}

/** 下载固定版本的 Debian glibc rootfs；Android 内核、挂载和会话仍由 Cn 复用。 */
internal class DebianEnvironmentInstaller(
    private val context: Context,
    httpClient: OkHttpClient = VerifiedArtifactDownloader.defaultHttpClient(),
) {
    private val artifactDownloader = VerifiedArtifactDownloader(httpClient)

    fun status(): DebianEnvironmentStatus {
        val rootfs = rootfsDir()
        val version = readInstalledVersion(rootfs)
        val state = when {
            commonToolsReady(rootfs) -> DebianEnvironmentState.READY
            baseRootfsReady(rootfs) -> DebianEnvironmentState.BASE_READY
            else -> DebianEnvironmentState.NOT_INSTALLED
        }
        return DebianEnvironmentStatus(state, version)
    }

    suspend fun installBase(
        onProgress: suspend (DebianInstallProgress) -> Unit = {},
    ): DebianInstallResult {
        installMutex.lock()
        return try {
            installBaseLocked(onProgress)
        } finally {
            installMutex.unlock()
        }
    }

    suspend fun installTools(
        onProgress: suspend (DebianInstallProgress) -> Unit = {},
    ): DebianInstallResult {
        installMutex.lock()
        return try {
            installToolsLocked(onProgress)
        } finally {
            installMutex.unlock()
        }
    }

    private suspend fun installBaseLocked(
        onProgress: suspend (DebianInstallProgress) -> Unit,
    ): DebianInstallResult = withContext(Dispatchers.IO) {
        var rootfs = rootfsDir()
        if (baseRootfsReady(rootfs)) {
            return@withContext DebianInstallResult.AlreadyReady
        }
        com.cndrih.cnai.data.repository.LinuxEnvironmentSettingsRepository.selectBackend(
            LinuxDistribution.DEBIAN, LinuxEnvironmentPaths.backendOf(rootfs.absolutePath),
        )
        val artifact = artifactForAbis(Build.SUPPORTED_ABIS.toList())
            ?: return@withContext DebianInstallResult.UnsupportedAbi(
                Build.SUPPORTED_ABIS.firstOrNull().orEmpty().ifBlank { "unknown" },
            )

        onProgress(DebianInstallProgress(DebianInstallStage.CHECKING))
        preflightFailure(rootfs)?.let { return@withContext it }
        rootfs = rootfsDir()

        val archive = File(context.cacheDir, artifact.fileName + ".download")
        try {
            onProgress(DebianInstallProgress(DebianInstallStage.DOWNLOADING))
            val downloaded = artifactDownloader.download(artifact, archive) { downloadedBytes, totalBytes ->
                onProgress(DebianInstallProgress(DebianInstallStage.DOWNLOADING, downloadedBytes, totalBytes))
            }
            if (!downloaded) return@withContext DebianInstallResult.Failed(DebianInstallStage.DOWNLOADING)
            coroutineContext.ensureActive()
            onProgress(DebianInstallProgress(DebianInstallStage.EXTRACTING))
            if (!installRootfs(artifact, archive, rootfs)) {
                return@withContext DebianInstallResult.Failed(DebianInstallStage.EXTRACTING)
            }
        } catch (failure: RootlessInstallFailure) {
            return@withContext DebianInstallResult.Failed(DebianInstallStage.EXTRACTING, failure.code, failure.message)
        } catch (_: java.io.IOException) {
            return@withContext DebianInstallResult.Failed(DebianInstallStage.EXTRACTING, "INSTALL_IO_FAILED", "安装文件无法读写，请检查内部存储空间并重试")
        } catch (_: IllegalArgumentException) {
            return@withContext DebianInstallResult.Failed(DebianInstallStage.EXTRACTING, "INVALID_ARCHIVE", "环境归档无效或包含不安全路径，请重新下载后重试")
        } finally {
            archive.delete()
        }

        onProgress(DebianInstallProgress(DebianInstallStage.COMPLETE))
        DebianInstallResult.BaseInstalled(artifact.version)
    }

    private suspend fun installToolsLocked(
        onProgress: suspend (DebianInstallProgress) -> Unit,
    ): DebianInstallResult = withContext(Dispatchers.IO) {
        var rootfs = rootfsDir()
        if (!baseRootfsReady(rootfs)) return@withContext DebianInstallResult.BaseNotInstalled
        if (commonToolsReady(rootfs)) return@withContext DebianInstallResult.AlreadyReady
        if (!DownloadApprovalCoordinator.requestApproval(
                source = "Debian environment installer",
                environment = "Debian ARM64",
                operation = "Install the Debian common development package profile using APT",
            )
        ) {
            return@withContext DebianInstallResult.Failed(
                DebianInstallStage.INSTALLING_TOOLS,
                code = "DOWNLOAD_APPROVAL_DENIED",
                message = "The user denied the Debian package installation.",
            )
        }
        onProgress(DebianInstallProgress(DebianInstallStage.CHECKING))
        preflightFailure(rootfs)?.let { return@withContext it }
        rootfs = rootfsDir()
        onProgress(DebianInstallProgress(DebianInstallStage.INSTALLING_TOOLS))
        val result = installCommonTools(rootfs)
        if (result.exitCode != 0) {
            val backend = LinuxEnvironmentPaths.backendOf(rootfs.absolutePath)
            return@withContext when (val failure = classifyToolsInstallFailure(result, backend)) {
                ToolsInstallFailure.BusyBoxUnavailable -> DebianInstallResult.BusyBoxUnavailable
                ToolsInstallFailure.BaseNotInstalled -> DebianInstallResult.BaseNotInstalled
                ToolsInstallFailure.EnvironmentUnavailable -> DebianInstallResult.EnvironmentUnavailable
                is ToolsInstallFailure.StageFailure -> DebianInstallResult.Failed(
                    DebianInstallStage.INSTALLING_TOOLS,
                    failure.code,
                    context.getString(failure.messageRes),
                )
            }
        }
        onProgress(DebianInstallProgress(DebianInstallStage.COMPLETE))
        DebianInstallResult.ToolsInstalled(readInstalledVersion(rootfs) ?: DEBIAN_VERSION)
    }

    private suspend fun preflightFailure(rootfs: File): DebianInstallResult? {
        val result = runPreflight(rootfs)
        if (LinuxEnvironmentBackendFallback.isBusyBoxPreflightFailure(
                result.exitCode,
                PREFLIGHT_BUSYBOX_UNAVAILABLE,
                PREFLIGHT_BUSYBOX_INCOMPLETE,
            )
        ) {
            val switched = LinuxEnvironmentBackendFallback.switchChrootToProot(
                context = context,
                distribution = LinuxDistribution.DEBIAN,
                chrootRootfs = rootfs,
            )
            if (!switched) return DebianInstallResult.BusyBoxUnavailable
            return when (runPreflight(rootfsDir()).exitCode) {
                0 -> null
                PREFLIGHT_ENVIRONMENT_UNAVAILABLE -> DebianInstallResult.EnvironmentUnavailable
                PREFLIGHT_ROOT_UNAVAILABLE -> DebianInstallResult.RootUnavailable
                else -> DebianInstallResult.Failed(DebianInstallStage.CHECKING)
            }
        }
        return when (result.exitCode) {
            0 -> null
            PREFLIGHT_ROOT_UNAVAILABLE -> DebianInstallResult.RootUnavailable
            PREFLIGHT_ENVIRONMENT_UNAVAILABLE -> DebianInstallResult.EnvironmentUnavailable
            else -> DebianInstallResult.Failed(DebianInstallStage.CHECKING)
        }
    }

    private suspend fun runPreflight(rootfs: File): InstallerCommandResult {
        if (LinuxEnvironmentPaths.backendOf(rootfs.absolutePath) == LinuxExecutionBackend.PROOT) {
            return InstallerCommandResult(if (ProotCommandBuilder.available()) 0 else PREFLIGHT_ENVIRONMENT_UNAVAILABLE, "")
        }
        if (!TerminalRuntime.rootAvailable) return InstallerCommandResult(PREFLIGHT_ROOT_UNAVAILABLE, "")
        val requiredApplets = listOf(
            "ash", "awk", "chroot", "grep", "gzip", "mkdir", "mount", "sha256sum", "tar", "unshare", "xz",
        ).joinToString(" ")
        val command = """
            if [ "${'$'}(id -u)" != 0 ]; then exit $PREFLIGHT_ROOT_UNAVAILABLE; fi
            ${AndroidBusyBox.discoveryScript()}
            if [ -z "${'$'}cn_busybox" ]; then exit $PREFLIGHT_BUSYBOX_UNAVAILABLE; fi
            for cn_applet in $requiredApplets; do
              "${'$'}cn_busybox" --list | "${'$'}cn_busybox" grep -qx "${'$'}cn_applet" || exit $PREFLIGHT_BUSYBOX_INCOMPLETE
            done
            "${'$'}cn_busybox" unshare -m --propagation private \
              "${'$'}cn_busybox" chroot / /system/bin/sh -c ':' || exit $PREFLIGHT_ENVIRONMENT_UNAVAILABLE
        """.trimIndent()
        return InstallerShellRunner.run(command, 15, TerminalEnvironment.ANDROID)
    }

    private suspend fun installRootfs(artifact: VerifiedArtifact, archive: File, rootfs: File): Boolean {
        if (LinuxEnvironmentPaths.backendOf(rootfs.absolutePath) == LinuxExecutionBackend.PROOT) {
            return RootlessLinuxInstaller.installBase(artifact, archive, rootfs, LinuxDistribution.DEBIAN)
        }
        val parent = rootfs.parentFile ?: return false
        val temporaryRootfs = File(parent, "rootfs.installing")
        val markerBody = "version=${artifact.version}\ndistribution=debian\nsha256=${artifact.sha256}\n"
        val command = """
            ${AndroidBusyBox.discoveryScript()}
            [ -n "${'$'}cn_busybox" ] || exit 127
            cn_archive=${shellQuote(archive.absolutePath)}
            cn_parent=${shellQuote(parent.absolutePath)}
            cn_rootfs=${shellQuote(rootfs.absolutePath)}
            cn_temporary=${shellQuote(temporaryRootfs.absolutePath)}
            cn_actual_sha=${'$'}("${'$'}cn_busybox" sha256sum "${'$'}cn_archive" | "${'$'}cn_busybox" awk '{print ${'$'}1}')
            [ "${'$'}cn_actual_sha" = ${shellQuote(artifact.sha256)} ] || exit 65
            "${'$'}cn_busybox" mkdir -p "${'$'}cn_parent" || exit 66
            "${'$'}cn_busybox" rm -rf "${'$'}cn_temporary"
            "${'$'}cn_busybox" mkdir -p "${'$'}cn_temporary" || exit 66
            "${'$'}cn_busybox" tar -xJf "${'$'}cn_archive" -C "${'$'}cn_temporary" --strip-components=1 || exit 67
            "${'$'}cn_busybox" mkdir -p \
              "${'$'}cn_temporary/proc" \
              "${'$'}cn_temporary/sys" \
              "${'$'}cn_temporary/dev" \
              "${'$'}cn_temporary/workspace" \
              "${'$'}cn_temporary/storage/emulated/0" \
              "${'$'}cn_temporary/data/local/tmp" \
              "${'$'}cn_temporary/tmp" || exit 67
            "${'$'}cn_busybox" chmod 1777 "${'$'}cn_temporary/tmp"
            "${'$'}cn_busybox" rm -f "${'$'}cn_temporary/sdcard"
            "${'$'}cn_busybox" ln -s /storage/emulated/0 "${'$'}cn_temporary/sdcard"
            cat > "${'$'}cn_temporary/etc/resolv.conf" <<'CN_RESOLV_EOF'
            nameserver 223.5.5.5
            nameserver 119.29.29.29
            nameserver 1.1.1.1
            CN_RESOLV_EOF
            "${'$'}cn_busybox" mkdir -p "${'$'}cn_temporary/etc/apt/apt.conf.d" "${'$'}cn_temporary/usr/local/bin"
            cat > "${'$'}cn_temporary/etc/apt/apt.conf.d/99cn-network" <<'CN_APT_CONFIG_EOF'
            Acquire::Retries "2";
            Acquire::http::Pipeline-Depth "0";
            Acquire::https::Pipeline-Depth "0";
            CN_APT_CONFIG_EOF
            printf '%s\n' \
              ${shellQuote("deb ${APT_MIRRORS.first().archiveBaseUrl} trixie main")} \
              ${shellQuote("deb ${APT_MIRRORS.first().archiveBaseUrl} trixie-updates main")} \
              ${shellQuote("deb ${APT_MIRRORS.first().securityBaseUrl} trixie-security main")} > "${'$'}cn_temporary/etc/apt/sources.list"
            printf '%s\n' ${aptMirrorScriptLines()} > "${'$'}cn_temporary/usr/local/bin/cn-apt" || exit 67
            "${'$'}cn_busybox" chmod 0755 "${'$'}cn_temporary/usr/local/bin/cn-apt"
            printf ${shellQuote(markerBody)} > "${'$'}cn_temporary/${LinuxEnvironmentPaths.READY_MARKER}"
            "${'$'}cn_busybox" chmod 0644 "${'$'}cn_temporary/${LinuxEnvironmentPaths.READY_MARKER}"
            "${'$'}cn_busybox" rm -rf "${'$'}cn_rootfs"
            "${'$'}cn_busybox" mv "${'$'}cn_temporary" "${'$'}cn_rootfs" || exit 69
        """.trimIndent()
        val result = InstallerShellRunner.run(command, 180, TerminalEnvironment.ANDROID)
        AndroidAgentLogger.info(
            "Debian environment action=extract outcome=${if (result.exitCode == 0) "succeeded" else "failed"} " +
                "exitCode=${result.exitCode} outputChars=${result.output.length}",
        )
        return result.exitCode == 0
    }

    private suspend fun installCommonTools(rootfs: File): InstallerCommandResult {
        val packages = AGENT_PACKAGES.joinToString(" ")
        val command = """
            export DEBIAN_FRONTEND=noninteractive
            mkdir -p /usr/local/bin
            printf '%s\n' ${aptMirrorScriptLines()} > /usr/local/bin/cn-apt || exit 70
            chmod 0755 /usr/local/bin/cn-apt || exit 70
            /usr/local/bin/cn-apt install $packages || exit ${'$'}?
            if command -v fdfind >/dev/null 2>&1; then ln -sf /usr/bin/fdfind /usr/local/bin/fd; fi
            cat > /${COMMON_TOOLS_MARKER} <<'CN_TOOLSET_EOF'
            debian=$DEBIAN_VERSION
            toolset=$TOOLSET_REVISION
            profiles=agent
            CN_TOOLSET_EOF
            chmod 0644 /${COMMON_TOOLS_MARKER}
        """.trimIndent()
        val result = InstallerShellRunner.run(
            command,
            COMMON_TOOLS_TIMEOUT_SECONDS,
            TerminalEnvironment.DEBIAN,
            rootfs.absolutePath,
        )
        val launchFailure = LinuxLaunchDiagnostics.extractFailureTag(result.exitCode, result.output)
        AndroidAgentLogger.info(
            "Debian environment action=install_tools outcome=${if (result.exitCode == 0) "succeeded" else "failed"} " +
                "exitCode=${result.exitCode} outputChars=${result.output.length}" +
                (launchFailure?.let { " failure=$it" }.orEmpty()),
        )
        return result
    }

    private fun rootfsDir(): File = LinuxEnvironmentPaths.rootfsDir(context, LinuxDistribution.DEBIAN)

    private fun commonToolsReady(rootfs: File): Boolean {
        val marker = File(rootfs, COMMON_TOOLS_MARKER)
        if (!baseRootfsReady(rootfs) || !marker.isFile) return false
        return runCatching {
            marker.useLines { lines -> lines.any { it.trim() == "toolset=$TOOLSET_REVISION" } }
        }.getOrDefault(false)
    }

    private fun readInstalledVersion(rootfs: File): String? {
        val marker = listOf(LinuxEnvironmentPaths.READY_MARKER, LinuxEnvironmentPaths.LEGACY_READY_MARKER)
            .asSequence()
            .map { File(rootfs, it) }
            .firstOrNull { it.isFile } ?: return null
        return runCatching {
            marker.readLines()
                .firstOrNull { it.startsWith("version=") }
                ?.substringAfter('=')?.trim()
                ?.takeIf { it.matches(Regex("[0-9]+")) }
        }.getOrNull()
    }

    internal sealed interface ToolsInstallFailure {
        data object BusyBoxUnavailable : ToolsInstallFailure
        data object BaseNotInstalled : ToolsInstallFailure
        data object EnvironmentUnavailable : ToolsInstallFailure
        data class StageFailure(val code: String, val messageRes: Int) : ToolsInstallFailure
    }

    companion object {
        internal fun classifyToolsInstallFailure(
            result: InstallerCommandResult,
            backend: LinuxExecutionBackend,
        ): ToolsInstallFailure {
            when (LinuxLaunchDiagnostics.classifyLaunchFailure(result.exitCode, result.output)) {
                LinuxLaunchDiagnostics.LaunchFailureKind.MOUNT_SETUP -> return ToolsInstallFailure.StageFailure(
                    code = if (backend == LinuxExecutionBackend.PROOT) "PROOT_WORKSPACE_FAILED" else "LINUX_MOUNT_FAILED",
                    messageRes = if (backend == LinuxExecutionBackend.PROOT) {
                        R.string.linux_proot_workspace_failed
                    } else {
                        R.string.linux_launch_mount_failed
                    },
                )
                LinuxLaunchDiagnostics.LaunchFailureKind.BUSYBOX_MISSING -> return ToolsInstallFailure.BusyBoxUnavailable
                LinuxLaunchDiagnostics.LaunchFailureKind.ENVIRONMENT_NOT_READY -> return ToolsInstallFailure.BaseNotInstalled
                LinuxLaunchDiagnostics.LaunchFailureKind.PROOT_UNAVAILABLE -> return ToolsInstallFailure.EnvironmentUnavailable
                null -> Unit
            }
            return when (result.exitCode) {
                APT_REPAIR_FAILED_EXIT_CODE -> ToolsInstallFailure.StageFailure("APT_REPAIR_FAILED", R.string.linux_debian_repair_failed)
                -1 -> ToolsInstallFailure.StageFailure("PROCESS_START_FAILED", R.string.linux_process_start_failed)
                -2 -> ToolsInstallFailure.StageFailure("INSTALL_TIMEOUT", R.string.linux_debian_install_timeout)
                else -> ToolsInstallFailure.StageFailure("APT_INSTALL_FAILED", R.string.linux_debian_install_failed)
            }
        }

        private const val DEBIAN_VERSION = "13"
        private const val COMMON_TOOLS_MARKER = ".cn-common-tools-ready"
        private const val TOOLSET_REVISION = 1
        private const val COMMON_TOOLS_TIMEOUT_SECONDS = 900L
        internal const val APT_REPAIR_FAILED_EXIT_CODE = 72
        private const val PREFLIGHT_ROOT_UNAVAILABLE = 40
        private const val PREFLIGHT_BUSYBOX_UNAVAILABLE = 41
        private const val PREFLIGHT_BUSYBOX_INCOMPLETE = 42
        private const val PREFLIGHT_ENVIRONMENT_UNAVAILABLE = 43
        private val installMutex = Mutex()

        internal fun baseRootfsReady(rootfs: File): Boolean =
            LinuxEnvironmentPaths.rootfsReady(rootfs.absolutePath)

        internal val AGENT_PACKAGES = listOf(
            "bash", "ca-certificates", "coreutils", "curl", "diffutils", "file", "findutils",
            "gawk", "git", "grep", "gzip", "jq", "less", "openssl", "openssh-client",
            "patch", "procps", "ripgrep", "rsync", "sed", "sqlite3", "tar", "unzip", "util-linux", "wget",
            "xz-utils", "zip", "zstd", "fd-find",
        )

        /** 真机链路只保留一个国内镜像和官方源，避免慢镜像串行拖长安装。 */
        internal val APT_MIRRORS = listOf(
            DebianAptMirror(
                id = "tuna",
                archiveBaseUrl = "https://mirrors.tuna.tsinghua.edu.cn/debian",
                securityBaseUrl = "https://security.debian.org/debian-security",
            ),
            DebianAptMirror(
                id = "official",
                archiveBaseUrl = "https://deb.debian.org/debian",
                securityBaseUrl = "https://security.debian.org/debian-security",
            ),
        )

        /** 逐个尝试镜像并把成功者写回 sources.list，后续 apt 操作复用它。 */
        internal fun aptMirrorScript(): String = "#!/bin/sh\n${aptMirrorScriptBody()}"

        private fun aptMirrorScriptLines(): String =
            aptMirrorScript().trimEnd().lineSequence().joinToString(" ", transform = ::shellQuote)

        private fun aptMirrorScriptBody(): String {
            val mirrorCases = APT_MIRRORS.joinToString("\n") { mirror ->
                "${mirror.id}) cn_apt_archive=${shellQuote(mirror.archiveBaseUrl)}; " +
                    "cn_apt_security=${shellQuote(mirror.securityBaseUrl)} ;;"
            }
            return """
                set -u
                export LC_ALL=C DEBIAN_FRONTEND=noninteractive
                cn_apt() {
                  apt-get -o Acquire::Retries=2 -o Acquire::http::Pipeline-Depth=0 "${'$'}@"
                }
                cn_apt_write_sources() {
                  case "${'$'}1" in
                    $mirrorCases
                    *) return 64 ;;
                  esac
                  printf '%s\n' "deb ${'$'}cn_apt_archive trixie main" "deb ${'$'}cn_apt_archive trixie-updates main" "deb ${'$'}cn_apt_security trixie-security main" > /etc/apt/sources.list
                }
                cn_apt_healthy() {
                  cn_audit=${'$'}(dpkg --audit) || return 1
                  if [ -n "${'$'}cn_audit" ]; then
                    printf '%s\n' "${'$'}cn_audit" >&2
                    return 1
                  fi
                  cn_apt check
                }
                cn_apt_repair() {
                  cn_apt_healthy && return 0
                  # 配置可能被缺失依赖阻塞，交给 APT 修复后必须再次配置并验证。
                  if dpkg --configure -a && cn_apt_healthy; then return 0; fi
                  cn_apt --fix-broken --no-remove install -y --no-install-recommends || return 1
                  dpkg --configure -a && cn_apt_healthy
                }
                case "${'$'}{1:-}" in
                  install) cn_action=install; shift; [ "${'$'}#" -gt 0 ] || exit 64 ;;
                  update) cn_action=update ;;
                  *) echo 'usage: cn-apt install PACKAGE... | update' >&2; exit 64 ;;
                esac
                for cn_apt_mirror in ${APT_MIRRORS.joinToString(" ") { it.id }}; do
                  cn_apt_write_sources "${'$'}cn_apt_mirror" || exit 65
                  cn_apt --error-on=any update || continue
                  [ "${'$'}cn_action" != update ] || exit 0
                  cn_apt_repair || exit $APT_REPAIR_FAILED_EXIT_CODE
                  if cn_apt install -y --no-install-recommends "${'$'}@"; then
                    cn_apt_healthy || exit $APT_REPAIR_FAILED_EXIT_CODE
                    exit 0
                  fi
                  cn_apt_healthy || exit $APT_REPAIR_FAILED_EXIT_CODE
                done
                exit 1
            """.trimIndent()
        }

        internal fun artifactForAbis(abis: List<String>): VerifiedArtifact? =
            abis.firstNotNullOfOrNull { abi ->
                when (abi) {
                    "arm64-v8a" -> debianArtifact(
                        id = "debian-trixie-aarch64-pd-v4.29.0",
                        fileName = "debian-trixie-aarch64-pd-v4.29.0.tar.xz",
                        sha256 = "3834a11cbc6496935760bdc20cca7e2c25724d0cd8f5e4926da8fd5ca1857918",
                        sizeBytes = 35_409_704L,
                    )
                    "x86_64" -> debianArtifact(
                        id = "debian-trixie-x86_64-pd-v4.29.0",
                        fileName = "debian-trixie-x86_64-pd-v4.29.0.tar.xz",
                        sha256 = "4b8f33b80a10d734ff935e5934588572f860c0c38a68bf91db59af0580370716",
                        sizeBytes = 36_728_936L,
                    )
                    else -> null
                }
            }

        private fun debianArtifact(
            id: String,
            fileName: String,
            sha256: String,
            sizeBytes: Long,
        ): VerifiedArtifact {
            val officialUrl = "https://github.com/termux/proot-distro/releases/download/v4.29.0/$fileName"
            return VerifiedArtifact(
                id = id,
                version = DEBIAN_VERSION,
                fileName = fileName,
                url = officialUrl,
                sha256 = sha256,
                sizeBytes = sizeBytes,
                preferredUrls = GITHUB_PROXY_PREFIXES.map { prefix -> prefix + officialUrl },
            )
        }

        private val GITHUB_PROXY_PREFIXES = listOf(
            "https://gh-proxy.com/",
        )
    }
}
