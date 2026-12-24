package com.cndrih.cnai.agent.model.provider.openai

import com.cndrih.cnai.R
import com.cndrih.cnai.agent.model.AgentMessage
import com.cndrih.cnai.agent.model.AgentToolDefinition
import com.cndrih.cnai.agent.model.ProviderReplayOrigin
import com.cndrih.cnai.agent.model.provider.AgentHttpClient
import com.cndrih.cnai.agent.model.provider.AgentModelClient
import com.cndrih.cnai.agent.model.provider.AgentModelFailure
import com.cndrih.cnai.agent.model.provider.AgentProviderClient
import com.cndrih.cnai.agent.model.provider.AuthorizedProviderHttp
import com.cndrih.cnai.agent.model.provider.EndpointKind
import com.cndrih.cnai.agent.model.provider.ProtocolCompat
import com.cndrih.cnai.agent.model.provider.ProviderCapabilities
import com.cndrih.cnai.agent.model.provider.ProviderEvent
import com.cndrih.cnai.agent.model.provider.ProviderRequest
import com.cndrih.cnai.agent.model.provider.ProviderRequestHeaders
import com.cndrih.cnai.agent.model.provider.ProviderRequestPurpose
import com.cndrih.cnai.agent.model.provider.ProviderResponse
import com.cndrih.cnai.agent.model.provider.ProviderUrls
import com.cndrih.cnai.agent.runtime.AgentRunController
import com.cndrih.cnai.core.AppStrings
import com.cndrih.cnai.data.model.OpenAiEndpointMode
import java.io.InputStream
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

internal object OpenAiResponsesProvider : AgentProviderClient {
    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

    override val id: String = "openai_responses"

    override val capabilities = ProviderCapabilities(
        endpoint = EndpointKind.RESPONSES,
        toolResultImages = true,
    )

    override fun complete(
        request: ProviderRequest,
        runController: AgentRunController,
        onEvent: (ProviderEvent) -> Unit,
    ): ProviderResponse {
        val config = request.effectiveConfig
        val httpRequest = buildHttpRequest(request)
        runController.throwIfCancelled()
        onEvent(ProviderEvent.RequestStarted)
        return AuthorizedProviderHttp.execute(
            client = AgentHttpClient.modelClient(request.purpose),
            providerId = config.providerId,
            authMode = config.authMode,
            request = httpRequest,
            controller = runController,
        ) { response ->
            onEvent(ProviderEvent.ResponseHeaders(response.code))
            if (!response.isSuccessful) {
                throw AgentModelFailure.http(response.code, response.peekBody(16_384).string())
            }
            val assistant = readStreamingResponse(
                stream = response.body.byteStream(),
                runController = runController,
                onEvent = onEvent,
                origin = ProtocolCompat.replayOrigin(EndpointKind.RESPONSES, config),
            )
            onEvent(ProviderEvent.Completed(assistant.rawStopReason.ifBlank { null }))
            ProviderResponse(assistant)
        }
    }

    internal fun buildHttpRequest(request: ProviderRequest): Request {
        val config = request.effectiveConfig
        require(config.openAiEndpointMode == OpenAiEndpointMode.RESPONSES) {
            AppStrings.get(R.string.provider_err_not_responses_api, "当前 Provider 未配置为 Responses API")
        }
        val body = buildRequestJson(
            config = config,
            messages = request.messages,
            tools = request.effectiveTools,
            purpose = request.purpose,
            sessionId = request.sessionId,
            toolResultImages = request.toolResultImages,
        )
            .toString()
            .toRequestBody(JSON_MEDIA_TYPE)
        val headers = Headers.Builder()
            .add("Content-Type", "application/json; charset=utf-8")
            .add("Accept", "text/event-stream")
            .apply {
                if (config.apiKey.isNotBlank()) add("Authorization", "Bearer ${config.apiKey}")
            }
            .also {
                ProviderRequestHeaders.mergeInto(
                    it, config.baseUrl, config.customHeaders, request.sessionId, config.authMode, config.model,
                )
            }
            .build()
        return Request.Builder()
            .url(ProviderUrls.openAiResponsesUrl(config.baseUrl))
            .headers(headers)
            .post(body)
            .build()
    }

    internal fun buildRequestJson(
        config: AgentModelClient.ModelConfig,
        messages: List<AgentMessage>,
        tools: List<AgentToolDefinition> = emptyList(),
        purpose: ProviderRequestPurpose = ProviderRequestPurpose.CHAT,
        sessionId: String = "",
        toolResultImages: Map<String, List<AgentModelClient.ModelImage>> = emptyMap(),
    ): JSONObject = ResponsesRequestBuilder.build(
        config = config,
        messages = messages,
        tools = tools,
        purpose = purpose,
        sessionId = sessionId,
        toolResultImages = toolResultImages,
    )

    internal fun readStreamingResponse(
        stream: InputStream?,
        runController: AgentRunController,
        onEvent: (ProviderEvent) -> Unit,
        origin: ProviderReplayOrigin = ProviderReplayOrigin.of(EndpointKind.RESPONSES),
    ): AgentMessage.Assistant = OpenAiResponsesStream.read(
        stream = stream,
        runController = runController,
        origin = origin,
        onEvent = onEvent,
    )
}
