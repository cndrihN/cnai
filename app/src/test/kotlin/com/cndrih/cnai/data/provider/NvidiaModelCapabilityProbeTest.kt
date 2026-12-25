package com.cndrih.cnai.data.provider

import com.cndrih.cnai.data.model.Model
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
