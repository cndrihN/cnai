package com.cndrih.cnai.agent.terminal.linux

import com.cndrih.cnai.agent.tool.ToolExecutionDecision
import kotlinx.coroutines.runBlocking
import org.json.JSONObject

/** Blocks AI-issued downloads and installs until the app-owned approval dialog answers. */
internal class LinuxDownloadConsentGate(
    private val defaultLinuxEnvironment: String = "linux",
) {
    fun evaluate(toolName: String, args: JSONObject): ToolExecutionDecision {
        val plan = downloadPlan(toolName, args) ?: return ToolExecutionDecision.Allow
        val approved = runBlocking {
            DownloadApprovalCoordinator.requestApproval(
                source = plan.source,
                environment = plan.environment,
                operation = plan.operation,
            )
        }
        return if (approved) {
            ToolExecutionDecision.Allow
        } else {
            ToolExecutionDecision.Reject(
                code = "DOWNLOAD_APPROVAL_DENIED",
                message = "The download or installation was denied, dismissed, or timed out in CNAI's approval dialog. Do not retry it. Explain that it was cancelled and wait for a fresh user request.",
            )
        }
    }

    private fun downloadPlan(toolName: String, args: JSONObject): DownloadPlan? {
        val action = args.optString("action").ifBlank { "exec" }.lowercase()
        val requestedAction = args.optString("action").ifBlank { args.optString("operation") }.lowercase()
        val forceApproval = toolName == "skills_install_from_github" ||
            toolName.contains("download", ignoreCase = true) ||
            toolName.contains("install", ignoreCase = true) ||
            requestedAction in setOf("download", "install", "package_install", "download_file") ||
            args.optBoolean("download") ||
            args.optBoolean("install")
        val operation = when (toolName) {
            "terminal" -> when (action) {
                "exec" -> args.optString("command")
                "interactive_write" -> args.optString("input")
                else -> return null
            }
            "terminal_job", "terminal_daemon" -> {
                if (action != "start") return null
                args.optString("command")
            }
            "skills_install_from_github" -> args.toString()
            else -> {
                if (forceApproval) {
                    args.toString()
                } else {
                    val command = args.optString("command").ifBlank { args.optString("script") }
                    command.takeIf(::requiresDownload) ?: return null
                }
            }
        }
        if (operation.isBlank() || (!forceApproval && !requiresDownload(operation))) return null
        return DownloadPlan(
            source = toolName,
            environment = args.optString("environment")
                .ifBlank { defaultLinuxEnvironment + " (saved selection)" },
            operation = operation,
        )
    }

    companion object {
        internal fun requiresDownload(operation: String): Boolean {
            val value = operation.trim()
            if (value.isBlank()) return false

            val commandStart = """(?:^|[\n;&|(){}"'])\s*(?:(?:sudo|command|env|busybox)\s+)*"""
            val apt = Regex(
                """(?i)${commandStart}(?:apt(?:-get)?|cn-apt)\s+(?:--?[A-Za-z][\w-]*(?:=\S+)?\s+)*(?:update|install|reinstall|upgrade|full-upgrade|dist-upgrade|autoremove|remove|purge|download|source|build-dep)\b""",
            )
            if (apt.containsMatchIn(value)) return true

            val packageManagers = Regex(
                """(?i)${commandStart}(?:apk|cn-apk|pkg|aptitude|dnf|yum|pacman|zypper|brew|flatpak|snap|conda|opkg|winget|choco|scoop)\s+(?:--?[A-Za-z][\w-]*(?:=\S+)?\s+)*(?:add|install|update|upgrade|download|refresh|pull|groupinstall|del|remove|purge|uninstall)\b""",
            )
            if (packageManagers.containsMatchIn(value)) return true

            // emerge and xbps-install encode the install action in the executable name.
            // Require a package operand so help/version queries remain read-only.
            if (Regex("""(?i)${commandStart}emerge\s+(?:--?[A-Za-z][\w-]*(?:=\S+)?\s+)*[^\s-][^\s]*""").containsMatchIn(value)) return true
            if (Regex("""(?i)${commandStart}xbps-install\s+(?:-[A-Za-z]+\s+)*(?!-)[A-Za-z0-9][^\s]*""").containsMatchIn(value)) return true
            if (Regex("""(?i)${commandStart}proot-distro\s+(?:install|remove)\b""").containsMatchIn(value)) return true
            if (Regex("""(?i)${commandStart}nix-env\s+(?:-i[A-Za-z]*|--install)\b|${commandStart}nix\s+profile\s+install\b""").containsMatchIn(value)) return true
            if (Regex("""(?i)^\s*(?:curl|wget)\s+(?:--version|-V|--help|-h)\b""").matches(value)) return false
            val directDownloads = Regex(
                """(?i)${commandStart}(?:curl|wget|aria2c|fetch|ftpget|ftpput|lftp|scp|sftp|rsync)\b""",
            )
            if (directDownloads.containsMatchIn(value)) return true

            if (Regex("""(?i)${commandStart}git\s+(?:clone|fetch|pull|submodule\s+update|lfs\s+pull)\b""").containsMatchIn(value)) return true
            if (Regex("""(?i)${commandStart}gh\s+(?:repo\s+clone|release\s+download)\b""").containsMatchIn(value)) return true
            if (Regex("""(?i)${commandStart}(?:docker|podman)\s+(?:pull|build)\b""").containsMatchIn(value)) return true
            if (Regex("""(?i)${commandStart}docker\s+buildx\s+build\b""").containsMatchIn(value)) return true
            if (Regex("""(?i)${commandStart}dpkg\s+-i\b|${commandStart}rpm\s+-i\b""").containsMatchIn(value)) return true

            if (Regex("""(?i)\b(?:pip(?:3)?|pipx)\s+(?:install|download)\b|\bpython(?:3)?\s+-m\s+pip\s+(?:install|download)\b""").containsMatchIn(value)) return true
            if (Regex("""(?i)\buv\s+(?:pip\s+)?(?:install|tool\s+install|python\s+install|run)\b""").containsMatchIn(value)) return true
            if (Regex("""(?i)\b(?:npm|npx|pnpm|bun)\s+(?:install|ci|add|update|exec|dlx)\b""").containsMatchIn(value)) return true
            if (Regex("""(?i)\byarn(?:\s+(?:add|install|upgrade|dlx))?(?:\s*$|\s+.*(?:add|install|upgrade|dlx)\b)""").containsMatchIn(value)) return true
            if (Regex("""(?i)\bcomposer\s+(?:install|update|require|create-project)\b""").containsMatchIn(value)) return true
            if (Regex("""(?i)\bsdkmanager\b""").containsMatchIn(value)) return true
            if (Regex("""(?i)\b(?:go\s+(?:install|get|mod\s+download|mod\s+tidy|build|test|run)|cargo\s+(?:install|fetch|update|build|check|test|run)|rustup\s+(?:update|toolchain\s+install)|gem\s+install|bundle\s+install)\b""").containsMatchIn(value)) return true
            if (Regex("""(?i)\b(?:gradle|gradlew|mvn|mvnw)\b""").containsMatchIn(value) &&
                !Regex("""(?i)(?:^|[\s;&|])(?:gradle|mvn)\s+--version\b""").containsMatchIn(value) &&
                !Regex("""(?i)\b(?:which|type)\s+(?:\./)?(?:gradle|gradlew|mvn|mvnw)\b|\bcommand\s+-v\s+(?:\./)?(?:gradle|gradlew|mvn|mvnw)\b""").containsMatchIn(value)
            ) return true

            if (Regex("""(?i)\b(?:urlretrieve|urlopen|requests\.(?:get|post)|httpx\.(?:get|post)|urllib\.request)\b""").containsMatchIn(value)) return true
            if (Regex("""(?i)\b(?:https?|ftp)://""").containsMatchIn(value) &&
                Regex("""(?i)\b(?:tar|unzip|7z|7zz|curl|wget|aria2c)\b""").containsMatchIn(value)
            ) return true
            return false
        }
    }

    private data class DownloadPlan(
        val source: String,
        val environment: String,
        val operation: String,
    )
}
