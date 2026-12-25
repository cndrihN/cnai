package com.cndrih.cnai.data.repository.catalog

import com.cndrih.cnai.R
import com.cndrih.cnai.core.AppStrings
import com.cndrih.cnai.data.model.Model
import com.cndrih.cnai.data.model.ModelSource
import com.cndrih.cnai.data.model.ProviderAuthModes
import com.cndrih.cnai.data.repository.RemoteModelSyncResult

internal data class RemoteModelReconciliation(
    val models: List<Model>,
    val result: RemoteModelSyncResult,
)

/** 同一模型保留本地身份与用户覆盖；账号目录可删除旧自动目录，手工配置始终保留。 */
internal fun reconcileRemoteModels(
    existing: List<Model>,
    fetched: List<Model>,
    adoptedModelIds: Set<String>,
    authMode: String,
): RemoteModelReconciliation {
    val accountCatalog = ProviderAuthModes.isOAuth(authMode)
    val adopted = adoptedModelIds.mapTo(mutableSetOf()) { it.normalizedModelId() }
    val remoteByKey = fetched.asSequence()
        .filter { it.modelId.isNotBlank() }
        .distinctBy { it.modelId.normalizedModelId() }
        .associateBy { it.modelId.normalizedModelId() }
    if (remoteByKey.isEmpty() && !accountCatalog) {
        return RemoteModelReconciliation(existing, RemoteModelSyncResult(applied = false))
    }
    val consumed = mutableSetOf<String>()
    val merged = buildList {
        existing.forEach { stored ->
            val key = stored.modelId.normalizedModelId()
            val remote = remoteByKey[key]
            when {
                remote != null -> {
                    consumed += key
                    // 与目录值相同的覆盖值来自上次同步的远端/推断窗口，需要随新目录刷新；
                    // 仅保留用户明确设置的、与目录值不同的手动覆盖（含 Codex 预设的自定义窗口）。
                    val configuredWindow = stored.contextWindowOverride
                        .takeIf { it != stored.contextWindow }
                    add(remote.copy(
                        id = stored.id,
                        modelId = remote.modelId.trim(),
                        displayName = remote.displayName.trim().ifBlank { remote.modelId.trim() },
                        isEnabled = stored.isEnabled,
                        isBuiltIn = stored.isBuiltIn || remote.isBuiltIn,
                        customHeaders = stored.customHeaders,
                        customBody = stored.customBody,
                        // 运行窗口只读覆盖值；用户未填写时才采用远端明确给出的窗口。
                        contextWindow = remote.contextWindow ?: stored.contextWindow,
                        upstreamContextWindow = remote.upstreamContextWindow ?: stored.upstreamContextWindow,
                        capabilitySourceUrl = remote.capabilitySourceUrl ?: stored.capabilitySourceUrl,
                        capabilityProvenance = stored.capabilityProvenance + remote.capabilityProvenance,
                        contextWindowOverride = configuredWindow ?: remote.contextWindow ?: stored.contextWindow,
                        maxOutputTokens = remote.maxOutputTokens ?: stored.maxOutputTokens,
                        maxOutputTokensOverride = stored.maxOutputTokensOverride,
                        // An ID-only catalog response must not erase previously discovered
                        // model capabilities. Explicit remote values still take precedence.
                        inputModalities = remote.inputModalities.takeIf { it.isNotEmpty() } ?: stored.inputModalities,
                        outputModalities = remote.outputModalities.takeIf { it.isNotEmpty() } ?: stored.outputModalities,
                        attachment = remote.attachment ?: stored.attachment,
                        toolCall = remote.toolCall ?: stored.toolCall,
                        reasoning = remote.reasoning ?: stored.reasoning,
                        reasoningCapabilities = remote.reasoningCapabilities ?: stored.reasoningCapabilities,
                        structuredOutput = remote.structuredOutput ?: stored.structuredOutput,
                        supportsTemperature = remote.supportsTemperature ?: stored.supportsTemperature,
                        reasoningField = remote.reasoningField ?: stored.reasoningField,
                        reasoningRequestFormat = remote.reasoningRequestFormat ?: stored.reasoningRequestFormat,
                        reasoningOverride = stored.reasoningOverride,
                        reasoningCapabilitiesOverride = stored.reasoningCapabilitiesOverride,
                        apiProtocolOverride = stored.apiProtocolOverride,
                        baseUrlOverride = stored.baseUrlOverride,
                        source = if (stored.source == ModelSource.MANUAL) ModelSource.MANUAL else ModelSource.REMOTE,
                        createdAt = stored.createdAt,
                    ))
                }
                stored.source == ModelSource.MANUAL || (!accountCatalog && stored.source != ModelSource.REMOTE) -> add(stored)
            }
        }
        remoteByKey.forEach { (key, remote) ->
            if (key !in consumed && key in adopted) {
                require(remote.id.isNotBlank()) {
                    AppStrings.get(
                        R.string.repo_err_remote_model_missing_local_id,
                        "远端模型缺少本地标识",
                    )
                }
                add(remote.copy(
                    modelId = remote.modelId.trim(),
                    displayName = remote.displayName.trim().ifBlank { remote.modelId.trim() },
                    isBuiltIn = false,
                    contextWindowOverride = remote.contextWindow,
                    source = ModelSource.REMOTE,
                ))
            }
        }
    }.mapIndexed { index, model -> model.copy(sortOrder = index) }
    val existingIds = existing.mapTo(mutableSetOf()) { it.id }
    val mergedIds = merged.mapTo(mutableSetOf()) { it.id }
    return RemoteModelReconciliation(merged, RemoteModelSyncResult(
        applied = true,
        fetchedCount = remoteByKey.size,
        addedCount = merged.count { it.id !in existingIds },
        removedCount = existing.count { it.id !in mergedIds },
    ))
}

internal fun String.normalizedModelId(): String = trim().lowercase()
