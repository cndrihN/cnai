package io.github.mangi.eta.agent.terminal.linux

import android.content.Context
import io.github.mangi.eta.agent.terminal.LinuxDistribution
import io.github.mangi.eta.agent.terminal.TerminalPrivateStorage
import java.io.File

/** Separate, app-private Ubuntu rootfs. It is deliberately isolated from the existing Debian install. */
internal object UbuntuEnvironmentPaths {
    const val VERSION = "26.04.1"
    const val READY_MARKER = ".cnai-ubuntu-ready"
    const val TOOLS_MARKER = ".cnai-ubuntu-tools-ready"
    const val DESKTOP_MARKER = ".cnai-ubuntu-desktop-ready"

    fun environmentDir(context: Context): File {
        val prootParent = TerminalPrivateStorage
            .prootEnvironment(context.filesDir, LinuxDistribution.DEBIAN)
            .parentFile ?: error("PRoot storage directory is unavailable")
        return File(prootParent, "ubuntu-$VERSION")
    }

    fun rootfsDir(context: Context): File = File(environmentDir(context), "rootfs")
}
