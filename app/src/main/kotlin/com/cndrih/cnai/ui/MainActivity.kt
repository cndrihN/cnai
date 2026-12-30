package com.cndrih.cnai.ui

import android.app.UiModeManager
import android.os.Build
import android.content.Intent
import android.os.Bundle
import android.view.MotionEvent
import android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.cndrih.cnai.agent.mcp.server.CnMcpServerHost
import com.cndrih.cnai.agent.runtime.AgentRuntimeService
import com.cndrih.cnai.agent.terminal.linux.DownloadApprovalCoordinator
import com.cndrih.cnai.agent.voice.CnAssistantOverlayService
import com.cndrih.cnai.core.AndroidAgentLogger
import com.cndrih.cnai.data.repository.AppearanceSettingsRepository
import com.cndrih.cnai.ui.app.AgentAppRoot
import com.cndrih.cnai.ui.app.AgentAppTheme
import com.cndrih.cnai.ui.app.PredictiveBackController
import com.cndrih.cnai.ui.app.StartupSplashAnimation
import com.cndrih.cnai.ui.app.installStartupSplash
import com.cndrih.cnai.ui.app.shouldShowComposeStartupSplash
import com.cndrih.cnai.ui.components.DialogActions
import com.cndrih.cnai.ui.components.currentGlassOverlayBackdrop
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialog
import com.cndrih.cnai.ui.screens.mcp.McpHostTouchGuard
import java.util.Collections
import java.util.IdentityHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var launchRequests by mutableStateOf(MainActivityLaunchRequests())
    private var appliedPredictiveBackEnabled = true
    private var latestResolvedDarkMode: Boolean? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AndroidAgentLogger.info("Agent UI created: task=$taskId restored=${savedInstanceState != null}")
        var contentReady = false
        installStartupSplash { contentReady }
        clearLegacyApplicationNightModeOverride()
        enableEdgeToEdge()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                AgentRuntimeService.keepScreenOn.collect { enabled ->
                    if (enabled) window.addFlags(FLAG_KEEP_SCREEN_ON) else window.clearFlags(FLAG_KEEP_SCREEN_ON)
                }
            }
        }
        launchRequests = MainActivityLaunchRequests.restore(savedInstanceState, intent)
        lifecycleScope.launch {
            val initialAppearance = AppearanceSettingsRepository.settings()
            appliedPredictiveBackEnabled = initialAppearance.predictiveBackEnabled
            setContent {
                var showStartupSplash by rememberSaveable {
                    mutableStateOf(shouldShowComposeStartupSplash(savedInstanceState != null, Build.VERSION.SDK_INT))
                }
                val appearance by AppearanceSettingsRepository.settingsFlow()
                    .collectAsStateWithLifecycle(initialValue = initialAppearance)
                val pendingDownloadApproval by DownloadApprovalCoordinator.pending
                    .collectAsStateWithLifecycle(initialValue = null)

                LaunchedEffect(appearance.predictiveBackEnabled) {
                    val enabled = appearance.predictiveBackEnabled
                    if (enabled != appliedPredictiveBackEnabled &&
                        PredictiveBackController.apply(applicationInfo, enabled)
                    ) {
                        appliedPredictiveBackEnabled = enabled
                        recreateWithoutTransition()
                    }
                }

                AgentAppTheme(
                    appearance = appearance,
                    provideGlassHost = true,
                    onResolvedDarkModeChange = ::updateSystemBars,
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        AgentAppRoot(
                            assistantConversationKey = launchRequests.assistantConversationKey,
                            requestedConversationId = launchRequests.conversationId,
                            onRequestedConversationOpened = {
                                launchRequests = launchRequests.copy(conversationId = null)
                                intent?.action = null
                            },
                            requestedArchivedConversation = launchRequests.archivedConversation,
                            onArchivedConversationOpened = {
                                launchRequests = launchRequests.copy(archivedConversation = null)
                                intent?.action = null
                            },
                            requestedScheduledTaskId = launchRequests.scheduledTaskId,
                            onScheduledTaskOpened = {
                                launchRequests = launchRequests.copy(scheduledTaskId = null)
                                intent?.action = null
                            },
                            sharedContent = launchRequests.sharedContent,
                            onSharedContentAccepted = {
                                launchRequests = launchRequests.copy(sharedContent = null)
                                intent?.action = null
                            },
                            openSpeechSettings = launchRequests.speechSettings,
                            openTerminal = launchRequests.terminal,
                            openMcpServerHost = launchRequests.mcpServerHost,
                            onTerminalOpened = {
                                launchRequests = launchRequests.copy(terminal = false)
                                intent?.action = null
                            },
                            onSpeechSettingsOpened = {
                                launchRequests = launchRequests.copy(speechSettings = false)
                                intent?.action = null
                            },
                            onMcpServerHostOpened = {
                                launchRequests = launchRequests.copy(mcpServerHost = false)
                                intent?.action = null
                            },
                            onAssistantConversationOpened = { opened ->
                                launchRequests = launchRequests.copy(assistantConversationKey = null)
                                intent?.action = null
                                if (opened) {
                                    CnAssistantOverlayService.notifyHandoffReady(this@MainActivity)
                                }
                            },
                        )
                        AnimatedVisibility(
                            visible = showStartupSplash,
                            exit = fadeOut(animationSpec = tween(durationMillis = 220)),
                        ) {
                            StartupSplashAnimation(
                                onFinished = { showStartupSplash = false },
                            )
                        }
                        pendingDownloadApproval?.let { request ->
                            GlassDialog(
                                show = true,
                                backdrop = currentGlassOverlayBackdrop(),
                                title = "Approve download or installation?",
                                // This is a security decision: outside taps and Back must not silently deny it.
                                // Only the explicit Disapprove / Approve buttons resolve the pending request.
                                onDismissRequest = {},
                            ) {
                                Text(
                                    text = request.summary,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 280.dp)
                                        .verticalScroll(rememberScrollState())
                                        .padding(16.dp),
                                )
                                DialogActions(
                                    cancelText = "Disapprove",
                                    confirmText = "Approve & continue",
                                    onCancel = {
                                        DownloadApprovalCoordinator.respond(request.id, approved = false)
                                    },
                                    onConfirm = {
                                        DownloadApprovalCoordinator.respond(request.id, approved = true)
                                    },
                                )
                            }
                        }
                    }
                }
            }
            contentReady = true
        }
    }

    override fun onStart() {
        super.onStart()
        startedInstances.add(this)
        isInForeground = true
        AgentRuntimeService.onCnUiVisibilityChanged()
        // 已启用的 Cn MCP 服务在进程重建后于前台恢复；前台服务不能从后台启动
        lifecycleScope.launch(Dispatchers.IO) {
            CnMcpServerHost.applySettings(applicationContext)
        }
    }

    override fun onStop() {
        window.clearFlags(FLAG_KEEP_SCREEN_ON)
        startedInstances.remove(this)
        isInForeground = startedInstances.isNotEmpty() || isChangingConfigurations
        AgentRuntimeService.onCnUiVisibilityChanged()
        super.onStop()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean =
        McpHostTouchGuard.blocks(ev) || super.dispatchTouchEvent(ev)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val fromLauncher = intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_LAUNCHER)
        AndroidAgentLogger.info("Agent UI new intent: task=$taskId launcher=$fromLauncher")
        setIntent(intent)
        launchRequests = launchRequests.accept(intent)
    }

    override fun onDestroy() {
        startedInstances.remove(this)
        isInForeground = startedInstances.isNotEmpty() || isChangingConfigurations
        AndroidAgentLogger.info(
            "Agent UI destroyed: task=$taskId changing_configuration=$isChangingConfigurations finishing=$isFinishing",
        )
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        latestResolvedDarkMode?.let(::updateSystemBars)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            latestResolvedDarkMode?.let(::updateSystemBars)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        launchRequests.saveTo(outState)
        super.onSaveInstanceState(outState)
    }

    // 清除旧版本持久化的应用级夜间模式覆盖，避免系统改写 Configuration.uiMode 触发窗口闪烁或污染跟随系统判定。
    private fun clearLegacyApplicationNightModeOverride() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            getSystemService(UiModeManager::class.java)
                ?.setApplicationNightMode(UiModeManager.MODE_NIGHT_AUTO)
        }
    }

    private fun updateSystemBars(isDark: Boolean) {
        latestResolvedDarkMode = isDark
        val style = if (isDark) {
            SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        } else {
            SystemBarStyle.light(
                scrim = android.graphics.Color.TRANSPARENT,
                darkScrim = android.graphics.Color.TRANSPARENT,
            )
        }
        enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
        window.isNavigationBarContrastEnforced = false
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !isDark
            isAppearanceLightNavigationBars = !isDark
        }
        window.decorView.post {
            WindowInsetsControllerCompat(window, window.decorView).apply {
                isAppearanceLightStatusBars = !isDark
                isAppearanceLightNavigationBars = !isDark
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun recreateWithoutTransition() {
        overridePendingTransition(0, 0)
        recreate()
        overridePendingTransition(0, 0)
    }

    companion object {
        private val startedInstances = Collections.newSetFromMap(IdentityHashMap<MainActivity, Boolean>())

        @Volatile
        internal var isInForeground: Boolean = false
            private set

        const val ACTION_OPEN_TERMINAL = "com.cndrih.cnai.action.OPEN_TERMINAL"
        const val ACTION_OPEN_MCP_SERVER_HOST = "com.cndrih.cnai.action.OPEN_MCP_SERVER_HOST"
        /** 运行浮层的结果卡片回到本体：App 发起的 run 带会话 ID，直接打开该会话。 */
        const val ACTION_OPEN_CONVERSATION_ID = "com.cndrih.cnai.action.OPEN_CONVERSATION_ID"
        const val EXTRA_CONVERSATION_ID = "com.cndrih.cnai.extra.CONVERSATION_ID"
        /** 系统助手等外部入口发起的 run 按来源与会话键归档，回到本体时打开对应的归档会话。 */
        const val ACTION_OPEN_ARCHIVED_CONVERSATION = "com.cndrih.cnai.action.OPEN_ARCHIVED_CONVERSATION"
        const val EXTRA_HANDOFF_SOURCE = "com.cndrih.cnai.extra.HANDOFF_SOURCE"
        const val EXTRA_CONVERSATION_KEY = "com.cndrih.cnai.extra.CONVERSATION_KEY"
        const val ACTION_OPEN_SCHEDULED_TASK_DETAIL = "com.cndrih.cnai.action.OPEN_SCHEDULED_TASK_DETAIL"
        const val EXTRA_SCHEDULED_TASK_ID = "com.cndrih.cnai.extra.SCHEDULED_TASK_ID"
    }
}
