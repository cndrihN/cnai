package com.cndrih.cnai.agent.terminal.linux

import com.cndrih.cnai.data.datastore.SettingsDataStore
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull

/**
 * One process-wide approval broker for AI commands, manual terminal actions and CNAI installers.
 * Only the in-app dialog can resolve a pending request; chat text cannot approve it.
 */
internal object DownloadApprovalCoordinator {
    data class Request(
        val id: String,
        val source: String,
        val environment: String,
        val operation: String,
    ) {
        val summary: String
            get() = buildString {
                append("Source: ").append(source)
                append("\nEnvironment: ").append(environment)
                append("\nOperation:\n").append(operation)
                append("\n\nApproval applies only to this operation. A changed command or package list needs a new approval.")
            }
    }

    private data class ActiveRequest(
        val request: Request,
        val answer: CompletableDeferred<Boolean>,
    )

    private val requestMutex = Mutex()
    private val stateLock = Any()
    private var active: ActiveRequest? = null
    private val mutablePending = MutableStateFlow<Request?>(null)
    val pending: StateFlow<Request?> = mutablePending.asStateFlow()

    suspend fun requestApproval(
        source: String,
        environment: String,
        operation: String,
    ): Boolean {
        if (!approvalRequired()) return true
        requestMutex.lock()
        var activeRequest: ActiveRequest? = null
        try {
            if (!approvalRequired()) return true
            val request = Request(
                id = UUID.randomUUID().toString(),
                source = source.trim().take(100).ifBlank { "CNAI" },
                environment = environment.trim().take(100).ifBlank { "Unknown environment" },
                operation = safePreview(operation),
            )
            val pendingRequest = ActiveRequest(request, CompletableDeferred())
            activeRequest = pendingRequest
            synchronized(stateLock) {
                active = pendingRequest
                mutablePending.value = request
            }
            return withTimeoutOrNull(REQUEST_TIMEOUT_MS) {
                coroutineScope {
                    val userAnswer = async { pendingRequest.answer.await() }
                    val policyDisabled = async {
                        SettingsDataStore.settingsFlow().first { !it.requireDownloadApproval }
                        true
                    }
                    try {
                        select {
                            userAnswer.onAwait { it }
                            policyDisabled.onAwait { it }
                        }
                    } finally {
                        userAnswer.cancel()
                        policyDisabled.cancel()
                    }
                }
            } ?: false
        } finally {
            synchronized(stateLock) {
                if (active?.request?.id == activeRequest?.request?.id) {
                    active = null
                    mutablePending.value = null
                }
            }
            requestMutex.unlock()
        }
    }

    /** Stale and duplicate dialog button taps are rejected. */
    fun respond(requestId: String, approved: Boolean): Boolean {
        val request = synchronized(stateLock) { active } ?: return false
        if (request.request.id != requestId) return false
        return request.answer.complete(approved)
    }

    private suspend fun approvalRequired(): Boolean = try {
        SettingsDataStore.settings().requireDownloadApproval
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        true
    }

    private fun safePreview(operation: String): String {
        var preview = operation.trim().take(MAX_PREVIEW_CHARS)
        preview = preview.replace(
            Regex("""(?i)(--(?:password|passwd|token|api[-_]?key|secret)(?:=|\s+))\S+"""),
            "$1[REDACTED]",
        )
        preview = preview.replace(
            Regex("""(?i)((?:authorization:\s*bearer|token\s*[:=])\s*)\S+"""),
            "$1[REDACTED]",
        )
        preview = preview.replace(
            Regex("""(?i)([?&](?:token|api[-_]?key|key|secret|password)=)[^&\s]+"""),
            "$1[REDACTED]",
        )
        return preview.ifBlank { "Unknown download or installation operation" }
    }

    private const val REQUEST_TIMEOUT_MS = 15 * 60 * 1000L
    private const val MAX_PREVIEW_CHARS = 1_200
}
