package com.cndrih.cnai.agent.model.provider

import com.cndrih.cnai.data.model.Model
import com.cndrih.cnai.data.model.ProviderSourceTypes
import com.cndrih.cnai.data.model.ReasoningEffort
import kotlin.math.max
import org.json.JSONObject

/**
 * 基于 [ProtocolCompat] 声明式方言描述符的推理参数编码器。
 *
 * 本层不包含任何厂商名称分支，仅根据协议兼容描述将已校验的 [ReasoningEffort] 编码到目标 JSON 请求体。
 */
internal object ProviderReasoning {
    fun applyOpenAiCompatibleRequest(
        request: JSONObject,
        config: AgentModelClient.ModelConfig,
    ) {
        val effort = validatedEffort(config)
        val compat = ProtocolCompat.openAiChat(config)
        val isGlm53Flash = ProtocolCompat.sourceType(config) == ProviderSourceTypes.NVIDIA &&
            config.reasoningRequestFormat == Model.NVIDIA_GLM53_FLASH_REASONING_REQUEST_FORMAT
        val hasDocumentedNvidiaControl = ProtocolCompat.sourceType(config) != ProviderSourceTypes.NVIDIA ||
            config.reasoningRequestFormat in Model.KNOWN_NVIDIA_REASONING_REQUEST_FORMATS
        if (
            config.reasoningCapabilities == null &&
            !hasDocumentedNvidiaControl &&
            !compat.supportsLegacyReasoningFallback
        ) {
            return
        }
        if (isGlm53Flash) {
            // NVIDIA documents clear_thinking=true for GLM-5.3-Flash chat.
            // Its supported reasoning_effort values are low/high/max; Default maps to max.
            val templateOptions = request.optJSONObject("chat_template_kwargs") ?: JSONObject()
            templateOptions.put("clear_thinking", true)
            request.put("chat_template_kwargs", templateOptions)
            request.remove("enable_thinking")
            val wireEffort = when (effort) {
                ReasoningEffort.DEFAULT -> config.reasoningCapabilities?.defaultEffort
                    ?.takeIf { it == ReasoningEffort.LOW || it == ReasoningEffort.HIGH || it == ReasoningEffort.MAX }
                    ?.wireValue ?: "max"
                ReasoningEffort.LOW, ReasoningEffort.HIGH, ReasoningEffort.MAX -> effort.wireValue
                else -> unsupportedEffort("NVIDIA NIM GLM-5.3-Flash", effort)
            }
            request.put("reasoning_effort", wireEffort)
            return
        }
        if (effort == ReasoningEffort.DEFAULT) {
            if (compat.thinkingFormat == OpenAiChatThinkingFormat.NVIDIA_CHAT_TEMPLATE_TOGGLE) {
                val options = request.optJSONObject("chat_template_kwargs") ?: JSONObject()
                options.put(
                    "enable_thinking",
                    config.reasoningCapabilities?.defaultEnabled != false,
                )
                request.put("chat_template_kwargs", options)
            }
            if (compat.keepAllOnDefault && !request.has("thinking")) {
                request.put("thinking", JSONObject().put("type", "enabled").put("keep", "all"))
            }
            return
        }
        if (compat.clearIncompatibleBudgetField) {
            request.remove("thinking_budget")
        }
        when (compat.thinkingFormat) {
            OpenAiChatThinkingFormat.OPENAI_EFFORT -> {
                val wireValue = if (effort == ReasoningEffort.OFF) {
                    "none"
                } else {
                    resolveMappedEffort(compat.dialectLabel, compat.effortMap, effort).wireValue
                }
                request.put("reasoning_effort", wireValue)
            }

            OpenAiChatThinkingFormat.OPENROUTER_OBJECT -> {
                val wireValue = if (effort == ReasoningEffort.OFF) {
                    "none"
                } else {
                    resolveMappedEffort(compat.dialectLabel, compat.effortMap, effort).wireValue
                }
                val reasoning = request.optJSONObject("reasoning") ?: JSONObject()
                reasoning.put("effort", wireValue)
                request.put("reasoning", reasoning)
            }

            OpenAiChatThinkingFormat.THINKING_TOGGLE -> {
                if (effort == ReasoningEffort.OFF) {
                    applyThinkingToggle(request, enabled = false, keepAll = false)
                    request.remove("reasoning_effort")
                } else {
                    val mapped = resolveMappedEffort(compat.dialectLabel, compat.effortMap, effort)
                    applyThinkingToggle(request, enabled = true, keepAll = compat.keepAllThinking)
                    request.put("reasoning_effort", mapped.wireValue)
                }
            }

            OpenAiChatThinkingFormat.ZHIPU_THINKING -> {
                if (effort == ReasoningEffort.OFF) {
                    applyThinkingToggle(request, enabled = false, keepAll = false)
                } else {
                    val mapped = resolveMappedEffort(compat.dialectLabel, compat.effortMap, effort)
                    request.put(
                        "thinking",
                        JSONObject()
                            .put("type", "enabled")
                            .put("clear_thinking", false),
                    )
                    request.put("reasoning_effort", mapped.wireValue)
                }
            }

            OpenAiChatThinkingFormat.QWEN_BUDGET -> applyQwenBudget(request, config, compat.dialectLabel, effort)
            OpenAiChatThinkingFormat.NVIDIA_CHAT_TEMPLATE_TOGGLE -> {
                val options = request.optJSONObject("chat_template_kwargs") ?: JSONObject()
                // The selected user setting must override any stale or conflicting custom-body value.
                options.put("enable_thinking", effort != ReasoningEffort.OFF)
                request.put("chat_template_kwargs", options)
                request.remove("reasoning_effort")
                request.remove("reasoning")
            }
            OpenAiChatThinkingFormat.SILICONFLOW_BUDGET -> applySiliconFlowBudget(request, config, effort)
            OpenAiChatThinkingFormat.UNSUPPORTED -> unsupportedEffort(compat.dialectLabel, effort)
        }
    }

    fun applyResponsesRequest(
        request: JSONObject,
        config: AgentModelClient.ModelConfig,
    ) {
        if (config.reasoningCapabilities == null) return
        val effort = validatedEffort(config)
        val compat = ProtocolCompat.openAiResponses(config)
        when (compat.thinkingFormat) {
            OpenAiResponsesThinkingFormat.OPENAI_REASONING -> request.put(
                "reasoning",
                JSONObject().apply {
                    if (effort == ReasoningEffort.OFF) {
                        put("effort", "none")
                    } else {
                        put("summary", "auto")
                        if (effort != ReasoningEffort.DEFAULT) {
                            put("effort", resolveMappedEffort(compat.dialectLabel, compat.effortMap, effort).wireValue)
                        }
                    }
                },
            )

            OpenAiResponsesThinkingFormat.THINKING_TOGGLE_AND_REASONING -> when (effort) {
                ReasoningEffort.DEFAULT -> return
                ReasoningEffort.OFF -> applyThinkingToggle(request, enabled = false, keepAll = false)
                else -> {
                    val mapped = resolveMappedEffort(compat.dialectLabel, compat.effortMap, effort)
                    applyThinkingToggle(request, enabled = true, keepAll = false)
                    request.put("reasoning", JSONObject().put("effort", mapped.wireValue))
                }
            }

            OpenAiResponsesThinkingFormat.REASONING_WITHOUT_SUMMARY -> when (effort) {
                ReasoningEffort.DEFAULT -> return
                ReasoningEffort.OFF -> applyThinkingToggle(request, enabled = false, keepAll = false)
                else -> {
                    val mapped = resolveMappedEffort(compat.dialectLabel, compat.effortMap, effort)
                    request.put("reasoning", JSONObject().put("effort", mapped.wireValue))
                }
            }

            OpenAiResponsesThinkingFormat.THINKING_TOGGLE_ONLY -> when (effort) {
                ReasoningEffort.DEFAULT -> return
                ReasoningEffort.OFF -> applyThinkingToggle(request, enabled = false, keepAll = false)
                else -> unsupportedEffort(compat.dialectLabel, effort)
            }
        }
    }

    fun applyAnthropicRequest(
        request: JSONObject,
        config: AgentModelClient.ModelConfig,
    ) {
        val effort = validatedEffort(config)
        if (effort == ReasoningEffort.DEFAULT) return
        if (effort == ReasoningEffort.OFF) {
            request.put("thinking", JSONObject().put("type", "disabled"))
            request.optJSONObject("output_config")?.let { outputConfig ->
                outputConfig.remove("effort")
                if (outputConfig.length() == 0) request.remove("output_config")
            }
            return
        }
        require(effort != ReasoningEffort.MINIMAL) {
            "Anthropic 不支持 Minimal thinking effort"
        }
        val compat = ProtocolCompat.anthropic(config)
        val thinking = when (compat.thinkingMode) {
            AnthropicThinkingMode.ENABLED -> JSONObject().put("type", "enabled")
            AnthropicThinkingMode.ADAPTIVE -> JSONObject()
                .put("type", "adaptive")
                .apply {
                    if (compat.supportsThinkingDisplaySummarized) {
                        put("display", "summarized")
                    }
                }
        }
        request.put("thinking", thinking)
        val outputConfig = request.optJSONObject("output_config") ?: JSONObject()
        outputConfig.put("effort", effort.wireValue)
        request.put("output_config", outputConfig)
        val minMaxTokens = if (effort == ReasoningEffort.XHIGH || effort == ReasoningEffort.MAX) {
            compat.largeReasoningMaxTokens
        } else {
            compat.reasoningMinMaxTokens
        }
        val targetFloor = compat.maxOutputTokensCeiling?.let { minMaxTokens.coerceAtMost(it) } ?: minMaxTokens
        request.put("max_tokens", max(request.optInt("max_tokens", 0), targetFloor))
    }

    private fun applyQwenBudget(
        request: JSONObject,
        config: AgentModelClient.ModelConfig,
        dialectLabel: String,
        effort: ReasoningEffort,
    ) {
        if (effort == ReasoningEffort.OFF) {
            request.put("enable_thinking", false)
            request.remove("thinking_budget")
            return
        }
        val requestedBudget = when (effort) {
            ReasoningEffort.MINIMAL -> unsupportedEffort(dialectLabel, effort)
            ReasoningEffort.LOW -> 4_096
            ReasoningEffort.MEDIUM -> 16_384
            ReasoningEffort.HIGH -> 32_768
            ReasoningEffort.XHIGH -> 65_536
            ReasoningEffort.MAX -> config.reasoningCapabilities?.maxBudgetTokens ?: 65_536
            ReasoningEffort.OFF,
            ReasoningEffort.DEFAULT -> return
        }
        request.put("enable_thinking", true)
        request.put("thinking_budget", clampBudgetToCompletionLimit(request, requestedBudget))
    }

    private fun clampBudgetToCompletionLimit(request: JSONObject, requestedBudget: Int): Int {
        val completionLimit = when {
            request.has("max_completion_tokens") && !request.isNull("max_completion_tokens") ->
                request.optInt("max_completion_tokens", requestedBudget)
            request.has("max_tokens") && !request.isNull("max_tokens") ->
                request.optInt("max_tokens", requestedBudget)
            else -> return requestedBudget
        }
        if (completionLimit <= 0) return requestedBudget
        val answerReserve = max(2_048, completionLimit / 8)
        return requestedBudget.coerceAtMost((completionLimit - answerReserve).coerceAtLeast(1))
    }

    private fun applySiliconFlowBudget(
        request: JSONObject,
        config: AgentModelClient.ModelConfig,
        effort: ReasoningEffort,
    ) {
        if (effort == ReasoningEffort.OFF) {
            request.put("enable_thinking", false)
            request.remove("thinking_budget")
            return
        }
        val budget = when (effort) {
            ReasoningEffort.MINIMAL -> 128
            ReasoningEffort.LOW -> 1_024
            ReasoningEffort.MEDIUM -> 4_096
            ReasoningEffort.HIGH -> 8_192
            ReasoningEffort.XHIGH -> 16_384
            ReasoningEffort.MAX -> 32_768
            ReasoningEffort.OFF,
            ReasoningEffort.DEFAULT -> return
        }.coerceAtMost(config.reasoningCapabilities?.maxBudgetTokens ?: 32_768)
        if (config.reasoningCapabilities?.canDisable == true) {
            request.put("enable_thinking", true)
        }
        request.put("thinking_budget", budget)
    }

    private fun resolveMappedEffort(
        dialectLabel: String,
        effortMap: Map<ReasoningEffort, ReasoningEffort>?,
        effort: ReasoningEffort,
    ): ReasoningEffort {
        if (effortMap == null) return effort
        return effortMap[effort] ?: unsupportedEffort(dialectLabel, effort)
    }

    private fun applyThinkingToggle(
        request: JSONObject,
        enabled: Boolean,
        keepAll: Boolean,
    ) {
        val thinking = JSONObject().put("type", if (enabled) "enabled" else "disabled")
        if (enabled && keepAll) thinking.put("keep", "all")
        request.put("thinking", thinking)
    }

    private fun unsupportedEffort(dialectLabel: String, effort: ReasoningEffort): Nothing =
        throw IllegalArgumentException("$dialectLabel 不支持 ${effort.displayName} thinking effort")

    private fun validatedEffort(config: AgentModelClient.ModelConfig): ReasoningEffort {
        val effort = config.effectiveReasoningEffort
        val capabilities = config.reasoningCapabilities ?: return effort
        require(effort in capabilities.selectableEfforts) {
            "当前模型不支持 ${effort.displayName} thinking effort"
        }
        require(!capabilities.mandatory || effort != ReasoningEffort.OFF) {
            "当前模型强制启用思考，不能选择 Off"
        }
        return effort
    }
}
