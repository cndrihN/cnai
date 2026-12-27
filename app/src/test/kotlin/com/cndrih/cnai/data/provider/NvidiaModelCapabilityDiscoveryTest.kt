package com.cndrih.cnai.data.provider

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertFalse
import org.json.JSONObject
import com.cndrih.cnai.agent.model.provider.ProviderParameterDiagnostics
import com.cndrih.cnai.data.model.CapabilityEvidence
import com.cndrih.cnai.data.model.Model
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NvidiaModelCapabilityDiscoveryTest {
    @Test
    fun buildPageParserReadsHostedContextModalitiesAndCapabilities() {
        val metadata = NvidiaModelCapabilityDiscovery.parseBuildPageHtml(
            """
            <html><body>
              <h2>Specifications</h2>
              <div>Context Length</div><div>262K</div>
              <div>Input Modalities</div><div>Text, Image, Video</div>
              <div>Output Modalities</div><div>Text</div>
              <pre>{"reasoning_content":"the private reasoning stream"}</pre>
              <pre>extra_body={"chat_template_kwargs":{"enable_thinking":true}}</pre>
              <h3>Capabilities</h3>
              <div>Function Calling</div><div>Supported</div>
              <div>Temperature</div><div>Supported</div>
              <div>Structured Output</div><div>Supported</div>
              <div>Reasoning</div><div>Supported</div>
            </body></html>
            """.trimIndent(),
        )

        assertEquals(262_000, metadata.contextWindow)
        assertEquals(listOf("text", "image", "video"), metadata.inputModalities)
        assertEquals(listOf("text"), metadata.outputModalities)
        assertEquals("reasoning_content", metadata.reasoningField)
        assertEquals(NvidiaModelCapabilityDiscovery.NVIDIA_CHAT_TEMPLATE_THINKING, metadata.reasoningRequestFormat)
        assertEquals(true, metadata.toolCall)
        assertEquals(true, metadata.supportsTemperature)
        assertEquals(true, metadata.reasoning)
        assertEquals(true, metadata.structuredOutput)
    }

    @Test
    fun buildPageParserReadsHydratedJsonAndDoesNotTreatReasoningFlagAsResponseField() {
        val metadata = NvidiaModelCapabilityDiscovery.parseBuildPageHtml(
            """
            <html><body>
              <script id="__NEXT_DATA__" type="application/json">
                {
                  "context_length": "128K",
                  "input_modalities": ["text", "audio"],
                  "output_modalities": ["text", "audio"],
                  "function_calling": true,
                  "temperature": false,
                  "reasoning": false,
                  "structured_output": false,
                  "reasoning_effort": "high"
                }
              </script>
            </body></html>
            """.trimIndent(),
        )

        assertEquals(128_000, metadata.contextWindow)
        assertEquals(listOf("text", "audio"), metadata.inputModalities)
        assertEquals(listOf("text", "audio"), metadata.outputModalities)
        assertEquals(true, metadata.toolCall)
        assertEquals(false, metadata.supportsTemperature)
        assertEquals(false, metadata.reasoning)
        assertEquals(false, metadata.structuredOutput)
        assertNull(metadata.reasoningField)
        assertEquals(NvidiaModelCapabilityDiscovery.OPENAI_REASONING_EFFORT, metadata.reasoningRequestFormat)
    }

    @Test
    fun glm53FlashUsesDocumentedClearThinkingAndReasoningEffort() {
        val metadata = NvidiaModelCapabilityDiscovery.parseBuildPageHtml(
            """
            <html><body>
              <pre>{"reasoning_effort":"max","chat_template_kwargs":{"clear_thinking":true}}</pre>
              <div>Function Calling</div><div>Supported</div>
              <div>Reasoning</div><div>Supported</div>
            </body></html>
            """.trimIndent(),
        )
        assertEquals(Model.NVIDIA_GLM53_FLASH_REASONING_REQUEST_FORMAT, metadata.reasoningRequestFormat)
    }

    @Test
    fun modelCardParserSeparatesUpstreamMaximumFromHostedDeploymentLimit() {
        val card = NvidiaModelCapabilityDiscovery.parseModelCardHtml(
            """
            <html><body>
              <div>Context Length</div><div>Up to 1M tokens</div>
              <div>Input Types: Text, Image, Video</div>
              <div>Temperature</div><div>Not Supported</div>
              <div>Reasoning Mode</div><div>Supported</div>
            </body></html>
            """.trimIndent(),
        )
        val build = NvidiaModelCapabilityDiscovery.parseBuildPageHtml(
            "<div>Context Length 262K</div><div>Input Modalities Text, Image, Video</div>",
        )
        assertNull(card.contextWindow)
        assertEquals(1_000_000, card.upstreamContextWindow)
        assertEquals(false, card.supportsTemperature)
        assertTrue(card.provenance.containsKey("upstreamContextWindow"))
        assertEquals(262_000, build.contextWindow)
        val combined = build.copy(
            upstreamContextWindow = card.upstreamContextWindow,
            contextSource = "NVIDIA Build hosted limit",
        )
        assertTrue(combined.summary().contains("262K hosted context"))
        assertTrue(combined.summary().contains("1M upstream"))
    }

    @Test
    fun buildPageParserKeepsExplicitUnsupportedCapabilities() {
        val metadata = NvidiaModelCapabilityDiscovery.parseBuildPageHtml(
            "<div>Context Length 128K</div><div>Input Modalities Text</div>" +
                "<div>Function Calling Not Supported</div><div>Reasoning Not Available</div>",
        )

        assertEquals(128_000, metadata.contextWindow)
        assertEquals(false, metadata.toolCall)
        assertEquals(false, metadata.reasoning)
        assertNull(metadata.structuredOutput)
    }

    @Test
    fun huggingFaceConfigUsesTextConfigAndVisionAndVideoMarkers() {
        val metadata = NvidiaModelCapabilityDiscovery.parseHuggingFaceConfigJson(
            """
            {
              "model_type":"qwen4_moe",
              "text_config":{"max_position_embeddings":1048576},
              "vision_config":{"model_type":"vision"},
              "video_token_id":248057
            }
            """.trimIndent(),
        )

        assertNull(metadata.contextWindow)
        assertEquals(1_048_576, metadata.upstreamContextWindow)
        assertEquals(listOf("image", "video", "text"), metadata.inputModalities)
        assertEquals("Hugging Face config.json (upstream maximum)", metadata.contextSource)
    }

    @Test
    fun huggingFaceConfigDetectsAudioInputAndGeneratedAudioSeparately() {
        val metadata = NvidiaModelCapabilityDiscovery.parseHuggingFaceConfigJson(
            """
            {
              "model_type":"audio_language_model",
              "audio_config":{"num_mel_bins":80},
              "talker_config":{"hidden_size":2048},
              "max_position_embeddings":65536
            }
            """.trimIndent(),
        )

        assertEquals(listOf("audio", "text"), metadata.inputModalities)
        assertEquals(listOf("audio", "text"), metadata.outputModalities)
        assertEquals(65_536, metadata.upstreamContextWindow)
    }

    @Test
    fun refreshDiscoveryAutomaticallyEnrichesGenericNvidiaNamespacesAndSkipsStoredChoices() = runBlocking {
        val newModel = Model(id = "new", modelId = "acme/new-chat-model", displayName = "New model")
        val alreadyConfigured = Model(
            id = "configured",
            modelId = "acme/configured-chat-model",
            displayName = "Configured model",
        )
        val stored = alreadyConfigured.copy(toolCall = false)
        val discoveredIds = mutableListOf<String>()

        val enriched = NvidiaModelCapabilityDiscovery.enrichRemoteModels(
            models = listOf(newModel, alreadyConfigured),
            previouslyStored = listOf(stored),
            discoverer = { modelId ->
                discoveredIds += modelId
                NvidiaModelMetadata(
                    contextWindow = 128_000,
                    toolCall = true,
                    sourceUrl = NvidiaModelCapabilityDiscovery.buildPageUrl(modelId),
                )
            },
        )

        assertEquals(listOf("acme/new-chat-model"), discoveredIds)
        assertEquals(128_000, enriched.first().contextWindow)
        assertEquals(true, enriched.first().toolCall)
        assertTrue(enriched.first().capabilitySourceUrl?.contains("build.nvidia.com") == true)
    }

    @Test
    fun discoverySupportsAnySafeNamespaceModelIdWithoutBundledAllowlist() = runBlocking {
        val stored = Model(
            id = "existing",
            modelId = "brand-new-vendor/future-model",
            displayName = "Future model",
            toolCall = false,
            contextWindowOverride = 64_000,
        )
        val discoveredIds = mutableListOf<String>()
        val refreshed = NvidiaModelCapabilityDiscovery.refreshRemoteModels(
            models = listOf(stored),
            previouslyStored = listOf(stored),
            discoverer = { id ->
                discoveredIds += id
                NvidiaModelMetadata(
                    contextWindow = null,
                    upstreamContextWindow = 512_000,
                    toolCall = true,
                    sourceUrl = NvidiaModelCapabilityDiscovery.buildPageUrl(id),
                    provenance = mapOf(
                        "upstreamContextWindow" to CapabilityEvidence("Hugging Face", "https://huggingface.co/vendor/model", 12L),
                        "toolCall" to CapabilityEvidence("NVIDIA Build", "https://build.nvidia.com/vendor/model/build", 13L),
                    ),
                )
            },
        )

        assertEquals(listOf(stored.modelId), discoveredIds)
        assertNull(refreshed.single().contextWindow)
        assertEquals(512_000, refreshed.single().upstreamContextWindow)
        assertEquals(64_000, refreshed.single().contextWindowOverride)
        assertEquals(true, refreshed.single().toolCall)
        assertEquals("Hugging Face", refreshed.single().capabilityProvenance["upstreamContextWindow"]?.source)
        assertEquals("NVIDIA Build", refreshed.single().capabilityProvenance["toolCall"]?.source)
    }

    @Test
    fun buildPageUrlSupportsDifferentNvidiaModelNamespacesWithoutFamilyAllowlisting() {
        assertEquals(
            "https://build.nvidia.com/meta/llama-3.3-70b-instruct/build",
            NvidiaModelCapabilityDiscovery.buildPageUrl("meta/llama-3.3-70b-instruct"),
        )
        assertEquals(
            "https://build.nvidia.com/deepseek-ai/deepseek-r1/build",
            NvidiaModelCapabilityDiscovery.buildPageUrl("deepseek-ai/deepseek-r1"),
        )
        assertEquals(
            "https://build.nvidia.com/mistralai/mistral-large-3/build",
            NvidiaModelCapabilityDiscovery.buildPageUrl("mistralai/mistral-large-3"),
        )
    }

    @Test
    fun reportsTemperatureAndToolCallingRejectionsWithoutEchoingProviderText() {
        val temperature = ProviderParameterDiagnostics.describe(
            JSONObject("""{"code":"invalid_request_error","param":"temperature","message":"Unsupported parameter 'temperature'; key=sk-super-secret-token-value"}"""),
        )
        assertNotNull(temperature)
        assertTrue(temperature!!.contains("temperature"))
        assertTrue(temperature.contains("provider rejected the temperature parameter"))
        assertFalse(temperature.contains("sk-super-secret-token-value"))

        val tools = ProviderParameterDiagnostics.describe(
            JSONObject("""{"message":"Function calling is not supported for this model"}"""),
        )
        assertNotNull(tools)
        assertTrue(tools!!.contains("provider rejected tool calling or tool_choice"))
    }

    @Test
    fun ignoresUnclassifiedProviderMessages() {
        assertNull(
            ProviderParameterDiagnostics.describe(
                JSONObject("""{"message":"Temporary backend maintenance"}"""),
            ),
        )
    }

    @Test
    fun modelIdMustNotEscapeTheNvidiaBuildPath() {
        assertEquals(
            "https://build.nvidia.com/qwen/qwen4-35b-a3b/build",
            NvidiaModelCapabilityDiscovery.buildPageUrl("qwen/Qwen4-35B-A3B"),
        )
   
 
     assertNull(NvidiaModelCapabilityDiscovery.buildPageUrl("../qwen/model"))
        assertNull(NvidiaModelCapabilityDiscovery.buildPageUrl("model-without-namespace"))
    }
}
