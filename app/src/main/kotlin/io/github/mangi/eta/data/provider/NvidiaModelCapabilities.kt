package io.github.mangi.eta.data.provider

import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.data.model.ModelReasoningCapabilities
import io.github.mangi.eta.data.model.ReasoningEffort

/**
 * NVIDIA's hosted NIM model list is an OpenAI-compatible discovery response and commonly
 * contains only model IDs/owners. Fill in conservative NIM chat defaults while preserving
 * any explicit capabilities returned by a richer model catalog response.
 */
internal object NvidiaModelCapabilities {
    private val nonChatMarkers = listOf(
        "gliner-pii",
        "nemoguard",
        "jailbreak-detect",
        "safety-guard",
        "content-safety",
        "riva-translate",
        "embedding",
        "embedqa",
        "rerank",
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

    fun enrich(models: List<Model>): List<Model> =
        models.asSequence()
            .filter { isChatCatalogModel(it.modelId) }
            .map(::enrich)
            .toList()

    fun enrich(model: Model): Model {
        val id = model.modelId.trim().lowercase()
        val supportsVisionByFamily = visionMarkers.any(id::contains)
        val qwenThinking = isQwenThinkingModel(id)
        val reasoningCapabilities = when {
            model.reasoning == false -> null
            model.reasoningCapabilities != null -> model.reasoningCapabilities
            qwenThinking -> ModelReasoningCapabilities(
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
            inputModalities = modalities,
            attachment = model.attachment ?: supportsVisionByFamily,
            // The hosted NIM chat-completions endpoint supports OpenAI function tools.
            // Keep an explicit catalog false value, but enable tools when /models has no detail.
            toolCall = model.toolCall ?: true,
            reasoning = model.reasoning ?: qwenThinking,
            reasoningCapabilities = reasoningCapabilities,
        )
    }

    fun isQwenThinkingModel(modelId: String): Boolean {
        val id = modelId.trim().lowercase()
        val familyId = id.removePrefix("qwen/")
        return familyId.startsWith("qwen3") ||
            familyId.startsWith("qwen4") ||
            familyId.startsWith("qwq")
    }
}
