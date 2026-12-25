package com.cndrih.cnai.agent.terminal.linux

import android.content.Context
import android.os.Process
import com.cndrih.cnai.agent.terminal.LinuxDistribution
import com.cndrih.cnai.agent.terminal.LinuxExecutionBackend
import com.cndrih.cnai.agent.terminal.TerminalRuntime
import com.cndrih.cnai.agent.terminal.shellQuote
import com.cndrih.cnai.data.repository.LinuxEnvironmentSettingsRepository
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Preserves an installed rootfs when chroot cannot start because Android-side BusyBox is absent.
 * The move stays on app storage; ownership is changed to the app UID for the bundled PRoot runner.
 */
internal object LinuxEnvironmentBackendFallback {
    internal fun isBusyBoxPreflightFailure(
        exitCode: Int,
        busyBoxUnavailableCode: Int,
        busyBoxIncompleteCode: Int,
    ): Boolean = exitCode == busyBoxUnavailableCode || exitCode == busyBoxIncompleteCode

    suspend fun switchChrootToProot(
        context: Context,
        distribution: LinuxDistribution,
        chrootRootfs: File,
    ): Boolean = withContext(Dispatchers.IO) {
        if (!ProotCommandBuilder.available()) return@withContext false

        val targetRootfs = LinuxEnvironmentPaths.rootfsDir(
            context,
            distribution,
            LinuxExecutionBackend.PROOT,
        )
        if (LinuxEnvironmentPaths.rootfsReady(targetRootfs.absolutePath)) {
            LinuxEnvironmentSettingsRepository.selectBackend(distribution, LinuxExecutionBackend.PROOT)
            return@withContext true
        }
        // Never overwrite a partial or otherwise unrecognised existing PRoot rootfs.
        if (targetRootfs.exists()) return@withContext false

        // A new install has no complete chroot rootfs to move; choose PRoot before extraction.
        if (!LinuxEnvironmentPaths.rootfsReady(chrootRootfs.absolutePath)) {
            LinuxEnvironmentSettingsRepository.selectBackend(distribution, LinuxExecutionBackend.PROOT)
            return@withContext true
        }
        if (!TerminalRuntime.rootAvailable) return@withContext false

        val targetParent = targetRootfs.parentFile ?: return@withContext false
        val parent2 = targetParent.parentFile ?: targetParent
        val parent3 = parent2.parentFile ?: parent2
        val uid = Process.myUid()
        val command = """
            set -e
            cn_source=${shellQuote(chrootRootfs.absolutePath)}
            cn_target=${shellQuote(targetRootfs.absolutePath)}
            cn_parent=${shellQuote(targetParent.absolutePath)}
            cn_parent2=${shellQuote(parent2.absolutePath)}
            cn_parent3=${shellQuote(parent3.absolutePath)}
            [ -d "\${'source" ] || exit 71
            [ ! -e "$cn_target" ] || exit 72
            /system/bin/toybox mkdir -p "$cn_parent" || exit 73
            /system/bin/toybox mv "$cn_source" "$cn_target" || exit 74
            /system/bin/toybox chown -R $uid:$uid "$cn_target" || exit 75
            /system/bin/toybox chown $uid:$uid "$cn_parent3" "$cn_parent2" "$cn_parent" || exit 76
            printf '%s\n' 'CN_LINUX_ROOTFS_MIGRATED'
        """.trimIndent()
        val result = InstallerShellRunner.run(
            command = command,
            timeoutSeconds = 300,
            environment = com.cndrih.cnai.agent.terminal.TerminalEnvironment.ANDROID,
            identity = "root",
        )
        if (result.exitCode != 0 || !LinuxEnvironmentPaths.rootfsReady(targetRootfs.absolutePath)) {
            rollback(targetRootfs, chrootRootfs)
            return@withContext false
        }

        try {
            LinuxEnvironmentSettingsRepository.selectBackend(distribution, LinuxExecutionBackend.PROOT)
        } catch (_: Exception) {
            rollback(targetRootfs, chrootRootfs)
            return@withContext false
        }
        true
    }

    private suspend fun rollback(targetRootfs: File, chrootRootfs: File) {
        val command = """
            cn_source=${shellQuote(chrootRootfs.absolutePath)}
            cn_target=${shellQuote(targetRootfs.absolutePath)}
            if [ -d "$cn_target" ] && [ ! -e "$cn_source" ]; then
              /system/bin/toybox chown -R 0:0 "$cn_target" 2>/dev/null || true
              /system/bin/toybox mv "$cn_target" "$cn_source" 2>/dev/null || true
            fi
        """.trimIndent()
        InstallerShellRunner.run(
            command = command,
            timeoutSeconds = 300,
            environment = com.cndrih.cnai.agent.terminal.TerminalEnvironment.ANDROID,
            identity = "root",
        )
    }
}
}cn_source" ] || exit 71
            [ ! -e "\${'target" ] || exit 72
            /system/bin/toybox mkdir -p "$cn_parent" || exit 73
            /system/bin/toybox mv "$cn_source" "$cn_target" || exit 74
            /system/bin/toybox chown -R $uid:$uid "$cn_target" || exit 75
            /system/bin/toybox chown $uid:$uid "$cn_parent3" "$cn_parent2" "$cn_parent" || exit 76
            printf '%s\n' 'CN_LINUX_ROOTFS_MIGRATED'
        """.trimIndent()
        val result = InstallerShellRunner.run(
            command = command,
            timeoutSeconds = 300,
            environment = com.cndrih.cnai.agent.terminal.TerminalEnvironment.ANDROID,
            identity = "root",
        )
        if (result.exitCode != 0 || !LinuxEnvironmentPaths.rootfsReady(targetRootfs.absolutePath)) {
            rollback(targetRootfs, chrootRootfs)
            return@withContext false
        }

        try {
            LinuxEnvironmentSettingsRepository.selectBackend(distribution, LinuxExecutionBackend.PROOT)
        } catch (_: Exception) {
            rollback(targetRootfs, chrootRootfs)
            return@withContext false
        }
        true
    }

    private suspend fun rollback(targetRootfs: File, chrootRootfs: File) {
        val command = """
            cn_source=${shellQuote(chrootRootfs.absolutePath)}
            cn_target=${shellQuote(targetRootfs.absolutePath)}
            if [ -d "$cn_target" ] && [ ! -e "$cn_source" ]; then
              /system/bin/toybox chown -R 0:0 "$cn_target" 2>/dev/null || true
              /system/bin/toybox mv "$cn_target" "$cn_source" 2>/dev/null || true
            fi
        """.trimIndent()
        InstallerShellRunner.run(
            command = command,
            timeoutSeconds = 300,
            environment = com.cndrih.cnai.agent.terminal.TerminalEnvironment.ANDROID,
            identity = "root",
        )
    }
}
}cn_target" ] || exit 72
            /system/bin/toybox mkdir -p "\${'parent" || exit 73
            /system/bin/toybox mv "$cn_source" "$cn_target" || exit 74
            /system/bin/toybox chown -R $uid:$uid "$cn_target" || exit 75
            /system/bin/toybox chown $uid:$uid "$cn_parent3" "$cn_parent2" "$cn_parent" || exit 76
            printf '%s\n' 'CN_LINUX_ROOTFS_MIGRATED'
        """.trimIndent()
        val result = InstallerShellRunner.run(
            command = command,
            timeoutSeconds = 300,
            environment = com.cndrih.cnai.agent.terminal.TerminalEnvironment.ANDROID,
            identity = "root",
        )
        if (result.exitCode != 0 || !LinuxEnvironmentPaths.rootfsReady(targetRootfs.absolutePath)) {
            rollback(targetRootfs, chrootRootfs)
            return@withContext false
        }

        try {
            LinuxEnvironmentSettingsRepository.selectBackend(distribution, LinuxExecutionBackend.PROOT)
        } catch (_: Exception) {
            rollback(targetRootfs, chrootRootfs)
            return@withContext false
        }
        true
    }

    private suspend fun rollback(targetRootfs: File, chrootRootfs: File) {
        val command = """
            cn_source=${shellQuote(chrootRootfs.absolutePath)}
            cn_target=${shellQuote(targetRootfs.absolutePath)}
            if [ -d "$cn_target" ] && [ ! -e "$cn_source" ]; then
              /system/bin/toybox chown -R 0:0 "$cn_target" 2>/dev/null || true
              /system/bin/toybox mv "$cn_target" "$cn_source" 2>/dev/null || true
            fi
        """.trimIndent()
        InstallerShellRunner.run(
            command = command,
            timeoutSeconds = 300,
            environment = com.cndrih.cnai.agent.terminal.TerminalEnvironment.ANDROID,
            identity = "root",
        )
    }
}
}cn_parent" || exit 73
            /system/bin/toybox mv "\${'source" "$cn_target" || exit 74
            /system/bin/toybox chown -R $uid:$uid "$cn_target" || exit 75
            /system/bin/toybox chown $uid:$uid "$cn_parent3" "$cn_parent2" "$cn_parent" || exit 76
            printf '%s\n' 'CN_LINUX_ROOTFS_MIGRATED'
        """.trimIndent()
        val result = InstallerShellRunner.run(
            command = command,
            timeoutSeconds = 300,
            environment = com.cndrih.cnai.agent.terminal.TerminalEnvironment.ANDROID,
            identity = "root",
        )
        if (result.exitCode != 0 || !LinuxEnvironmentPaths.rootfsReady(targetRootfs.absolutePath)) {
            rollback(targetRootfs, chrootRootfs)
            return@withContext false
        }

        try {
            LinuxEnvironmentSettingsRepository.selectBackend(distribution, LinuxExecutionBackend.PROOT)
        } catch (_: Exception) {
            rollback(targetRootfs, chrootRootfs)
            return@withContext false
        }
        true
    }

    private suspend fun rollback(targetRootfs: File, chrootRootfs: File) {
        val command = """
            cn_source=${shellQuote(chrootRootfs.absolutePath)}
            cn_target=${shellQuote(targetRootfs.absolutePath)}
            if [ -d "$cn_target" ] && [ ! -e "$cn_source" ]; then
              /system/bin/toybox chown -R 0:0 "$cn_target" 2>/dev/null || true
              /system/bin/toybox mv "$cn_target" "$cn_source" 2>/dev/null || true
            fi
        """.trimIndent()
        InstallerShellRunner.run(
            command = command,
            timeoutSeconds = 300,
            environment = com.cndrih.cnai.agent.terminal.TerminalEnvironment.ANDROID,
            identity = "root",
        )
    }
}
}cn_source" "\${'target" || exit 74
            /system/bin/toybox chown -R $uid:$uid "$cn_target" || exit 75
            /system/bin/toybox chown $uid:$uid "$cn_parent3" "$cn_parent2" "$cn_parent" || exit 76
            printf '%s\n' 'CN_LINUX_ROOTFS_MIGRATED'
        """.trimIndent()
        val result = InstallerShellRunner.run(
            command = command,
            timeoutSeconds = 300,
            environment = com.cndrih.cnai.agent.terminal.TerminalEnvironment.ANDROID,
            identity = "root",
        )
        if (result.exitCode != 0 || !LinuxEnvironmentPaths.rootfsReady(targetRootfs.absolutePath)) {
            rollback(targetRootfs, chrootRootfs)
            return@withContext false
        }

        try {
            LinuxEnvironmentSettingsRepository.selectBackend(distribution, LinuxExecutionBackend.PROOT)
        } catch (_: Exception) {
            rollback(targetRootfs, chrootRootfs)
            return@withContext false
        }
        true
    }

    private suspend fun rollback(targetRootfs: File, chrootRootfs: File) {
        val command = """
            cn_source=${shellQuote(chrootRootfs.absolutePath)}
            cn_target=${shellQuote(targetRootfs.absolutePath)}
            if [ -d "$cn_target" ] && [ ! -e "$cn_source" ]; then
              /system/bin/toybox chown -R 0:0 "$cn_target" 2>/dev/null || true
              /system/bin/toybox mv "$cn_target" "$cn_source" 2>/dev/null || true
            fi
        """.trimIndent()
        InstallerShellRunner.run(
            command = command,
            timeoutSeconds = 300,
            environment = com.cndrih.cnai.agent.terminal.TerminalEnvironment.ANDROID,
            identity = "root",
        )
    }
}
}cn_target" || exit 74
            /system/bin/toybox chown -R $uid:$uid "\${'target" || exit 75
            /system/bin/toybox chown $uid:$uid "$cn_parent3" "$cn_parent2" "$cn_parent" || exit 76
            printf '%s\n' 'CN_LINUX_ROOTFS_MIGRATED'
        """.trimIndent()
        val result = InstallerShellRunner.run(
            command = command,
            timeoutSeconds = 300,
            environment = com.cndrih.cnai.agent.terminal.TerminalEnvironment.ANDROID,
            identity = "root",
        )
        if (result.exitCode != 0 || !LinuxEnvironmentPaths.rootfsReady(targetRootfs.absolutePath)) {
            rollback(targetRootfs, chrootRootfs)
            return@withContext false
        }

        try {
            LinuxEnvironmentSettingsRepository.selectBackend(distribution, LinuxExecutionBackend.PROOT)
        } catch (_: Exception) {
            rollback(targetRootfs, chrootRootfs)
            return@withContext false
        }
        true
    }

    private suspend fun rollback(targetRootfs: File, chrootRootfs: File) {
        val command = """
            cn_source=${shellQuote(chrootRootfs.absolutePath)}
            cn_target=${shellQuote(targetRootfs.absolutePath)}
            if [ -d "$cn_target" ] && [ ! -e "$cn_source" ]; then
              /system/bin/toybox chown -R 0:0 "$cn_target" 2>/dev/null || true
              /system/bin/toybox mv "$cn_target" "$cn_source" 2>/dev/null || true
            fi
        """.trimIndent()
        InstallerShellRunner.run(
            command = command,
            timeoutSeconds = 300,
            environment = com.cndrih.cnai.agent.terminal.TerminalEnvironment.ANDROID,
            identity = "root",
        )
    }
}
}cn_target" || exit 75
            /system/bin/toybox chown $uid:$uid "\${'parent3" "$cn_parent2" "$cn_parent" || exit 76
            printf '%s\n' 'CN_LINUX_ROOTFS_MIGRATED'
        """.trimIndent()
        val result = InstallerShellRunner.run(
            command = command,
            timeoutSeconds = 300,
            environment = com.cndrih.cnai.agent.terminal.TerminalEnvironment.ANDROID,
            identity = "root",
        )
        if (result.exitCode != 0 || !LinuxEnvironmentPaths.rootfsReady(targetRootfs.absolutePath)) {
            rollback(targetRootfs, chrootRootfs)
            return@withContext false
        }

        try {
            LinuxEnvironmentSettingsRepository.selectBackend(distribution, LinuxExecutionBackend.PROOT)
        } catch (_: Exception) {
            rollback(targetRootfs, chrootRootfs)
            return@withContext false
        }
        true
    }

    private suspend fun rollback(targetRootfs: File, chrootRootfs: File) {
        val command = """
            cn_source=${shellQuote(chrootRootfs.absolutePath)}
            cn_target=${shellQuote(targetRootfs.absolutePath)}
            if [ -d "$cn_target" ] && [ ! -e "$cn_source" ]; then
              /system/bin/toybox chown -R 0:0 "$cn_target" 2>/dev/null || true
              /system/bin/toybox mv "$cn_target" "$cn_source" 2>/dev/null || true
            fi
        """.trimIndent()
        InstallerShellRunner.run(
            command = command,
            timeoutSeconds = 300,
            environment = com.cndrih.cnai.agent.terminal.TerminalEnvironment.ANDROID,
            identity = "root",
        )
    }
}
}cn_parent3" "\${'parent2" "$cn_parent" || exit 76
            printf '%s\n' 'CN_LINUX_ROOTFS_MIGRATED'
        """.trimIndent()
        val result = InstallerShellRunner.run(
            command = command,
            timeoutSeconds = 300,
            environment = com.cndrih.cnai.agent.terminal.TerminalEnvironment.ANDROID,
            identity = "root",
        )
        if (result.exitCode != 0 || !LinuxEnvironmentPaths.rootfsReady(targetRootfs.absolutePath)) {
            rollback(targetRootfs, chrootRootfs)
            return@withContext false
        }

        try {
            LinuxEnvironmentSettingsRepository.selectBackend(distribution, LinuxExecutionBackend.PROOT)
        } catch (_: Exception) {
            rollback(targetRootfs, chrootRootfs)
            return@withContext false
        }
        true
    }

    private suspend fun rollback(targetRootfs: File, chrootRootfs: File) {
        val command = """
            cn_source=${shellQuote(chrootRootfs.absolutePath)}
            cn_target=${shellQuote(targetRootfs.absolutePath)}
            if [ -d "$cn_target" ] && [ ! -e "$cn_source" ]; then
              /system/bin/toybox chown -R 0:0 "$cn_target" 2>/dev/null || true
              /system/bin/toybox mv "$cn_target" "$cn_source" 2>/dev/null || true
            fi
        """.trimIndent()
        InstallerShellRunner.run(
            command = command,
            timeoutSeconds = 300,
            environment = com.cndrih.cnai.agent.terminal.TerminalEnvironment.ANDROID,
            identity = "root",
        )
    }
}
}cn_parent2" "\${'parent" || exit 76
            printf '%s\n' 'CN_LINUX_ROOTFS_MIGRATED'
        """.trimIndent()
        val result = InstallerShellRunner.run(
            command = command,
            timeoutSeconds = 300,
            environment = com.cndrih.cnai.agent.terminal.TerminalEnvironment.ANDROID,
            identity = "root",
        )
        if (result.exitCode != 0 || !LinuxEnvironmentPaths.rootfsReady(targetRootfs.absolutePath)) {
            rollback(targetRootfs, chrootRootfs)
            return@withContext false
        }

        try {
            LinuxEnvironmentSettingsRepository.selectBackend(distribution, LinuxExecutionBackend.PROOT)
        } catch (_: Exception) {
            rollback(targetRootfs, chrootRootfs)
            return@withContext false
        }
        true
    }

    private suspend fun rollback(targetRootfs: File, chrootRootfs: File) {
        val command = """
            cn_source=${shellQuote(chrootRootfs.absolutePath)}
            cn_target=${shellQuote(targetRootfs.absolutePath)}
            if [ -d "$cn_target" ] && [ ! -e "$cn_source" ]; then
              /system/bin/toybox chown -R 0:0 "$cn_target" 2>/dev/null || true
              /system/bin/toybox mv "$cn_target" "$cn_source" 2>/dev/null || true
            fi
        """.trimIndent()
        InstallerShellRunner.run(
            command = command,
            timeoutSeconds = 300,
            environment = com.cndrih.cnai.agent.terminal.TerminalEnvironment.ANDROID,
            identity = "root",
        )
    }
}
}cn_parent" || exit 76
            printf '%s\n' 'CN_LINUX_ROOTFS_MIGRATED'
        """.trimIndent()
        val result = InstallerShellRunner.run(
            command = command,
            timeoutSeconds = 300,
            environment = com.cndrih.cnai.agent.terminal.TerminalEnvironment.ANDROID,
            identity = "root",
        )
        if (result.exitCode != 0 || !LinuxEnvironmentPaths.rootfsReady(targetRootfs.absolutePath)) {
            rollback(targetRootfs, chrootRootfs)
            return@withContext false
        }

        try {
            LinuxEnvironmentSettingsRepository.selectBackend(distribution, LinuxExecutionBackend.PROOT)
        } catch (_: Exception) {
            rollback(targetRootfs, chrootRootfs)
            return@withContext false
        }
        true
    }

    private suspend fun rollback(targetRootfs: File, chrootRootfs: File) {
        val command = """
            cn_source=${shellQuote(chrootRootfs.absolutePath)}
            cn_target=${shellQuote(targetRootfs.absolutePath)}
            if [ -d "\${'target" ] && [ ! -e "$cn_source" ]; then
              /system/bin/toybox chown -R 0:0 "$cn_target" 2>/dev/null || true
              /system/bin/toybox mv "$cn_target" "$cn_source" 2>/dev/null || true
            fi
        """.trimIndent()
        InstallerShellRunner.run(
            command = command,
            timeoutSeconds = 300,
            environment = com.cndrih.cnai.agent.terminal.TerminalEnvironment.ANDROID,
            identity = "root",
        )
    }
}
}cn_target" ] && [ ! -e "\${'source" ]; then
              /system/bin/toybox chown -R 0:0 "$cn_target" 2>/dev/null || true
              /system/bin/toybox mv "$cn_target" "$cn_source" 2>/dev/null || true
            fi
        """.trimIndent()
        InstallerShellRunner.run(
            command = command,
            timeoutSeconds = 300,
            environment = com.cndrih.cnai.agent.terminal.TerminalEnvironment.ANDROID,
            identity = "root",
        )
    }
}
}cn_source" ]; then
              /system/bin/toybox chown -R 0:0 "\${'target" 2>/dev/null || true
              /system/bin/toybox mv "$cn_target" "$cn_source" 2>/dev/null || true
            fi
        """.trimIndent()
        InstallerShellRunner.run(
            command = command,
            timeoutSeconds = 300,
            environment = com.cndrih.cnai.agent.terminal.TerminalEnvironment.ANDROID,
            identity = "root",
        )
    }
}
}cn_target" 2>/dev/null || true
              /system/bin/toybox mv "\${'target" "$cn_source" 2>/dev/null || true
            fi
        """.trimIndent()
        InstallerShellRunner.run(
            command = command,
            timeoutSeconds = 300,
            environment = com.cndrih.cnai.agent.terminal.TerminalEnvironment.ANDROID,
            identity = "root",
        )
    }
}
}cn_target" "\${'source" 2>/dev/null || true
            fi
        """.trimIndent()
        InstallerShellRunner.run(
            command = command,
            timeoutSeconds = 300,
            environment = com.cndrih.cnai.agent.terminal.TerminalEnvironment.ANDROID,
            identity = "root",
        )
    }
}
}cn_source" 2>/dev/null || true
            fi
        """.trimIndent()
        InstallerShellRunner.run(
            command = command,
            timeoutSeconds = 300,
            environment = com.cndrih.cnai.agent.terminal.TerminalEnvironment.ANDROID,
            identity = "root",
        )
    }
}
