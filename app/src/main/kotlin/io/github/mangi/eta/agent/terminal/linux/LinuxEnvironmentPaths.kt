package io.github.mangi.eta.agent.terminal.linux

import android.content.Context
import io.github.mangi.eta.data.repository.LinuxEnvironmentSettingsRepository
import java.io.File
import io.github.mangi.eta.agent.terminal.LinuxDistribution
import io.github.mangi.eta.agent.terminal.LinuxExecutionBackend
import io.github.mangi.eta.agent.terminal.TerminalPrivateStorage

/** 两个 Linux rootfs 共用的磁盘布局和就绪判定。 */
internal object LinuxEnvironmentPaths {
    const val READY_MARKER = ".eta-environment-ready"

    fun environmentDir(context: Context, distribution: LinuxDistribution): File =
        environmentDir(context, distribution, LinuxEnvironmentSettingsRepository.backend(context, distribution))

    fun environmentDir(context: Context, distribution: LinuxDistribution, backend: LinuxExecutionBackend): File =
        when {
            distribution == LinuxDistribution.UBUNTU -> UbuntuEnvironmentPaths.environmentDir(context)
            backend == LinuxExecutionBackend.CHROOT -> File(context.filesDir, "terminal/${distribution.wireName}")
            else -> TerminalPrivateStorage.prootEnvironment(context.filesDir, distribution)
        }

    fun rootfsDir(context: Context, distribution: LinuxDistribution): File =
        File(environmentDir(context, distribution), "rootfs")

    fun rootfsDir(context: Context, distribution: LinuxDistribution, backend: LinuxExecutionBackend): File =
        File(environmentDir(context, distribution, backend), "rootfs")

    fun legacyRootfsDir(context: Context, distribution: LinuxDistribution): File =
        rootfsDir(context, distribution, LinuxExecutionBackend.CHROOT)

    fun backendOf(rootfsPath: String?): LinuxExecutionBackend =
        if (TerminalPrivateStorage.isProotPath(rootfsPath)) LinuxExecutionBackend.PROOT else LinuxExecutionBackend.CHROOT

    fun rootfsReady(rootfsPath: String?): Boolean {
        if (rootfsPath.isNullOrBlank()) return false
        val rootfs = File(rootfsPath)
        return File(rootfs, READY_MARKER).isFile ||
            // Existing user rootfs installations created before the CN rename remain valid.
            File(rootfs, ".eta-environment-ready").isFile ||
            File(rootfs, UbuntuEnvironmentPaths.READY_MARKER).isFile
    }

    fun commonToolsReady(rootfsPath: String?): Boolean {
        if (!rootfsReady(rootfsPath) || rootfsPath.isNullOrBlank()) return false
        val rootfs = File(rootfsPath)
        return File(rootfs, UbuntuEnvironmentPaths.TOOLS_MARKER).isFile ||
            AlpineEnvironmentPaths.commonToolsReady(rootfsPath)
    }
}
