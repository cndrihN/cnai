package com.cndrih.cnai.ui.app

import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.cndrih.cnai.EtaApp
import com.cndrih.cnai.R
import com.cndrih.cnai.agent.browser.BrowserSessionRegistry
import com.cndrih.cnai.agent.overlay.AgentOverlayPhase
import com.cndrih.cnai.agent.overlay.AgentOverlayState
import com.cndrih.cnai.agent.overlay.AgentOverlayStatus
import com.cndrih.cnai.agent.overlay.ui.AgentResultCard
import com.cndrih.cnai.data.model.AppearanceSettings
import com.cndrih.cnai.data.model.AppearanceThemeMode
import com.cndrih.cnai.data.model.normalizeAppearanceDensityScale
import com.cndrih.cnai.ui.screens.settings.AppearanceSettingsScreen
import com.cndrih.cnai.ui.screens.settings.SettingsScreen
import com.cndrih.cnai.ui.model.AgentMemoryUiState
import com.cndrih.cnai.ui.model.AgentSkillsUiState
import com.cndrih.cnai.ui.model.AgentToolsUiState
import com.cndrih.cnai.ui.model.PermissionHealthItemUi
import com.cndrih.cnai.ui.model.PermissionHealthUiState
import com.cndrih.cnai.ui.model.PermissionStatusUi
import com.cndrih.cnai.ui.model.SkillItemUi
import com.cndrih.cnai.ui.model.ToolGroupUi
import com.cndrih.cnai.ui.model.ToolItemUi
import com.cndrih.cnai.ui.navigation.NewProviderType
import com.cndrih.cnai.ui.screens.providers.CommunityCatalogScreen
import com.cndrih.cnai.ui.screens.providers.ModelProviderDetailScreen
import com.cndrih.cnai.ui.screens.providers.ModelProviderListScreen
import com.cndrih.cnai.ui.screens.backup.DataBackupScreen
import com.cndrih.cnai.ui.screens.browser.AgentBrowserScreen
import com.cndrih.cnai.ui.screens.characters.CharacterLibraryScreen
import com.cndrih.cnai.ui.screens.characters.CharacterMemoryScreen
import com.cndrih.cnai.ui.screens.characters.CharacterPersonaScreen
import com.cndrih.cnai.ui.screens.enhance.SystemEnhanceScreen
import com.cndrih.cnai.ui.screens.mcp.McpServersScreen
import com.cndrih.cnai.ui.screens.memory.AgentMemoryScreen
import com.cndrih.cnai.ui.screens.permissions.PermissionHealthScreen
import com.cndrih.cnai.ui.screens.settings.AssistantOverlaySettingsScreen
import com.cndrih.cnai.ui.screens.settings.ConversationTitleSettingsScreen
import com.cndrih.cnai.ui.screens.skills.AgentSkillsScreen
import com.cndrih.cnai.ui.screens.subagent.SubagentSettingsScreen
import com.cndrih.cnai.ui.screens.terminal.LinuxEnvironmentScreen
import com.cndrih.cnai.ui.screens.terminal.LinuxFilesScreen
import com.cndrih.cnai.ui.screens.terminal.SharedFoldersScreen
import com.cndrih.cnai.ui.screens.terminal.WorkspaceScreen
import com.cndrih.cnai.ui.screens.tools.AgentToolsScreen
import com.cndrih.cnai.ui.screens.tools.WebToolsSettingsScreen
import com.cndrih.cnai.ui.screens.voice.SpeechOssScreen
import com.cndrih.cnai.ui.screens.voice.SpeechRecognitionScreen
import com.cndrih.cnai.ui.screens.voice.SpeechSettingsScreen
import com.cndrih.cnai.ui.screens.voice.SpeechSynthesisScreen
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.util.ReflectionHelpers
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.cndrih.cnai.ui.state.CharacterLibraryStore
import com.cndrih.cnai.ui.state.CommunityCatalogStore
import com.cndrih.cnai.ui.state.description

@RunWith(RobolectricTestRunner::class)
@Config(application = EtaApp::class, sdk = [36])
@LooperMode(LooperMode.Mode.PAUSED)
class AppThemeAndScreensTest {

    @Test
    fun switchingThemeModePreservesStateAndUsesSystemDensity() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val activity = controller.get()
        val looper = shadowOf(Looper.getMainLooper())
        val baseDensity = activity.resources.displayMetrics.density

        var appearance by mutableStateOf(AppearanceSettings(themeMode = AppearanceThemeMode.LIGHT))
        var resolvedDark by mutableStateOf<Boolean?>(null)
        var pageDensity by mutableStateOf(0f)
        var dialogDensity by mutableStateOf(0f)
        var mountCount = 0
        var latestDraft = ""

        val frameClock = BroadcastFrameClock()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + frameClock)
        val recomposer = Recomposer(scope.coroutineContext)

        fun settle() {
            repeat(6) {
                Snapshot.sendApplyNotifications()
                looper.idleFor(Duration.ofMillis(16))
                frameClock.sendFrame(SystemClock.uptimeMillis() * 1_000_000L)
                forceLayoutTree(activity.window.decorView)
                measureAndLayoutActivity(activity)
                looper.idle()
            }
        }

        try {
            scope.launch { recomposer.runRecomposeAndApplyChanges() }
            val view = ComposeView(activity)
            view.setParentCompositionContext(recomposer)
            view.setContent {
                AgentAppTheme(
                    appearance = appearance,
                    provideGlassHost = true,
                    onResolvedDarkModeChange = { resolvedDark = it },
                ) {
                    var draftText by rememberSaveable { mutableStateOf("initial-draft") }
                    var counter by remember { mutableIntStateOf(1) }
                    LaunchedEffect(Unit) {
                        mountCount += 1
                        draftText = "edited-draft-$counter"
                    }
                    latestDraft = draftText
                    pageDensity = LocalDensity.current.density
                    Box(Modifier.size(100.dp))
                    Dialog(onDismissRequest = {}) {
                        dialogDensity = LocalDensity.current.density
                        Box(Modifier.size(40.dp))
                    }
                }
            }
            activity.setContentView(view)
            settle()

            assertEquals(false, resolvedDark)
            assertEquals(1, mountCount)
            assertEquals("edited-draft-1", latestDraft)
            assertEquals(baseDensity, pageDensity, 0.001f)
            assertEquals(baseDensity, dialogDensity, 0.001f)

            appearance = appearance.copy(themeMode = AppearanceThemeMode.DARK)
            settle()

            assertEquals(true, resolvedDark)
            assertEquals(1, mountCount)
            assertEquals("edited-draft-1", latestDraft)
            assertEquals(baseDensity, pageDensity, 0.001f)
            assertEquals(baseDensity, activity.resources.displayMetrics.density, 0.001f)

            appearance = appearance.copy(densityScale = 0.9f)
            settle()

            assertEquals(1, mountCount)
            assertEquals("edited-draft-1", latestDraft)
            assertEquals(baseDensity * 0.9f, pageDensity, 0.001f)
            assertEquals(baseDensity, activity.resources.displayMetrics.density, 0.001f)
            assertEquals(0.8f, normalizeAppearanceDensityScale(0.5f), 0.001f)
            assertEquals(1.1f, normalizeAppearanceDensityScale(1.5f), 0.001f)
            assertEquals(1f, normalizeAppearanceDensityScale(Float.NaN), 0.001f)
        } finally {
            recomposer.cancel()
            scope.cancel()
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun primaryAndSecondaryScreensComposeAndInteract() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val activity = controller.get()
        val looper = shadowOf(Looper.getMainLooper())
        val appInfo = activity.application.applicationInfo
        val previousLocaleConfig = ReflectionHelpers.getField<Int>(appInfo, "localeConfigRes")

        var screenIndex by mutableIntStateOf(0)
        var backPressedCount = 0
        val baseDensity = activity.resources.displayMetrics.density
        var pageDensity = 0f

        val toolsState = AgentToolsUiState(
            groups = listOf(
                ToolGroupUi(
                    id = "device",
                    title = "设备控制",
                    tools = listOf(
                        ToolItemUi(id = "terminal", title = "终端", summary = "执行命令"),
                    ),
                ),
            ),
        )
        val skillsState = AgentSkillsUiState(
            isLoading = false,
            skills = listOf(
                SkillItemUi(
                    id = "demo-skill",
                    name = "Demo Skill",
                    description = "测试技能描述",
                    source = "builtin",
                    installed = true,
                    enabled = true,
                    capabilities = emptyList(),
                ),
            ),
        )
        val permissionsState = PermissionHealthUiState(
            items = listOf(
                PermissionHealthItemUi(
                    id = "overlay",
                    title = "悬浮窗权限",
                    summary = "用于显示运行胶囊",
                    status = PermissionStatusUi.Available,
                    primaryActionLabel = "已授权",
                ),
            ),
        )
        val memoryState = AgentMemoryUiState(
            isLoading = false,
            enabled = true,
            savedContent = "# Memory",
            draft = "# Memory",
        )
        val storeScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val characterStore = CharacterLibraryStore(activity, storeScope)
        val catalogStore = CommunityCatalogStore(activity, storeScope)
        val browserSession = BrowserSessionRegistry.get("test-session")

        try {
            // Robolectric 的 ApplicationInfo 未载入 Manifest 引用的语言资源。
            ReflectionHelpers.setField(appInfo, "localeConfigRes", R.xml.locales_config)
            activity.setContent {
                key(screenIndex) {
                    AgentAppTheme(appearance = AppearanceSettings()) {
                        pageDensity = LocalDensity.current.density
                        when (screenIndex) {
                            0 -> AppearanceSettingsScreen(onBack = { backPressedCount++ })
                            1 -> SettingsScreen(context = activity, onNavigate = {}, onBack = { backPressedCount++ })
                            2 -> ModelProviderListScreen(onNavigate = {}, onBack = { backPressedCount++ })
                            3 -> ModelProviderDetailScreen(
                                newType = NewProviderType.OpenAiCompatible,
                                onBack = { backPressedCount++ },
                            )
                            4 -> AgentToolsScreen(state = toolsState, onAction = {})
                            5 -> WebToolsSettingsScreen(onBack = { backPressedCount++ })
                            6 -> AgentSkillsScreen(state = skillsState, onAction = {})
                            7 -> SubagentSettingsScreen(onBack = { backPressedCount++ })
                            8 -> McpServersScreen(onNavigate = {}, onBack = { backPressedCount++ })
                            9 -> PermissionHealthScreen(state = permissionsState, onAction = {})
                            10 -> SystemEnhanceScreen(onAction = {})
                            11 -> DataBackupScreen(
                                context = activity,
                                onBack = { backPressedCount++ },
                                onExport = { error("unused") },
                                onImport = { error("unused") },
                            )
                            12 -> AgentMemoryScreen(state = memoryState, onAction = {})
                            13 -> SpeechSettingsScreen(onBack = { backPressedCount++ }, onNavigate = {})
                            14 -> SpeechRecognitionScreen(onBack = { backPressedCount++ }, onOpenOss = {})
                            15 -> SpeechSynthesisScreen(onBack = { backPressedCount++ })
                            16 -> SpeechOssScreen(onBack = { backPressedCount++ })
                            17 -> CommunityCatalogScreen(store = catalogStore, onNavigate = {}, onBack = { backPressedCount++ })
                            18 -> CharacterLibraryScreen(store = characterStore, onNavigate = {}, onBack = { backPressedCount++ })
                            19 -> CharacterPersonaScreen(store = characterStore, onBack = { backPressedCount++ })
                            20 -> CharacterMemoryScreen(id = "char-1", store = characterStore, onBack = { backPressedCount++ })
                            21 -> LinuxEnvironmentScreen(context = activity, onNavigate = {}, onBack = { backPressedCount++ })
                            22 -> LinuxFilesScreen(context = activity, distribution = "alpine", onBack = { backPressedCount++ })
                            23 -> SharedFoldersScreen(context = activity, onBack = { backPressedCount++ })
                            24 -> WorkspaceScreen(onBack = { backPressedCount++ })
                            25 -> AgentBrowserScreen(session = browserSession, onBack = { backPressedCount++ })
                            26 -> AgentResultCard(
                                state = AgentOverlayState(
                                    phase = AgentOverlayPhase.FINISHED,
                                    status = AgentOverlayStatus.ResultReady,
                                    detailText = "Task completed",
                                ),
                                onClose = {},
                                onOpenEta = {},
                            )
                            27 -> AgentAppRoot()
                            28 -> ConversationTitleSettingsScreen(onBack = { backPressedCount++ })
                            29 -> AssistantOverlaySettingsScreen(onBack = { backPressedCount++ })
                        }
                    }
                }
            }

            for (index in 0..29) {
                screenIndex = index
                looper.idle()
                measureAndLayoutActivity(activity)
                looper.idle()
                assertEquals(baseDensity, pageDensity, 0.001f)
                val nodes = collectSemanticsNodes(activity.window.decorView)
                assertTrue(
                    "Expected non-empty semantics tree for screenIndex=$index",
                    nodes.isNotEmpty(),
                )
            }

            // 验证 AppearanceSettingsScreen 返回按钮语义点击可触发 onBack
            screenIndex = 0
            looper.idle()
            measureAndLayoutActivity(activity)
            looper.idle()
            val backLabel = activity.getString(R.string.action_back)
            val backButtons = collectSemanticsNodes(activity.window.decorView, merged = true).filter { node ->
                node.config.contains(SemanticsActions.OnClick) &&
                    node.config.getOrNull(SemanticsProperties.ContentDescription)?.any { it == backLabel } == true
            }
            assertTrue(backButtons.isNotEmpty())
            val clicked = backButtons.first().config[SemanticsActions.OnClick].action?.invoke()
            assertEquals(true, clicked)
            assertEquals(1, backPressedCount)
        } finally {
            controller.pause().stop().destroy()
            ReflectionHelpers.setField(appInfo, "localeConfigRes", previousLocaleConfig)
        }
    }

    private fun forceLayoutTree(view: View) {
        view.forceLayout()
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) forceLayoutTree(view.getChildAt(index))
        }
    }

    private fun measureAndLayoutActivity(activity: ComponentActivity) {
        val decor = activity.window.decorView
        val widthSpec = View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY)
        val heightSpec = View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.EXACTLY)
        decor.measure(widthSpec, heightSpec)
        decor.layout(0, 0, 1080, 2400)
    }

    private fun collectSemanticsNodes(root: View, merged: Boolean = false): List<SemanticsNode> {
        val result = mutableListOf<SemanticsNode>()
        fun visitView(view: View) {
            if (view is AbstractComposeView) {
                val child = view.getChildAt(0)
                if (child != null) {
                    runCatching {
                        val ownerField = child.javaClass.getMethod("getSemanticsOwner")
                        val semanticsOwner = ownerField.invoke(child)
                        val rootMethod = if (merged) "getRootSemanticsNode" else "getUnmergedRootSemanticsNode"
                        val rootNode = semanticsOwner.javaClass
                            .getMethod(rootMethod)
                            .invoke(semanticsOwner) as SemanticsNode
                        fun collect(node: SemanticsNode) {
                            result.add(node)
                            node.children.forEach(::collect)
                        }
                        collect(rootNode)
                    }.fold(onSuccess = {}, onFailure = {})
                }
            }
            if (view is ViewGroup) {
                for (i in 0 until view.childCount) {
                    visitView(view.getChildAt(i))
                }
            }
        }
        visitView(root)
        return result
    }
}
