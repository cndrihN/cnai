package com.cndrih.cnai.ui.components

import android.app.Application
import android.content.res.Configuration
import android.os.Looper
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import com.cndrih.cnai.data.model.AppearanceSettings
import com.cndrih.cnai.data.model.AppearanceThemeMode
import com.cndrih.cnai.ui.app.AgentAppTheme
import com.cndrih.cnai.ui.app.HomeChatTheme
import com.cndrih.cnai.ui.markdown.MarkdownStyle
import com.cndrih.cnai.ui.markdown.MarkdownTone
import com.cndrih.cnai.ui.markdown.rememberMarkdownStyle
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowLooper
import top.yukonga.miuix.kmp.theme.MiuixTheme

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
@LooperMode(LooperMode.Mode.PAUSED)
class ChatDarkModeThemeTest {

    @Test
    fun systemLightToDarkSwitchUpdatesMarkdownStyleWithoutRestart() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val activity = controller.get()
        val frameClock = BroadcastFrameClock()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + frameClock)
        val recomposer = Recomposer(scope.coroutineContext)

        var configuration by mutableStateOf(
            Configuration(activity.resources.configuration).apply {
                uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_NO
            },
        )
        var capturedStyle: MarkdownStyle? = null
        var capturedHomeSurface = Color.Unspecified
        var capturedHomePane = Color.Unspecified

        try {
            mount(activity, scope, recomposer) {
                CompositionLocalProvider(LocalConfiguration provides configuration) {
                    AgentAppTheme(appearance = AppearanceSettings(themeMode = AppearanceThemeMode.SYSTEM)) {
                        HomeChatTheme {
                            capturedHomeSurface = MiuixTheme.colorScheme.surface
                            capturedHomePane = MiuixTheme.colorScheme.surfaceVariant
                            capturedStyle = rememberMarkdownStyle(MarkdownTone.Answer)
                        }
                    }
                }
            }
            pumpFrames(frameClock)

            val lightStyle = requireNotNull(capturedStyle)
            assertFalse("Initial style must be light", lightStyle.isDark)
            assertTrue(capturedHomeSurface.luminance() > 0.8f)
            assertTrue(
                "Light mode text color should be dark ink, got ${lightStyle.textColor}",
                lightStyle.textColor.luminance() < 0.1f,
            )

            // 模拟跟随系统时从浅色切换到深色，不重建 Activity
            configuration = Configuration(configuration).apply {
                uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_YES
            }
            pumpFrames(frameClock)

            val darkStyle = requireNotNull(capturedStyle)
            assertTrue("MarkdownStyle must switch to dark on live uiMode change", darkStyle.isDark)
            assertNotEquals("Home dark surface must avoid pure black", Color.Black, capturedHomeSurface)
            assertTrue(
                "Home dark pane (${capturedHomePane.luminance()}) must lift above canvas (${capturedHomeSurface.luminance()})",
                capturedHomePane.luminance() > capturedHomeSurface.luminance(),
            )
            assertTrue(
                "Dark mode text color must switch to bright ink, got ${darkStyle.textColor}",
                darkStyle.textColor.luminance() > 0.5f,
            )
            assertTrue(
                "Dark mode inline strong color must switch to bright ink, got ${darkStyle.inline.strongColor}",
                darkStyle.inline.strongColor.luminance() > 0.5f,
            )
        } finally {
            recomposer.cancel()
            scope.cancel()
            ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
            controller.pause().stop().destroy()
            ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
        }
    }

    @Test
    fun builtInGreenPaletteAppliesWithoutDynamicColorPreferences() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val activity = controller.get()
        val frameClock = BroadcastFrameClock()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + frameClock)
        val recomposer = Recomposer(scope.coroutineContext)

        val brandGreen = Color(0xFF13C995)
        var appearance by mutableStateOf(AppearanceSettings(themeMode = AppearanceThemeMode.DARK))
        var settingsSurface = Color.Unspecified
        var settingsPrimary = Color.Unspecified
        var homePrimary = Color.Unspecified
        var homeBackground = Color.Unspecified
        var homeCanvas = Color.Unspecified
        var homePane = Color.Unspecified
        var homeContainer = Color.Unspecified
        var homeContainerHigh = Color.Unspecified
        var homeSummary = Color.Unspecified

        try {
            mount(activity, scope, recomposer) {
                AgentAppTheme(appearance = appearance) {
                    settingsSurface = MiuixTheme.colorScheme.surface
                    settingsPrimary = MiuixTheme.colorScheme.primary
                    HomeChatTheme {
                        val homeColors = MiuixTheme.colorScheme
                        homePrimary = homeColors.primary
                        homeBackground = homeColors.background
                        homeCanvas = homeColors.surface
                        homePane = homeColors.surfaceVariant
                        homeContainer = homeColors.surfaceContainer
                        homeContainerHigh = homeColors.surfaceContainerHigh
                        homeSummary = homeColors.onSurfaceVariantSummary
                    }
                }
            }
            pumpFrames(frameClock)

            assertEquals(Color.Black, settingsSurface)
            assertEquals(brandGreen, settingsPrimary)
            assertEquals(brandGreen, homePrimary)
            assertNotEquals("Default dark chat canvas must not be pure black", Color.Black, homeCanvas)
            assertTrue("Default dark canvas should be neutral charcoal", homeCanvas.red == homeCanvas.green && homeCanvas.green == homeCanvas.blue)
            assertTrue("Default dark canvas luminance=${homeCanvas.luminance()}", homeCanvas.luminance() in 0.005f..0.02f)
            assertTrue(
                "Four-tier elevation ladder must be strictly ascending: canvas(${homeCanvas.luminance()}) < pane(${homePane.luminance()}) < container(${homeContainer.luminance()}) < containerHigh(${homeContainerHigh.luminance()})",
                homeCanvas.luminance() < homePane.luminance() &&
                    homePane.luminance() < homeContainer.luminance() &&
                    homeContainer.luminance() < homeContainerHigh.luminance(),
            )
            assertTrue("Summary ink alpha should remain readable", homeSummary.alpha >= 0.64f)

            appearance = AppearanceSettings(themeMode = AppearanceThemeMode.LIGHT)
            pumpFrames(frameClock)
            assertEquals(brandGreen, settingsPrimary)
            assertEquals(brandGreen, homePrimary)
            assertTrue(
                "Light side pane (${homePane.luminance()}) must sit below chat canvas (${homeCanvas.luminance()}) and card white (${homeBackground.luminance()})",
                homePane.luminance() < homeCanvas.luminance() &&
                    homePane.luminance() < homeBackground.luminance(),
            )
        } finally {
            recomposer.cancel()
            scope.cancel()
            ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
            controller.pause().stop().destroy()
            ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
        }
    }

    private fun mount(
        activity: ComponentActivity,
        scope: CoroutineScope,
        recomposer: Recomposer,
        content: @Composable () -> Unit,
    ) {
        scope.launch { recomposer.runRecomposeAndApplyChanges() }
        val composeView = ComposeView(activity).apply {
            setParentCompositionContext(recomposer)
            setContent(content)
        }
        activity.setContentView(composeView)
    }

    private fun pumpFrames(frameClock: BroadcastFrameClock) {
        val looper = shadowOf(Looper.getMainLooper())
        repeat(4) {
            Snapshot.sendApplyNotifications()
            looper.idle()
            ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS)
            frameClock.sendFrame(SystemClock.uptimeMillis() * 1_000_000L)
            looper.idle()
        }
    }
}
