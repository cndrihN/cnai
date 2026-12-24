package io.github.mangi.eta.data.provider

import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.data.model.ModelSource
import io.github.mangi.eta.data.model.ReasoningEffort
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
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
            val capabilities = requireNotNull(model.reasoningCapabilities)
            assertTrue(capabilities.canDisable)
            assertEquals(ReasoningEffort.DEFAULT, capabilities.defaultEffort)
        }
    }

    @Test
    fun knownNvidiaModelsInferDocumentedContextWindowsAndReasoningSupport() {
        val expected = linkedMapOf(
            "poolside/laguna-xs-2.1" to 262_144,
            "qwen/qwen4-35b-a3b" to 1_048_576,
            "stepfun-ai/step-5-preview" to 1_000_000,
            "thinkingmachines/inkling-2-mini" to 1_000_000,
            "thinkingmachines/inkling-2-small" to 1_000_000,
            "z-ai/glm-5.3-flash" to 1_048_576,
        )

        expected.forEach { (modelId, contextWindow) ->
            val enriched = NvidiaModelCapabilities.enrich(
                Model(
                    id = modelId,
                    modelId = modelId,
                    displayName = modelId,
                    source = ModelSource.REMOTE,
                ),
            )

            assertEquals("$modelId context window", contextWindow, enriched.contextWindow)
            assertTrue("$modelId reasoning capability", enriched.supportsReasoning)
        }
    }

    @Test
    fun glm53UsesOnlyItsDocumentedReasoningEffortLevels() {
        val model = NvidiaModelCapabilities.enrich(
            Model(
                id = "glm",
                modelId = "z-ai/glm-5.3-flash",
                displayName = "GLM 5.3 Flash",
                source = ModelSource.REMOTE,
            ),
        )
        val capabilities = requireNotNull(model.reasoningCapabilities)

        assertEquals(
            listOf(ReasoningEffort.LOW, ReasoningEffort.HIGH, ReasoningEffort.MAX),
            capabilities.supportedEfforts,
        )
        assertEquals(ReasoningEffort.MAX, capabilities.defaultEffort)
        assertTrue(capabilities.mandatory)
    }

    @Test
    fun explicitCatalogMetadataTakesPrecedenceOverInferredDefaults() {
        val model = NvidiaModelCapabilities.enrich(
            Model(
                id = "explicit",
                modelId = "z-ai/glm-5.3-flash",
                displayName = "Explicit GLM",
                source = ModelSource.REMOTE,
                contextWindow = 32_768,
                reasoning = false,
            ),
        )

        assertEquals(32_768, model.contextWindow)
        assertFalse(model.supportsReasoning)
        assertNull(model.reasoningCapabilities)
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
    fun glm53FlashFamilyKeepsImageAttachmentsEnabled() {
        listOf("z-ai/glm-5.3-flash", "z-ai/glm-5.3-flashx").forEach { modelId ->
            val model = NvidiaModelCapabilities.enrich(
                Model(
                    id = modelId,
                    modelId = modelId,
                    displayName = modelId,
                    source = ModelSource.REMOTE,
                    inputModalities = listOf(Model.TEXT_MODALITY),
                ),
            )
            assertTrue("$modelId should accept image input", model.supportsVision)
            assertTrue("$modelId should advertise attachments", model.attachment == true)
            assertTrue("$modelId should include image modality", Model.IMAGE_MODALITY in model.inputModalities)
        }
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
            "fastino/gliner2-pii",
            "nvidia/nemoguard-contentsafety",
            "nvidia/nemotron-nano-12b-v2-vl",
            "nvidia/riva-translate",
            "nvidia/llama-3.2-nv-embedqa-1b-v2",
            "nvidia/nvclip",
            "nvidia/nemotron-3.5-decision-8b",
            "snowflake/arctic-embed-l",
            "perplexity-ai/pplx-decider-v1.3",
        ).map { Model(id = it, modelId = it, displayName = it, source = ModelSource.REMOTE) }

        assertEquals(
            listOf(
                "nvidia/nemotron-3.5-super-120b-a12b",
                "nvidia/nemotron-nano-12b-v2-vl",
            ),
            NvidiaModelCapabilities.enrich(models).map { it.modelId },
        )
    }

    @Test
    fun supportedEndpointsGateExcludesNonChatCompletionsOnlyModels() {
        fun entry(json: String) = Json.parseToJsonElement(json).jsonObject

        assertTrue(NvidiaModelCapabilities.isChatCompletionsEntry(entry("""{"id":"plain"}""")))
        assertTrue(
            NvidiaModelCapabilities.isChatCompletionsEntry(
                entry("""{"supported_endpoints":["/v1/chat/completions"]}"""),
            ),
        )
        assertTrue(
            NvidiaModelCapabilities.isChatCompletionsEntry(
                entry("""{"supported_endpoints":[]}"""),
            ),
        )
        assertFalse(
            NvidiaModelCapabilities.isChatCompletionsEntry(
                entry("""{"supported_endpoints":["/v1/decisions","/v1/systemone"]}"""),
            ),
        )
    }

    @Test
    fun explicitReasoningAndVisionMetadataProduceUsableCapabilities() {
        val enriched = NvidiaModelCapabilities.enrich(
            Model(
                id = "kimi",
                modelId = "moonshotai/kimi-k3.1-pro",
                displayName = "Kimi K3.1 Pro",
                source = ModelSource.REMOTE,
                contextWindow = 1_048_576,
                inputModalities = listOf(Model.TEXT_MODALITY, Model.IMAGE_MODALITY),
                attachment = true,
                toolCall = true,
                reasoning = true,
                structuredOutput = true,
            ),
        )

        assertEquals(1_048_576, enriched.contextWindow)
        assertTrue(enriched.supportsVision)
        assertFalse(enriched.isKnownTextOnly)
        assertTrue(enriched.supportsTools)
        assertTrue(enriched.supportsReasoning)
        assertTrue(enriched.structuredOutput == true)
        val capabilities = requireNotNull(enriched.reasoningCapabilities)
        assertTrue(capabilities.canDisable)
        assertEquals(ReasoningEffort.DEFAULT, capabilities.defaultEffort)
    }

    @Test
    fun inferredReasoningFamiliesAlsoExposeDefaultReasoningControls() {
        val enriched = NvidiaModelCapabilities.enrich(
            Model(
                id = "laguna",
                modelId = "poolside/laguna-xs-2.1",
                displayName = "Laguna XS 2.1",
                source = ModelSource.REMOTE,
            ),
        )

        assertTrue(enriched.supportsReasoning)
        val capabilities = requireNotNull(enriched.reasoningCapabilities)
        assertTrue(capabilities.canDisable)
        assertEquals(ReasoningEffort.DEFAULT, capabilities.defaultEffort)
    }
}
