package com.cndrih.cnai.data.model

import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

const val DEFAULT_APPEARANCE_DENSITY_SCALE = 1.0f
const val MIN_APPEARANCE_DENSITY_SCALE = 0.8f
const val MAX_APPEARANCE_DENSITY_SCALE = 1.1f

fun normalizeAppearanceDensityScale(value: Float): Float {
    if (!value.isFinite()) return DEFAULT_APPEARANCE_DENSITY_SCALE
    val clamped = value.coerceIn(MIN_APPEARANCE_DENSITY_SCALE, MAX_APPEARANCE_DENSITY_SCALE)
    return (clamped * 100f).roundToInt() / 100f
}

@Serializable
data class AppearanceSettings(
    val themeMode: AppearanceThemeMode = AppearanceThemeMode.SYSTEM,
    val progressiveBlurEnabled: Boolean = true,
    val swipeDismissEnabled: Boolean = true,
    val predictiveBackEnabled: Boolean = true,
    val densityScale: Float = DEFAULT_APPEARANCE_DENSITY_SCALE,
)

@Serializable
enum class AppearanceThemeMode(val persistedValue: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark");

    companion object {
        fun fromPersistedValue(value: String?): AppearanceThemeMode =
            entries.firstOrNull { it.persistedValue == value } ?: SYSTEM
    }
}
