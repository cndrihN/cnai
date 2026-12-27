package com.cndrih.cnai.data.provider

import com.cndrih.cnai.agent.model.provider.AgentHttpClient
import com.cndrih.cnai.data.model.Model
import com.cndrih.cnai.data.model.CapabilityEvidence
import com.cndrih.cnai.data.model.ModelReasoningCapabilities
import com.cndrih.cnai.data.model.ReasoningEffort
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup

/** Evidence from NVIDIA Build, an upstream Hugging Face config, or the bundled model table. */
internal data class NvidiaModelMetadata(
    /** Effective NVIDIA Build deployment limit. */
    val contextWindow: Int? = null,
    /** Upstream model-card / HF architecture maximum, which may be higher than the deployed service. */
    val upstreamContextWindow: Int? = null,
    val inputModalities: List<String>? = null,
    val outputModalities: List<String>? = null,
    val toolCall: Boolean? = null,
    val supportsTemperature: Boolean? = null,
    val reasoning: Boolean? = null,
    val structuredOutput: Boolean? = null,
    /** Response field observed in NVIDIA's published request/response example. */
    val reasoningField: String? = null,
    /** Request dialect is recorded only when the model card explicitly demonstrates it. */
    val reasoningRequestFormat: String? = null,
    val contextSource: String? = null,
    val sourceUrl: String? = null,
    val provenance: Map<String, CapabilityEvidence> = emptyMap(),
) {
    fun applyTo(model: Model): Model {
        val modalities = inputModalities?.distinct().orEmpty()
        val reasoningCapabilities = when (reasoning) {
            true -> ModelReasoningCapabilities(
                supportedEfforts = emptyList(),
                defaultEffort = ReasoningEffort.DEFAULT,
                defaultEnabled = true,
                mandatory = reasoningRequestFormat == null,
                canDisable = reasoningRequestFormat != null,
            )
            false -> null
            null -> model.reasoningCapabilities
        }
        return model.copy(
            // A fresh page read may legitimately omit a hosted context limit. Do not keep a
            // stale auto-detected hosted value; the separate user override remains untouched.
            contextWindow = if (sourceUrl != null) contextWindow else contextWindow ?: model.contextWindow,
            upstreamContextWindow = if (sourceUrl != null) upstreamContextWindow else upstreamContextWindow ?: model.upstreamContextWindow,
            capabilitySourceUrl = sourceUrl ?: model.capabilitySourceUrl,
            capabilityProvenance = provenance + model.capabilityProvenance.filterKeys { key ->
                key !in provenance && when (key) {
                    "contextWindow" -> sourceUrl == null
                    else -> true
                }
            },
            inputModalities = inputModalities?.distinct()?.takeIf { it.isNotEmpty() } ?: model.inputModalities,
            outputModalities = outputModalities?.distinct()?.takeIf { it.isNotEmpty() } ?: model.outputModalities,
            attachment = inputModalities?.takeIf { it.isNotEmpty() }
                ?.contains(Model.IMAGE_MODALITY) ?: model.attachment,
            toolCall = toolCall ?: model.toolCall,
            supportsTemperature = supportsTemperature ?: model.supportsTemperature,
            reasoning = reasoning ?: model.reasoning,
            reasoningCapabilities = reasoningCapabilities,
            structuredOutput = structuredOutput ?: model.structuredOutput,
            reasoningField = reasoningField ?: model.reasoningField,
            reasoningRequestFormat = reasoningRequestFormat ?: model.reasoningRequestFormat,
        )
    }

    fun summary(): String = buildList {
        add(contextWindow?.let { formatTokens(it) + " hosted context (" + (contextSource ?: "NVIDIA metadata") + ")" }
            ?: "NVIDIA hosted context: unknown")
        upstreamContextWindow?.takeIf { it != contextWindow }?.let {
            add(formatTokens(it) + " upstream model-card / architecture maximum")
        }
        inputModalities?.takeIf { it.isNotEmpty() }?.let { add("input: " + it.joinToString(", ")) }
        outputModalities?.takeIf { it.isNotEmpty() }?.let { add("output: " + it.joinToString(", ")) }
        toolCall?.let { add("tools: " + (if (it) "supported" else "not supported")) }
        supportsTemperature?.let { add("temperature: " + (if (it) "supported" else "not supported")) }
        reasoning?.let { add("reasoning: " + (if (it) "supported" else "not supported")) }
        structuredOutput?.let { add("structured output: " + (if (it) "supported" else "not supported")) }
    }.joinToString(" · ").ifBlank { "No capability fields were found." }

    private fun formatTokens(value: Int): String = when {
        value >= 1_000_000 -> ((value + 500_000L) / 1_000_000L).toString() + "M"
        value >= 1_000 -> ((value + 500L) / 1_000L).toString() + "K"
        else -> value.toString()
    }
}

/**
 * NVIDIA /v1/models is treated as an ID list, not a capability source. Hosted Build context
 * takes priority; Hugging Face config.json is only an upstream fallback.
 */
internal object NvidiaModelCapabilityDiscovery {
    private const val BUILD_ROOT = "https://build.nvidia.com"
    private const val HF_ROOT = "https://huggingface.co"
    const val NVIDIA_CHAT_TEMPLATE_THINKING = "chat_template_kwargs.enable_thinking"
    const val OPENAI_REASONING_EFFORT = "reasoning_effort"

    private val dimensionPattern = Regex(
        """context(?:\s+|_|-)length["']?\s*:?\s*["']?\s*(?:up\s+to\s+)?([0-9][0-9,.]*)\s*([kmb])?""",
        RegexOption.IGNORE_CASE,
    )

    fun buildPageUrl(modelId: String): String? {
        val parts = modelId.trim().trim('/').split('/')
        if (parts.size != 2 || parts.any { it.isBlank() || !it.matches(Regex("[A-Za-z0-9._-]+")) }) return null
        return BUILD_ROOT + "/" + parts[0].lowercase(Locale.ROOT) + "/" +
            parts[1].lowercase(Locale.ROOT) + "/build"
    }

    fun parseBuildPageHtml(html: String, sourceUrl: String? = null): NvidiaModelMetadata {
        val text = normalizedPageText(html)
        val contextWindow = parseContextLength(text)
        val inputModalities = parseInputModalities(text)
        val outputModalities = parseOutputModalities(text)
        val toolCall = parseCapability(text, "Function Calling")
        val supportsTemperature = parseCapability(text, "Temperature")
        val reasoning = parseCapability(text, "Reasoning")
        val structuredOutput = parseCapability(text, "Structured Output")
        val reasoningField = parseReasoningResponseField(text)
        val reasoningRequestFormat = parseReasoningRequestFormat(text)
        val evidence = CapabilityEvidence("NVIDIA Build", sourceUrl, System.currentTimeMillis())
        return NvidiaModelMetadata(
            contextWindow = contextWindow,
            inputModalities = inputModalities,
            outputModalities = outputModalities,
            toolCall = toolCall,
            supportsTemperature = supportsTemperature,
            reasoning = reasoning,
            structuredOutput = structuredOutput,
            reasoningField = reasoningField,
            reasoningRequestFormat = reasoningRequestFormat,
            contextSource = "NVIDIA Build",
            sourceUrl = sourceUrl,
            provenance = buildMap {
                if (contextWindow != null) put("contextWindow", evidence)
                if (inputModalities != null) put("inputModalities", evidence)
                if (outputModalities != null) put("outputModalities", evidence)
                if (toolCall != null) put("toolCall", evidence)
                if (supportsTemperature != null) put("supportsTemperature", evidence)
                if (reasoning != null) put("reasoning", evidence)
                if (structuredOutput != null) put("structuredOutput", evidence)
                if (reasoningField != null) put("reasoningField", evidence)
                if (reasoningRequestFormat != null) put("reasoningRequestFormat", evidence)
            },
        )
    }

    fun parseModelCardHtml(html: String, sourceUrl: String? = null): NvidiaModelMetadata {
        val text = normalizedPageText(html)
        val upstreamContextWindow = parseContextLength(text)
        val inputModalities = parseInputModalities(text)
        val outputModalities = parseOutputModalities(text)
        val supportsTemperature = parseCapability(text, "Temperature")
        val reasoning = parseCapability(text, "Reasoning Mode") ?: parseCapability(text, "Reasoning")
        val reasoningField = parseReasoningResponseField(text)
        val reasoningRequestFormat = parseReasoningRequestFormat(text)
        val evidence = CapabilityEvidence("NVIDIA Build model card", sourceUrl, System.currentTimeMillis())
        return NvidiaModelMetadata(
            upstreamContextWindow = upstreamContextWindow,
            inputModalities = inputModalities,
            outputModalities = outputModalities,
            supportsTemperature = supportsTemperature,
            reasoning = reasoning,
            reasoningField = reasoningField,
            reasoningRequestFormat = reasoningRequestFormat,
            sourceUrl = sourceUrl,
            provenance = buildMap {
                if (upstreamContextWindow != null) put("upstreamContextWindow", evidence)
                if (inputModalities != null) put("inputModalities", evidence)
                if (outputModalities != null) put("outputModalities", evidence)
                if (supportsTemperature != null) put("supportsTemperature", evidence)
                if (reasoning != null) put("reasoning", evidence)
                if (reasoningField != null) put("reasoningField", evidence)
                if (reasoningRequestFormat != null) put("reasoningRequestFormat", evidence)
            },
        )
    }

    fun parseHuggingFaceConfigJson(json: String, sourceUrl: String? = null): NvidiaModelMetadata {
        val root = JSONObject(json)
        val context = findContextLength(root)
        val modalities = buildList {
            if (containsKeyRecursive(root, setOf("vision_config", "vision_tower", "image_token_id", "vision_token_id"))) {
                add(Model.IMAGE_MODALITY)
            }
            if (containsKeyRecursive(root, setOf("video_token_id", "video_config", "temporal_patch_size"))) {
                add(Model.VIDEO_MODALITY)
            }
            if (containsKeyRecursive(root, setOf(
                    "audio_config", "audio_tower", "audio_encoder", "audio_token_id",
                    "audio_bos_token_id", "speech_encoder",
                ))
            ) {
                add(Model.AUDIO_MODALITY)
            }
            if (context != null || root.has("model_type")) add(Model.TEXT_MODALITY)
        }
        val outputModalities = buildList {
            if (containsKeyRecursive(root, setOf(
                    "talker_config", "vocoder", "audio_output_config", "audio_generation_config",
                ))
            ) {
                add(Model.AUDIO_MODALITY)
            }
            if (context != null || root.has("model_type")) add(Model.TEXT_MODALITY)
        }
        return NvidiaModelMetadata(
            upstreamContextWindow = context,
            inputModalities = modalities.takeIf { it.isNotEmpty() },
            outputModalities = outputModalities.takeIf { it.isNotEmpty() },
            contextSource = "Hugging Face config.json (upstream maximum)",
            sourceUrl = sourceUrl,
            provenance = buildMap {
                val evidence = CapabilityEvidence("Hugging Face config.json (upstream reference)", sourceUrl, System.currentTimeMillis())
                if (context != null) put("upstreamContextWindow", evidence)
                if (modalities.isNotEmpty()) put("inputModalities", evidence)
                if (outputModalities.isNotEmpty()) put("outputModalities", evidence)
            },
        )
    }

    /**
     * Enrich NVIDIA models that have no stored capability evidence. The explicit refresh path
     * re-reads all catalog IDs and preserves user-owned overrides. Failed page lookups are
     * non-fatal: the model remains usable with unknown capabilities.
     */
    internal suspend fun enrichRemoteModels(
        models: List<Model>,
        previouslyStored: List<Model>,
        discoverer: suspend (String) -> NvidiaModelMetadata = { modelId -> discover(modelId) },
    ): List<Model> {
        return enrichRemoteModels(
            models = models,
            previouslyStored = previouslyStored,
            forceRefresh = false,
            discoverer = discoverer,
        )
    }

    internal suspend fun refreshRemoteModels(
        models: List<Model>,
        previouslyStored: List<Model>,
        discoverer: suspend (String) -> NvidiaModelMetadata = { modelId -> discover(modelId) },
    ): List<Model> = enrichRemoteModels(
        models = models,
        previouslyStored = previouslyStored,
        forceRefresh = true,
        discoverer = discoverer,
    )

    private suspend fun enrichRemoteModels(
        models: List<Model>,
        previouslyStored: List<Model>,
        forceRefresh: Boolean,
        discoverer: suspend (String) -> NvidiaModelMetadata,
    ): List<Model> {
        if (models.isEmpty()) return models
        val storedById = previouslyStored.associateBy { it.modelId.normalizedNvidiaModelId() }
        val candidates = models.map { model ->
            val stored = storedById[model.modelId.normalizedNvidiaModelId()]
            if (stored == null) model else preserveUserOverrides(model, stored)
        }.filter { model ->
            val stored = storedById[model.modelId.normalizedNvidiaModelId()]
            buildPageUrl(model.modelId) != null &&
                (forceRefresh || stored?.hasNvidiaCapabilityConfiguration() != true)
        }
        if (candidates.isEmpty()) return models.map { model ->
            storedById[model.modelId.normalizedNvidiaModelId()]?.let { stored ->
                preserveUserOverrides(model, stored).copy(
                    contextWindow = stored.contextWindow,
                    upstreamContextWindow = stored.upstreamContextWindow,
                    capabilitySourceUrl = stored.capabilitySourceUrl,
                    inputModalities = stored.inputModalities,
                    outputModalities = stored.outputModalities,
                    attachment = stored.attachment,
                    toolCall = stored.toolCall,
                    reasoning = stored.reasoning,
                    reasoningCapabilities = stored.reasoningCapabilities,
                    structuredOutput = stored.structuredOutput,
                    supportsTemperature = stored.supportsTemperature,
                    reasoningField = stored.reasoningField,
                    reasoningRequestFormat = stored.reasoningRequestFormat,
                )
            } ?: model
        }

        val discovered = coroutineScope {
            val semaphore = Semaphore(permits = 4)
            candidates.map { model ->
                async {
                    semaphore.withPermit {
                        try {
                            discoverer(model.modelId).applyTo(model)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            model
                        }
                    }
                }
            }.awaitAll()
        }.associateBy { it.modelId.normalizedNvidiaModelId() }

        return models.map { model ->
            discovered[model.modelId.normalizedNvidiaModelId()]
                ?: storedById[model.modelId.normalizedNvidiaModelId()]?.let { stored ->
                    preserveUserOverrides(model, stored).copy(
                        contextWindow = stored.contextWindow,
                        upstreamContextWindow = stored.upstreamContextWindow,
                        capabilitySourceUrl = stored.capabilitySourceUrl,
                        inputModalities = stored.inputModalities,
                        outputModalities = stored.outputModalities,
                        attachment = stored.attachment,
                        toolCall = stored.toolCall,
                        reasoning = stored.reasoning,
                        reasoningCapabilities = stored.reasoningCapabilities,
                        structuredOutput = stored.structuredOutput,
                        supportsTemperature = stored.supportsTemperature,
                        reasoningField = stored.reasoningField,
                        reasoningRequestFormat = stored.reasoningRequestFormat,
                    )
                }
                ?: model
        }
    }

    private fun preserveUserOverrides(remote: Model, stored: Model): Model = remote.copy(
        id = stored.id,
        displayName = stored.displayName,
        isEnabled = stored.isEnabled,
        isBuiltIn = stored.isBuiltIn,
        sortOrder = stored.sortOrder,
        contextWindowOverride = stored.contextWindowOverride
            .takeIf { it != null && it != stored.contextWindow },
        maxOutputTokensOverride = stored.maxOutputTokensOverride,
        reasoningOverride = stored.reasoningOverride,
        reasoningCapabilitiesOverride = stored.reasoningCapabilitiesOverride,
        apiProtocolOverride = stored.apiProtocolOverride,
        baseUrlOverride = stored.baseUrlOverride,
        customHeaders = stored.customHeaders,
        customBody = stored.customBody,
        source = stored.source,
        createdAt = stored.createdAt,
    )

    private fun Model.hasNvidiaCapabilityConfiguration(): Boolean =
        !capabilitySourceUrl.isNullOrBlank() ||
            contextWindow != null ||
            upstreamContextWindow != null ||
            attachment != null ||
            toolCall != null ||
            reasoning != null ||
            reasoningCapabilities != null ||
            reasoningOverride != null ||
            reasoningCapabilitiesOverride != null ||
            structuredOutput != null ||
            supportsTemperature != null ||
            reasoningField != null ||
            reasoningRequestFormat != null ||
            inputModalities.any { !it.equals(Model.TEXT_MODALITY, ignoreCase = true) } ||
            outputModalities.any { !it.equals(Model.TEXT_MODALITY, ignoreCase = true) }

    private fun String.normalizedNvidiaModelId(): String = trim().lowercase(Locale.ROOT)

    suspend fun discover(modelId: String, client: OkHttpClient = AgentHttpClient.client): NvidiaModelMetadata =
        withContext(Dispatchers.IO) {
            val buildUrl = requireNotNull(buildPageUrl(modelId)) {
                "Enter a NVIDIA model ID in namespace/model format before discovering capabilities."
            }
            val boundedClient = client.newBuilder()
                .callTimeout(20, TimeUnit.SECONDS)
                .followRedirects(true)
                .build()
            val build = runCatching {
                parseBuildPageHtml(fetchText(boundedClient, buildUrl), buildUrl)
            }.getOrDefault(NvidiaModelMetadata())
            val cardUrl = buildUrl.removeSuffix("/build") + "/modelcard"
            val cardHtml = runCatching { fetchText(boundedClient, cardUrl) }.getOrNull()
            val card = cardHtml?.let { parseModelCardHtml(it, cardUrl) } ?: NvidiaModelMetadata()
            var hfConfig = NvidiaModelMetadata()

            // Every namespace/model ID can use the HF fallback. Fetch config.json only when the
            // NVIDIA card did not expose upstream context or modality data.
            if (card.upstreamContextWindow == null || card.inputModalities == null || card.outputModalities == null) {
                val hfRepo = cardHtml?.let(::findHuggingFaceModelRepo) ?: modelId
                if (hfRepo.isNotBlank()) {
                    val configUrl = HF_ROOT + "/" + hfRepo.trim('/') + "/resolve/main/config.json"
                    val configJson = runCatching { fetchText(boundedClient, configUrl) }.getOrNull()
                    if (configJson != null) {
                        hfConfig = runCatching { parseHuggingFaceConfigJson(configJson, configUrl) }
                            .getOrDefault(NvidiaModelMetadata())
                    }
                }
            }

            val buildHasEvidence = build.contextWindow != null ||
                build.inputModalities != null || build.outputModalities != null ||
                build.toolCall != null || build.supportsTemperature != null || build.reasoning != null ||
                build.structuredOutput != null || build.reasoningField != null ||
                build.reasoningRequestFormat != null
            val cardHasEvidence = card.upstreamContextWindow != null ||
                card.inputModalities != null || card.outputModalities != null ||
                card.supportsTemperature != null || card.reasoning != null || card.reasoningField != null ||
                card.reasoningRequestFormat != null
            val evidenceTime = System.currentTimeMillis()
            val buildEvidence = CapabilityEvidence("NVIDIA Build", buildUrl, evidenceTime)
            val cardEvidence = CapabilityEvidence("NVIDIA Build model card", card.sourceUrl, evidenceTime)
            val hfEvidence = CapabilityEvidence("Hugging Face config.json (upstream reference)", hfConfig.sourceUrl, evidenceTime)
            val isGlm53Flash = modelId.trim().equals("z-ai/glm-5.3-flash", ignoreCase = true)
            val glm53FlashEvidence = CapabilityEvidence(
                "NVIDIA NIM GLM-5.3-Flash API reference",
                "https://docs.api.nvidia.com/nim/reference/z-ai-glm-5-3-flash",
                evidenceTime,
            )
            val provenance = buildMap {
                if (build.contextWindow != null) put("contextWindow", buildEvidence)
                if (build.inputModalities != null) put("inputModalities", buildEvidence)
                if (build.outputModalities != null) put("outputModalities", buildEvidence)
                if (build.toolCall != null) put("toolCall", buildEvidence)
                if (build.supportsTemperature != null) put("supportsTemperature", buildEvidence)
                if (build.reasoning != null) put("reasoning", buildEvidence)
                if (build.structuredOutput != null) put("structuredOutput", buildEvidence)
                if (build.reasoningField != null) put("reasoningField", buildEvidence)
                if (build.reasoningRequestFormat != null) put("reasoningRequestFormat", buildEvidence)
                if (build.inputModalities == null && card.inputModalities != null) put("inputModalities", cardEvidence)
                if (build.outputModalities == null && card.outputModalities != null) put("outputModalities", cardEvidence)
                if (build.toolCall == null && card.toolCall != null) put("toolCall", cardEvidence)
                if (build.supportsTemperature == null && card.supportsTemperature != null) put("supportsTemperature", cardEvidence)
                if (build.reasoning == null && card.reasoning != null) put("reasoning", cardEvidence)
                if (build.structuredOutput == null && card.structuredOutput != null) put("structuredOutput", cardEvidence)
                if (build.reasoningField == null && card.reasoningField != null) put("reasoningField", cardEvidence)
                if (build.reasoningRequestFormat == null && card.reasoningRequestFormat != null) put("reasoningRequestFormat", cardEvidence)
                if (isGlm53Flash) {
                    put("toolCall", glm53FlashEvidence)
                    put("reasoning", glm53FlashEvidence)
                    put("reasoningRequestFormat", glm53FlashEvidence)
                }
                hfConfig.upstreamContextWindow?.let { put("upstreamContextWindow", hfEvidence) }
            }
            val result = NvidiaModelMetadata(
                // Hosted Build values alone define the service's default usable context.
                contextWindow = build.contextWindow,
                upstreamContextWindow = hfConfig.upstreamContextWindow ?: card.upstreamContextWindow,
                inputModalities = build.inputModalities ?: card.inputModalities ?: hfConfig.inputModalities,
                outputModalities = build.outputModalities ?: card.outputModalities ?: hfConfig.outputModalities,
                toolCall = if (isGlm53Flash) true else build.toolCall ?: card.toolCall,
                supportsTemperature = build.supportsTemperature ?: card.supportsTemperature,
                reasoning = if (isGlm53Flash) true else build.reasoning ?: card.reasoning,
                structuredOutput = build.structuredOutput ?: card.structuredOutput,
                reasoningField = build.reasoningField ?: card.reasoningField,
                reasoningRequestFormat = if (isGlm53Flash) {
                    Model.NVIDIA_GLM53_FLASH_REASONING_REQUEST_FORMAT
                } else {
                    build.reasoningRequestFormat ?: card.reasoningRequestFormat
                },
                contextSource = "NVIDIA Build hosted limit".takeIf { build.contextWindow != null },
                sourceUrl = buildUrl,
                provenance = provenance,
            )
            require(
                result.contextWindow != null || result.upstreamContextWindow != null ||
                    result.inputModalities != null || result.toolCall != null || result.reasoning != null ||
                    result.structuredOutput != null || result.reasoningField != null || result.reasoningRequestFormat != null
            ) {
                "The NVIDIA model page did not expose readable capability metadata for " + modelId + "."
            }
            result
        }

    private fun fetchText(client: OkHttpClient, url: String): String {
        val request = Request.Builder()
            .url(url)
            .header("Accept", "text/html,application/json;q=0.9,*/*;q=0.8")
            .header("User-Agent", "CNAI-Model-Capability-Discovery/1.0")
            .get()
            .build()
        return client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Metadata request returned HTTP " + response.code + ": " + url)
            response.body.string()
        }
    }

    private fun normalizedPageText(html: String): String {
        val document = Jsoup.parse(html)
        // NVIDIA Build is a client-rendered React/Next app. Read visible DOM text and serialized
        // script data because capability cards / examples may only appear in hydration state.
        val scriptData = document.select("script").joinToString(" ") { script ->
            listOf(script.data(), script.html(), script.wholeText())
                .filter(String::isNotBlank)
                .joinToString(" ")
        }
        return (document.text() + " " + scriptData).replace(Regex("\\s+"), " ")
    }

    private fun parseContextLength(text: String): Int? {
        val match = dimensionPattern.find(text) ?: return null
        val amount = match.groupValues[1].replace(",", "").toDoubleOrNull() ?: return null
        val multiplier = when (match.groupValues.getOrNull(2)?.lowercase()) {
            "k" -> 1_000.0
            "m" -> 1_000_000.0
            "b" -> 1_000_000_000.0
            else -> 1.0
        }
        return (amount * multiplier).toLong().takeIf { it in 1..Int.MAX_VALUE.toLong() }?.toInt()
    }

    private fun parseInputModalities(text: String): List<String>? {
        val jsonArray = Regex(
            """["']?input[_\s-]+modalities["']?\s*[:=]\s*\[([^\]]*)\]""",
            RegexOption.IGNORE_CASE,
        ).find(text)?.groupValues?.getOrNull(1)
        val section = jsonArray
            ?: Regex(
                """input\s+modalities\s*:?\s*(.+?)\s+output\s+modalities""",
                RegexOption.IGNORE_CASE,
            ).find(text)?.groupValues?.getOrNull(1)
            ?: Regex(
                """input\s+types?\s*:\s*(.+?)(?:\s+output\s+types?\s*:|\s+output\s+modalities|\s+software\s+integration)""",
                RegexOption.IGNORE_CASE,
            ).find(text)?.groupValues?.getOrNull(1)
            ?: return null
        return parseModalityNames(section)
    }

    private fun parseOutputModalities(text: String): List<String>? {
        val jsonArray = Regex(
            """["']?output[_\s-]+modalities["']?\s*[:=]\s*\[([^\]]*)\]""",
            RegexOption.IGNORE_CASE,
        ).find(text)?.groupValues?.getOrNull(1)
        val section = jsonArray
            ?: Regex(
                """output\s+modalities\s*:?\s*(.+?)(?=\s+capabilities|\s+model availability|\s+software integration|\s+generation controls|\s+model version|$)""",
                RegexOption.IGNORE_CASE,
            ).find(text)?.groupValues?.getOrNull(1)
            ?: Regex(
                """output\s+types?\s*:\s*(.+?)(?:\s+software\s+integration|\s+model version|$)""",
                RegexOption.IGNORE_CASE,
            ).find(text)?.groupValues?.getOrNull(1)
            ?: return null
        return parseModalityNames(section)
    }

    private fun parseModalityNames(section: String): List<String>? {
        val normalized = section.lowercase(Locale.ROOT)
        return buildList {
            if (Regex("""\btext\b""").containsMatchIn(normalized)) add(Model.TEXT_MODALITY)
            if (Regex("""\b(?:image|vision)\b""").containsMatchIn(normalized)) add(Model.IMAGE_MODALITY)
            if (Regex("""\bvideo\b""").containsMatchIn(normalized)) add(Model.VIDEO_MODALITY)
            if (Regex("""\baudio\b""").containsMatchIn(normalized)) add(Model.AUDIO_MODALITY)
        }.takeIf { it.isNotEmpty() }
    }

    private fun parseCapability(text: String, label: String): Boolean? {
        val aliases = when (label.lowercase(Locale.ROOT)) {
            "function calling" -> listOf("function_calling", "tool_calling", "tool_call", "supports_tools")
            "reasoning" -> listOf("reasoning", "supports_reasoning")
            "structured output" -> listOf("structured_output", "supports_structured_output")
            else -> listOf(label.lowercase(Locale.ROOT).replace(' ', '_'))
        }
        val aliasPattern = aliases.joinToString("|") { Regex.escape(it) }
        val jsonValue = Regex(
            """["']?(?:$aliasPattern)["']?\s*[:=]\s*(true|false)""",
            RegexOption.IGNORE_CASE,
        ).find(text)?.groupValues?.getOrNull(1)?.lowercase()
        if (jsonValue != null) return jsonValue == "true"

        val statusPattern = Regex(
            Regex.escape(label) +
                """\s*:?\s*(not\s+supported|unsupported|not\s+available|supported|configurable)""",
            RegexOption.IGNORE_CASE,
        )
        val status = statusPattern.find(text)?.groupValues?.getOrNull(1)?.lowercase() ?: return null
        return status == "supported" || status == "configurable"
    }

    private fun parseReasoningResponseField(text: String): String? {
        val patterns = listOf(
            "reasoning_content" to Regex("""(?:["']reasoning_content["']|\.reasoning_content)\s*:?""", RegexOption.IGNORE_CASE),
            "reasoning_details" to Regex("""(?:["']reasoning_details["']|\.reasoning_details)\s*:?""", RegexOption.IGNORE_CASE),
            "reasoning_text" to Regex("""(?:["']reasoning_text["']|\.reasoning_text)\s*:?""", RegexOption.IGNORE_CASE),
            // A boolean "reasoning": true is a capability flag, not a response field.
            "reasoning" to Regex(
                """(?:["']reasoning["']\s*:(?!\s*(?:true|false|null)\b)|\.reasoning\b)""",
                RegexOption.IGNORE_CASE,
            ),
        )
        return patterns.firstOrNull { (_, pattern) -> pattern.containsMatchIn(text) }?.first
    }

    private fun parseReasoningRequestFormat(text: String): String? {
        val normalized = text.lowercase(Locale.ROOT)
        val hasReasoningEffort = Regex("""(?:^|[^a-z_])reasoning_effort(?:$|[^a-z_])""")
            .containsMatchIn(normalized)
        return when {
            hasReasoningEffort && normalized.contains("clear_thinking") ->
                Model.NVIDIA_GLM53_FLASH_REASONING_REQUEST_FORMAT
            normalized.contains("chat_template_kwargs") && normalized.contains("enable_thinking") ->
                NVIDIA_CHAT_TEMPLATE_THINKING
            hasReasoningEffort -> OPENAI_REASONING_EFFORT
            else -> null
        }
    }

    private fun findHuggingFaceModelRepo(html: String): String? =
        Jsoup.parse(html).select("a[href]").asSequence()
            .mapNotNull { anchor -> anchor.absUrl("href").takeIf(String::isNotBlank) }
            .mapNotNull { href -> href.toHttpUrlOrNull() }
            .firstOrNull { url ->
                url.host.equals("huggingface.co", ignoreCase = true) &&
                    url.encodedPathSegments.size >= 2 &&
                    url.encodedPathSegments.firstOrNull() !in setOf("datasets", "spaces", "collections")
            }
            ?.encodedPathSegments
            ?.take(2)
            ?.joinToString("/")

    private fun findContextLength(root: JSONObject): Int? {
        val names = listOf(
            "max_position_embeddings", "max_sequence_length", "max_seq_len",
            "max_model_len", "model_max_length", "seq_length", "n_positions", "n_ctx",
        )
        for (name in names) {
            val value = root.optLong(name, 0L).takeIf { it > 0L && it <= Int.MAX_VALUE }?.toInt()
            if (value != null) return value
        }
        for (preferred in listOf("text_config", "language_config", "llm_config", "model_config")) {
            val nested = root.optJSONObject(preferred) ?: continue
            findContextLength(nested)?.let { return it }
        }
        val keys = root.keys()
        while (keys.hasNext()) {
            val value = root.opt(keys.next())
            if (value is JSONObject) findContextLength(value)?.let { return it }
            if (value is JSONArray) {
                for (index in 0 until value.length()) {
                    val child = value.optJSONObject(index) ?: continue
                    findContextLength(child)?.let { return it }
                }
            }
        }
        return null
    }

    private fun containsKeyRecursive(value: JSONObject, names: Set<String>): Boolean {
        val keys = value.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (key in names) return true
            val child = value.optJSONObject(key)
            if (child != null && containsKeyRecursive(child, names)) return true
        }
        return false
    }

}
