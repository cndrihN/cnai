package com.cndrih.cnai.ui.screens.providers

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cndrih.cnai.EtaApp
import com.cndrih.cnai.R
import com.cndrih.cnai.agent.model.provider.CustomBodyFilter
import com.cndrih.cnai.agent.model.provider.ProviderUrls
import com.cndrih.cnai.data.model.ApiProtocol
import com.cndrih.cnai.data.model.Model
import com.cndrih.cnai.data.model.ModelReasoningCapabilities
import com.cndrih.cnai.data.model.ProviderSetting
import com.cndrih.cnai.data.model.ReasoningEffort
import com.cndrih.cnai.data.provider.GeminiModelCapabilities
import com.cndrih.cnai.data.provider.NvidiaModelCapabilityDiscovery
import com.cndrih.cnai.data.provider.NvidiaModelCapabilityProbe
import com.cndrih.cnai.data.provider.ProviderSourceRegistry
import com.cndrih.cnai.data.model.ProviderSourceTypes
import com.cndrih.cnai.data.provider.effectiveProtocol
import com.cndrih.cnai.data.provider.supportsModelProtocolOverride
import com.cndrih.cnai.data.repository.ModelRepository
import com.cndrih.cnai.data.repository.ProviderRepository
import com.cndrih.cnai.data.repository.RuntimeConfigRepository
import com.cndrih.cnai.ui.components.ChoiceChip
import com.cndrih.cnai.ui.components.DecimalDigits
import com.cndrih.cnai.ui.components.DialogActions
import com.cndrih.cnai.ui.components.ScaffoldPage
import com.cndrih.cnai.ui.components.StatusError
import com.cndrih.cnai.ui.components.TopBarActionButton
import com.cndrih.cnai.ui.components.currentGlassOverlayBackdrop
import com.cndrih.cnai.ui.model.formatCompactTokenCount
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val editableReasoningEfforts = listOf(
    ReasoningEffort.OFF,
    ReasoningEffort.MINIMAL,
    ReasoningEffort.LOW,
    ReasoningEffort.MEDIUM,
    ReasoningEffort.HIGH,
    ReasoningEffort.XHIGH,
    ReasoningEffort.MAX,
)

@Composable
internal fun ProviderModelEditScreen(
    providerId: String,
    modelId: String?,
    onBack: () -> Unit,
) {
    val providers by ProviderRepository.providersFlow().collectAsStateWithLifecycle(initialValue = null)
    var deleted by remember(providerId, modelId) { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        RuntimeConfigRepository.ensureDefaults(EtaApp.serviceInstance)
    }

    val isNew = modelId.isNullOrBlank()
    val pageTitle = stringResource(
        if (isNew) R.string.page_add_model_532a64 else R.string.page_edit_model_29e31e,
    )

    val loadedProviders = providers
    if (loadedProviders == null || deleted) {
        ScaffoldPage(title = pageTitle, onBack = onBack) {}
        return
    }

    val provider = remember(loadedProviders, providerId) {
        loadedProviders.firstOrNull { it.id == providerId }
    }
    val existingModel = remember(provider, modelId) {
        modelId?.let { id -> provider?.models?.firstOrNull { it.id == id } }
    }

    if (provider == null || (!isNew && existingModel == null)) {
        val missingText = stringResource(
            if (provider == null) R.string.ui_provider_does_not_exist_83cee6 else R.string.provider_i18n_model_not_found,
        )
        ScaffoldPage(title = pageTitle, onBack = onBack) {
            item(key = "missing_model") {
                Column(
                    modifier = Modifier
                        .fillParentMaxSize()
                        .padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = missingText,
                        style = MiuixTheme.textStyles.body1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    TextButton(
                        text = stringResource(R.string.ui_return_11d024),
                        onClick = onBack,
                    )
                }
            }
        }
        return
    }

    val defaultDisplayName = stringResource(R.string.page_custom_model_25be0f)
    val initialModel = remember(provider.id, existingModel?.id, isNew, defaultDisplayName) {
        existingModel ?: Model(
            id = "",
            modelId = "",
            displayName = defaultDisplayName,
        )
    }
    ProviderModelEditContent(
        provider = provider,
        initialModel = initialModel,
        isNew = isNew,
        pageTitle = pageTitle,
        onDeleted = {
            deleted = true
            onBack()
        },
        onBack = onBack,
    )
}

@Composable
private fun ProviderModelEditContent(
    provider: ProviderSetting,
    initialModel: Model,
    isNew: Boolean,
    pageTitle: String,
    onDeleted: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val providerProtocol = provider.effectiveProtocol()
    val allowProtocolOverride = provider.supportsModelProtocolOverride()
    val formKey = "${provider.id}:${initialModel.id}:$isNew"

    var protocolOverrideWire by rememberSaveable(formKey) {
        mutableStateOf(initialModel.effectiveApiProtocolOverride?.wireId)
    }
    val protocolOverride = protocolOverrideWire?.let(ApiProtocol::fromWire)
    val effectiveModelProtocol = if (allowProtocolOverride) (protocolOverride ?: providerProtocol) else providerProtocol
    val vertexGemini = effectiveModelProtocol.isVertexAi
    val nativeGemini = effectiveModelProtocol == ApiProtocol.GEMINI_INTERACTIONS || vertexGemini
    val initialCapabilities = remember(initialModel, vertexGemini, nativeGemini, effectiveModelProtocol) {
        when {
            vertexGemini -> GeminiModelCapabilities.resolveVertexReasoning(initialModel)
            nativeGemini -> GeminiModelCapabilities.resolveReasoning(initialModel)
            effectiveModelProtocol == ApiProtocol.GEMINI_GENERATE_CONTENT ->
                GeminiModelCapabilities.resolveGenerateContentReasoning(initialModel)
            else -> initialModel.effectiveReasoningCapabilities
        }
    }

    val displayNameState = remember(formKey) { TextFieldState(initialModel.displayName) }
    val modelIdState = remember(formKey) { TextFieldState(initialModel.modelId) }
    val baseUrlOverrideState = remember(formKey) {
        TextFieldState(initialModel.normalizedBaseUrlOverride.orEmpty())
    }
    val contextWindowState = remember(formKey) {
        // 早先拉取、未写入窗口的模型也带着远端标注，打开编辑时直接预填。
        TextFieldState((initialModel.contextWindowOverride ?: initialModel.contextWindow)?.toString().orEmpty())
    }
    val maxOutputTokensState = remember(formKey) {
        TextFieldState(initialModel.effectiveMaxOutputTokens?.toString().orEmpty())
    }
    val reasoningRequestFormatState = remember(formKey) {
        TextFieldState(initialModel.reasoningRequestFormat.orEmpty())
    }
    val reasoningFieldState = remember(formKey) {
        TextFieldState(initialModel.reasoningField.orEmpty())
    }

    val isNvidiaProvider = remember(provider) {
        ProviderSourceRegistry.resolve(provider) == ProviderSourceTypes.NVIDIA
    }
    var capabilityModel by remember(formKey) { mutableStateOf(initialModel) }
    var imageSupportOverride by rememberSaveable(formKey) { mutableStateOf<Boolean?>(null) }
    var toolSupportOverride by rememberSaveable(formKey) { mutableStateOf<Boolean?>(null) }
    var videoSupportOverride by rememberSaveable(formKey) { mutableStateOf<Boolean?>(null) }
    var audioSupportOverride by rememberSaveable(formKey) { mutableStateOf<Boolean?>(null) }
    var structuredOutputOverride by rememberSaveable(formKey) { mutableStateOf<Boolean?>(null) }
    var reasoningSupportOverride by rememberSaveable(formKey) { mutableStateOf<Boolean?>(null) }
    var discoveringCapabilities by remember { mutableStateOf(false) }
    var capabilityDiscoveryMessage by remember { mutableStateOf("") }
    var probingEndpoint by remember { mutableStateOf(false) }

    val imageSupported = imageSupportOverride ?: capabilityModel.supportsVision
    // NVIDIA /v1/models does not publish tool support. Unknown stays enabled;
    // only explicit metadata or a user override of false disables tool schemas.
    val toolCallingSupported = toolSupportOverride ?: (capabilityModel.toolCall != false)
    val videoSupported = videoSupportOverride
        ?: capabilityModel.inputModalities.any { it.equals(Model.VIDEO_MODALITY, ignoreCase = true) }
    val audioSupported = audioSupportOverride
        ?: capabilityModel.inputModalities.any { it.equals(Model.AUDIO_MODALITY, ignoreCase = true) }
    val structuredOutputSupported = structuredOutputOverride ?: (capabilityModel.structuredOutput == true)
    val reasoningSupported = reasoningSupportOverride ?: (capabilityModel.reasoning == true)

    var reasoningOverrideActive by rememberSaveable(formKey) {
        mutableStateOf(
            initialModel.reasoningOverride != null || initialModel.reasoningCapabilitiesOverride != null,
        )
    }
    var reasoningEnabled by rememberSaveable(formKey) {
        mutableStateOf(
            if (nativeGemini) {
                initialModel.reasoningOverride ?: initialCapabilities?.supportedEfforts.orEmpty().isNotEmpty()
            } else {
                initialModel.supportsReasoning ||
                    (isNvidiaProvider && initialModel.hasKnownNvidiaReasoningRequestControl)
            },
        )
    }
    var selectedEffortWires by rememberSaveable(formKey) {
        mutableStateOf(
            (initialCapabilities?.selectableEfforts?.toSet().orEmpty() + ReasoningEffort.DEFAULT)
                .map { it.wireValue },
        )
    }
    val selectedReasoningEfforts = remember(selectedEffortWires) {
        selectedEffortWires.mapNotNull(ReasoningEffort::fromWireValue).toSet() + ReasoningEffort.DEFAULT
    }

    var customBodyJson by rememberSaveable(formKey) {
        mutableStateOf(CustomBodyFilter.formatJsonObject(initialModel.customBody))
    }
    var customBodyExpanded by rememberSaveable(formKey) {
        mutableStateOf(initialModel.customBody.isNotEmpty())
    }
    var isSaving by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }

    val availableEfforts = when {
        vertexGemini -> GeminiModelCapabilities.requestReasoningCapabilities(modelIdState.text.toString()).supportedEfforts
        nativeGemini -> GeminiModelCapabilities.configurableEfforts
        isNvidiaProvider -> listOf(ReasoningEffort.DEFAULT)
        else -> editableReasoningEfforts
    }
    val contextText = contextWindowState.text.toString()
    val contextError = contextWindowInputError(contextText)
    val contextValue = contextText.toIntOrNull()
    val maxOutputText = maxOutputTokensState.text.toString()
    val maxOutputValue = maxOutputText.trim().takeIf(String::isNotEmpty)?.toIntOrNull()
    val maxOutputError = if (maxOutputText.isNotBlank() && (maxOutputValue == null || maxOutputValue <= 0)) {
        stringResource(R.string.provider_i18n_max_output_tokens_invalid)
    } else {
        null
    }
    val rawBaseUrlOverride = baseUrlOverrideState.text.toString().trim()
    val showBaseUrlOverride = protocolOverride != null || rawBaseUrlOverride.isNotEmpty()
    val baseUrlOverrideError = if (
        allowProtocolOverride &&
        rawBaseUrlOverride.isNotEmpty() &&
        !ProviderUrls.isValidHttpBaseUrl(rawBaseUrlOverride)
    ) {
        stringResource(R.string.page_base_url_must_be_a_valid_http_s_address_0e7d58)
    } else {
        null
    }
    val overrideEndpointPreview = if (allowProtocolOverride && showBaseUrlOverride) {
        ProviderUrls.previewInferenceUrl(
            protocol = protocolOverride ?: providerProtocol,
            baseUrl = rawBaseUrlOverride.ifEmpty { provider.baseUrl },
            model = modelIdState.text.toString().trim().ifEmpty { "{model}" },
        )
    } else {
        null
    }
    val modelIdError = if (
        vertexGemini &&
        modelIdState.text.isNotBlank() &&
        !GeminiModelCapabilities.isGemini4(modelIdState.text.toString())
    ) {
        stringResource(R.string.provider_i18n_vertex_gemini4_only)
    } else {
        null
    }
    val customBodyParsed = remember(customBodyJson) {
        CustomBodyFilter.parseJsonObject(customBodyJson)
    }
    val canSave = !isSaving &&
        displayNameState.text.isNotBlank() &&
        modelIdState.text.isNotBlank() &&
        modelIdError == null &&
        baseUrlOverrideError == null &&
        contextError == null &&
        maxOutputError == null &&
        customBodyParsed is CustomBodyFilter.ParseResult.Valid

    fun resetAutomaticReasoning() {
        reasoningOverrideActive = false
        val clearedModel = capabilityModel.copy(
            modelId = modelIdState.text.toString(),
            reasoningOverride = null,
            reasoningCapabilitiesOverride = null,
        )
        val automaticCapabilities = when {
            nativeGemini -> GeminiModelCapabilities.resolveReasoning(clearedModel)
            effectiveModelProtocol == ApiProtocol.GEMINI_GENERATE_CONTENT ->
                GeminiModelCapabilities.resolveGenerateContentReasoning(clearedModel)
            else -> capabilityModel.reasoningCapabilities
        }
        reasoningEnabled = if (nativeGemini) {
            automaticCapabilities?.supportedEfforts.orEmpty().isNotEmpty()
        } else {
            capabilityModel.reasoning == true
        }
        selectedEffortWires = (automaticCapabilities?.selectableEfforts?.toSet().orEmpty() + ReasoningEffort.DEFAULT)
            .map { it.wireValue }
    }

    fun buildUpdatedModel(): Model {
        val retainedModalities = capabilityModel.inputModalities.filterNot {
            it.equals(Model.IMAGE_MODALITY, ignoreCase = true) ||
                it.equals(Model.VIDEO_MODALITY, ignoreCase = true) ||
                it.equals(Model.AUDIO_MODALITY, ignoreCase = true)
        }
        val updatedModalities = buildList {
            addAll(retainedModalities)
            if (imageSupported) add(Model.IMAGE_MODALITY)
            if (videoSupported) add(Model.VIDEO_MODALITY)
            if (audioSupported) add(Model.AUDIO_MODALITY)
        }.distinct().ifEmpty { listOf(Model.TEXT_MODALITY) }
        return capabilityModel.copy(
        displayName = displayNameState.text.toString().trim(),
        modelId = modelIdState.text.toString().trim(),
        apiProtocolOverride = if (allowProtocolOverride) protocolOverride?.wireId else initialModel.apiProtocolOverride,
        baseUrlOverride = if (allowProtocolOverride) rawBaseUrlOverride.takeIf(String::isNotEmpty) else initialModel.baseUrlOverride,
        contextWindowOverride = contextValue?.takeUnless { it == capabilityModel.contextWindow },
        maxOutputTokensOverride = maxOutputValue?.takeUnless { it == capabilityModel.maxOutputTokens },
        reasoning = reasoningSupportOverride ?: capabilityModel.reasoning,
        reasoningRequestFormat = reasoningRequestFormatState.text.toString().trim()
            .takeIf(String::isNotBlank),
        reasoningField = reasoningFieldState.text.toString().trim()
            .lowercase()
            .takeIf { it in Model.KNOWN_REASONING_FIELDS },
        reasoningCapabilities = when {
            reasoningSupportOverride == false -> null
            reasoningSupportOverride == true -> capabilityModel.reasoningCapabilities
                ?: ModelReasoningCapabilities(defaultEnabled = true, canDisable = true)
            else -> capabilityModel.reasoningCapabilities
        },
        reasoningOverride = if (reasoningSupportOverride == false) {
            null
        } else {
            reasoningEnabled.takeIf { reasoningOverrideActive }
        },
        reasoningCapabilitiesOverride = if (reasoningSupportOverride != false && reasoningOverrideActive && reasoningEnabled) {
            val canDisable = !nativeGemini && ReasoningEffort.OFF in selectedReasoningEfforts
            (capabilityModel.effectiveReasoningCapabilities ?: ModelReasoningCapabilities()).copy(
                supportedEfforts = availableEfforts.filter { effort ->
                    effort != ReasoningEffort.OFF && effort in selectedReasoningEfforts
                },
                defaultEffort = capabilityModel.effectiveReasoningCapabilities
                    ?.defaultEffort
                    ?.takeIf { it in selectedReasoningEfforts },
                defaultEnabled = true,
                mandatory = !canDisable,
                canDisable = canDisable,
            )
        } else {
            null
        },
        customBody = (customBodyParsed as? CustomBodyFilter.ParseResult.Valid)?.entries ?: capabilityModel.customBody,
        attachment = imageSupportOverride ?: capabilityModel.attachment,
        toolCall = toolSupportOverride ?: capabilityModel.toolCall,
        inputModalities = updatedModalities,
        structuredOutput = structuredOutputOverride ?: capabilityModel.structuredOutput,
        )
    }

    val onSave: () -> Unit = {
        if (canSave) {
            scope.launch {
                isSaving = true
                try {
                    var modelToSave = buildUpdatedModel()
                    if (
                        isNvidiaProvider &&
                        (modelToSave.capabilitySourceUrl.isNullOrBlank() || modelToSave.modelId != initialModel.modelId)
                    ) {
                        discoveringCapabilities = true
                        try {
                            val metadata = NvidiaModelCapabilityDiscovery.discover(modelToSave.modelId)
                            val draftBeforeDiscovery = modelToSave
                            val enriched = metadata.applyTo(draftBeforeDiscovery)
                            val detectedModalities = metadata.inputModalities ?: draftBeforeDiscovery.inputModalities
                            val finalModalities = buildList {
                                addAll(detectedModalities.filterNot { modality ->
                                    modality.equals(Model.IMAGE_MODALITY, ignoreCase = true) ||
                                        modality.equals(Model.VIDEO_MODALITY, ignoreCase = true) ||
                                        modality.equals(Model.AUDIO_MODALITY, ignoreCase = true)
                                })
                                if (imageSupportOverride ?: detectedModalities.any { it.equals(Model.IMAGE_MODALITY, true) }) add(Model.IMAGE_MODALITY)
                                if (videoSupportOverride ?: detectedModalities.any { it.equals(Model.VIDEO_MODALITY, true) }) add(Model.VIDEO_MODALITY)
                                if (audioSupportOverride ?: detectedModalities.any { it.equals(Model.AUDIO_MODALITY, true) }) add(Model.AUDIO_MODALITY)
                            }.distinct().ifEmpty { listOf(Model.TEXT_MODALITY) }
                            modelToSave = enriched.copy(
                                toolCall = toolSupportOverride ?: draftBeforeDiscovery.toolCall ?: metadata.toolCall,
                                attachment = imageSupportOverride
                                    ?: metadata.inputModalities?.any { it.equals(Model.IMAGE_MODALITY, true) }
                                    ?: draftBeforeDiscovery.attachment,
                                inputModalities = finalModalities,
                                structuredOutput = structuredOutputOverride
                                    ?: draftBeforeDiscovery.structuredOutput
                                    ?: metadata.structuredOutput,
                                reasoning = reasoningSupportOverride
                                    ?: draftBeforeDiscovery.reasoning
                                    ?: metadata.reasoning,
                                reasoningCapabilities = when {
                                    reasoningSupportOverride == false -> null
                                    reasoningSupportOverride == true ->
                                        draftBeforeDiscovery.reasoningCapabilities ?: enriched.reasoningCapabilities
                                    else -> enriched.reasoningCapabilities
                                },
                                reasoningRequestFormat = draftBeforeDiscovery.reasoningRequestFormat ?: enriched.reasoningRequestFormat,
                                reasoningField = draftBeforeDiscovery.reasoningField ?: enriched.reasoningField,
                                supportsTemperature = draftBeforeDiscovery.supportsTemperature ?: metadata.supportsTemperature,
                            )
                            capabilityModel = metadata.applyTo(capabilityModel)
                            capabilityDiscoveryMessage = metadata.summary()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            capabilityDiscoveryMessage =
                                "Automatic NVIDIA model-card discovery was unavailable; saved with current capabilities."
                        } finally {
                            discoveringCapabilities = false
                        }
                    }
                    val saved = ModelRepository.saveModel(provider.id, modelToSave)
                    RuntimeConfigRepository.syncToRemotePreferences(EtaApp.serviceInstance)
                    Toast.makeText(
                        context,
                        resources.getString(R.string.provider_model_saved, saved.displayName),
                        Toast.LENGTH_SHORT,
                    ).show()
                    onBack()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (throwable: Throwable) {
                    Toast.makeText(
                        context,
                        throwable.message ?: resources.getString(R.string.page_save_failed_40525a),
                        Toast.LENGTH_SHORT,
                    ).show()
                } finally {
                    isSaving = false
                }
            }
        }
    }

    val onConfirmDelete: () -> Unit = {
        if (!isSaving && !isNew) {
            scope.launch {
                isSaving = true
                try {
                    ModelRepository.deleteModel(provider.id, initialModel.id)
                    RuntimeConfigRepository.syncToRemotePreferences(EtaApp.serviceInstance)
                    showDeleteDialog = false
                    Toast.makeText(
                        context,
                        resources.getString(R.string.provider_model_deleted, initialModel.displayName),
                        Toast.LENGTH_SHORT,
                    ).show()
                    onDeleted()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (throwable: Throwable) {
                    showDeleteDialog = false
                    Toast.makeText(
                        context,
                        throwable.message ?: resources.getString(R.string.provider_delete_failed),
                        Toast.LENGTH_SHORT,
                    ).show()
                } finally {
                    isSaving = false
                }
            }
        }
    }

    val thinkingTitle = stringResource(
        if (nativeGemini) R.string.provider_i18n_gemini_thinking_levels else R.string.ui_support_thinking_5b9e4c,
    )
    val thinkingSummary = if (nativeGemini) {
        stringResource(R.string.provider_i18n_gemini_thinking_summary)
    } else if (reasoningOverrideActive) {
        stringResource(R.string.page_covered_model_automatic_capabilities_3fa7d4)
    } else {
        stringResource(
            if (capabilityModel.reasoning == true) R.string.provider_auto_reasoning_detected
            else R.string.provider_auto_reasoning_unknown,
        )
    }
    val effortHelp = stringResource(
        when {
            vertexGemini -> R.string.provider_i18n_vertex_effort_help
            nativeGemini -> R.string.provider_i18n_gemini_effort_help
            else -> R.string.ui_only_check_the_ranges_actually_supported_by_the_mode_2c343d
        },
    )
    val deleteConfirmText = stringResource(
        if (isSaving) R.string.page_deleting_6f941d else R.string.page_delete_3755f5,
    )

    ScaffoldPage(
        title = pageTitle,
        onBack = onBack,
        modifier = Modifier.imePadding(),
        actions = {
            TopBarActionButton(
                icon = MiuixIcons.Symbol.Ok,
                contentDescription = stringResource(R.string.action_save),
                enabled = canSave,
                onClick = onSave,
            )
        },
        overlay = {
            if (!isNew) {
                GlassDialog(
                    show = showDeleteDialog,
                    backdrop = currentGlassOverlayBackdrop(),
                    title = stringResource(R.string.ui_delete_model_cf24da),
                    summary = stringResource(R.string.provider_model_delete_summary, initialModel.displayName),
                    onDismissRequest = { if (!isSaving) showDeleteDialog = false },
                ) {
                    DialogActions(
                        confirmText = deleteConfirmText,
                        cancelEnabled = !isSaving,
                        confirmEnabled = !isSaving,
                        destructive = true,
                        onCancel = { showDeleteDialog = false },
                        onConfirm = onConfirmDelete,
                    )
                }
            }
        },
    ) {
        item(key = "basic") {
            SmallTitle(text = stringResource(R.string.provider_i18n_model_section_basic))
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 8.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    TextField(
                        state = displayNameState,
                        enabled = !isSaving,
                        lineLimits = TextFieldLineLimits.SingleLine,
                        label = stringResource(R.string.ui_display_name_ed16be),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    TextField(
                        state = modelIdState,
                        enabled = !isSaving,
                        lineLimits = TextFieldLineLimits.SingleLine,
                        label = "Model ID",
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Ascii,
                            imeAction = ImeAction.Next,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    modelIdError?.let { errorText ->
                        Text(
                            text = errorText,
                            style = MiuixTheme.textStyles.footnote2,
                            color = StatusError,
                            modifier = Modifier.padding(start = 4.dp),
                        )
                    }
                    TextField(
                        state = contextWindowState,
                        enabled = !isSaving,
                        lineLimits = TextFieldLineLimits.SingleLine,
                        inputTransformation = DecimalDigits,
                        label = stringResource(R.string.ui_context_length_tokens_227860),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                            imeAction = ImeAction.Next,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        contextWindowPresets.forEach { preset ->
                            ChoiceChip(
                                text = formatCompactTokenCount(preset),
                                selected = contextValue == preset,
                                onClick = { contextWindowState.setTextAndPlaceCursorAtEnd(preset.toString()) },
                                enabled = !isSaving,
                            )
                        }
                    }
                    TextField(
                        state = maxOutputTokensState,
                        enabled = !isSaving,
                        lineLimits = TextFieldLineLimits.SingleLine,
                        inputTransformation = DecimalDigits,
                        label = stringResource(R.string.provider_i18n_max_output_tokens_label),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                            imeAction = ImeAction.Done,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            val basicFootnoteError = when {
                contextError != null && contextText.isNotBlank() ->
                    stringResource(R.string.provider_context_window_invalid)
                maxOutputError != null -> maxOutputError
                else -> null
            }
            val basicFootnoteText = basicFootnoteError ?: when {
                contextText.isBlank() -> stringResource(R.string.provider_context_window_hint)
                maxOutputText.isBlank() && initialModel.maxOutputTokens != null ->
                    stringResource(
                        R.string.provider_i18n_max_output_tokens_fallback,
                        formatCompactTokenCount(initialModel.maxOutputTokens),
                    )
                contextValue != null && contextValue !in contextWindowPresets ->
                    stringResource(R.string.provider_context_window_value, formatCompactTokenCount(contextValue))
                else -> stringResource(R.string.provider_context_window_usage)
            }
            SectionFootnote(
                text = basicFootnoteText,
                color = if (basicFootnoteError != null) {
                    StatusError
                } else {
                    MiuixTheme.colorScheme.onSurfaceVariantSummary
                },
            )
            if (isNvidiaProvider) {
                val sourceDetails = buildList {
                    capabilityModel.upstreamContextWindow?.let {
                        add("Upstream model-card / architecture maximum: ${formatCompactTokenCount(it)} tokens.")
                    }
                    capabilityModel.reasoningField?.let { add("Reasoning response field: $it.") }
                    capabilityModel.reasoningRequestFormat?.let { add("Reasoning request control: $it.") }
                    capabilityModel.capabilitySourceUrl?.let { add("Source: $it") }
                }.joinToString("\n")
                if (sourceDetails.isNotBlank()) {
                    SectionFootnote(text = sourceDetails)
                }
            }
        }

        if (isNvidiaProvider) {
            item(key = "nvidia-capabilities") {
                SmallTitle(text = "NVIDIA model capabilities")
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 8.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TextButton(
                            text = if (probingEndpoint) "Testing configured NVIDIA endpoint…" else "Verify capabilities against NVIDIA endpoint",
                            enabled = !isSaving && !discoveringCapabilities && !probingEndpoint &&
                                modelIdState.text.isNotBlank() && provider.apiKey.isNotBlank(),
                            onClick = {
                                scope.launch {
                                    probingEndpoint = true
                                    capabilityDiscoveryMessage = ""
                                    try {
                                        imageSupportOverride = null
                                        toolSupportOverride = null
                                        reasoningSupportOverride = null
                                        val probeModel = capabilityModel.copy(
                                            modelId = modelIdState.text.toString().trim(),
                                            baseUrlOverride = rawBaseUrlOverride.takeIf(String::isNotBlank)
                                                ?: capabilityModel.baseUrlOverride,
                                        )
                                        val probe = NvidiaModelCapabilityProbe.run(provider, probeModel)
                                        capabilityModel = probe.applyTo(capabilityModel)
                                        probe.reasoningField?.let {
                                            reasoningFieldState.setTextAndPlaceCursorAtEnd(it)
                                        }
                                        if (probe.reasoningField != null) {
                                            reasoningEnabled = true
                                            reasoningOverrideActive = false
                                        }
                                        capabilityDiscoveryMessage = probe.summary()
                                    } catch (failure: CancellationException) {
                                        throw failure
                                    } catch (failure: Throwable) {
                                        capabilityDiscoveryMessage = failure.message
                                            ?: "NVIDIA endpoint capability test failed."
                                    } finally {
                                        probingEndpoint = false
                                    }
                                }
                            },
                        )
                        TextButton(
                            text = if (discoveringCapabilities) "Reading NVIDIA Model Card…" else "Discover from NVIDIA Model Card",
                            enabled = !isSaving && !discoveringCapabilities && !probingEndpoint && modelIdState.text.isNotBlank(),
                            onClick = {
                                scope.launch {
                                    discoveringCapabilities = true
                                    capabilityDiscoveryMessage = ""
                                    try {
                                        val metadata = NvidiaModelCapabilityDiscovery.discover(
                                            modelIdState.text.toString().trim(),
                                        )
                                        capabilityModel = metadata.applyTo(capabilityModel)
                                        metadata.reasoningField?.let {
                                            reasoningFieldState.setTextAndPlaceCursorAtEnd(it)
                                        }
                                        metadata.reasoningRequestFormat?.let {
                                            reasoningRequestFormatState.setTextAndPlaceCursorAtEnd(it)
                                        }
                                        if (capabilityModel.contextWindowOverride == null && metadata.contextWindow != null) {
                                            contextWindowState.setTextAndPlaceCursorAtEnd(metadata.contextWindow.toString())
                                        }
                                        if (!reasoningOverrideActive && metadata.reasoning != null) {
                                            reasoningEnabled = metadata.reasoning
                                            selectedEffortWires = (capabilityModel.reasoningCapabilities
                                                ?.selectableEfforts
                                                ?.toSet()
                                                .orEmpty() + ReasoningEffort.DEFAULT)
                                                .map { it.wireValue }
                                        }
                                        capabilityDiscoveryMessage = metadata.summary()
                                    } catch (failure: CancellationException) {
                                        throw failure
                                    } catch (failure: Throwable) {
                                        capabilityDiscoveryMessage = failure.message ?: "NVIDIA metadata discovery failed."
                                    } finally {
                                        discoveringCapabilities = false
                                    }
                                }
                            },
                        )
                        SwitchPreference(
                            title = "Image input / Camera",
                            summary = "Only enable when the hosted model accepts image input.",
                            checked = imageSupported,
                            enabled = !isSaving && !discoveringCapabilities && !probingEndpoint,
                            onCheckedChange = { imageSupportOverride = it },
                        )
                        SwitchPreference(
                            title = "Function calling / Agent tools",
                            summary = "Controls whether CNAI sends tool schemas, including web and terminal tools.",
                            checked = toolCallingSupported,
                            enabled = !isSaving && !discoveringCapabilities && !probingEndpoint,
                            onCheckedChange = { toolSupportOverride = it },
                        )
                        SwitchPreference(
                            title = "Video input",
                            summary = "Records video modality support from the model card; it does not by itself enable video upload in chat.",
                            checked = videoSupported,
                            enabled = !isSaving && !discoveringCapabilities && !probingEndpoint,
                            onCheckedChange = { videoSupportOverride = it },
                        )
                        SwitchPreference(
                            title = "Audio input",
                            summary = "Records audio modality support from the model card; chat audio upload still depends on the supported app input path.",
                            checked = audioSupported,
                            enabled = !isSaving && !discoveringCapabilities && !probingEndpoint,
                            onCheckedChange = { audioSupportOverride = it },
                        )
                        SwitchPreference(
                            title = "Structured output",
                            summary = "Advertises JSON / schema-constrained output support.",
                            checked = structuredOutputSupported,
                            enabled = !isSaving && !discoveringCapabilities && !probingEndpoint,
                            onCheckedChange = { structuredOutputOverride = it },
                        )
                        SwitchPreference(
                            title = "Reasoning support",
                            summary = "Whether this model exposes a reasoning response channel. The request-control field below is model-specific.",
                            checked = reasoningSupported,
                            enabled = !isSaving && !discoveringCapabilities && !probingEndpoint,
                            onCheckedChange = { supported ->
                                reasoningSupportOverride = supported
                                if (supported) {
                                    reasoningEnabled = true
                                    reasoningOverrideActive = false
                                } else {
                                    reasoningEnabled = false
                                    reasoningOverrideActive = false
                                }
                            },
                        )
                        TextField(
                            state = reasoningRequestFormatState,
                            enabled = !isSaving && !discoveringCapabilities && !probingEndpoint,
                            lineLimits = TextFieldLineLimits.SingleLine,
                            label = "Reasoning request format (optional)",
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Ascii,
                                imeAction = ImeAction.Done,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        TextField(
                            state = reasoningFieldState,
                            enabled = !isSaving && !discoveringCapabilities && !probingEndpoint,
                            lineLimits = TextFieldLineLimits.SingleLine,
                            label = "Reasoning response field (optional)",
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Ascii,
                                imeAction = ImeAction.Done,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        SectionFootnote(
                            text = "Use the exact field demonstrated by this model's card, e.g. chat_template_kwargs.enable_thinking or reasoning_effort. Leave blank if the endpoint does not document a request control.",
                        )
                        if (imageSupportOverride != null || toolSupportOverride != null ||
                            videoSupportOverride != null || audioSupportOverride != null ||
                            structuredOutputOverride != null ||
                            reasoningSupportOverride != null
                        ) {
                            BasicComponent(
                                title = "Restore automatic capabilities",
                                titleColor = BasicComponentDefaults.titleColor(color = MiuixTheme.colorScheme.primary),
                                enabled = !isSaving,
                                onClick = {
                                    imageSupportOverride = null
                                    toolSupportOverride = null
                                    videoSupportOverride = null
                                    audioSupportOverride = null
                                    structuredOutputOverride = null
                                    reasoningSupportOverride = null
                                    resetAutomaticReasoning()
                                },
                            )
                        }
                        if (capabilityDiscoveryMessage.isNotBlank()) {
                            Text(
                                text = capabilityDiscoveryMessage,
                                style = MiuixTheme.textStyles.footnote2,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                        }
                    }
                }
                SectionFootnote(
                    text = "Hosted NVIDIA Build limits take priority over Hugging Face upstream limits. A deployment can still be configured lower; edit Context Length above to use its effective limit.",
                )
            }
        }

        if (
            !isNvidiaProvider ||
            (reasoningSupported &&
                reasoningRequestFormatState.text.toString().trim() in Model.KNOWN_NVIDIA_REASONING_REQUEST_FORMATS)
        ) {
        item(key = "thinking") {
            SmallTitle(text = stringResource(R.string.provider_i18n_model_section_thinking))
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 8.dp),
            ) {
                SwitchPreference(
                    title = thinkingTitle,
                    summary = thinkingSummary,
                    checked = reasoningEnabled,
                    enabled = !isSaving,
                    onCheckedChange = { enabled ->
                        reasoningOverrideActive = true
                        reasoningEnabled = enabled
                    },
                )
                if (reasoningEnabled) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, top = 4.dp, end = 16.dp, bottom = 14.dp),
                    ) {
                        availableEfforts.forEach { effort ->
                            val checked = effort in selectedReasoningEfforts
                            ChoiceChip(
                                text = effort.displayName,
                                selected = checked,
                                onClick = {
                                    reasoningOverrideActive = true
                                    val next = if (checked) {
                                        selectedReasoningEfforts - effort
                                    } else {
                                        selectedReasoningEfforts + effort
                                    }
                                    selectedEffortWires = next.map { it.wireValue }
                                },
                                enabled = !isSaving,
                            )
                        }
                    }
                }
                if (reasoningOverrideActive) {
                    BasicComponent(
                        title = stringResource(R.string.ui_restore_automatic_8d4e1e),
                        titleColor = BasicComponentDefaults.titleColor(color = MiuixTheme.colorScheme.primary),
                        enabled = !isSaving,
                        onClick = ::resetAutomaticReasoning,
                    )
                }
            }
            SectionFootnote(text = effortHelp)
        }
        }

        if (allowProtocolOverride) {
            item(key = "protocol") {
                SmallTitle(text = stringResource(R.string.provider_i18n_model_protocol_title))
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(bottom = if (showBaseUrlOverride) 12.dp else 8.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            ChoiceChip(
                                text = stringResource(R.string.provider_i18n_model_protocol_inherit),
                                selected = protocolOverride == null,
                                onClick = {
                                    protocolOverrideWire = null
                                    baseUrlOverrideState.setTextAndPlaceCursorAtEnd("")
                                },
                                enabled = !isSaving,
                            )
                            ApiProtocol.MODEL_OVERRIDABLE.forEach { protocol ->
                                ChoiceChip(
                                    text = protocol.shortLabel,
                                    selected = protocolOverride == protocol,
                                    onClick = { protocolOverrideWire = protocol.wireId },
                                    enabled = !isSaving,
                                )
                            }
                        }
                        if (showBaseUrlOverride) {
                            TextField(
                                state = baseUrlOverrideState,
                                enabled = !isSaving,
                                lineLimits = TextFieldLineLimits.SingleLine,
                                label = stringResource(R.string.provider_i18n_model_base_url_override_label),
                                useLabelAsPlaceholder = true,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Uri,
                                    imeAction = ImeAction.Done,
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            if (baseUrlOverrideError != null) {
                                Text(
                                    text = baseUrlOverrideError,
                                    style = MiuixTheme.textStyles.footnote2,
                                    color = StatusError,
                                    modifier = Modifier.padding(start = 4.dp),
                                )
                            } else {
                                overrideEndpointPreview?.let { preview ->
                                    Text(
                                        text = "POST $preview",
                                        style = MiuixTheme.textStyles.footnote2.copy(fontFamily = FontFamily.Monospace),
                                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                        softWrap = true,
                                        modifier = Modifier.padding(start = 4.dp),
                                    )
                                }
                            }
                        }
                    }
                }
                if (!showBaseUrlOverride) {
                    SectionFootnote(
                        text = stringResource(
                            R.string.provider_i18n_model_protocol_inherit_hint,
                            providerProtocol.displayName,
                        ),
                    )
                }
            }
        }

        providerCustomBodyEditor(
            customBodyJson = customBodyJson,
            onCustomBodyJsonChange = { customBodyJson = it },
            expanded = customBodyExpanded,
            onExpandedChange = { customBodyExpanded = it },
            summaryRes = R.string.provider_i18n_custom_body_model_summary,
            thinkingEnabled = reasoningEnabled,
            enabled = !isSaving,
        )

        if (!isNew) {
            item(key = "delete") {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(top = 4.dp, bottom = 12.dp),
                ) {
                    BasicComponent(
                        title = stringResource(R.string.ui_delete_model_cf24da),
                        titleColor = BasicComponentDefaults.titleColor(color = MiuixTheme.colorScheme.error),
                        enabled = !isSaving,
                        onClick = { showDeleteDialog = true },
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionFootnote(
    text: String,
    color: Color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
) {
    Text(
        text = text,
        style = MiuixTheme.textStyles.footnote1,
        color = color,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 28.dp, end = 28.dp, bottom = 14.dp),
    )
}
