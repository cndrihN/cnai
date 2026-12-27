package com.cndrih.cnai.agent.terminal.linux

import android.content.Context
import com.cndrih.cnai.agent.tool.ToolExecutionDecision
import java.security.MessageDigest
import org.json.JSONObject

/**
 * One-shot, conversation-scoped approval for agent-triggered package/artifact downloads.
 * The model cannot approve its own request: consent is accepted only from a later user turn,
 * for the exact same tool/action/environment/command fingerprint.
 */
internal class LinuxDownloadConsentGate(
    context: Context,
    conversationScope: String,
    private val defaultLinuxEnvironment: String = "linux",
) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )
    private val preferenceKey = "pending_" + sha256(conversationScope.ifBlank { "unscoped" })

    fun evaluate(
        toolName: String,
        args: JSONObject,
        currentUserMessage: String,
        currentRunId: String,
    ): ToolExecutionDecision {
        val plan = downloadPlan(toolName, args) ?: return ToolExecutionDecision.Allow
        val signature = sha256(
            plan.toolName + "\u0000" + plan.action + "\u0000" + plan.environment + "\u0000" + plan.operation,
        )
        val now = System.currentTimeMillis()
        val pending = preferences.getString(preferenceKey, null)
            ?.let { runCatching { JSONObject(it) }.getOrNull() }
            ?.takeIf { now - it.optLong("created_at", 0L) in 0..PENDING_TTL_MS }

        if (pending?.optString("signature") == signature) {
            val originRunId = pending.optString("origin_run_id")
            val decision = userDecision(currentUserMessage)
            if (pending.optString("status") == "declined") {
                if (originRunId != currentRunId && decision == UserDecision.APPROVE) {
                    // A later explicit change of mind may re-authorise this exact plan once.
                    preferences.edit().remove(preferenceKey).commit()
                    return ToolExecutionDecision.Allow
                }
                return ToolExecutionDecision.Reject(
                    code = "DOWNLOAD_CONSENT_DECLINED",
                    message = "The user declined this exact download/install plan. Do not retry it. Check usable Ubuntu, Debian and Alpine environments for an already-installed alternative; otherwise cancel and explain what is missing. Only a fresh explicit user approval in a later turn can reverse this decline.",
                )
            }
            if (originRunId == currentRunId) {
                return pendingDecision(plan, "The model must ask the user and wait for a separate reply; it cannot approve the download in the same run.")
            }
            when (decision) {
                UserDecision.DECLINE -> {
                    val declined = JSONObject(pending.toString())
                        .put("status", "declined")
                        .put("declined_at", now)
                    preferences.edit().putString(preferenceKey, declined.toString()).commit()
                    return ToolExecutionDecision.Reject(
                        code = "DOWNLOAD_CONSENT_DECLINED",
                        message = "The user declined this download/install plan. Do not retry it. Check usable Ubuntu, Debian and Alpine environments for an already-installed alternative; otherwise cancel and explain what is missing.",
                    )
                }
                UserDecision.APPROVE -> {
                    // Approval is single-use and tied to the exact same command fingerprint.
                    preferences.edit().remove(preferenceKey).commit()
                    return ToolExecutionDecision.Allow
                }
                UserDecision.NONE -> return pendingDecision(
                    plan,
                    "No explicit approval was found in the user's latest message. Wait; do not retry or change the command.",
                )
            }
        }

        val record = JSONObject()
            .put("signature", signature)
            .put("origin_run_id", currentRunId)
            .put("created_at", now)
        if (!preferences.edit().putString(preferenceKey, record.toString()).commit()) {
            return ToolExecutionDecision.Reject(
                code = "DOWNLOAD_CONSENT_STORAGE_FAILED",
                message = "Could not safely record the pending download approval. Do not run the download or installation.",
            )
        }
        return pendingDecision(plan, "Ask the user to approve this specific plan, and do not run it until they reply affirmatively in a later message.")
    }

    private fun pendingDecision(plan: DownloadPlan, instruction: String) = ToolExecutionDecision.Reject(
        code = "DOWNLOAD_CONSENT_REQUIRED",
        message = buildString {
            appendLine("User approval required before any network download or package installation.")
            appendLine("Target environment: " + plan.environment)
            appendLine("Operation: " + plan.action)
            appendLine("Tool: " + plan.toolName)
            appendLine("Command/operation preview: " + safePreview(plan.operation))
            appendLine(instruction)
            append("After approval, retry only this exact operation. A changed command or package list requires a new approval.")
        },
    )

    private fun downloadPlan(toolName: String, args: JSONObject): DownloadPlan? {
        val action = args.optString("action").ifBlank { "exec" }.lowercase()
        val operation: String
        when (toolName) {
            "terminal" -> {
                operation = when (action) {
                    "exec" -> args.optString("command")
                    "interactive_write" -> args.optString("input")
                    else -> return null
                }
            }
            "terminal_job", "terminal_daemon" -> {
                if (action != "start") return null
                operation = args.optString("command")
            }
            "skills_install_from_github" -> {
                operation = args.toString()
                return DownloadPlan(
                    toolName = toolName,
                    action = action,
                    environment = "CNAI skill installer",
                    operation = operation,
                )
            }
            else -> return null
        }
        if (operation.isBlank() || !requiresDownload(operation)) return null
        val environment = args.optString("environment").ifBlank { defaultLinuxEnvironment + " (saved selection)" }
        return DownloadPlan(toolName, action, environment, operation)
    }

    companion object {
        private const val PREFERENCES_NAME = "cn_linux_download_consent_v1"
        private const val PENDING_TTL_MS = 2 * 60 * 60 * 1000L

        internal fun requiresDownload(operation: String): Boolean {
            val value = operation.trim()
            if (value.isBlank()) return false
            val apt = Regex(
                """(?i)(?:^|[\n;&|("'])\s*(?:(?:sudo|command|env)\s+)*(?:apt(?:-get)?|cn-apt)\s+(?:--?[A-Za-z][\w-]*(?:=\S+)?\s+)*(?:update|install|reinstall|upgrade|full-upgrade|dist-upgrade|autoremove|download|source)\b""",
            )
            if (apt.containsMatchIn(value)) return true
            val apk = Regex(
                """(?i)(?:^|[\n;&|("'])\s*(?:(?:sudo|command)\s+)*(?:apk|dnf|yum|pacman|zypper)\s+(?:--?[A-Za-z][\w-]*(?:=\S+)?\s+)*(?:add|update|install|upgrade|groupinstall)\b""",
            )
            if (apk.containsMatchIn(value)) return true
            if (Regex("""(?i)(?:^|[\n;&|("'])\s*(?:(?:sudo|command|env)\s+)*(?:curl|wget|aria2c)\b""").containsMatchIn(value)) return true
            if (Regex("""(?i)(?:^|[\n;&|("'])\s*(?:(?:sudo|command)\s+)*(?:busybox\s+)?(?:wget|ftpget|ftpput)\b""").containsMatchIn(value)) return true
            if (Regex("""(?i)(?:^|[\n;&|("'])\s*(?:(?:sudo|command)\s+)*git\s+(?:clone|fetch|pull|submodule\s+update|lfs\s+pull)\b""").containsMatchIn(value)) return true
            if (Regex("""(?i)\b(?:pip(?:3)?|pipx)\s+(?:install|download)\b|\bpython(?:3)?\s+-m\s+pip\s+(?:install|download)\b""").containsMatchIn(value)) return true
            if (Regex("""(?i)\buv\s+(?:pip\s+)?(?:install|tool\s+install|python\s+install|run)\b""").containsMatchIn(value)) return true
            if (Regex("""(?i)\b(?:npm|npx|pnpm|bun)\s+(?:install|ci|add|update|exec|dlx)\b""").containsMatchIn(value)) return true
            if (Regex("""(?i)\byarn(?:\s+(?:add|install|upgrade|dlx))?(?:\s*$|\s+.*(?:add|install|upgrade|dlx)\b)""").containsMatchIn(value)) return true
            if (Regex("""(?i)\bcomposer\s+(?:install|update|require|create-project)\b""").containsMatchIn(value)) return true
            if (Regex("""(?i)\bsdkmanager\b""").containsMatchIn(value)) return true
            if (Regex("""(?i)\bdpkg\s+-i\b""").containsMatchIn(value)) return true
            if (Regex("""(?i)\b(?:go\s+(?:install|mod\s+download|mod\s+tidy|build|test|run)|cargo\s+(?:install|fetch|update|build|check|test|run)|rustup\s+(?:update|toolchain\s+install)|gem\s+install|bundle\s+install)\b""").containsMatchIn(value)) return true
            if (Regex("""(?i)\b(?:gradle|gradlew|mvn|mvnw)\b""").containsMatchIn(value) &&
                !Regex("""(?i)(?:^|[\s;&|])(?:gradle|mvn)\s+--version\b""").containsMatchIn(value) &&
                !Regex("""(?i)\b(?:which|type)\s+(?:\./)?(?:gradle|gradlew|mvn|mvnw)\b|\bcommand\s+-v\s+(?:\./)?(?:gradle|gradlew|mvn|mvnw)\b""").containsMatchIn(value)
            ) return true
            if (Regex("""(?i)\b(?:gh\s+(?:repo\s+clone|release\s+download)|snap\s+install|nix\s+(?:profile\s+install|env\s+-i))\b""").containsMatchIn(value)) return true
            if (Regex("""(?i)\b(?:urlretrieve|urlopen|requests\.get|httpx\.get|urllib\.request)\b""").containsMatchIn(value)) return true
            return Regex("""(?i)\b(?:https?|ftp)://""").containsMatchIn(value) &&
                Regex("""(?i)\b(?:tar|unzip|7z|7zz|curl|wget|aria2c)\b""").containsMatchIn(value)
        }
        internal fun userDecision(message: String): UserDecision {
            val normalized = message.trim().lowercase()
                .replace(Regex("""[\s.!?]+$"""), "")
            if (normalized.isBlank()) return UserDecision.NONE
            val explicitDecline = normalized in setOf(
                "no", "nope", "decline", "reject", "cancel", "stop", "skip", "not now",
            ) || Regex(
                """^(no|nope|decline|reject|cancel|stop|skip|not now)(?:\b|[,;:\s])""",
            ).containsMatchIn(normalized) || Regex(
                """\b(?:don't|do not|never)\s+(?:download|install|proceed|continue|run|do it|go ahead)\b""",
            ).containsMatchIn(normalized)
            if (explicitDecline) return UserDecision.DECLINE
            val explicitApproval = normalized in setOf(
                "yes", "yeah", "yep", "approve", "approved", "accept", "accepted", "proceed",
                "go ahead", "do it", "install it", "download it", "continue", "sure", "okay",
                "ok", "confirm", "i approve", "i accept", "i agree", "please proceed",
                "please go ahead", "please do", "please install it", "please download it",
            ) || Regex(
                """^(yes|yeah|yep|approve|approved|accept|accepted|proceed|go ahead|do it|install it|download it|continue|sure|okay|ok|confirm|i approve|i accept|i agree|please proceed|please go ahead|please do)(?:\b|[,;:\s])""",
            ).containsMatchIn(normalized)
            return if (explicitApproval) UserDecision.APPROVE else UserDecision.NONE
        }
        private fun safePreview(operation: String): String {
            var preview = operation.take(1_200)
            preview = preview.replace(
                Regex("""(?i)(--(?:password|passwd|token|api[-_]?key|secret)(?:=|\s+))\S+"""),
                "$1[REDACTED]",
            )
            preview = preview.replace(
                Regex("""(?i)((?:authorization:\s*bearer|token\s*[:=])\s*)\S+"""),
                "$1[REDACTED]",
            )
            return preview
        }

        private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    private data class DownloadPlan(
        val toolName: String,
        val action: String,
        val environment: String,
        val operation: String,
    )

    internal enum class UserDecision { APPROVE, DECLINE, NONE }
}
