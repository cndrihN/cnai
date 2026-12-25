package com.cndrih.cnai.data.repository.catalog

import com.sun.net.httpserver.HttpServer
import com.cndrih.cnai.agent.auth.ProviderCredentialBinding
import com.cndrih.cnai.agent.runtime.AgentRunController
import com.cndrih.cnai.data.model.Model
import com.cndrih.cnai.data.model.OpenAiCompatibleProviderSetting
import com.cndrih.cnai.data.model.ProviderSourceTypes
import com.cndrih.cnai.data.provider.BuiltinProviders
import com.cndrih.cnai.data.provider.NvidiaModelMetadata
import java.net.InetSocketAddress
import java.util.Collections
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NvidiaRemoteModelCatalogHttpTest {
    @Test
    fun hostedNimCatalogDoesNotInventCapabilitiesMissingFromTheModelsResponse() = runBlocking {
        val apiKey = "nvidia-fixture-api-key"
        val requests = Collections.synchronizedList(mutableListOf<Pair<String?, String?>>())
        val body = """{"object":"list","data":[
          {"id":"nvidia/nemotron-3.5-super-120b-a12b","owned_by":"nvidia"},
          {"id":"qwen/qwen4-35b-a3b","owned_by":"qwen"},
          {"id":"nvidia/nemotron-nano-12b-v2-vl","owned_by":"nvidia"},
          {"id":"nvidia/tool-disabled-chat","owned_by":"nvidia","tool_call":false},
          {"id":"nvidia/gliner-pii","owned_by":"nvidia"},
          {"id":"nvidia/nemoguard-contentsafety","owned_by":"nvidia"},
          {"id":"nvidia/llama-3.2-nv-embedqa-1b-v2","owned_by":"nvidia"}
        ]}"""
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/models") { exchange ->
            requests += exchange.requestHeaders.getFirst("Authorization") to exchange.requestURI.rawPath
            val bytes = body.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
            exchange.close()
        }
        server.start()
        try {
            val provider = OpenAiCompatibleProviderSetting(
                id = BuiltinProviders.NVIDIA_ID,
                name = "NVIDIA",
                baseUrl = "http://127.0.0.1:${server.address.port}/v1",
                sourceType = ProviderSourceTypes.NVIDIA,
                apiKey = apiKey,
                isBuiltIn = true,
            )
            val result = RemoteModelFetcher.fetchCatalog(
                provider,
                OkHttpClient(),
                noOAuthCredentials(),
                nvidiaMetadataDiscoverer = { NvidiaModelMetadata() },
            ).getOrThrow()

            assertEquals(
                listOf(
                    "nvidia/nemotron-3.5-super-120b-a12b",
                    "qwen/qwen4-35b-a3b",
                    "nvidia/nemotron-nano-12b-v2-vl",
                    "nvidia/tool-disabled-chat",
                    "nvidia/nemoguard-contentsafety",
                ),
                result.models.map { it.modelId },
            )
            val nemotron = result.models[0]
            assertEquals("nvidia", nemotron.ownedBy)
            assertFalse(nemotron.supportsTools)
            assertTrue(nemotron.inputModalities.isEmpty())
            assertNull(nemotron.contextWindow)

            val qwen = result.models[1]
            assertFalse(qwen.supportsTools)
            assertFalse(qwen.supportsReasoning)
            assertTrue(qwen.inputModalities.isEmpty())
            assertNull(qwen.contextWindow)

            val vision = result.models[2]
            assertFalse(vision.supportsVision)
            assertTrue(vision.inputModalities.isEmpty())

            val toolsDisabled = result.models[3]
            assertEquals("nvidia/tool-disabled-chat", toolsDisabled.modelId)
            assertFalse(toolsDisabled.supportsTools)
            assertEquals(listOf("Bearer $apiKey" to "/v1/models"), requests)
            assertNull(result.accountBinding)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun hostedNvidiaMetadataFieldsAreDetectedAndNonChatEndpointsAreExcluded() = runBlocking {
        val body = """{"object":"list","data":[
          {"id":"moonshotai/kimi-k3.1-pro","owned_by":"moonshotai","context_window":1048576,
           "max_position_embeddings":2097152,"model_type":"vlm","supports_structured_output":true,"supports_thinking":true,"supports_tools":true},
          {"id":"qwen/qwen4-35b-a3b","owned_by":"qwen","context_window":1048576,
           "max_sequence_length":2097152,"model_type":"vlm","supports_structured_output":true,"supports_thinking":true,"supports_tools":true},
          {"id":"nvidia/nemotron-3.5-decision-8b","owned_by":"nvidia",
           "supported_endpoints":["/v1/decisions","/v1/systemone"]},
          {"id":"fastino/gliner2-pii","owned_by":"fastino"},
          {"id":"nvidia/nvclip","owned_by":"nvidia"},
          {"id":"nvidia/tool-disabled-chat","owned_by":"nvidia","supports_tools":false}
        ]}"""
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/models") { exchange ->
            val bytes = body.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
            exchange.close()
        }
        server.start()
        try {
            val provider = OpenAiCompatibleProviderSetting(
                id = BuiltinProviders.NVIDIA_ID,
                name = "NVIDIA",
                baseUrl = "http://127.0.0.1:${server.address.port}/v1",
                sourceType = ProviderSourceTypes.NVIDIA,
                apiKey = "nvidia-fixture-api-key",
                isBuiltIn = true,
            )
            val result = RemoteModelFetcher.fetchCatalog(
                provider,
                OkHttpClient(),
                noOAuthCredentials(),
                nvidiaMetadataDiscoverer = { NvidiaModelMetadata() },
            ).getOrThrow()

            assertEquals(
                listOf(
                    "moonshotai/kimi-k3.1-pro",
                    "qwen/qwen4-35b-a3b",
                    "nvidia/tool-disabled-chat",
                ),
                result.models.map { it.modelId },
            )

            val kimi = result.models[0]
            assertNull(kimi.contextWindow)
            assertEquals("NVIDIA hosted context: unknown", NvidiaModelMetadata().summary().substringBefore(" ·"))
            assertTrue(kimi.supportsVision)
            assertFalse(kimi.isKnownTextOnly)
            assertTrue(kimi.inputModalities.contains(Model.IMAGE_MODALITY))
            assertEquals(true, kimi.attachment)
            assertTrue(kimi.supportsTools)
            assertTrue(kimi.supportsReasoning)
            assertEquals(true, kimi.structuredOutput)
            assertEquals(true, kimi.reasoning)
            assertEquals(true, kimi.toolCall)

            val qwen = result.models[1]
            assertEquals(1_048_576, qwen.effectiveContextWindow)
            assertTrue(qwen.supportsVision)
            assertFalse(qwen.isKnownTextOnly)
            assertTrue(qwen.supportsReasoning)
            assertEquals(true, qwen.reasoning)

            val undecoratedGuard = result.models[2]
            assertEquals("nvidia/tool-disabled-chat", undecoratedGuard.modelId)
            assertFalse(undecoratedGuard.supportsTools)
            assertNull(undecoratedGuard.contextWindow)
        } finally {
            server.stop(0)
        }
    }

    private fun noOAuthCredentials() = object : RemoteModelFetcher.Credentials {
        override fun binding(providerId: String, authMode: String): ProviderCredentialBinding =
            error("API-key NVIDIA providers must not read OAuth bindings")
        override fun isCurrent(binding: ProviderCredentialBinding): Boolean =
            error("API-key NVIDIA providers must not read OAuth state")
        override fun accessToken(
            providerId: String,
            authMode: String,
            controller: AgentRunController,
            rejected: String?,
        ): String = error("API-key NVIDIA providers must not request OAuth tokens")
    }
}
