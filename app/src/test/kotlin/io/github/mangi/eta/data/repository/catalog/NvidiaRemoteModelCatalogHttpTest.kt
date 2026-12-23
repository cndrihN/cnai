package io.github.mangi.eta.data.repository.catalog

import com.sun.net.httpserver.HttpServer
import io.github.mangi.eta.agent.auth.ProviderCredentialBinding
import io.github.mangi.eta.agent.model.provider.AgentRunController
import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.data.model.OpenAiCompatibleProviderSetting
import io.github.mangi.eta.data.model.ProviderAuthModes
import io.github.mangi.eta.data.model.ProviderSourceTypes
import io.github.mangi.eta.data.provider.BuiltinProviders
import java.net.InetSocketAddress
import java.util.Collections
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NvidiaRemoteModelCatalogHttpTest {
    @Test
    fun builtInProviderFetchesHostedNimCatalogWithApiKeyAndEnrichesSelectableChatModels() = runBlocking {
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
            val noOAuth = object : RemoteModelFetcher.Credentials {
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
            val result = RemoteModelFetcher.fetchCatalog(provider, OkHttpClient(), noOAuth).getOrThrow()

            assertEquals(
                listOf(
                    "nvidia/nemotron-3.5-super-120b-a12b",
                    "qwen/qwen4-35b-a3b",
                    "nvidia/nemotron-nano-12b-v2-vl",
                    "nvidia/tool-disabled-chat",
                ),
                result.models.map { it.modelId },
            )
            val nemotron = result.models[0]
            assertEquals("nvidia", nemotron.ownedBy)
            assertTrue(nemotron.supportsTools)
            assertEquals(listOf(Model.TEXT_MODALITY), nemotron.inputModalities)

            val qwen = result.models[1]
            assertTrue(qwen.supportsTools)
            assertTrue(qwen.supportsReasoning)
            assertTrue(requireNotNull(qwen.reasoningCapabilities).canDisable)

            val vision = result.models[2]
            assertTrue(vision.supportsVision)
            assertTrue(vision.inputModalities.contains(Model.IMAGE_MODALITY))

            assertFalse(result.models[3].supportsTools)
            assertEquals(listOf("Bearer $apiKey" to "/v1/models"), requests)
            assertNull(result.accountBinding)
        } finally {
            server.stop(0)
        }
    }
}
