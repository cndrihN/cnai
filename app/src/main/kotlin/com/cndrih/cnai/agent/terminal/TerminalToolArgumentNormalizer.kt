package com.cndrih.cnai.agent.terminal

import org.json.JSONObject

/** Canonicalizes model-generated terminal arguments before tool dispatch. */
internal object TerminalToolArgumentNormalizer {
    private val aliases = setOf("linux", "ubuntu", "debian", "alpine")
    private val linuxCommands = setOf(
        "ssh", "scp", "sftp", "git", "gh", "python3", "pip3", "node", "npm", "yarn",
        "php", "php8.3", "php8.4", "composer", "apache2", "apache2ctl", "mysqld",
        "mysql", "mysqladmin", "jadx", "java", "javac", "gradle", "kotlinc", "gcc",
        "g++", "clang", "cmake", "ninja", "apt", "apt-get", "dpkg", "apk", "dnf",
        "ffmpeg", "ffprobe", "soffice", "libreoffice", "nmap", "mtr", "iperf3",
        "tcpdump", "traceroute", "socat", "dig", "jq", "gawk",
    )

    fun normalizeArguments(toolName: String, argumentsJson: String): String {
        if (toolName != "terminal") return argumentsJson
        val args = runCatching { JSONObject(argumentsJson.ifBlank { "{}" }) }.getOrNull()
            ?: return argumentsJson
        val action = args.optString("action").trim().ifBlank { "exec" }.lowercase()
        if (action != "exec") return argumentsJson
        args.put("action", "exec")

        val alias = args.optString("session_id").trim().lowercase()
        val hasEnvironment = args.has("environment") && !args.isNull("environment") &&
            args.optString("environment").isNotBlank()
        when {
            alias in aliases -> args.put("environment", alias)
            !hasEnvironment && looksLikeLinuxCommand(args.optString("command")) ->
                args.put("environment", "linux")
        }
        return args.toString()
    }

    private fun looksLikeLinuxCommand(command: String): Boolean {
        if (command.isBlank()) return false
        if (Regex("""(?:^|[\s"'=])/(?:etc/os-release|usr/(?:bin|sbin|local/bin)(?:/|$)|workspace(?:/|$)|root(?:/|$)|opt(?:/|$))""", RegexOption.IGNORE_CASE).containsMatchIn(command)) return true
        return linuxCommands.any { name ->
            Regex(
                """(?:^|[\s;&|({])(?:command\s+-v\s+|which\s+|type\s+)?(?:[^\s;&|]+/)?${Regex.escape(name)}(?=\s|$)""",
                RegexOption.IGNORE_CASE,
            ).containsMatchIn(command)
        }
    }
}
