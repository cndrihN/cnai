package com.cndrih.cnai.data.provider

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.Base64
import com.cndrih.cnai.agent.model.provider.AgentHttpClient
import com.cndrih.cnai.agent.model.provider.ProviderUrls
import com.cndrih.cnai.data.model.Model
import com.cndrih.cnai.data.model.ModelReasoningCapabilities
import com.cndrih.cnai.data.model.ProviderSetting
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/** Results from live tests against the configured NVIDIA endpoint. Null means not verified. */
internal data class NvidiaModelCapabilityProbeResult(
    val supportsTools: Boolean? = null,
    val supportsImageInput: Boolean? = null,
    val reasoningField: String? = null,
) {
    fun applyTo(model: Model): Model {
        val modalities = model.inputModalities.toMutableList().ifEmpty {
            mutableListOf(Model.TEXT_MODALITY)
        }
        when (supportsImageInput) {
            true -> if (modalities.none { it.equals(Model.IMAGE_MODALITY, true) }) modalities += Model.IMAGE_MODALITY
            false -> modalities.removeAll { it.equals(Model.IMAGE_MODALITY, true) }
            null -> Unit
        }
        return model.copy(
            inputModalities = modalities.distinct().ifEmpty { listOf(Model.TEXT_MODALITY) },
            attachment = supportsImageInput ?: model.attachment,
            toolCall = supportsTools ?: model.toolCall,
            reasoning = if (reasoningField != null) true else model.reasoning,
            reasoningCapabilities = if (reasoningField != null) {
                model.reasoningCapabilities ?: ModelReasoningCapabilities(
                    defaultEnabled = true,
                    mandatory = model.reasoningRequestFormat == null,
                    canDisable = model.reasoningRequestFormat != null,
                )
            } else {
                model.reasoningCapabilities
            },
            reasoningField = reasoningField ?: model.reasoningField,
        )
    }

    fun summary(): String = buildList {
        supportsTools?.let { add("Function calling: " + if (it) "confirmed" else "not supported by this endpoint") }
        supportsImageInput?.let { add("Image input: " + if (it) "confirmed (red-square check)" else "not supported by this endpoint") }
        reasoningField?.let { add("Reasoning response field: $it") }
        if (isEmpty()) add("No capability was confirmed by the live probes. Keep the model-card values or edit them manually.")
    }.joinToString(" · ")
}

/**
 * Optional low-cost verification for the actual hosted endpoint. It does not execute a tool;
 * it only checks whether the model returns a function call. Image support requires the correct
 * identification of a known red square, not merely a successful HTTP response.
 */
internal object NvidiaModelCapabilityProbe {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun run(
        provider: ProviderSetting,
        model: Model,
        client: OkHttpClient = AgentHttpClient.client,
    ): NvidiaModelCapabilityProbeResult = withContext(Dispatchers.IO) {
        require(provider.apiKey.isNotBlank()) { "Add the NVIDIA API key before testing endpoint capabilities." }
        val baseUrl = model.normalizedBaseUrlOverride ?: provider.baseUrl
        val endpoint = ProviderUrls.openAiChatCompletionsUrl(baseUrl)
        val http = client.newBuilder()
            .callTimeout(35, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()

        NvidiaModelCapabilityProbeResult(
            supportsTools = probeToolCalling(http, endpoint, provider, model),
            supportsImageInput = probeImageInput(http, endpoint, provider, model),
            reasoningField = probeReasoning(http, endpoint, provider, model),
        )
    }

    /**
     * Tool-only live capability check for CI. Unlike [run], this avoids image and
     * reasoning probes so the emulator can verify every currently listed model.
     * Null means the endpoint did not conclusively classify the capability.
     */
    /**
     * Compatibility wrapper retained for callers which only need the tri-state result.
     */
    internal suspend fun probeToolCallingOnly(
        provider: ProviderSetting,
        model: Model,
        client: OkHttpClient = AgentHttpClient.client,
    ): Boolean? = probeToolCallingOnlyDetailed(provider, model, client).supportsTools

    /**
     * Returns a diagnostic alongside the tri-state result. HTTP, transport and malformed
     * responses must never be collapsed into an indistinguishable null during provider audits.
     */
    internal suspend fun probeToolCallingOnlyDetailed(
        provider: ProviderSetting,
        model: Model,
        client: OkHttpClient = AgentHttpClient.client,
    ): NvidiaToolCallingProbeResult = withContext(Dispatchers.IO) {
        require(provider.apiKey.isNotBlank()) { "Add the NVIDIA API key before testing endpoint capabilities." }
        val baseUrl = model.normalizedBaseUrlOverride ?: provider.baseUrl
        val endpoint = ProviderUrls.openAiChatCompletionsUrl(baseUrl)
        val http = client.newBuilder()
            .callTimeout(35, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
        probeToolCallingDetailed(http, endpoint, provider, model)
    }

    private fun probeToolCalling(
        client: OkHttpClient,
        endpoint: String,
        provider: ProviderSetting,
        model: Model,
    ): Boolean? = probeToolCallingDetailed(client, endpoint, provider, model).supportsTools

    private fun probeToolCallingDetailed(
        client: OkHttpClient,
        endpoint: String,
        provider: ProviderSetting,
        model: Model,
    ): NvidiaToolCallingProbeResult {
        val function = JSONObject()
            .put("name", "cnai_capability_probe")
            .put("description", "Return the exact nonce supplied by the user.")
            .put(
                "parameters",
                JSONObject()
                    .put("type", "object")
                    .put(
                        "properties",
                        JSONObject().put("nonce", JSONObject().put("type", "string")),
                    )
                    .put("required", JSONArray().put("nonce")),
            )
        val body = JSONObject()
            .put("model", model.modelId)
            .put("stream", false)
            .put(
                "messages",
                JSONArray()
                    .put(
                        JSONObject()
                            .put("role", "system")
                            .put("content", "Call cnai_capability_probe exactly once with nonce CNAI-7319. Do not answer in plain text."),
                    )
                    .put(
                        JSONObject()
                            .put("role", "user")
                            .put("content", "Invoke cnai_capability_probe with the nonce CNAI-7319 now."),
                    ),
            )
            .put("tools", JSONArray().put(JSONObject().put("type", "function").put("function", function)))
            // Named function choice is supported by NVIDIA NIM and forces the
            // exact test function rather than relying on the model to choose it.
            .put(
                "tool_choice",
                JSONObject()
                    .put("type", "function")
                    .put("function", JSONObject().put("name", "cnai_capability_probe")),
            )
        if (model.modelId.equals("z-ai/glm-5.3-flash", ignoreCase = true)) {
            body.put("reasoning_effort", "high")
            body.put("chat_template_kwargs", JSONObject().put("clear_thinking", true))
        }

        var response = execute(client, endpoint, provider, model, body)
        if (!response.successful && shouldRetryWithoutToolChoice(response.statusCode, response.errorBody)) {
            val compatibleBody = JSONObject(body.toString()).apply { remove("tool_choice") }
            response = execute(client, endpoint, provider, model, compatibleBody)
        }
        if (!response.successful) {
            return classifyToolCallingFailure(response.statusCode, response.errorBody, response.failureMessage)
        }
        val message = response.message
            ?: return NvidiaToolCallingProbeResult(
                supportsTools = null,
                diagnostic = "HTTP 200: response contained no choices[0].message object",
            )
        val calls = message.optJSONArray("tool_calls")
        if (calls == null || calls.length() == 0) {
            val refusal = message.optString("refusal").takeIf(String::isNotBlank)
            val content = messageText(message).take(240)
            return NvidiaToolCallingProbeResult(
                supportsTools = false,
                diagnostic = "HTTP 200: named tool_choice returned no tool_calls" +
                    (refusal?.let { "; refusal=$it" } ?: "") +
                    (content.takeIf(String::isNotBlank)?.let { "; content=$it" } ?: ""),
            )
        }
        val matched = toolProbeResult(calls).supportsTools == true
        return NvidiaToolCallingProbeResult(
            supportsTools = matched,
            diagnostic = if (matched) {
                "HTTP 200: returned cnai_capability_probe with the expected nonce"
            } else {
                "HTTP 200: returned tool_calls, but not the expected function/nonce: ${calls.toString().take(240)}"
            },
        )
    }

    internal fun shouldRetryWithoutToolChoice(statusCode: Int?, errorBody: String): Boolean {
        if (statusCode != 400) return false
        val text = errorBody.lowercase()
        return "tool_choice" in text &&
            listOf("unsupported", "not supported", "unknown parameter", "unrecognized parameter", "not allowed")
                .any(text::contains)
    }

    internal fun classifyToolCallingFailure(
        statusCode: Int?,
        errorBody: String,
        failureMessage: String? = null,
    ): NvidiaToolCallingProbeResult {
        val detail = errorBody.ifBlank { failureMessage.orEmpty() }
        if (statusCode == 404 && isFunctionNotFoundForAccount(detail)) {
            return NvidiaToolCallingProbeResult(
                supportsTools = null,
                diagnostic = "HTTP 404: NVIDIA reports that the hosted function is unavailable to this API account. Model-list visibility does not confirm chat invocation entitlement; check the NVIDIA account and hosted deployment access.",
            )
        }
        val unsupported = clearlyUnsupported(detail, "tool", "function")
        val http = statusCode?.let { "HTTP $it" } ?: "transport error"
        return NvidiaToolCallingProbeResult(
            supportsTools = false.takeIf { unsupported },
            diagnostic = "$http: ${safeProbeDetail(detail).ifBlank { "empty error response" }}",
        )
    }

    private fun isFunctionNotFoundForAccount(value: String): Boolean {
        val lower = value.lowercase()
        return "function" in lower && "not found" in lower && "for account" in lower
    }

    private fun safeProbeDetail(value: String): String {
        if (isFunctionNotFoundForAccount(value)) return "The hosted function is unavailable to this NVIDIA account."
        return value
            .replace(Regex("(?i)Bearer\\s+[^\\s,;]+"), "Bearer [redacted]")
            .replace(Regex("(?i)function\\s+['\"][^'\"]+['\"]"), "function '[redacted]'")
            .replace(Regex("(?i)for account\\s+['\"][^'\"]+['\"]"), "for account '[redacted]'")
            .replace(Regex("\\s+"), " ")
            .take(500)
    }

    internal fun toolProbeResult(calls: JSONArray): NvidiaModelCapabilityProbeResult {
        val matched = (0 until calls.length()).any { index ->
            val functionCall = calls.optJSONObject(index)?.optJSONObject("function") ?: return@any false
            if (functionCall.optString("name") != "cnai_capability_probe") return@any false
            val rawArguments = functionCall.opt("arguments") ?: return@any false
            val arguments = when (rawArguments) {
                is JSONObject -> rawArguments
                is String -> runCatching { JSONObject(rawArguments) }.getOrNull()
                else -> null
            } ?: return@any false
            arguments.optString("nonce") == "CNAI-7319"
        }
        return NvidiaModelCapabilityProbeResult(supportsTools = true.takeIf { matched })
    }

    private fun probeImageInput(
        client: OkHttpClient,
        endpoint: String,
        provider: ProviderSetting,
        model: Model,
    ): Boolean? {
        val imageData = makeRedSquareDataUrl()
        val content = JSONArray()
            .put(
                JSONObject()
                    .put("type", "text")
                    .put("text", "Look at this simple image. What color is the square in the center? Reply with the color only."),
            )
            .put(
                JSONObject()
                    .put("type", "image_url")
                    .put("image_url", JSONObject().put("url", imageData)),
            )
        val body = JSONObject()
            .put("model", model.modelId)
            .put("stream", false)
            .put("max_tokens", 24)
            .put(
                "messages",
                JSONArray().put(JSONObject().put("role", "user").put("content", content)),
            )
        val response = execute(client, endpoint, provider, model, body)
        if (!response.successful) {
            return false.takeIf { clearlyUnsupported(response.errorBody, "image", "vision", "multimodal") }
        }
        val answer = response.message?.let(::messageText).orEmpty().lowercase()
        return true.takeIf { "red" in answer || "scarlet" in answer || "crimson" in answer }
    }

    private fun probeReasoning(
        client: OkHttpClient,
        endpoint: String,
        provider: ProviderSetting,
        model: Model,
    ): String? {
        val body = JSONObject()
            .put("model", model.modelId)
            .put("stream", false)
            .put("max_tokens", 96)
            .put(
                "messages",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("content", "Solve 19 × 23. Give a brief reasoning trace and then the answer."),
                ),
            )
        when (model.reasoningRequestFormat) {
            Model.NVIDIA_GLM53_FLASH_REASONING_REQUEST_FORMAT -> {
                body.put("reasoning_effort", "high")
                body.put("chat_template_kwargs", JSONObject().put("clear_thinking", true))
            }
            NvidiaModelCapabilityDiscovery.NVIDIA_CHAT_TEMPLATE_THINKING -> {
                body.put("chat_template_kwargs", JSONObject().put("enable_thinking", true))
            }
            NvidiaModelCapabilityDiscovery.OPENAI_REASONING_EFFORT -> body.put("reasoning_effort", "high")
        }
        val response = execute(client, endpoint, provider, model, body)
        if (!response.successful) return null
        val message = response.message ?: return null
        for (field in Model.KNOWN_REASONING_FIELDS) {
            val value = message.opt(field)
            if (value != null && value != JSONObject.NULL && value.toString().isNotBlank()) return field
        }
        return null
    }

    internal data class NvidiaToolCallingProbeResult(
        val supportsTools: Boolean?,
        val diagnostic: String,
    )

    private data class ProbeResponse(
        val successful: Boolean,
        val statusCode: Int? = null,
        val message: JSONObject? = null,
        val errorBody: String = "",
        val failureMessage: String? = null,
    )

    private fun execute(
        client: OkHttpClient,
        endpoint: String,
        provider: ProviderSetting,
        model: Model,
        body: JSONObject,
    ): ProbeResponse {
        val requestBody = body.toString().toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url(endpoint)
            .header("Authorization", "Bearer ${provider.apiKey.trim()}")
            .header("Accept", "application/json")
            .apply {
                (provider.customHeaders + model.customHeaders).forEach { custom ->
                    if (custom.name.isNotBlank()) this.header(custom.name, custom.value)
                }
            }
            .post(requestBody)
            .build()
        return try {
            client.newCall(request).execute().use { response ->
                val raw = response.body.string()
                if (!response.isSuccessful) {
                    ProbeResponse(
                        successful = false,
                        statusCode = response.code,
                        errorBody = raw.take(4_000),
                    )
                } else {
                    val root = JSONObject(raw)
                    val message = root.optJSONArray("choices")
                        ?.optJSONObject(0)
                        ?.optJSONObject("message")
                    ProbeResponse(
                        successful = true,
                        statusCode = response.code,
                        message = message,
                    )
                }
            }
        } catch (failure: Exception) {
            ProbeResponse(
                successful = false,
                failureMessage = "${failure.javaClass.simpleName}: ${failure.message.orEmpty()}".take(500),
            )
        }
    }

    private fun messageText(message: JSONObject): String {
        val content = message.opt("content")
        if (content is String) return content
        if (content is JSONArray) {
            return (0 until content.length()).mapNotNull { index ->
                content.optJSONObject(index)?.optString("text")?.takeIf(String::isNotBlank)
            }.joinToString(" ")
        }
        return ""
    }

    private fun clearlyUnsupported(error: String, vararg markers: String): Boolean {
        val text = error.lowercase()
        val subject = markers.toList().ifEmpty { listOf("tool", "function") }
        return subject.any { it in text } &&
            listOf("not supported", "unsupported", "does not support", "not available").any { it in text }
    }

    private fun makeRedSquareDataUrl(): String {
        val bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        return try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.RED }
            canvas.drawRect(RectF(16f, 16f, 48f, 48f), paint)
            ByteArrayOutputStream().use { output ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
                "data:image/png;base64," + Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP)
            }
        } finally {
            bitmap.recycle()
        }
    }
}
