package io.github.mangi.eta.ui.screens.ubuntu

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.terminal.linux.UbuntuDesktopSessionManager
import io.github.mangi.eta.agent.terminal.linux.UbuntuEnvironmentInstaller
import io.github.mangi.eta.agent.terminal.linux.UbuntuEnvironmentStatus
import io.github.mangi.eta.agent.terminal.linux.UbuntuInstallProgress
import io.github.mangi.eta.ui.app.launchForegroundExecution
import io.github.mangi.eta.ui.app.rememberExecutionNotificationRequest
import io.github.mangi.eta.ui.components.ScaffoldPage
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun UbuntuEnvironmentScreen(
    context: Context,
    onBack: () -> Unit,
) {
    val appContext = context.applicationContext
    val installer = remember(appContext) { UbuntuEnvironmentInstaller(appContext) }
    val scope = rememberCoroutineScope()
    val requestExecutionNotifications = rememberExecutionNotificationRequest()
    var status by remember(installer) { mutableStateOf(installer.status()) }
    var busy by remember { mutableStateOf(false) }
    var progressText by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var desktopRunning by remember { mutableStateOf(UbuntuDesktopSessionManager.isRunning()) }

    fun updateStatus() {
        status = installer.status()
        desktopRunning = UbuntuDesktopSessionManager.isRunning()
    }

    fun launchInstall(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        progressText = null
        message = null
        requestExecutionNotifications()
        scope.launchForegroundExecution(
            context = appContext,
            onUnavailable = {
                busy = false
                message = context.getString(R.string.ubuntu_execution_unavailable)
            },
            block = {
                try {
                    block()
                } finally {
                    withContext(Dispatchers.Main.immediate) {
                        busy = false
                        progressText = null
                        updateStatus()
                    }
                }
            },
        )
    }

    fun runBaseInstall() = launchInstall {
        val ok = installer.installBase { update ->
            withContext(Dispatchers.Main.immediate) { progressText = update.stage }
        }
        withContext(Dispatchers.Main.immediate) {
            message = if (ok) context.getString(R.string.ubuntu_base_installed)
            else installer.lastErrorMessage() ?: context.getString(R.string.ubuntu_install_failed)
            updateStatus()
        }
    }

    fun runToolsInstall() = launchInstall {
        val ok = installer.installTools { update ->
            withContext(Dispatchers.Main.immediate) { progressText = update.stage }
        }
        withContext(Dispatchers.Main.immediate) {
            message = if (ok) context.getString(R.string.ubuntu_tools_installed)
            else context.getString(R.string.ubuntu_install_failed)
            updateStatus()
        }
    }

    fun runDesktopInstall() = launchInstall {
        val ok = installer.installDesktop { update ->
            withContext(Dispatchers.Main.immediate) { progressText = update.stage }
        }
        withContext(Dispatchers.Main.immediate) {
            message = if (ok) context.getString(R.string.ubuntu_desktop_installed)
            else context.getString(R.string.ubuntu_install_failed)
            updateStatus()
        }
    }

    // The complete OS image is inside the APK. First visit only unpacks it locally.
    LaunchedEffect(installer) {
        if (!installer.status().baseReady) runBaseInstall()
    }

    ScaffoldPage(
        title = stringResource(R.string.ubuntu_environment_title),
        onBack = onBack,
    ) {
        item(key = "ubuntu-status") {
            Card(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                insideMargin = PaddingValues(16.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Ubuntu ${UbuntuEnvironmentInstaller.VERSION_LABEL}",
                        style = MiuixTheme.textStyles.headline1,
                    )
                    Text(
                        text = stringResource(R.string.ubuntu_environment_description),
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                    Text(
                        text = listOf(
                            if (status.baseReady) "Base: ready" else "Base: not installed",
                            if (status.toolsReady) "CLI tools: ready" else "CLI tools: not installed",
                            if (status.desktopReady) "XFCE desktop: ready" else "XFCE desktop: not installed",
                        ).joinToString("  •  "),
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                    progressText?.let {
                        Text(text = it, style = MiuixTheme.textStyles.footnote1)
                    }
                    message?.let {
                        Text(
                            text = it,
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                }
            }
        }
        item(key = "ubuntu-install-title") {
            SmallTitle(stringResource(R.string.ubuntu_installation_title))
        }
        item(key = "ubuntu-install-actions") {
            Card(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    BasicComponent(
                        title = stringResource(R.string.ubuntu_base_title),
                        summary = stringResource(R.string.ubuntu_base_summary),
                        endActions = {
                            TextButton(
                                text = if (status.baseReady) stringResource(R.string.action_done)
                                else stringResource(R.string.action_install),
                                enabled = !busy && !status.baseReady,
                                onClick = ::runBaseInstall,
                            )
                        },
                    )
                    BasicComponent(
                        title = stringResource(R.string.ubuntu_tools_title),
                        summary = stringResource(R.string.ubuntu_tools_summary),
                        endActions = {
                            TextButton(
                                text = if (status.toolsReady) stringResource(R.string.action_done)
                                else stringResource(R.string.action_install),
                                enabled = !busy && status.baseReady && !status.toolsReady,
                                onClick = ::runToolsInstall,
                            )
                        },
                    )
                    BasicComponent(
                        title = stringResource(R.string.ubuntu_desktop_title),
                        summary = stringResource(R.string.ubuntu_desktop_summary),
                        endActions = {
                            TextButton(
                                text = if (status.desktopReady) stringResource(R.string.action_done)
                                else stringResource(R.string.action_install),
                                enabled = !busy && status.toolsReady && !status.desktopReady,
                                onClick = ::runDesktopInstall,
                            )
                        },
                    )
                }
            }
        }
        item(key = "ubuntu-desktop-title") {
            SmallTitle(stringResource(R.string.ubuntu_desktop_launch_title))
        }
        item(key = "ubuntu-desktop-actions") {
            Card(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.ubuntu_desktop_launch_summary),
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                    TextButton(
                        text = stringResource(R.string.ubuntu_launch_desktop),
                        enabled = !busy && status.desktopReady,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            launchInstall {
                                val ok = UbuntuDesktopSessionManager.start(appContext)
                                withContext(Dispatchers.Main.immediate) {
                                    desktopRunning = ok
                                    message = if (ok) {
                                        context.getString(R.string.ubuntu_desktop_starting)
                                    } else {
                                        val detail = UbuntuDesktopSessionManager.lastStartErrorMessage()
                                        buildString {
                                            append(context.getString(R.string.ubuntu_desktop_start_failed))
                                            if (!detail.isNullOrBlank()) append("\n\n").append(detail)
                                        }
                                    }
                                    if (ok) {
                                        context.startActivity(Intent(context, UbuntuDesktopActivity::class.java))
                                    }
                                }
                            }
                        },
                    )
                    if (desktopRunning) {
                        TextButton(
                            text = stringResource(R.string.ubuntu_stop_desktop),
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                UbuntuDesktopSessionManager.stop()
                                updateStatus()
                                message = context.getString(R.string.ubuntu_desktop_stopped)
                            },
                        )
                    }
                }
            }
        }
        item(key = "ubuntu-notes") {
            Card(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                insideMargin = PaddingValues(16.dp),
            ) {
                Text(
                    text = stringResource(R.string.ubuntu_environment_notes),
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
    }
}
