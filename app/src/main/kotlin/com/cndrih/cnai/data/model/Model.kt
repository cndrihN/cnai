package com.cndrih.cnai.data.model

import kotlinx.serialization.Serializable

@Serializable
data class CapabilityEvidence(
    val source: String,
    val sourceUrl: String? = null,
    val discoveredAtEpochMillis: Long,
    val status: String = "verified",
)

@Serializable
data class Model(
    val id: String,
    val modelId: String,
    val displayName: String,
    val ownedBy: String? = null,
    val isEnabled: Boolean = true,
    val isBuiltIn: Boolean = false,
    val sortOrder: Int = 0,
    val contextWindow: Int? = null,
    /** Upstream architecture maximum from an NVIDIA Model Card / Hugging Face; not the hosted limit. */
    val upstreamContextWindow: Int? = null,
    /** Page used as the source for the last capability metadata refresh. */
    val capabilitySourceUrl: String? = null,
    /** Source provenance for each independently discovered capability field. */
    val capabilityProvenance: Map<String, CapabilityEvidence> = emptyMap(),
    val contextWindowOverride: Int? = null,
    val maxOutputTokens: Int? = null,
    val maxOutputTokensOverride: Int? = null,
    val inputModalities: List<String> = listOf(TEXT_MODALITY),
    val outputModalities: List<String> = listOf(TEXT_MODALITY),
    val attachment: Boolean? = null,
    val toolCall: Boolean? = null,
    val reasoning: Boolean? = null,
    val reasoningCapabilities: ModelReasoningCapabilities? = null,
    val reasoningOverride: Boolean? = null,
    val reasoningCapabilitiesOverride: ModelReasoningCapabilities? = null,
    val structuredOutput: Boolean? = null,
    val supportsTemperature: Boolean? = null,
    /** Response field documented by the model, e.g. reasoning_content or reasoning. */
    val reasoningField: String? = null,
    /** Request control documented for this model, e.g. chat_template_kwargs.enable_thinking. */
    val reasoningRequestFormat: String? = null,
    val apiProtocolOverride: String? = null,
    val baseUrlOverride: String? = null,
    val customHeaders: List<CustomHeader> = emptyList(),
    val customBody: List<CustomBody> = emptyList(),
    val source: ModelSource = ModelSource.MANUAL,
    val createdAt: Long = System.currentTimeMillis()
) {
    val effectiveContextWindow: Int?
        get() = contextWindowOverride ?: contextWindow

    val effectiveMaxOutputTokens: Int?
        get() = maxOutputTokensOverride ?: maxOutputTokens

    val effectiveReasoning: Boolean?
        get() = reasoningOverride ?: reasoning

    val effectiveReasoningCapabilities: ModelReasoningCapabilities?
        get() = when (reasoningOverride) {
            false -> null
            true -> reasoningCapabilitiesOverride ?: ModelReasoningCapabilities()
            null -> reasoningCapabilities
        }

    val supportsVision: Boolean
        get() = attachment ?: inputModalities.any { it.equals(IMAGE_MODALITY, ignoreCase = true) }

    /**
     * Whether authoritative metadata identifies the model as text-only. Unknown modality is not
     * itself evidence that an endpoint accepts images.
     */
    val isKnownTextOnly: Boolean
        get() = attachment == false || (source == ModelSource.CATALOG && !supportsVision)

    val supportsTools: Boolean
        get() = toolCall == true

    val supportsReasoning: Boolean
        get() = effectiveReasoning == true

    internal val effectiveApiProtocolOverride: ApiProtocol?
        get() = ApiProtocol.normalizeOverride(apiProtocolOverride)

    val normalizedBaseUrlOverride: String?
        get() = baseUrlOverride?.trim()?.takeIf(String::isNotBlank)

    val normalizedReasoningField: String?
        get() = reasoningField?.trim()?.lowercase()?.takeIf { it in KNOWN_REASONING_FIELDS }

    val hasKnownNvidiaReasoningRequestControl: Boolean
        get() = reasoningRequestFormat in KNOWN_NVIDIA_REASONING_REQUEST_FORMATS

    companion object {
        const val NVIDIA_GLM53_FLASH_REASONING_REQUEST_FORMAT =
            "chat_template_kwargs.clear_thinking+reasoning_effort"
        val KNOWN_NVIDIA_REASONING_REQUEST_FORMATS: Set<String> = setOf(
            "chat_template_kwargs.enable_thinking",
            "reasoning_effort",
            NVIDIA_GLM53_FLASH_REASONING_REQUEST_FORMAT,
        )
        const val TEXT_MODALITY = "text"
        const val IMAGE_MODALITY = "image"
        const val AUDIO_MODALITY = "audio"
        const val VIDEO_MODALITY = "video"
        val KNOWN_REASONING_FIELDS: Set<String> = setOf(
            "reasoning_content",
            "reasoning",
            "reasoning_text",
            "reasoning_details",
        )
    }
}

@Serializable
enum class ModelSource {
    MANUAL,
    REMOTE,
    CATALOG,
}
