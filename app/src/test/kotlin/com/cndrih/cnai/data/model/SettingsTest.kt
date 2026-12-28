package com.cndrih.cnai.data.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsTest {
    @Test
    fun memoryIsEnabledByDefault() {
        assertTrue(Settings().memoryEnabled)
    }

    @Test
    fun downloadApprovalIsEnabledByDefaultAndCanBeDisabled() {
        assertTrue(Settings().requireDownloadApproval)
        assertEquals(false, Settings(requireDownloadApproval = false).requireDownloadApproval)
    }

    @Test
    fun appearanceUsesBackwardCompatibleDefaults() {
        assertEquals(AppearanceSettings(), Settings().appearance)
    }

    @Test
    fun startupConversationModeDefaultsToNewConversationAndParsesPersistedValues() {
        assertEquals(StartupConversationMode.NEW_CONVERSATION, Settings().startupConversationMode)
        assertEquals(
            StartupConversationMode.NEW_CONVERSATION,
            StartupConversationMode.fromPersistedValue(null),
        )
        assertEquals(
            StartupConversationMode.NEW_CONVERSATION,
            StartupConversationMode.fromPersistedValue("unknown_future_mode"),
        )
        assertEquals(
            StartupConversationMode.RESUME_LAST,
            StartupConversationMode.fromPersistedValue(StartupConversationMode.RESUME_LAST.persistedValue),
        )
    }
}
