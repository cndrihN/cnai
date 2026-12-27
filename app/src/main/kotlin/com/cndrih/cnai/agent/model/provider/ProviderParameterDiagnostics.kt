package com.cndrih.cnai.agent.model.provider

import com.cndrih.cnai.R
import com.cndrih.cnai.core.AppStrings
import org.json.JSONObject

/** 有界的服务端参数诊断，不承载失败分类或重试策略。 */
internal object ProviderParameterDiagnostics {
    /** 只投影协议枚举和已知字段位置，服务端 message/description 可能回显请求内容。 */
    fun describe(error: JSONObject?): String? {
        if (error == null) return null
        val codes = listOf("status", "code", "type").map(error::optString)
            .filter { it in parameterErrorCodes }.distinct()
        val fields = linkedSetOf<String>()
        safeParameterPath(error.optString("param"))?.let(fields::add)
        val details = error.optJSONArray("details")
        for (index in 0 until (details?.length() ?: 0)) {
            val violations = details?.optJSONObject(index)?.optJSONArray("fieldViolations") ?: continue
            for (violation in 0 until violations.length()) {
                safeParameterPath(violations.optJSONObject(violation)?.optString("field").orEmpty())
                    ?.let(fields::add)
                if (fields.size >= 3) break
            }
            if (fields.size >= 3) break
        }
        val messageHint = safeMessageHint(error.optString("message").ifBlank { error.optString("detail") })
        val separator = AppStrings.get(R.string.provider_param_separator, "；")
        val fieldLabels = fields.take(3).map { "field $it" }
        return (codes.take(1) + fieldLabels + listOfNotNull(messageHint))
            .joinToString(separator).ifEmpty { null }
    }

    /** Never echo provider prose; expose only a small allowlist of standardized hints. */
    private fun safeMessageHint(message: String): String? {
        val value = message.lowercase()
        val rejected = listOf(
            "unsupported", "not supported", "unknown parameter", "unrecognized parameter",
            "invalid parameter", "not allowed", "not permitted", "unexpected parameter",
            "does not support", "is not available",
        ).any { value.contains(it) }
        if (!rejected) return null
        return when {
            "temperature" in value -> "provider rejected the temperature parameter"
            "tool_choice" in value || "function calling" in value || "tool calling" in value || "tools" in value ->
                "provider rejected tool calling or tool_choice"
            "max_completion_tokens" in value -> "provider rejected max_completion_tokens"
            "max_tokens" in value -> "provider rejected max_tokens"
            "reasoning_effort" in value || "chat_template_kwargs" in value || "thinking" in value ->
                "provider rejected the reasoning parameter"
            "image" in value || "vision" in value -> "provider rejected image input"
            "model" in value -> "provider rejected the configured model ID"
            else -> null
        }
    }
    private fun safeParameterPath(raw: String): String? {
        if (raw.length > 192 || !parameterPath.matches(raw)) return null
        val segments = raw.split('.')
        if (segments.first().substringBefore('[') !in requestParameterRoots) return null
        val customField = AppStrings.get(R.string.provider_param_custom_field, "<自定义字段>")
        return segments.joinToString(".") { segment ->
            if (segment.substringBefore('[') in publicParameterNames) segment else customField
        }
    }

    private val parameterErrorCodes = setOf(
        "INVALID_ARGUMENT", "FAILED_PRECONDITION", "invalid_request", "invalid_argument",
        "invalid_request_error", "unsupported_parameter", "model_not_found",
    )
    private val requestParameterRoots = setOf(
        "model", "input", "messages", "system_instruction", "tools", "tool_choice",
        "generation_config", "response_format", "stream", "stream_options", "store",
        "previous_interaction_id", "background", "safety_settings", "service_tier",
        "max_tokens", "max_completion_tokens", "max_output_tokens", "temperature", "top_p",
        "reasoning_effort", "reasoning", "chat_template_kwargs", "thinking", "thinking_budget",
        "enable_thinking", "frequency_penalty", "presence_penalty", "seed", "stop",
        "parallel_tool_calls", "n", "logprobs", "top_logprobs", "user",
    )
    private val publicParameterNames = requestParameterRoots + setOf(
        "content", "type", "role", "name", "description", "parameters", "properties", "items",
        "required", "additionalProperties", "oneOf", "anyOf", "allOf", "enum", "const", "format",
        "minimum", "maximum", "minItems", "maxItems", "minLength", "maxLength", "pattern",
        "thinking_level", "thinking_summaries", "clear_thinking", "reasoning_budget",
        "text", "data", "uri", "mime_type", "schema", "arguments", "result", "call_id", "signature",
    )
    private val parameterPath = Regex("[A-Za-z_][A-Za-z0-9_]*(?:\\[[0-9]{1,6}])?(?:\\.[A-Za-z_][A-Za-z0-9_]*(?:\\[[0-9]{1,6}])?)*")
}
