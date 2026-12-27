package com.cndrih.cnai.data.provider

import com.cndrih.cnai.data.model.Model
import com.cndrih.cnai.agent.model.provider.AgentModelFailure
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NvidiaModelCapabilityProbeTest {
    @Test
    fun explicitNegativeProbeResultsDisableCameraAndTools() {
        val original = Model(
            id = "model",
            modelId = "meta/vision-chat",
            displayName = "Vision Chat",
            inputModalities = listOf(Model.TEXT_MODALITY, Model.IMAGE_MODALITY, Model.AUDIO_MODALITY),
            attachment = true,
            toolCall = true,
        )

        val updated = NvidiaModelCapabilityProbeResult(
            supportsTools = false,
            supportsImageInput = false,
        ).applyTo(original)

        assertFalse(updated.supportsVision)
        assertEquals(false, updated.toolCall)
        assertEquals(listOf(Model.TEXT_MODALITY, Model.AUDIO_MODALITY), updated.inputModalities)
    }

    @Test
    fun inconclusiveProbeDoesNotOverwriteModelCardOrManualValues() {
        val original = Model(
            id = "model",
            modelId = "vendor/model",
            displayName = "Model",
            inputModalities = listOf(Model.TEXT_MODALITY, Model.IMAGE_MODALITY),
            attachment = true,
            toolCall = true,
        )

        val updated = NvidiaModelCapabilityProbeResult().applyTo(original)

        assertTrue(updated.supportsVision)
        assertEquals(true, updated.toolCall)
    }

    @Test
    fun toolProbeRequiresTheExpectedToolNameAndValidNonceArguments() {
        fun result(arguments: Any) = NvidiaModelCapabilityProbe.toolProbeResult(
            JSONArray().put(
                JSONObject().put(
                    "function",
                    JSONObject().put("name", "cnai_capability_probe").put("arguments", arguments),
                ),
            ),
        )

        assertEquals(true, result(JSONObject().put("nonce", "CNAI-7319")).supportsTools)
        assertNull(result("{broken").supportsTools)
        assertNull(result(JSONObject().put("nonce", "wrong")).supportsTools)
    }

    @Test
    fun accountScopedFunction404IsUnknownAndRedactsProviderIdentifiers() {
        val body = """{"status":404,"title":"Not Found","detail":"Function 'private-function-uuid' not found for account 'private-account-uuid'"}"""
        val probe = NvidiaModelCapabilityProbe.classifyToolCallingFailure(404, body)
        assertNull(probe.supportsTools)
        assertTrue(probe.diagnostic.contains("unavailable to this API account"))
        assertFalse(probe.diagnostic.contains("private-function-uuid"))
        assertFalse(probe.diagnostic.contains("private-account-uuid"))

        val failure = AgentModelFailure.http(404, body, includeParameterDetails = true)
        assertEquals("NVIDIA_FUNCTION_NOT_AVAILABLE_FOR_ACCOUNT", failure.code)
        assertFalse(failure.retryable)
        assertFalse(failure.message.orEmpty().contains("private-function-uuid"))
        assertFalse(failure.message.orEmpty().contains("private-account-uuid"))
    }

    @Test
    fun optionalToolChoiceParameterRejectionIsEligibleForFallbackRetry() {
        assertTrue(
            NvidiaModelCapabilityProbe.shouldRetryWithoutToolChoice(
                400,
                """{"error":{"message":"Unsupported parameter: tool_choice"}}""",
            ),
        )
        assertFalse(
            NvidiaModelCapabilityProbe.shouldRetryWithoutToolChoice(
                404,
                """{"detail":"Function not found for account"}""",
            ),
        )
    }

    @Test
    fun aRealReasoningResponseFieldIsStoredSeparatelyFromItsRequestControl() {
        val original = Model(
            id = "model",
            modelId = "vendor/reasoner",
            displayName = "Reasoner",
        )
        val updated = NvidiaModelCapabilityProbeResult(
            reasoningField = "reasoning_details",
        ).applyTo(original)

        assertEquals(true, updated.reasoning)
        assertEquals("reasoning_details", updated.reasoningField)
        assertNull(updated.reasoningRequestFormat)
        assertTrue(updated.reasoningCapabilities != null)
    }
}
