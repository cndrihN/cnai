package com.cndrih.cnai.agent.runtime

import com.cndrih.cnai.agent.runtime.ipc.AgentRuntimeWire
import com.cndrih.cnai.agent.runtime.ipc.AgentUiHandoffPayload

/**
 * Selects a deliberately narrow, no-tools path for ordinary conversation turns.
 *
 * Operational, live-data, attachment, project, roleplay and tool-continuation turns
 * always retain the full agent runtime. This is a per-turn optimization, not a
 * persistent reduction of the user's enabled capabilities.
 */
internal object AgentFastChatPolicy {
    private const val MAX_PROMPT_CHARS = 1_500

    private val liveLookup = Regex(
        """\b(latest|today|tonight|tomorrow|yesterday|right now|currently|current|live|weather|forecast|news|stock|exchange rate|price of|open now|near me|nearby|score)\b""",
        RegexOption.IGNORE_CASE,
    )

    private val lookupAction = Regex(
        """\b(search|look up|find|check|inspect|scan|fetch|browse|visit|monitor|track)\b""",
        RegexOption.IGNORE_CASE,
    )

    private val actionWithResource = Regex(
        """\b(open|launch|tap|click|swipe|scroll|type|send|call|message|set|change|enable|disable|turn on|turn off|install|uninstall|download|upload|delete|remove|edit|create|run|execute|build|compile|deploy|restart|shutdown|connect|disconnect|configure|fix|repair|modify|update|read|write|capture|record|schedule|book|purchase|control|manage)\b""",
        RegexOption.IGNORE_CASE,
    )

    private val resource = Regex(
        """\b(phone|android|app|application|screen|device|terminal|shell|command|file|files|folder|directory|document|repo|repository|github|server|network|router|mikrotik|wifi|bluetooth|location|notification|notifications|sms|calendar|contact|contacts|photo|photos|image|images|video|audio|microphone|camera|mcp|plugin|plugins|skill|skills|project|database|api|website|browser|internet|email|message|messages|alarm|timer|ubuntu|linux|download|downloads|clipboard|settings|battery|hotspot|vpn|call history|conversation history|code|source|script|apk|package|config|configuration|provider|model|branch|commit|release|test|tests|pull request|this|that|it)\b""",
        RegexOption.IGNORE_CASE,
    )

    private val explicitToolIntent = Regex(
        """\\b(tool|tools|tooling|terminal|shell|cli|command line|command execution)\\b""",
        RegexOption.IGNORE_CASE,
    )

    private val anaphoricAction = Regex(
        """\\b(do|make|handle|complete|perform|carry out|take care of|fix|check|run|execute|build|open|modify|update|inspect)\\s+(?:this|that|it|these|those)\\b""",
        RegexOption.IGNORE_CASE,
    )

    private val personalContext = Regex(
        """\b(remember|memory|recall|my history|previous conversation|last conversation|what did i ask|what did we discuss|what do you remember|what do you know about me|who am i|my profile|my preferences|from our chats|in previous chats|my notifications|my calendar|my files|my downloads|my location|my device|on my phone|in my phone|on this device)\b""",
        RegexOption.IGNORE_CASE,
    )

    fun shouldUse(
        request: AgentRuntimeWire.RunRequest,
        roleplayActive: Boolean = false,
        projectActive: Boolean = false,
        scheduledTask: Boolean = false,
    ): Boolean {
        if (request.operation != AgentRuntimeWire.OP_CHAT) return false
        if (request.prompt.isBlank() || request.prompt.length > MAX_PROMPT_CHARS) return false
        if (request.images.isNotEmpty() || request.assistantScreenContext.isNotBlank()) return false
        if (roleplayActive || projectActive || scheduledTask) return false
        if (request.handoff != null && request.handoff.source != AgentRuntimeWire.AGENT_UI_HANDOFF_SOURCE) {
            return false
        }

        request.handoff
            ?.takeIf { it.source == AgentRuntimeWire.AGENT_UI_HANDOFF_SOURCE }
            ?.let { handoff ->
                val payload = AgentUiHandoffPayload.from(handoff.payload)
                if (payload.promptSupplement != null || payload.supplements.isNotEmpty()) return false
            }

        if (request.history.any { message ->
                message.role.equals("tool", ignoreCase = true) ||
                    message.toolCallsJson.isNotBlank() ||
                    message.contentJson.isNotBlank()
            }
        ) return false

        val normalized = request.prompt.trim().replace(Regex("\\s+"), " ").lowercase()
        if (explicitToolIntent.containsMatchIn(normalized) ||
            anaphoricAction.containsMatchIn(normalized) ||
            liveLookup.containsMatchIn(normalized) ||
            lookupAction.containsMatchIn(normalized) ||
            personalContext.containsMatchIn(normalized)
        ) return false

        if (actionWithResource.containsMatchIn(normalized) && resource.containsMatchIn(normalized)) {
            return false
        }

        return true
    }
}
