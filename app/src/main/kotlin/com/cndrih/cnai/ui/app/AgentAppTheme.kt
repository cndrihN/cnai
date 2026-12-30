package com.cndrih.cnai.ui.app

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import com.cndrih.cnai.data.model.AppearanceSettings
import com.cndrih.cnai.data.model.AppearanceThemeMode
import com.cndrih.cnai.data.model.DEFAULT_APPEARANCE_DENSITY_SCALE
import com.cndrih.cnai.data.model.normalizeAppearanceDensityScale
import com.cndrih.cnai.ui.components.DemandSceneBackdrop
import com.cndrih.cnai.ui.components.TopLayerHost
import com.cndrih.cnai.ui.components.TopLayerState
import com.cndrih.cnai.ui.components.captureGlassBackdrop
import com.cndrih.cnai.ui.components.rememberGlassBackdrop
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.Colors
import top.yukonga.miuix.kmp.theme.LocalContentColor
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.theme.lightColorScheme
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.utils.MiuixPopupUtils.Companion.MiuixPopupHost

@Composable
fun AgentAppTheme(
    appearance: AppearanceSettings,
    provideGlassHost: Boolean = false,
    captureSceneBackdrop: Boolean = provideGlassHost,
    applyDensityScale: Boolean = true,
    onResolvedDarkModeChange: (Boolean) -> Unit = {},
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val isDark = when (appearance.themeMode) {
        AppearanceThemeMode.SYSTEM -> systemDark
        AppearanceThemeMode.LIGHT -> false
        AppearanceThemeMode.DARK -> true
    }
    val controller = rememberAppearanceThemeController(
        appearance = appearance,
        isDark = isDark,
        preserveSystemMode = true,
    )

    var lastNotifiedDarkMode by remember { mutableStateOf<Boolean?>(null) }
    SideEffect {
        if (lastNotifiedDarkMode != isDark) {
            lastNotifiedDarkMode = isDark
            onResolvedDarkModeChange(isDark)
        }
    }

    MiuixTheme(controller = controller) {
        val themedColors = MiuixTheme.colorScheme
        val baseDensity = LocalDensity.current
        val effectiveScale = if (applyDensityScale) {
            normalizeAppearanceDensityScale(appearance.densityScale)
        } else {
            DEFAULT_APPEARANCE_DENSITY_SCALE
        }
        val appDensity = remember(baseDensity, effectiveScale) {
            if (effectiveScale == DEFAULT_APPEARANCE_DENSITY_SCALE) {
                baseDensity
            } else {
                Density(
                    density = baseDensity.density * effectiveScale,
                    fontScale = baseDensity.fontScale,
                )
            }
        }

        MiuixTheme(colors = themedColors) {
            CompositionLocalProvider(
                LocalContentColor provides themedColors.onBackground,
                LocalAppearanceSettings provides appearance,
                LocalResolvedDarkMode provides isDark,
                LocalPlatformDensity provides baseDensity,
                LocalDensity provides appDensity,
            ) {
                if (provideGlassHost) {
                    val surfaceColor = themedColors.surface
                    val delegateBackdrop = if (captureSceneBackdrop) rememberGlassBackdrop(surfaceColor) else null
                    val sceneBackdrop = remember(delegateBackdrop) {
                        delegateBackdrop?.let { DemandSceneBackdrop(it, fallbackColor = surfaceColor) }
                    }
                    val topLayer = remember { TopLayerState() }
                    var hasActiveMiuixPopup by remember { mutableStateOf(false) }
                    var hasActiveTopLayerOverlay by remember { mutableStateOf(false) }
                    val hasActiveOverlay = captureSceneBackdrop && (hasActiveMiuixPopup || hasActiveTopLayerOverlay)
                    val captureActive = captureSceneBackdrop && (hasActiveOverlay || sceneBackdrop?.isActive == true)
                    if (sceneBackdrop != null) {
                        SideEffect {
                            sceneBackdrop.fallbackColor = surfaceColor
                            sceneBackdrop.setDelegateAttached(captureActive)
                        }
                        LaunchedEffect(sceneBackdrop.isActive, hasActiveOverlay) {
                            if (!sceneBackdrop.isActive || hasActiveOverlay) return@LaunchedEffect
                            while (sceneBackdrop.isActive && !hasActiveOverlay) {
                                delay(250L)
                                sceneBackdrop.refreshIdleState()
                            }
                        }
                    }
                    Scaffold(
                        modifier = Modifier.fillMaxSize(),
                        containerColor = surfaceColor,
                        contentWindowInsets = WindowInsets(0),
                        popupHost = {
                            Box(
                                modifier = Modifier.onSizeChanged { size ->
                                    if (captureSceneBackdrop) {
                                        hasActiveMiuixPopup = size.width > 0 && size.height > 0
                                    }
                                },
                            ) {
                                MiuixPopupHost()
                            }
                        },
                    ) {
                        CompositionLocalProvider(
                            LocalGlassSceneBackdrop provides sceneBackdrop,
                            LocalTopLayer provides topLayer,
                        ) {
                            Box(modifier = Modifier.fillMaxSize()) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .captureGlassBackdrop(
                                            if (captureActive) delegateBackdrop else null,
                                        ),
                                ) {
                                    content()
                                }
                                TopLayerHost(
                                    state = topLayer,
                                    onActiveOverlayChanged = {
                                        if (captureSceneBackdrop) hasActiveTopLayerOverlay = it
                                    },
                                )
                            }
                        }
                    }
                } else {
                    content()
                }
            }
        }
    }
}

private val DefaultLightHomePaneColor = Color(0xFFF3F3F3)
private val DefaultDarkHomeCanvasColor = Color(0xFF141414)
private val DefaultDarkHomePaneColor = Color(0xFF1C1C1C)

/**
 * Keep the chat canvas neutral while preserving the app-wide green accent.
 * Light mode uses a soft gray pane; dark mode uses stepped charcoal surfaces
 * so the canvas, side pane and cards remain visually distinct.
 */
@Composable
internal fun HomeChatTheme(content: @Composable () -> Unit) {
    val homeColors = resolveHomeChatColors(
        baseColors = MiuixTheme.colorScheme,
        isDark = LocalResolvedDarkMode.current,
    )
    MiuixTheme(colors = homeColors) {
        CompositionLocalProvider(
            LocalContentColor provides homeColors.onBackground,
            content = content,
        )
    }
}

internal fun resolveHomeChatColors(
    baseColors: Colors,
    isDark: Boolean,
): Colors {
    if (!isDark) {
        return baseColors.copy(surfaceVariant = DefaultLightHomePaneColor)
    }

    val isClassicDark = baseColors.surface.luminance() <= 0.004f
    val canvas = if (isClassicDark) DefaultDarkHomeCanvasColor else baseColors.surface
    val paneSurface = if (isClassicDark) {
        DefaultDarkHomePaneColor
    } else {
        lerp(canvas, baseColors.surfaceContainer, 0.50f)
    }

    return if (isClassicDark) {
        val ink = baseColors.onSurface.copy(alpha = 1f)
        baseColors.copy(
            background = canvas,
            surface = canvas,
            surfaceVariant = paneSurface,
            onSurfaceVariantSummary = ink.copy(alpha = 0.65f),
            onSurfaceVariantActions = ink.copy(alpha = 0.48f),
        )
    } else {
        baseColors.copy(
            surface = canvas,
            surfaceVariant = paneSurface,
        )
    }
}

private val CnaiAccentGreen = Color(0xFF13C995)

private val CnaiLightColors = lightColorScheme(
    primary = CnaiAccentGreen,
    onPrimary = Color(0xFF03251B),
    primaryVariant = Color(0xFF0B9871),
    onPrimaryVariant = Color(0xFF07553F),
    disabledPrimary = Color(0xFFB8E8D8),
    disabledOnPrimary = Color(0xFF587B6F),
    disabledPrimaryButton = Color(0xFFB8E8D8),
    disabledOnPrimaryButton = Color(0xFF587B6F),
    disabledPrimarySlider = Color(0xFF9EDCC9),
    primaryContainer = Color(0xFFC9F5E5),
    onPrimaryContainer = Color(0xFF064230),
    tertiaryContainer = Color(0xFFE5F8F0),
    onTertiaryContainer = Color(0xFF087653),
    tertiaryContainerVariant = Color(0xFFD7F2E7),
    sliderKeyPoint = Color(0x4D13C995),
    sliderKeyPointForeground = Color(0xFF0B9871),
)

private val CnaiDarkColors = darkColorScheme(
    primary = CnaiAccentGreen,
    onPrimary = Color(0xFF03251B),
    primaryVariant = Color(0xFF39D9AE),
    onPrimaryVariant = Color(0xFF9AF1D4),
    disabledPrimary = Color(0xFF244D40),
    disabledOnPrimary = Color(0xFF8AB5A6),
    disabledPrimaryButton = Color(0xFF244D40),
    disabledOnPrimaryButton = Color(0xFF8AB5A6),
    disabledPrimarySlider = Color(0xFF326957),
    primaryContainer = Color(0xFF175D49),
    onPrimaryContainer = Color(0xFFC2F4E1),
    tertiaryContainer = Color(0xFF194638),
    onTertiaryContainer = Color(0xFF8BECCB),
    tertiaryContainerVariant = Color(0xFF285D4A),
    sliderKeyPoint = Color(0x4D13C995),
    sliderKeyPointForeground = CnaiAccentGreen,
)

@Composable
private fun rememberAppearanceThemeController(
    appearance: AppearanceSettings,
    isDark: Boolean,
    preserveSystemMode: Boolean,
): ThemeController {
    val colorSchemeMode = when {
        !preserveSystemMode && isDark -> ColorSchemeMode.Dark
        !preserveSystemMode -> ColorSchemeMode.Light
        appearance.themeMode == AppearanceThemeMode.LIGHT -> ColorSchemeMode.Light
        appearance.themeMode == AppearanceThemeMode.DARK -> ColorSchemeMode.Dark
        else -> ColorSchemeMode.System
    }

    return remember(colorSchemeMode, isDark) {
        ThemeController(
            colorSchemeMode = colorSchemeMode,
            lightColors = CnaiLightColors,
            darkColors = CnaiDarkColors,
            isDark = isDark,
        )
    }
}
