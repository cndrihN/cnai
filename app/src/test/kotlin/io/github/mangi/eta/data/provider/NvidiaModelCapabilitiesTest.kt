package io.github.mangi.eta.data.provider

import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.data.model.ModelSource
import io.github.mangi.eta.data.model.ReasoningEffort
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NvidiaModelCapabilitiesTest {
    @Test
    fun discoveredNvidiaChatModelsReceiveOpenAiCompatibleDefaults() {
        val enriched = NvidiaModelCapabilities.enrich(
            Model(
                id = "remote-nemotron",
                modelId = "nvidia/nemotron-3.5-super-120b-a12b",
                displayName = "Nemotron 3.5 Super",
                source = ModelSource.REMOTE,
                ownedBy = "nvidia",
                inputModalities = emptyList(),
            ),
        )

        assertEquals(listOf(Model.TEXT_MODALITY), enriched.inputModalities)
        assertTrue(enriched.supportsTools)
        assertEquals("nvidia", enriched.ownedBy)
        assertNull(enriched.reasoningCapabilities)
    }

    @Test
    fun qwenThinkingFamiliesExposeTheNativeReasoningToggle() {
        for (modelId in listOf("qwen/qwen3-235b-a22b", "qwen/qwen4-35b-a3b", "qwen/qwq-32b")) {
            val model = NvidiaModelCapabilities.enrich(
                Model(id = modelId, modelId = modelId, displayName = modelId, source = ModelSource.REMOTE),
            )
            assertTrue(model.supportsReasoning)
            assertTrue(requireNotNull(model.reasoningCapabilities).canDisable)
            assertEquals(ReasoningEffort.DEFAULT, model.reasoningCapabilities!!.defaultEffort)
        }
    }

    @Test
    fun visionFamiliesAreMarkedAsImageCapable() {
        val model = NvidiaModelCapabilities.enrich(
            Model(
                id = "vision",
                modelId = "nvidia/nemotron-nano-12b-v2-vl",
                displayName = "Nemotron Nano VL",
                source = ModelSource.REMOTE,
                inputModalities = listOf(Model.TEXT_MODALITY),
            ),
        )

        assertTrue(model.supportsVision)
        assertTrue(model.attachment == true)
        assertTrue(model.inputModalities.contains(Model.IMAGE_MODALITY))
    }

    @Test
    fun explicitCatalogCapabilitiesAreNeverOverridden() {
        val model = NvidiaModelCapabilities.enrich(
            Model(
                id = "explicit",
                modelId = "nvidia/vision-chat",
                displayName = "Explicit model",
                source = ModelSource.REMOTE,
                inputModalities = listOf(Model.TEXT_MODALITY),
                toolCall = false,
                reasoning = false,
                attachment = false,
            ),
        )

        assertFalse(model.supportsTools)
        assertFalse(model.supportsReasoning)
        assertFalse(model.supportsVision)
        assertNull(model.reasoningCapabilities)
    }

    @Test
    fun catalogFiltersKnownNonChatNvidiaModels() {
        val models = listOf(
            "nvidia/nemotron-3.5-super-120b-a12b",
            "nvidia/gliner-pii",
            "nvidia/nemoguard-contentsafety",
            "nvidia/nemotron-nano-12b-v2-vl",
            "nvidia/riva-translate",
            "nvidia/llama-3.2-nv-embedqa-1b-v2",
        ).map { Model(id = it, modelId = it, displayName = it, source = ModelSource.REMOTE) }

        assertEquals(
            listOf(
                "nvidia/nemotron-3.5-super-120b-a12b",
                "nvidia/nemotron-nano-12b-v2-vl",
            ),
            NvidiaModelCapabilities.enrich(models).map { it.modelId },
        )
    }
}
