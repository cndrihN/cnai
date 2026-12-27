package com.cndrih.cnai.agent.model

import com.cndrih.cnai.agent.model.provider.AgentModelClient
import org.json.JSONObject

/** Stops repeated terminal argument/session failures within one Agent run. */
internal class TerminalToolFailureGuard(
    private val failureThreshold: Int = 2,
) {
    init { require(failureThreshold >= 2) }

    var isBlocked: Boolean = false
        private set

    private var lastFailureKey: String? = null
    private var consecutiveFailures = 0

    fun record(call: AgentModelClient.ToolCall, result: AgentModelClient.ToolResult): Boolean {
        if (isBlocked || call.name != "terminal") return isBlocked
        val payload = runCatching { JSONObject(result.content) }.getOrNull()
        if (payload == null || payload.optBoolean("ok", true)) {
            reset()
            return false
        }
        val code = payload.optString("code").trim().uppercase()
        val family = when (code) {
            "COMMAND_REQUIRED", "INVALID_ARGUMENT", "INVALID_TOOL_ARGUMENTS" -> "ARGUMENT"
            "SESSION_NOT_FOUND", "SESSION_ID_REQUIRED" -> "SESSION"
            "UNSUPPORTED_TERMINAL_ACTION" -> "ACTION"
            else -> {
                reset()
                return false
            }
        }
        val action = runCatching {
            JSONObject(call.argumentsJson.ifBlank { "{}" }).optString("action").ifBlank { "exec" }.lowercase()
        }.getOrDefault("exec")
        val key = "$action:$family"
        consecutiveFailures = if (key == lastFailureKey) consecutiveFailures + 1 else 1
        lastFailureKey = key
        if (consecutiveFailures >= failureThreshold) isBlocked = true
        return isBlocked
    }

    private fun reset() {
        lastFailureKey = null
        consecutiveFailures = 0
    }
}
