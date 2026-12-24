package io.github.mangi.eta.data.provider

import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.data.model.ModelReasoningCapabilities
import io.github.mangi.eta.data.model.ReasoningEffort
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * NVIDIA's hosted NIM model list is an OpenAI-compatible discovery response and commonly
 * contains only model IDs/owners. Fill in documented NIM metadata while preserving any
 * explicit capabilities returned by a richer model catalog response.
 */
internal object NvidiaModelCapabilities {
    private val nonChatMarkers = listOf(
        "gliner",
        "nemoguard",
        "jailbreak-detect",
        "safety-guard",
        "content-safety",
        "riva-translate",
        "embed",
        "rerank",
        "nvclip",
        "decision",
        "pplx-decider",
        "text-to-speech",
        "speech-to-text",
    )

    private val visionMarkers = listOf(
        "-vl",
        "-vision",
        "vision-language",
        "vila",
        "multimodal",
    )

    fun isChatCatalogModel(modelId: String): Boolean {
        val id = modelId.trim().lowercase()
        return id.isNotEmpty() && nonChatMarkers.none(id::contains)
    }

    /**
     * NVIDIA declares non-chat endpoints on some catalog entries, e.g.
     * `["/v1/decisions", "/v1/systemone"]`. Only expose models that declare
     * chat completions, or that do not restrict endpoints at all.
     */
    fun isChatCompletionsEntry(entry: JsonObject): Boolean {
        val endpoints = entry["supported_endpoints"] as? JsonArray ?: return true
        val declared = endpoints.asSequence()
            .mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }
            .filter { it.isNotEmpty() }
            .toList()
        return declared.isEmpty() ||
            declared.any { it == "/v1/chat/completions" || it.endsWith("/chat/completions") }
    }

    fun enrich(models: List<Model>): List<Model> =
        models.asSequence()
            .filter { isChatCatalogModel(it.modelId) }
            .map(::enrich)
            .toList()

    fun enrich(model: Model): Model {
        val id = model.modelId.trim().lowercase()
        val supportsVisionByFamily = visionMarkers.any(id::contains) ||
            model.supportsVision ||
            id.startsWith("z-ai/glm-5.3-flash")
        val qwenThinking = isQwenThinkingModel(id)
        val glm53 = id.startsWith("z-ai/glm-5.3")
        val supportsReasoningByFamily = qwenThinking ||
            id == "poolside/laguna-xs-2.1" ||
            id == "stepfun-ai/step-5-preview" ||
            id.startsWith("thinkingmachines/inkling-2-") ||
            glm53
        val supportsReasoning = model.reasoning ?: supportsReasoningByFamily
        val reasoningCapabilities = when {
            model.reasoning == false -> null
            model.reasoningCapabilities != null -> model.reasoningCapabilities
            qwenThinking -> ModelReasoningCapabilities(
                canDisable = true,
                defaultEnabled = true,
                defaultEffort = ReasoningEffort.DEFAULT,
            )
            glm53 -> ModelReasoningCapabilities(
                supportedEfforts = listOf(
                    ReasoningEffort.LOW,
                    ReasoningEffort.HIGH,
                    ReasoningEffort.MAX,
                ),
                defaultEffort = ReasoningEffort.MAX,
                defaultEnabled = true,
                mandatory = true,
            )
            supportsReasoning -> ModelReasoningCapabilities(
                canDisable = true,
                defaultEnabled = true,
                defaultEffort = ReasoningEffort.DEFAULT,
            )
            else -> null
        }
        val modalities = when {
            model.inputModalities.any { it.equals(Model.IMAGE_MODALITY, ignoreCase = true) } ->
                model.inputModalities
            supportsVisionByFamily ->
                (model.inputModalities.ifEmpty { listOf(Model.TEXT_MODALITY) } + Model.IMAGE_MODALITY).distinct()
            model.inputModalities.isEmpty() -> listOf(Model.TEXT_MODALITY)
            else -> model.inputModalities
        }
        return model.copy(
            ownedBy = model.ownedBy ?: "nvidia",
            contextWindow = model.contextWindow ?: inferredContextWindow(id),
            inputModalities = modalities,
            attachment = model.attachment ?: supportsVisionByFamily,
            // The hosted NIM chat-completions endpoint supports OpenAI function tools.
            // Keep an explicit catalog false value, but enable tools when /models has no detail.
            toolCall = model.toolCall ?: true,
            reasoning = supportsReasoning,
            reasoningCapabilities = reasoningCapabilities,
        )
    }

    /**
     * /v1/models omits context metadata, so only fill values verified in NVIDIA's model pages.
     * Prefer the endpoint's own value whenever it is present.
     */
    private fun inferredContextWindow(modelId: String): Int? = when {
        modelId == "poolside/laguna-xs-2.1" -> 262_144
        modelId.startsWith("qwen/qwen4-") -> 1_048_576
        modelId == "stepfun-ai/step-5-preview" -> 1_000_000
        modelId.startsWith("thinkingmachines/inkling-2-") -> 1_000_000
        modelId.startsWith("z-ai/glm-5.3") -> 1_048_576
        else -> null
    }

    fun isQwenThinkingModel(modelId: String): Boolean {
        val id = modelId.trim().lowercase()
        val familyId = id.removePrefix("qwen/")
        return familyId.startsWith("qwen3") ||
            familyId.startsWith("qwen4") ||
            familyId.startsWith("qwq")
    }
}
