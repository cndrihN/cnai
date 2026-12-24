package io.github.mangi.eta.agent.terminal

import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/** 在实际命令 Shell 内采样；结果仅描述该进程，不作为后续调用的授权凭据。 */
internal object TerminalExecutionProbe {
    private val shellCommands = listOf("sh", "toybox", "busybox", "cmd", "am", "pm", "dumpsys", "settings", "rg", "grep", "find", "python3", "git", "node", "npm", "curl", "wget", "jq", "sqlite3", "pip3", "apt-get", "ps", "pgrep", "java", "javac", "gradle", "adb", "sdkmanager", "kotlinc", "gcc", "clang", "make", "cmake", "ninja", "apktool", "eta-ps", "cnai-checkout", "eta-android-build")

    fun marker(): String = "__ETA_RUNTIME_${UUID.randomUUID().toString().replace("-", "")}"

    fun script(marker: String): String = """
        printf '$marker:begin\n'
        printf 'uid=%s\n' "${'$'}(id -u 2>/dev/null)"
        printf 'procfs_uid=%s\n' "${'$'}(awk '/^Uid:/ { print ${'$'}2; exit }' /proc/self/status 2>/dev/null)"
        if [ -r /proc/self/uid_map ]; then printf 'uid_map_available=true\n'; else printf 'uid_map_available=false\n'; fi
        if grep -q '^btime ' /proc/stat 2>/dev/null; then printf 'boot_time_available=true\n'; else printf 'boot_time_available=false\n'; fi
        if ps -ef >/dev/null 2>&1; then printf 'ps_usable=true\n'; else printf 'ps_usable=false\n'; fi
        printf 'kernel_release=%s\n' "${'$'}(uname -r 2>/dev/null)"
        printf 'executable=%s\n' "${'$'}(readlink /proc/${'$'}${'$'}/exe 2>/dev/null)"
        if [ -n "${'$'}{KSH_VERSION-}" ]; then printf 'provider=mksh\n';
        elif [ -n "${'$'}{BASH_VERSION-}" ]; then printf 'provider=bash\n';
        elif [ -n "${'$'}{ETA_BUSYBOX-}" ] && [ "${'$'}{ASH_STANDALONE-}" = 1 ]; then printf 'provider=busybox_ash\n';
        else printf 'provider=sh\n'; fi
        for eta_probe_command in ${shellCommands.joinToString(" ")}; do
          command -v "${'$'}eta_probe_command" >/dev/null 2>&1 && printf 'command=%s\n' "${'$'}eta_probe_command"
        done
        unset eta_probe_command
        eta_probe_old_ifs=${'$'}IFS
        IFS=:
        set -- ${'$'}{PATH:-/usr/local/bin:/usr/bin:/bin}
        IFS=${'$'}eta_probe_old_ifs
        eta_probe_count=0
        for eta_probe_dir do
          [ -d "${'$'}eta_probe_dir" ] || continue
          for eta_probe_file in "${'$'}eta_probe_dir"/*; do
            [ -f "${'$'}eta_probe_file" ] && [ -x "${'$'}eta_probe_file" ] || continue
            eta_probe_name=${'$'}{eta_probe_file##*/}
            case "${'$'}eta_probe_name" in ""|*[!A-Za-z0-9_.+-]*) continue ;; esac
            printf 'command=%s\n' "${'$'}eta_probe_name"
            eta_probe_count=${'$'}((eta_probe_count + 1))
            [ "${'$'}eta_probe_count" -ge 256 ] && break 2
          done
        done
        printf '$marker:end\n'
    """.trimIndent()

    data class Output(val text: String, val runtime: JSONObject?, val metadataBytes: Int)

    fun extract(text: String, marker: String, identity: String, environment: TerminalEnvironment): Output {
        val startToken = "$marker:begin\n"
        val start = text.indexOf(startToken)
        if (text.isNotEmpty() && startToken.startsWith(text)) {
            return Output("", null, text.toByteArray(Charsets.UTF_8).size)
        }
        if (start < 0) return Output(text, null, 0)
        val endToken = "$marker:end"
        val end = text.indexOf(endToken, start + startToken.length)
        if (end < 0) return Output(text.take(start), null, text.substring(start).toByteArray(Charsets.UTF_8).size)
        val endExclusive = (end + endToken.length).let { if (text.getOrNull(it) == '\n') it + 1 else it }
        val entries = text.substring(start + startToken.length, end).lineSequence().take(512).toList()
        fun value(key: String): String? = entries.firstOrNull { it.startsWith("$key=") }
            ?.substringAfter('=')?.take(1_024)?.ifBlank { null }
        val observedUid = value("uid")?.toIntOrNull()
        val executable = value("executable")
        val provider = when (executable?.substringAfterLast('/')) {
            "busybox" -> "busybox_ash"
            "mksh" -> "mksh"
            "bash" -> "bash"
            "dash" -> "dash"
            "toybox" -> "toybox_sh"
            else -> value("provider") ?: "unknown"
        }
        val runtime = JSONObject()
            .put("host_identity", identity)
            .put("uid", observedUid ?: JSONObject.NULL)
            .put("uid_scope", if (environment.isLinux) "guest" else "android")
            .put("procfs_uid", value("procfs_uid")?.toIntOrNull() ?: JSONObject.NULL)
            .put("uid_map_available", value("uid_map_available") == "true")
            .put("boot_time_available", value("boot_time_available") == "true")
            .put("ps_usable", value("ps_usable") == "true")
            .put(
                "process_inspector",
                when {
                    entries.any { it == "command=eta-ps" } -> "eta-ps"
                    value("ps_usable") == "true" -> "ps"
                    else -> "/proc status fallback (permission-limited)"
                },
            )
            .put("kernel_release", value("kernel_release") ?: JSONObject.NULL)
            .put("kernel_scope", if (environment.isLinux) "Android host kernel shared by PRoot; the guest userland cannot replace it" else "Android kernel")
            .put(
                "identity_note",
                if (environment.isLinux) "uid is the Linux guest identity; procfs_uid reflects the Android-host process UID where visible. PRoot does not create a separate kernel UID namespace."
                else "uid and procfs_uid describe the Android process identity.",
            )
            .put("shell_provider", provider)
            .put("shell_executable", executable ?: JSONObject.NULL)
            .put(
                "available_commands",
                JSONArray(entries.filter { it.startsWith("command=") }
                    .map { it.substringAfter('=') }
                    .distinct()
                    .sorted()),
            )
            .put("capability_scope", "Commands found on this shell's PATH or available as shell built-ins. This does not imply device permissions or service access.")
        return Output(
            text = text.take(start) + text.substring(endExclusive),
            runtime = runtime,
            metadataBytes = text.substring(start, endExclusive).toByteArray(Charsets.UTF_8).size,
        )
    }
}
