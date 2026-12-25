package com.cndrih.cnai.ui.screens.providers

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.cndrih.cnai.R
import com.cndrih.cnai.data.model.Model
import com.cndrih.cnai.data.model.ProviderSourceTypes
import com.cndrih.cnai.data.provider.NvidiaModelCapabilityDiscovery
import com.cndrih.cnai.data.provider.ProviderSourceRegistry
import com.cndrih.cnai.data.repository.catalog.RemoteModelCatalog
import com.cndrih.cnai.ui.components.currentGlassOverlayBackdrop
import com.cndrih.cnai.ui.components.glassOverlayFieldBackgroundColor
import com.cndrih.cnai.ui.model.ModelSearchQuery
import com.cndrih.cnai.ui.model.formatCompactTokenCount
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.InputField
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.theme.MiuixTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

/** 一次拉取的待选结果；确认时保留连接和账号绑定，避免将过期目录写到另一连接。 */
internal data class RemoteModelImport(
    val catalog: RemoteModelCatalog,
    val candidates: List<Model>,
)

@Composable
internal fun RemoteModelImportSheet(
    pending: RemoteModelImport?,
    onDismissRequest: () -> Unit,
    onConfirm: (RemoteModelImport, Set<String>) -> Unit,
) {
    var shown by remember { mutableStateOf(pending) }
    if (pending != null) shown = pending
    var selected by remember(pending) { mutableStateOf(emptySet<String>()) }
    val confirmText = if (selected.isNotEmpty()) {
        stringResource(R.string.remote_model_import_confirm, selected.size)
    } else {
        stringResource(R.string.remote_model_import_pick_hint)
    }
    GlassBottomSheet(
        show = pending != null,
        backdrop = currentGlassOverlayBackdrop(),
        progressiveBlur = false,
        title = stringResource(R.string.remote_model_import_title),
        onDismissRequest = onDismissRequest,
        onDismissFinished = { if (pending == null) shown = null },
        insideMargin = DpSize(0.dp, 0.dp),
    ) { _ ->
        shown?.let { current ->
            key(current) {
                RemoteModelImportContent(
                    pending = current,
                    selected = selected,
                    onSelectionChange = { selected = it },
                    confirmText = confirmText,
                    onConfirm = { enriched, selected -> onConfirm(enriched, selected) },
                )
            }
        }
    }
}

@Composable
private fun RemoteModelImportContent(
    pending: RemoteModelImport,
    selected: Set<String>,
    onSelectionChange: (Set<String>) -> Unit,
    confirmText: String,
    onConfirm: (RemoteModelImport, Set<String>) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isNvidia = remember(pending) {
        ProviderSourceRegistry.resolve(pending.catalog.connection) == ProviderSourceTypes.NVIDIA
    }
    val candidates = remember(pending, context) {
        if (isNvidia) NvidiaModelCapabilityDiscovery.enrichBundled(context, pending.candidates)
        else pending.candidates
    }
    var discovering by remember(pending) { mutableStateOf(false) }
    var discoveryProgress by remember(pending) { mutableStateOf("") }
    val effectiveConfirmText = if (discovering) discoveryProgress else confirmText

    fun confirmSelection(ids: Set<String>) {
        if (ids.isEmpty() || discovering) return
        if (!isNvidia) {
            onConfirm(pending, ids)
            return
        }
        scope.launch {
            discovering = true
            discoveryProgress = "Reading capability cards for selected NVIDIA models…"
            try {
                val selectedModels = candidates.filter { it.modelId in ids }
                val semaphore = Semaphore(permits = 3)
                val completed = AtomicInteger(0)
                val discoveries = coroutineScope {
                    selectedModels.map { model ->
                        async(Dispatchers.IO) {
                            semaphore.withPermit {
                                val metadata = try {
                                    NvidiaModelCapabilityDiscovery.discover(model.modelId)
                                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    null
                                }
                                val count = completed.incrementAndGet()
                                withContext(Dispatchers.Main) {
                                    discoveryProgress = "Reading NVIDIA model cards: $count / ${selectedModels.size}"
                                }
                                model.modelId to metadata?.applyTo(model)
                            }
                        }
                    }.awaitAll()
                }
                val enrichedById = discoveries.mapNotNull { (id, model) -> model?.let { id to it } }.toMap()
                val candidateById = candidates.associateBy { it.modelId }
                val enrichedCandidates = candidates.map { enrichedById[it.modelId] ?: it }
                val enrichedCatalogModels = pending.catalog.models.map { fetched ->
                    enrichedById[fetched.modelId]
                        ?: candidateById[fetched.modelId]
                        ?: fetched
                }
                val enrichedCatalog = RemoteModelCatalog(
                    models = enrichedCatalogModels,
                    connection = pending.catalog.connection,
                    accountBinding = pending.catalog.accountBinding,
                )
                // A model whose public page is missing still imports with unknown fields and remains editable.
                onConfirm(RemoteModelImport(enrichedCatalog, enrichedCandidates), ids)
            } finally {
                discovering = false
                discoveryProgress = ""
            }
        }
    }

    var query by remember { mutableStateOf("") }
    val visible = remember(candidates, query) {
        val search = ModelSearchQuery(query)
        candidates.filter { search.matches(it.displayName, it.modelId) }
    }
    val allVisibleSelected = visible.isNotEmpty() && visible.all { it.modelId in selected }
    val density = LocalDensity.current
    val sheetHeight = with(density) { LocalWindowInfo.current.containerSize.height.toDp() } * 0.72f

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = sheetHeight)
            .navigationBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 24.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.remote_model_import_summary, candidates.size),
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.weight(1f),
            )
            val toggleAll: () -> Unit = {
                val ids = visible.mapTo(mutableSetOf()) { it.modelId }
                onSelectionChange(if (allVisibleSelected) selected - ids else selected + ids)
            }
            val toggleText = stringResource(
                if (allVisibleSelected) R.string.page_select_none_ba20eb else R.string.page_select_all_3e44b2,
            )
            TextButton(
                text = toggleText,
                onClick = toggleAll,
                enabled = visible.isNotEmpty(),
                minWidth = 0.dp,
                minHeight = 32.dp,
                colors = ButtonDefaults.textButtonColorsPrimary(),
                insideMargin = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            )
        }
        InputField(
            query = query,
            onQueryChange = { query = it },
            onSearch = {},
            expanded = false,
            onExpandedChange = {},
            label = stringResource(R.string.ui_search_model_df5586),
            color = glassOverlayFieldBackgroundColor(),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(top = 4.dp, bottom = 6.dp),
        )
        LazyColumn(
            contentPadding = PaddingValues(vertical = 4.dp),
            modifier = Modifier
                .weight(1f, fill = false)
                .fillMaxWidth(),
        ) {
            if (visible.isEmpty()) {
                item(key = "empty") {
                    Text(
                        text = stringResource(R.string.page_no_matching_model_found_ae7e96),
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 48.dp),
                    )
                }
            }
            items(visible, key = { it.modelId }) { model ->
                val checked = model.modelId in selected
                RemoteModelRow(
                    model = model,
                    checked = checked,
                    onToggle = {
                        onSelectionChange(if (checked) selected - model.modelId else selected + model.modelId)
                    },
                )
            }
        }
        TextButton(
            text = effectiveConfirmText,
            onClick = { confirmSelection(selected) },
            enabled = selected.isNotEmpty() && !discovering,
            colors = ButtonDefaults.textButtonColorsPrimary(),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(top = 8.dp, bottom = 12.dp),
        )
    }
}

@Composable
private fun RemoteModelRow(
    model: Model,
    checked: Boolean,
    onToggle: () -> Unit,
) {
    val name = model.displayName.ifBlank { model.modelId }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .squircleSurface(color = Color.Transparent, cornerRadius = 12.dp)
            .clickable(onClick = onToggle)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = name,
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!name.equals(model.modelId, ignoreCase = true)) {
                Text(
                    text = model.modelId,
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val capabilitySummary = buildList {
                model.effectiveContextWindow?.let { add(formatCompactTokenCount(it) + " hosted context") }
                model.upstreamContextWindow
                    ?.takeIf { it != model.effectiveContextWindow }
                    ?.let { add("Upstream " + formatCompactTokenCount(it)) }
                if (model.supportsVision) add("Vision")
                if (model.inputModalities.any { it.equals(Model.VIDEO_MODALITY, ignoreCase = true) }) add("Video")
                if (model.inputModalities.any { it.equals(Model.AUDIO_MODALITY, ignoreCase = true) }) add("Audio")
                when (model.toolCall) {
                    true -> add("Tools")
                    false -> add("No tools")
                    null -> Unit
                }
                if (model.supportsReasoning) add("Reasoning")
                if (model.structuredOutput == true) add("JSON")
                if (model.outputModalities.any { it.equals(Model.AUDIO_MODALITY, ignoreCase = true) }) add("Audio output")
            }.joinToString(" · ")
            if (capabilitySummary.isNotBlank()) {
                Text(
                    text = capabilitySummary,
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Checkbox(
            state = if (checked) ToggleableState.On else ToggleableState.Off,
            onClick = onToggle,
        )
    }
}
