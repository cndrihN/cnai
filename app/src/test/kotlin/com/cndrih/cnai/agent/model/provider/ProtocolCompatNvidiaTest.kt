package com.cndrih.cnai.agent.model.provider

import com.cndrih.cnai.data.model.ProviderSourceTypes
import org.junit.Assert.assertEquals
import org.junit.Test

class ProtocolCompatNvidiaTest {
    private fun config(supportsTemperature: Boolean? = null, sourceType: String = ProviderSourceTypes.NVIDIA) =
        AgentModelClient.ModelConfig(
            providerSourceType = sourceType,
            baseUrl = "https://integrate.api.nvidia.com/v1",
            apiKey = "test-key",
            model = "example/model",
            systemPrompt = "",
            supportsTemperature = supportsTemperature,
        )

    @Test
    fun unknownNvidiaTemperatureSupportIsConservative() {
        assertEquals(
            OpenAiTemperatureSupport.NEVER,
            ProtocolCompat.openAiChat(config()).supportsTemperature,
        )
    }

    @Test
    fun explicitNvidiaTemperatureCapabilityOverridesConservativeDefault() {
        assertEquals(
            OpenAiTemperatureSupport.ALWAYS,
            ProtocolCompat.openAiChat(config(supportsTemperature = true)).supportsTemperature,
        )
        assertEquals(
            OpenAiTemperatureSupport.NEVER,
            ProtocolCompat.openAiChat(config(supportsTemperature = false)).supportsTemperature,
        )
    }

    @Test
    fun nonNvidiaOpenAiCompatibleProvidersKeepExistingTemperatureBehavior() {
        assertEquals(
            OpenAiTemperatureSupport.ALWAYS,
            ProtocolCompat.openAiChat(config(sourceType = ProviderSourceTypes.OPENROUTER)).supportsTemperature,
        )
    }
}
