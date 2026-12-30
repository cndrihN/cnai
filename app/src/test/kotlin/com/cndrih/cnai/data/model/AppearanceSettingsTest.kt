package com.cndrih.cnai.data.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppearanceSettingsTest {
    @Test
    fun defaultsKeepThemeAndNonColorAppearancePreferences() {
        val settings = AppearanceSettings()

        assertEquals(AppearanceThemeMode.SYSTEM, settings.themeMode)
        assertTrue(settings.progressiveBlurEnabled)
        assertTrue(settings.swipeDismissEnabled)
        assertTrue(settings.predictiveBackEnabled)
        assertEquals(DEFAULT_APPEARANCE_DENSITY_SCALE, settings.densityScale)
    }

    @Test
    fun invalidPersistedThemeModeFallsBackToSystem() {
        assertEquals(AppearanceThemeMode.SYSTEM, AppearanceThemeMode.fromPersistedValue("unknown"))
        assertEquals(AppearanceThemeMode.DARK, AppearanceThemeMode.fromPersistedValue("dark"))
    }
}
