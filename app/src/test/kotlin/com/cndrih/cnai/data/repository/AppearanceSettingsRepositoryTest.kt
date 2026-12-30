package com.cndrih.cnai.data.repository

import com.cndrih.cnai.CnApp
import com.cndrih.cnai.data.datastore.SettingsDataStore
import com.cndrih.cnai.data.model.AppearanceSettings
import com.cndrih.cnai.data.model.AppearanceThemeMode
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = CnApp::class, sdk = [36])
class AppearanceSettingsRepositoryTest {
    @Test
    fun appearanceRoundTripPreservesRemainingSettingsFields() = runBlocking {
        val before = SettingsDataStore.settings()
        val providerId = "provider-${UUID.randomUUID()}"
        val modelId = "model-${UUID.randomUUID()}"
        val appearance = AppearanceSettings(
            themeMode = AppearanceThemeMode.DARK,
            progressiveBlurEnabled = false,
            swipeDismissEnabled = false,
            densityScale = 0.9f,
        )

        try {
            SettingsDataStore.updateSettings {
                it.copy(
                    selectedProviderId = providerId,
                    selectedModelId = modelId,
                    memoryEnabled = false,
                )
            }
            AppearanceSettingsRepository.update(appearance)

            assertEquals(appearance, AppearanceSettingsRepository.settingsFlow().first())
            val after = SettingsDataStore.settings()
            assertEquals(providerId, after.selectedProviderId)
            assertEquals(modelId, after.selectedModelId)
            assertEquals(false, after.memoryEnabled)
        } finally {
            SettingsDataStore.updateSettings { before }
        }
    }

    @Test
    fun transformUpdatesDoNotOverwriteEarlierAppearanceChanges() = runBlocking {
        val before = AppearanceSettingsRepository.settings()
        try {
            AppearanceSettingsRepository.update { it.copy(themeMode = AppearanceThemeMode.LIGHT) }
            AppearanceSettingsRepository.update { it.copy(swipeDismissEnabled = false) }
            AppearanceSettingsRepository.update { it.copy(progressiveBlurEnabled = false) }

            val actual = AppearanceSettingsRepository.settings()
            assertEquals(AppearanceThemeMode.LIGHT, actual.themeMode)
            assertEquals(false, actual.swipeDismissEnabled)
            assertEquals(false, actual.progressiveBlurEnabled)
        } finally {
            AppearanceSettingsRepository.update(before)
        }
    }
}
