package com.cndrih.cnai.agent.terminal

import org.json.JSONObject

/**
 * Canonicalizes a common model mistake before terminal arguments reach a tool adapter.
 *
 * The terminal runtime already recognizes these aliases in session_id. Adding the explicit
 * environment field here gives custom executors and instrumentation adapters the same routing
 * information while preserving session_id so the runtime can still emit its recovery hint.
 */
internal object TerminalToolArgumentNormalizer {
    private val linuxEnvironmentAliases = setOf("linux", "ubuntu", "debian", "alpine")

    fun normalizeArguments(toolName: String, argumentsJson: String): String {
        if (toolName != "terminal") return argumentsJson

        val arguments = runCatching {
            JSONObject(argumentsJson.ifBlank { "{}" })
        }.getOrNull() ?: return argumentsJson

        val action = arguments.optString("action").trim().ifBlank { "exec" }.lowercase()
        if (action != "exec") return argumentsJson

        val environmentAlias = arguments.optString("session_id").trim().lowercase()
        if (environmentAlias !in linuxEnvironmentAliases) return argumentsJson

        // The runtime gives this recognized alias precedence over a conflicting environment value.
        arguments.put("environment", environmentAlias)
        return arguments.toString()
    }
}
