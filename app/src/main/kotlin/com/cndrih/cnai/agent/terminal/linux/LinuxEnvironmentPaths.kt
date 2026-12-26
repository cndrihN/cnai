package com.cndrih.cnai.agent.terminal.linux

import android.content.Context
import com.cndrih.cnai.data.repository.LinuxEnvironmentSettingsRepository
import com.cndrih.cnai.core.CnNamingCompatibility
import java.io.File
import com.cndrih.cnai.agent.terminal.LinuxDistribution
import com.cndrih.cnai.agent.terminal.LinuxExecutionBackend
import com.cndrih.cnai.agent.terminal.TerminalPrivateStorage

/** 两个 Linux rootfs 共用的磁盘布局和就绪判定。 */
internal object LinuxEnvironmentPaths {
    const val READY_MARKER = ".cnai-environment-ready"
    val LEGACY_READY_MARKER = CnNamingCompatibility.legacyEnvironmentReadyMarker
    val LEGACY_READY_MARKERS: List<String> = listOf(
        LEGACY_READY_MARKER,
        CnNamingCompatibility.legacyCnEnvironmentReadyMarker,
    )
    val READY_MARKERS: List<String> = listOf(
        READY_MARKER,
        *LEGACY_READY_MARKERS.toTypedArray(),
        UbuntuEnvironmentPaths.READY_MARKER,
    )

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
        if (!rootfs.isDirectory || !rootfs.canRead()) return false
        CnNamingCompatibility.migrateLinuxRootfs(rootfs)
        if (READY_MARKERS.none { File(rootfs, it).isFile }) return false
        if (!File(rootfs, "etc").isDirectory) return false

        // Alpine commonly stores /bin/sh as an absolute symlink to /bin/busybox.
        // Resolve that link inside the guest rootfs, not against Android's host root.
        val hasShell = guestExecutableExists(rootfs, "/bin/sh")
        val hasEnv = guestExecutableExists(rootfs, "/usr/bin/env") ||
            guestExecutableExists(rootfs, "/bin/busybox")
        return hasShell && hasEnv
    }

    internal fun guestExecutableExists(rootfs: File, guestPath: String): Boolean {
        val candidate = File(rootfs, guestPath.trimStart('/'))
        if (candidate.isFile && candidate.canRead() && candidate.canExecute()) return true
        if (!java.nio.file.Files.isSymbolicLink(candidate.toPath())) return false

        val target = runCatching { java.nio.file.Files.readSymbolicLink(candidate.toPath()) }.getOrNull()
            ?: return false
        val rootPath = rootfs.toPath().toAbsolutePath().normalize()
        val resolved = if (target.isAbsolute) {
            rootPath.resolve(target.toString().trimStart('/')).normalize()
        } else {
            candidate.toPath().parent.resolve(target).normalize()
        }
        if (!resolved.startsWith(rootPath)) return false
        val resolvedFile = resolved.toFile()
        return resolvedFile.isFile && resolvedFile.canRead() && resolvedFile.canExecute()
    }

    fun commonToolsReady(rootfsPath: String?): Boolean {
        if (!rootfsReady(rootfsPath) || rootfsPath.isNullOrBlank()) return false
        val rootfs = File(rootfsPath)
        return File(rootfs, UbuntuEnvironmentPaths.TOOLS_MARKER).isFile ||
            AlpineEnvironmentPaths.commonToolsReady(rootfsPath)
    }
}
