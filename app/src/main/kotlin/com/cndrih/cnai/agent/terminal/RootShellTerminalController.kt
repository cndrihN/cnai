package com.cndrih.cnai.agent.terminal

import com.cndrih.cnai.core.logFailure

import com.cndrih.cnai.core.AgentLogger
import com.cndrih.cnai.agent.tool.requiredText
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import org.json.JSONArray
import org.json.JSONObject
import com.cndrih.cnai.agent.model.provider.AgentModelClient
import com.cndrih.cnai.agent.terminal.files.FileToolDispatcher
import com.cndrih.cnai.agent.terminal.files.FileToolException
import com.cndrih.cnai.agent.terminal.files.LocalFileToolBackend
import com.cndrih.cnai.agent.terminal.files.ShellFileToolBackend
import com.cndrih.cnai.agent.terminal.linux.LinuxEnvironmentPaths
import com.cndrih.cnai.agent.terminal.linux.LinuxLaunchDiagnostics
import com.cndrih.cnai.agent.terminal.linux.ProotCommandBuilder
import com.cndrih.cnai.agent.terminal.linux.SharedFolderMount

internal class RootShellTerminalController(
    private val logger: AgentLogger,
    linuxRootfsPath: String? = null,
    linuxRootfsPathProvider: ((TerminalEnvironment) -> String?)? = null,
    private val processSupervisor: ShellProcessSupervisor = ShellProcessSupervisor(),
    private val detachedSupervisor: DetachedTaskSupervisor? = null,
    private val backgroundJobs: BackgroundTerminalJobs? = null,
    private val linuxSharedMountsProvider: () -> List<SharedFolderMount> = { emptyList() },
    selectedLinuxEnvironmentProvider: () -> TerminalEnvironment = {
        TerminalEnvironment.ALPINE
    },
    private val rootAvailable: () -> Boolean = { TerminalRuntime.rootAvailable },
    executionContext: TerminalExecutionContext? = null,
    private val interactiveTerminalProvider: () -> InteractiveTerminalBridge? = { null },
) : AutoCloseable {
    companion object {
        private const val USER_STORAGE = "/storage/emulated/0"
        private const val MAX_TIMEOUT_SECONDS = 180
        private const val SESSION_OPEN_TIMEOUT_MS = 15_000
        private const val MAX_OUTPUT_CHARS = 16_000
        private const val MAX_COMMAND_OUTPUT_BYTES = 256 * 1024

        internal fun androidCommandNotFoundHint(
            environment: TerminalEnvironment,
            exitCode: Int,
            linuxReady: Boolean,
        ): String? = if (environment == TerminalEnvironment.ANDROID && exitCode == 127 && linuxReady) {
            "当前在 Android Shell 中未找到该命令；完整 Linux 环境已就绪，开发、脚本或数据处理请显式传 environment=\"linux\"。"
        } else {
            null
        }

        internal fun shouldRetryLinuxWithProot(
            environment: TerminalEnvironment,
            backend: LinuxExecutionBackend,
            identity: String,
            exitCode: Int,
            stderr: String,
            prootAvailable: Boolean,
        ): Boolean = environment.isLinux &&
            backend == LinuxExecutionBackend.CHROOT &&
            identity == "root" &&
            exitCode == LinuxLaunchDiagnostics.LAUNCH_PREREQUISITE_MISSING_EXIT_CODE &&
            stderr.lineSequence().any { it.trim() == LinuxLaunchDiagnostics.BUSYBOX_MISSING_MARKER } &&
            prootAvailable

        internal fun attachLinuxPathHintIfNeeded(
            rawResult: String,
            environment: TerminalEnvironment,
            args: JSONObject,
            linuxReady: Boolean,
        ): String {
            if (environment != TerminalEnvironment.ANDROID || !linuxReady) return rawResult
            val candidatePath = args.optString("path").ifBlank { args.optString("cwd") }.trim()
            if (!looksLikeLinuxGuestPath(candidatePath)) return rawResult
            val json = runCatching { JSONObject(rawResult) }.getOrNull() ?: return rawResult
            if (json.optBoolean("ok") || json.optString("code") != "FILE_NOT_FOUND" || json.has("hint")) {
                return rawResult
            }
            return json.put(
                "hint",
                "路径 \"$candidatePath\" 属于 Linux 环境，当前为 environment=\"android\"；请显式传入 environment=\"linux\" 重试。",
            ).toString()
        }

        private fun looksLikeLinuxGuestPath(path: String): Boolean =
            path == "/workspace" ||
                path.startsWith("/workspace/") ||
                path == "/root" ||
                path.startsWith("/root/") ||
                path.startsWith("/home/") ||
                path.startsWith("/usr/") ||
                path.startsWith("/opt/")
    }

    private val sessions = linkedMapOf<String, TerminalSession>()
    private val cleanupStarted = AtomicBoolean(false)
    val executionContext: TerminalExecutionContext = executionContext ?: run {
        val linuxEnvironment = selectedLinuxEnvironmentProvider()
        TerminalExecutionContext(
            linuxEnvironment = linuxEnvironment,
            linuxRootfsPath = if (linuxRootfsPathProvider != null) {
                linuxRootfsPathProvider(linuxEnvironment)
            } else {
                linuxRootfsPath
            },
        )
    }

    fun executeTool(name: String, args: JSONObject): String = when (name) {
        "terminal" -> terminal(args)
        "terminal_job" -> terminalJob(args)
        "terminal_daemon" -> terminalDaemon(args)
        else -> errorJson("UNKNOWN_TOOL", "未知终端工具：$name")
    }

    private fun terminal(args: JSONObject): String = when (args.optString("action", "exec").lowercase()) {
        "open" -> openSession(
            identity = args.optString("identity"),
            cwd = args.optString("cwd").ifBlank { null },
            environment = linuxEnvironmentAlias(args.optString("session_id"))
                ?: args.optString("environment", "android"),
        )
        "exec" -> executeTerminalCommand(args)
        "close" -> closeTerminal(args.optString("session_id"))
        "interactive_open" -> openInteractiveTerminal(args)
        "interactive_read" -> readInteractiveTerminal(args)
        "interactive_write" -> writeInteractiveTerminal(args)
        "interactive_resize" -> resizeInteractiveTerminal(args)
        "interactive_close" -> closeInteractiveTerminal(args)
        else -> errorJson("UNSUPPORTED_TERMINAL_ACTION", "terminal action 不受支持")
    }

    private fun openInteractiveTerminal(args: JSONObject): String {
        val bridge = interactiveTerminalProvider()
            ?: return errorJson("INTERACTIVE_TERMINAL_UNAVAILABLE", "CNAI interactive PTY host is unavailable")
        val environment = normalizeEnvironment(args.optString("environment").ifBlank { "linux" })
        val identity = normalizeIdentity(args.optString("identity").ifBlank { defaultIdentity(environment) })
        environmentPreflight(identity, environment)?.let { return it }
        val cwd = normalizeCwd(args.optString("cwd").ifBlank { null }, environment, identity)
        val cols = args.optInt("cols", 100).coerceIn(40, 240)
        val rows = args.optInt("rows", 32).coerceIn(10, 100)
        val sessionId = bridge.open(environment, identity, cwd, cols, rows)
            ?: return errorJson(
                "INTERACTIVE_PTY_OPEN_FAILED",
                "Could not open an interactive PTY in ${environment.wireName}. Confirm the Linux environment is ready and retry.",
            )
        return JSONObject()
            .put("ok", true)
            .put("tool", "terminal")
            .put("action", "interactive_open")
            .put("session_id", sessionId)
            .put("environment", environment.wireName)
            .put("identity", identity)
            .put("cwd", cwd)
            .put("status", "open")
            .put("pty", true)
            .put("visible_in_cnai_terminal", true)
            .put(
                "instructions",
                "This is a persistent PTY, not a one-shot command. Use interactive_write to send text, newline, or control characters and interactive_read to poll output. The live prompt is visible in CNAI's Terminal screen. GitHub device codes and access tokens are deliberately redacted from interactive_read; the user must read and enter device codes in the on-device Terminal/browser flow, never ask them to paste codes or tokens into chat. Keep this exact session_id for every later action.",
            )
            .toString()
    }

    private fun readInteractiveTerminal(args: JSONObject): String {
        val bridge = interactiveTerminalProvider()
            ?: return errorJson("INTERACTIVE_TERMINAL_UNAVAILABLE", "CNAI interactive PTY host is unavailable")
        val sessionId = args.optString("session_id").trim()
        if (sessionId.isBlank()) return errorJson("SESSION_ID_REQUIRED", "interactive_read requires the exact session_id returned by interactive_open")
        val snapshot = bridge.read(sessionId, args.optInt("max_chars", 12_000))
            ?: return errorJson("SESSION_NOT_FOUND", "Interactive PTY session was not found")
        return JSONObject()
            .put("ok", true)
            .put("tool", "terminal")
            .put("action", "interactive_read")
            .put("session_id", sessionId)
            .put("status", if (snapshot.running) "running" else "exited")
            .put("running", snapshot.running)
            .put("output", snapshot.output)
            .put("total_chars", snapshot.totalChars)
            .put("truncated", snapshot.truncated)
            .put("redacted_sensitive_data", snapshot.redactedSensitiveData)
            .toString()
    }

    private fun writeInteractiveTerminal(args: JSONObject): String {
        val bridge = interactiveTerminalProvider()
            ?: return errorJson("INTERACTIVE_TERMINAL_UNAVAILABLE", "CNAI interactive PTY host is unavailable")
        val sessionId = args.optString("session_id").trim()
        if (sessionId.isBlank()) return errorJson("SESSION_ID_REQUIRED", "interactive_write requires session_id")
        val input = args.opt("input") as? String
            ?: return errorJson("INPUT_REQUIRED", "interactive_write requires an input string")
        if (input.length > 8_192) return errorJson("INPUT_TOO_LARGE", "interactive_write is limited to 8192 characters per call")
        val written = bridge.write(sessionId, input)
        if (!written) return errorJson("SESSION_NOT_RUNNING", "Interactive PTY is not running; read its last output or open a new session")
        return JSONObject()
            .put("ok", true)
            .put("tool", "terminal")
            .put("action", "interactive_write")
            .put("session_id", sessionId)
            .put("characters_written", input.length)
            .toString()
    }

    private fun resizeInteractiveTerminal(args: JSONObject): String {
        val bridge = interactiveTerminalProvider()
            ?: return errorJson("INTERACTIVE_TERMINAL_UNAVAILABLE", "CNAI interactive PTY host is unavailable")
        val sessionId = args.optString("session_id").trim()
        if (sessionId.isBlank()) return errorJson("SESSION_ID_REQUIRED", "interactive_resize requires session_id")
        val cols = args.optInt("cols", 100).coerceIn(40, 240)
        val rows = args.optInt("rows", 32).coerceIn(10, 100)
        if (!bridge.resize(sessionId, cols, rows)) return errorJson("SESSION_NOT_RUNNING", "Interactive PTY is not running")
        return JSONObject()
            .put("ok", true)
            .put("tool", "terminal")
            .put("action", "interactive_resize")
            .put("session_id", sessionId)
            .put("cols", cols)
            .put("rows", rows)
            .toString()
    }

    private fun closeInteractiveTerminal(args: JSONObject): String {
        val bridge = interactiveTerminalProvider()
            ?: return errorJson("INTERACTIVE_TERMINAL_UNAVAILABLE", "CNAI interactive PTY host is unavailable")
        val sessionId = args.optString("session_id").trim()
        if (sessionId.isBlank()) return errorJson("SESSION_ID_REQUIRED", "interactive_close requires session_id")
        if (!bridge.close(sessionId)) return errorJson("SESSION_NOT_FOUND", "Interactive PTY session was not found")
        return JSONObject()
            .put("ok", true)
            .put("tool", "terminal")
            .put("action", "interactive_close")
            .put("session_id", sessionId)
            .put("closed_session", true)
            .toString()
    }

    /**
     * Models sometimes confuse the Linux environment selector with a persistent session ID.
     * Correct known aliases before session lookup, and never silently run a Linux-only command
     * in Android mksh when the model omitted the environment selector.
     */
    private fun executeTerminalCommand(args: JSONObject): String {
        val command = args.opt("command") as? String
        if (command.isNullOrBlank()) {
            return errorJson(
                "COMMAND_REQUIRED",
                "terminal action=exec requires a non-empty text command. For one-shot work omit session_id; for a persistent shell use only the exact session_id returned by action=open.",
            )
        }

        val suppliedSessionId = args.optString("session_id").trim()
        val environmentFromSessionAlias = linuxEnvironmentAlias(suppliedSessionId)
        val explicitEnvironment = args.has("environment") &&
            !args.isNull("environment") &&
            args.optString("environment").isNotBlank()
        val autoSelectLinux = environmentFromSessionAlias == null &&
            !explicitEnvironment &&
            looksLikeLinuxEnvironmentCommand(command)
        val environment = environmentFromSessionAlias
            ?: if (autoSelectLinux) "linux" else args.optString("environment").ifBlank { "android" }
        val requestedSessionId = suppliedSessionId.takeIf {
            it.isNotBlank() && environmentFromSessionAlias == null
        }
        val sessionIsActive = requestedSessionId?.let { id ->
            synchronized(sessions) { sessions.containsKey(id) }
        } == true
        val staleRunSessionId = requestedSessionId?.startsWith("term_") == true && !sessionIsActive
        val sessionId = requestedSessionId.takeIf { sessionIsActive }

        val result = execInTerminal(
            command = command,
            cwd = args.optString("cwd").ifBlank { null },
            timeoutMs = args.optInt("timeout_ms", 30_000),
            identity = args.optString("identity"),
            environment = environment,
            mergeStderr = args.optBoolean("merge_stderr", false),
            sessionId = sessionId,
        )
        val routingReason = when {
            environmentFromSessionAlias != null ->
                "A known environment name was supplied as session_id. It was treated as the environment selector and executed one-shot; omit session_id unless reusing an exact term_... ID returned by action=open."
            autoSelectLinux ->
                "The command references a Linux tool or guest path. The selected Linux rootfs was chosen automatically instead of Android mksh. Pass environment=android only for Android host commands."
            else -> null
        }
        return when {
            routingReason != null -> addEnvironmentRoutingHint(result, routingReason)
            staleRunSessionId -> addStaleSessionRecoveryHint(result)
            else -> result
        }
    }

    private fun linuxEnvironmentAlias(sessionId: String): String? =
        when (sessionId.lowercase()) {
            "linux", "ubuntu", "debian", "alpine" -> sessionId.lowercase()
            else -> null
        }

    private fun looksLikeLinuxEnvironmentCommand(command: String): Boolean {
        val linuxPaths = Regex(
            """(?:^|[\s"'=])/(?:etc/os-release|usr/(?:bin|sbin|local/bin)(?:/|$)|workspace(?:/|$)|root(?:/|$)|opt(?:/|$))""",
            RegexOption.IGNORE_CASE,
        )
        if (linuxPaths.containsMatchIn(command)) return true

        val linuxExecutables = setOf(
            "ssh", "scp", "sftp", "ftp", "lftp", "smbclient", "smbget", "mount.cifs",
            "git", "gh", "python3", "pip3", "node", "npm", "yarn", "php", "php8.3", "php8.4", "composer",
            "apache2", "apache2ctl", "mysqld", "mysql", "mysqladmin", "jadx",
            "java", "javac", "gradle",
            "kotlinc", "kotlin", "kapt", "gcc", "g++", "clang", "cmake", "ninja",
            "cn-apt", "apt", "apt-get", "dpkg", "dpkg-query", "apt-file", "apk", "dnf",
            "pacman", "zypper", "ffmpeg", "ffprobe", "soffice", "libreoffice",
            "mdb-tables", "mdb-schema", "mdb-export", "mdb-json", "mdb-sql",
            "pdftotext", "pdfinfo", "pdftoppm", "qpdf", "gs", "7z", "7zz",
            "nmap", "mtr", "iperf3", "tcpdump", "traceroute", "socat", "dig",
        )
        val invocations = Regex(
            """(?:^|[\n;&|({])\s*(?:(?:sudo|command|env|time|nice)\s+)*(?:[^\s;&|]+/)?([a-z0-9_.+-]+)(?=\s|$)""",
            RegexOption.IGNORE_CASE,
        )
        if (invocations.findAll(command).any { it.groupValues[1].lowercase() in linuxExecutables }) return true

        val probes = Regex(
            """(?:^|[\s;&|])(?:which|type)\s+([a-z0-9_.+-]+)|command\s+-v\s+([a-z0-9_.+-]+)""",
            RegexOption.IGNORE_CASE,
        )
        return probes.findAll(command).any { match ->
            val name = match.groupValues.getOrNull(1).orEmpty()
                .ifBlank { match.groupValues.getOrNull(2).orEmpty() }
                .lowercase()
            name in linuxExecutables
        }
    }

    private fun addEnvironmentRoutingHint(rawResult: String, reason: String): String {
        val json = runCatching { JSONObject(rawResult) }.getOrNull() ?: return rawResult
        json.put("environment_auto_selected", true)
        json.put("routing_hint", reason)
        return json.toString()
    }

    private fun addStaleSessionRecoveryHint(rawResult: String): String {
        val json = runCatching { JSONObject(rawResult) }.getOrNull() ?: return rawResult
        json.put("stale_session_id_ignored", true)
        json.put("session_recovery", "one_shot")
        json.put(
            "routing_hint",
            "The supplied term_ session belongs to a previous or closed Agent run. Its ID was discarded and the command was executed once without a persistent session. Open a new session only when shell state must persist.",
        )
        return json.toString()
    }

    private fun terminalJob(args: JSONObject): String {
        val jobs = backgroundJobs ?: return errorJson("BACKGROUND_UNAVAILABLE", "后台命令宿主不可用")
        return when (args.optString("action").lowercase()) {
            "start" -> {
                if (processSupervisor.isClosing) return errorJson("TERMINAL_CLOSED", "当前运行已结束，不能再启动任务")
                val launcher = detachedSupervisor ?: return errorJson("BACKGROUND_UNAVAILABLE", "后台进程宿主不可用")
                val command = args.requiredText("command")
                if (command.isBlank()) return errorJson("INVALID_ARGUMENT", "command 不能为空")
                val requestedEnvironment = args.optString("environment").ifBlank {
                    if (looksLikeLinuxEnvironmentCommand(command)) SELECTED_LINUX_WIRE_NAME else TerminalEnvironment.ANDROID.wireName
                }
                val environment = normalizeEnvironment(requestedEnvironment)
                val identity = normalizeIdentity(args.optString("identity").ifBlank { defaultIdentity(environment) })
                environmentPreflight(identity, environment)?.let { return it }
                val cwd = normalizeCwd(args.optString("cwd").ifBlank { null }, environment, identity)
                jobs.start(launcher, command, cwd, identity, environment,
                    args.optString("description", "后台命令"), args.optLong("timeout_ms", 600_000))
            }
            "list" -> jobs.list(args.optBoolean("active_only", true))
            "read" -> jobs.read(args.requiredText("job_id"), args.optInt("max_bytes", 16_000))
            "wait" -> jobs.waitFor(args.requiredText("job_id"), args.optLong("wait_ms", 30_000)) { processSupervisor.isClosing }
            "stop" -> jobs.stop(args.requiredText("job_id"))
            else -> errorJson("UNSUPPORTED_TERMINAL_ACTION", "terminal_job action 仅支持 start/list/read/wait/stop")
        }
    }

    private fun terminalDaemon(args: JSONObject): String = when (args.optString("action").lowercase()) {
        "start" -> {
            val command = args.requiredText("command")
            val requestedEnvironment = args.optString("environment").ifBlank {
                if (looksLikeLinuxEnvironmentCommand(command)) SELECTED_LINUX_WIRE_NAME else TerminalEnvironment.ANDROID.wireName
            }
            daemonStart(
                command = command,
                cwd = args.optString("cwd").ifBlank { null },
                identity = args.optString("identity"),
                environment = requestedEnvironment,
            )
        }
        "list" -> daemonList()
        "logs" -> daemonLogs(args.optString("task_id"))
        "stop" -> daemonStop(args.optString("task_id"))
        else -> errorJson("UNSUPPORTED_TERMINAL_ACTION", "terminal_daemon action 仅支持 start/list/logs/stop")
    }

    private fun openSession(identity: String, cwd: String?, environment: String): String {
        val normalizedEnvironment = normalizeEnvironment(environment)
        val normalizedIdentity = normalizeIdentity(identity.ifBlank { defaultIdentity(normalizedEnvironment) })
        val sessionRootfs = rootfsPathFor(normalizedEnvironment)
        environmentPreflight(normalizedIdentity, normalizedEnvironment, sessionRootfs)?.let { return it }
        val safeCwd = normalizeCwd(cwd, normalizedEnvironment, normalizedIdentity)
        val id = "term_" + UUID.randomUUID().toString().take(8)
        val process = startSessionProcess(normalizedIdentity, normalizedEnvironment, sessionRootfs)
            ?: return errorJson(
                "PROCESS_START_FAILED",
                "无法启动 ${normalizedEnvironment.wireName}/$normalizedIdentity terminal session",
            )
        val stdout = ByteArrayOutputCollector()
        val stderr = ByteArrayOutputCollector()
        val session = TerminalSession(
            id = id,
            identity = normalizedIdentity,
            environment = normalizedEnvironment,
            rootfsPath = sessionRootfs,
            cwd = safeCwd,
            createdAt = System.currentTimeMillis(),
            process = process,
            stdout = stdout,
            stderr = stderr
        )
        session.stdoutThread = thread(name = "agent-terminal-session-stdout-$id", isDaemon = true) {
            process.inputStream.use { input -> stdout.readFrom(input) }
        }
        session.stderrThread = thread(name = "agent-terminal-session-stderr-$id", isDaemon = true) {
            process.errorStream.use { input -> stderr.readFrom(input) }
        }
        session.waiterThread = thread(name = "agent-terminal-session-waiter-$id", isDaemon = true) {
            runCatching { process.waitFor() }.logFailure("RootShellTerminalController", "process.waitFor()")
            processSupervisor.retireExitedProcess(process)
        }
        if (!processSupervisor.transferActiveProcess(process) {
                synchronized(sessions) { sessions[id] = session }
            }
        ) {
            processSupervisor.terminateProcessTree(process)
            return errorJson("TERMINAL_CLOSED", "terminal controller 已关闭")
        }

        val mkdirDefault = if (shouldAutoCreateDir(safeCwd, normalizedEnvironment, normalizedIdentity)) "mkdir -p ${shellQuote(safeCwd)} && " else ""
        val probeMarker = TerminalExecutionProbe.marker()
        val setup = "${mkdirDefault}cd ${shellQuote(safeCwd)} && export TERM=dumb NO_COLOR=1 && {\n${TerminalExecutionProbe.script(probeMarker)}\n}"
        val setupResult = runSessionCommand(session, setup, timeoutMs = SESSION_OPEN_TIMEOUT_MS)
        if (setupResult.exitCode != 0 || setupResult.timedOut) {
            closeSession(id)
            val details = listOf(setupResult.stderr.trim(), setupResult.stdout.trim())
                .filter { it.isNotBlank() }
                .joinToString("\n")
                .take(300)
            return errorJson(
                "SESSION_OPEN_FAILED",
                details.ifBlank {
                    if (setupResult.timedOut) "Terminal session startup probe timed out after ${SESSION_OPEN_TIMEOUT_MS}ms"
                    else "Terminal session setup exited with code ${setupResult.exitCode}"
                },
            )
        }
        session.cwd = setupResult.cwd ?: safeCwd
        session.runtime = TerminalExecutionProbe.extract(setupResult.stdout, probeMarker, normalizedIdentity, normalizedEnvironment).runtime
        session.stdout.clear()
        session.stderr.clear()
        return JSONObject()
            .put("ok", true)
            .put("tool", "terminal")
            .put("action", "open")
            .put("session_id", id)
            .put("identity", normalizedIdentity)
            .put("environment", normalizedEnvironment.wireName)
            .put("cwd", session.cwd)
            .put("runtime", session.runtime ?: JSONObject.NULL)
            .put("status", "open")
            .toString()
    }

    private fun execInTerminal(
        command: String,
        cwd: String?,
        timeoutMs: Int,
        identity: String,
        environment: String,
        mergeStderr: Boolean,
        sessionId: String?,
    ): String {
        val session = sessionId?.takeIf { it.isNotBlank() }?.let { id ->
            synchronized(sessions) { sessions[id] }
                ?: return errorJson("SESSION_NOT_FOUND", "未找到 terminal session：$id")
        }
        val effectiveEnvironment = session?.environment ?: normalizeEnvironment(environment)
        val effectiveIdentity = session?.identity ?: normalizeIdentity(identity.ifBlank { defaultIdentity(effectiveEnvironment) })
        environmentPreflight(effectiveIdentity, effectiveEnvironment, session?.rootfsPath ?: rootfsPathFor(effectiveEnvironment))?.let { return it }
        if (session != null) {
            return execInSession(
                session = session,
                command = command,
                timeoutMs = timeoutMs,
                mergeStderr = mergeStderr
            )
        }
        return runCommand(
            command = command,
            cwd = cwd,
            timeoutSeconds = ((timeoutMs.coerceIn(1, MAX_TIMEOUT_SECONDS * 1000) + 999) / 1000)
                .coerceIn(1, MAX_TIMEOUT_SECONDS),
            identity = effectiveIdentity,
            environment = effectiveEnvironment,
            mergeStderr = mergeStderr,
        )
    }

    private fun daemonStart(
        command: String,
        cwd: String?,
        identity: String,
        environment: String,
    ): String {
        val supervisor = detachedSupervisor
            ?: return errorJson("DAEMON_UNAVAILABLE", "守护任务宿主不可用")
        val trimmed = command.trim()
        if (trimmed.isBlank()) return errorJson("INVALID_ARGUMENT", "command 不能为空")
        val normalizedEnvironment = normalizeEnvironment(environment)
        val normalizedIdentity = normalizeIdentity(identity.ifBlank { defaultIdentity(normalizedEnvironment) })
        environmentPreflight(normalizedIdentity, normalizedEnvironment)?.let { return it }
        val safeCwd = normalizeCwd(cwd, normalizedEnvironment, normalizedIdentity)
        return when (val result = supervisor.start(trimmed, safeCwd, normalizedIdentity, normalizedEnvironment)) {
            is DaemonStartResult.Started -> JSONObject()
                .put("ok", true)
                .put("tool", "terminal_daemon")
                .put("action", "start")
                .put("task_id", result.task.id)
                .put("pid", result.task.pid)
                .put("identity", result.task.identity)
                .put("environment", result.task.environment.wireName)
                .put("cwd", result.task.cwd)
                .toString()
            is DaemonStartResult.Failed -> errorJson(result.code, result.message)
        }
    }

    private fun daemonList(): String {
        val supervisor = detachedSupervisor
            ?: return errorJson("DAEMON_UNAVAILABLE", "守护任务宿主不可用")
        val statuses = supervisor.list().filterNot { it.task.commandTask }
        val tasks = JSONArray()
        statuses.forEach { status ->
            tasks.put(
                JSONObject()
                    .put("task_id", status.task.id)
                    .put("pid", status.task.pid)
                    .put("running", status.running)
                    .put("command", status.task.command)
                    .put("cwd", status.task.cwd)
                    .put("identity", status.task.identity)
                    .put("environment", status.task.environment.wireName)
                    .put("started_at", status.task.startedAt)
            )
        }
        return JSONObject()
            .put("ok", true)
            .put("tool", "terminal_daemon")
            .put("action", "list")
            .put("task_count", statuses.size)
            .put("running_count", statuses.count { it.running })
            .put("tasks", tasks)
            .toString()
    }

    private fun daemonLogs(taskId: String): String {
        val supervisor = detachedSupervisor
            ?: return errorJson("DAEMON_UNAVAILABLE", "守护任务宿主不可用")
        if (taskId.isBlank()) return errorJson("INVALID_ARGUMENT", "task_id 不能为空")
        val result = supervisor.readLogs(taskId)
        if (!result.ok) {
            return errorJson(result.code.ifBlank { "LOGS_UNAVAILABLE" }, result.message)
        }
        return JSONObject()
            .put("ok", true)
            .put("tool", "terminal_daemon")
            .put("action", "logs")
            .put("task_id", taskId)
            .put("log", result.text.truncateForJson())
            .put("log_truncated", result.truncated || result.text.length > MAX_OUTPUT_CHARS)
            .toString()
    }

    private fun daemonStop(taskId: String): String {
        val supervisor = detachedSupervisor
            ?: return errorJson("DAEMON_UNAVAILABLE", "守护任务宿主不可用")
        if (taskId.isBlank()) return errorJson("INVALID_ARGUMENT", "task_id 不能为空")
        val task = supervisor.findTask(taskId) ?: return errorJson("TASK_NOT_FOUND", "未找到守护任务：$taskId")
        if (task.identity == "root" && !rootAvailable()) return errorJson("ROOT_REQUIRED", "Root 授权不可用")
        if (!supervisor.stop(taskId)) {
            return errorJson("DAEMON_STOP_FAILED", "守护任务停止失败，请重试")
        }
        return JSONObject()
            .put("ok", true)
            .put("tool", "terminal_daemon")
            .put("action", "stop")
            .put("task_id", taskId)
            .toString()
    }

    private fun closeTerminal(sessionId: String): String {
        if (sessionId.isBlank()) return errorJson("INVALID_ARGUMENT", "关闭会话需要 session_id")
        if (!closeSession(sessionId)) return errorJson("SESSION_NOT_FOUND", "未找到 terminal session：$sessionId")
        return JSONObject()
            .put("ok", true)
            .put("tool", "terminal")
            .put("action", "close")
            .put("session_id", sessionId)
            .put("closed_session", true)
            .toString()
    }

    override fun close() {
        closeAll()
    }

    /** 取消热路径只封闭新进程接纳；进程树终止和 reader/waiter 回收在后台完成。 */
    fun interruptAll() {
        beginClosing()
        if (cleanupStarted.compareAndSet(false, true)) {
            thread(name = "agent-terminal-cleanup", isDaemon = true) {
                closeAllInternal()
            }
        }
    }

    fun closeAll() {
        beginClosing()
        cleanupStarted.set(true)
        closeAllInternal()
    }

    private fun beginClosing() {
        processSupervisor.beginClosing()
        synchronized(sessions) {
            sessions.values.forEach { session -> session.closed = true }
        }
    }

    private fun closeAllInternal() {
        val sessionIds = synchronized(sessions) { sessions.keys.toList() }
        sessionIds.forEach(::closeSession)

        val remainingProcesses = processSupervisor.takeRemainingProcesses()
        remainingProcesses.forEach { process ->
            processSupervisor.terminateAndReap(process)
            processSupervisor.unregisterProcess(process)
        }
    }

    private fun closeSession(id: String): Boolean {
        val session = synchronized(sessions) { sessions.remove(id) } ?: return false
        session.closed = true
        runCatching { session.process.outputStream.close() }.logFailure("RootShellTerminalController", "session.process.outputStream.close()")
        processSupervisor.terminateAndReap(session.process)
        runCatching { session.stdoutThread.join(500) }.logFailure("RootShellTerminalController", "session.stdoutThread.join(500)")
        runCatching { session.stderrThread.join(500) }.logFailure("RootShellTerminalController", "session.stderrThread.join(500)")
        runCatching { session.waiterThread.join(500) }.logFailure("RootShellTerminalController", "session.waiterThread.join(500)")
        processSupervisor.unregisterProcess(session.process)
        return true
    }

    private fun execInSession(
        session: TerminalSession,
        command: String,
        timeoutMs: Int,
        mergeStderr: Boolean
    ): String {
        val trimmed = command.trim()
        if (trimmed.isBlank()) return errorJson("INVALID_ARGUMENT", "command 不能为空")
        val timeout = timeoutMs.coerceIn(1_000, MAX_TIMEOUT_SECONDS * 1000)
        val result = runSessionCommand(session, trimmed, timeout)
        val outcome = when {
            result.timedOut -> "timed_out"
            result.exitCode == 0 -> "succeeded"
            else -> "failed"
        }
        val logMessage =
            "Agent terminal action=exec outcome=$outcome session=true " +
                "identity=${session.identity} environment=${session.environment.wireName} " +
                "timeoutMs=$timeout commandChars=${trimmed.length} " +
                "exitCode=${result.exitCode}"
        if (result.exitCode == 0) {
            logger.info(logMessage)
        } else {
            logger.warn(logMessage)
        }
        if (result.cwd != null) session.cwd = result.cwd
        if (result.timedOut) {
            closeSession(session.id)
        }
        val rawStdout = if (mergeStderr && result.stderr.isNotBlank()) {
            result.stdout + "\n[stderr]\n" + result.stderr
        } else {
            result.stdout
        }
        val stdout = rawStdout.truncateForJson()
        val stderr = if (mergeStderr) "" else result.stderr.truncateForJson()
        return JSONObject()
            .put("ok", result.exitCode == 0)
            .put("tool", "terminal")
            .put("action", "exec")
            .put("session_id", session.id)
            .put("identity", session.identity)
            .put("environment", session.environment.wireName)
            .put("cwd", session.cwd)
            .put("runtime", session.runtime ?: JSONObject.NULL)
            .put("status", when { result.timedOut -> "timed_out"; session.closed -> "cancelled"; result.exitCode == 0 -> "exited"; else -> "failed" })
            .put("exit_code", result.exitCode)
            .put("timed_out", result.timedOut)
            .put("stdout", stdout)
            .put("stderr", stderr)
            .put("stdout_truncated", rawStdout.length > MAX_OUTPUT_CHARS)
            .put("stderr_truncated", !mergeStderr && result.stderr.length > MAX_OUTPUT_CHARS)
            .put("output_truncated", rawStdout.length > MAX_OUTPUT_CHARS || (!mergeStderr && result.stderr.length > MAX_OUTPUT_CHARS))
            .put("session_closed", result.timedOut || session.closed)
            .also { json ->
                androidCommandNotFoundHint(session.environment, result.exitCode, executionContext.linuxReady)
                    ?.let { json.put("hint", it) }
            }
            .toString()
    }

    private fun runSessionCommand(
        session: TerminalSession,
        command: String,
        timeoutMs: Int
    ): SessionCommandResult {
        synchronized(session.lock) {
            if (session.closed || !session.process.isAlive) {
                return SessionCommandResult(
                    exitCode = -1,
                    stdout = "",
                    stderr = "terminal session 已关闭",
                    cwd = session.cwd,
                    timedOut = false
                )
            }
            val marker = SessionStatusProtocol.newMarker()
            val stdoutStart = session.stdout.text().length
            val stderrStart = session.stderr.text().length
            val commandBlock = buildString {
                append(command)
                append('\n')
                append(SessionStatusProtocol.statusCommand(marker))
                append('\n')
            }
            runCatching {
                session.process.outputStream.write(commandBlock.toByteArray(Charsets.UTF_8))
                session.process.outputStream.flush()
            }.getOrElse {
                session.closed = true
                return SessionCommandResult(
                    exitCode = -1,
                    stdout = session.stdout.text().drop(stdoutStart).trimEnd(),
                    stderr = it.message ?: it.javaClass.simpleName,
                    cwd = session.cwd,
                    timedOut = false
                )
            }

            val deadline = System.currentTimeMillis() + timeoutMs.coerceIn(1_000, MAX_TIMEOUT_SECONDS * 1000)
            while (System.currentTimeMillis() < deadline) {
                val stdoutDelta = session.stdout.text().drop(stdoutStart)
                if (session.closed || !session.process.isAlive) {
                    return SessionCommandResult(
                        exitCode = -1,
                        stdout = stdoutDelta.trimEnd(),
                        stderr = session.stderr.text().drop(stderrStart).ifBlank { "terminal session 已关闭" }.trimEnd(),
                        cwd = session.cwd,
                        timedOut = false
                    )
                }
                val status = stdoutDelta.lineSequence()
                    .firstOrNull { SessionStatusProtocol.isStatusLine(it, marker) }
                    ?.let { SessionStatusProtocol.parseStatusLine(it, marker) }
                if (status != null) {
                    val exitCode = status.exitCode
                    val cwd = status.cwd ?: session.cwd
                    val cleanedStdout = stdoutDelta
                        .lineSequence()
                        .filterNot { SessionStatusProtocol.isStatusLine(it, marker) }
                        .joinToString("\n")
                        .trimEnd()
                    val stderrDelta = session.stderr.text().drop(stderrStart).trimEnd()
                    session.stdout.clear()
                    session.stderr.clear()
                    return SessionCommandResult(
                        exitCode = exitCode,
                        stdout = cleanedStdout,
                        stderr = stderrDelta,
                        cwd = cwd,
                        timedOut = false
                    )
                }
                Thread.sleep(50)
            }

            session.closed = true
            processSupervisor.terminateProcessTree(session.process)
            return SessionCommandResult(
                exitCode = -2,
                stdout = session.stdout.text().drop(stdoutStart).trimEnd(),
                stderr = session.stderr.text().drop(stderrStart).ifBlank { "命令执行超时" }.trimEnd(),
                cwd = session.cwd,
                timedOut = true
            )
        }
    }

    private fun runCommand(
        command: String,
        cwd: String?,
        timeoutSeconds: Int,
        identity: String,
        environment: TerminalEnvironment,
        mergeStderr: Boolean,
    ): String {
        val trimmed = command.trim()
        if (trimmed.isBlank()) return errorJson("INVALID_ARGUMENT", "command 不能为空")
        val initialIdentity = normalizeIdentity(identity)
        environmentPreflight(initialIdentity, environment)?.let { return it }
        val safeCwd = normalizeCwd(cwd, environment, initialIdentity)
        val timeout = timeoutSeconds.coerceIn(1, MAX_TIMEOUT_SECONDS)
        val setup = if (shouldAutoCreateDir(safeCwd, environment, initialIdentity)) "mkdir -p ${shellQuote(safeCwd)} && " else ""
        val probeMarker = TerminalExecutionProbe.marker()
        val fullCommand = "${setup}cd ${shellQuote(safeCwd)} && export TERM=dumb NO_COLOR=1 && {\n${TerminalExecutionProbe.script(probeMarker)}\n$trimmed\n}"
        val rootfsPath = rootfsPathFor(environment)
        val initialBackend = LinuxEnvironmentPaths.backendOf(rootfsPath)
        var effectiveIdentity = initialIdentity
        var effectiveBackend = initialBackend
        var result = runText(
            identity = effectiveIdentity,
            command = fullCommand,
            timeoutSeconds = timeout.toLong(),
            environment = environment,
            linuxBackend = effectiveBackend,
        )
        val usedProotFallback = shouldRetryLinuxWithProot(
            environment = environment,
            backend = initialBackend,
            identity = initialIdentity,
            exitCode = result.exitCode,
            stderr = result.stderr,
            prootAvailable = ProotCommandBuilder.available(),
        )
        if (usedProotFallback) {
            // Preserve the existing rootfs directory. Re-run as the app UID through the
            // APK-bundled PRoot runtime; PRoot presents guest UID 0 without host Root.
            effectiveIdentity = "user"
            effectiveBackend = LinuxExecutionBackend.PROOT
            result = runText(
                identity = effectiveIdentity,
                command = fullCommand,
                timeoutSeconds = timeout.toLong(),
                environment = environment,
                linuxBackend = effectiveBackend,
            )
        }
        val outcome = when (result.exitCode) {
            0 -> "succeeded"
            -2 -> "timed_out"
            else -> "failed"
        }
        val logMessage =
            "Agent terminal action=exec outcome=$outcome identity=$effectiveIdentity " +
                "environment=${environment.wireName} backend=${effectiveBackend.wireName} " +
                "autoProotFallback=$usedProotFallback timeoutSeconds=$timeout " +
                "commandChars=${trimmed.length} exitCode=${result.exitCode}"
        if (result.exitCode == 0) {
            logger.info(logMessage)
        } else {
            logger.warn(logMessage)
        }
        val observation = TerminalExecutionProbe.extract(result.output, probeMarker, effectiveIdentity, environment)
        val rawStdout = if (mergeStderr && result.stderr.isNotBlank()) {
            observation.text + "\n[stderr]\n" + result.stderr
        } else {
            observation.text
        }
        val stdout = rawStdout.truncateForJson()
        val stderr = if (mergeStderr) "" else result.stderr.truncateForJson()
        return JSONObject()
            .put("ok", result.exitCode == 0)
            .put("tool", "terminal")
            .put("action", "exec")
            .put("identity", effectiveIdentity)
            .put("environment", environment.wireName)
            .put("linux_backend", if (environment.isLinux) effectiveBackend.wireName else JSONObject.NULL)
            .put("backend_auto_fallback", usedProotFallback)
            .put("cwd", safeCwd)
            .put("runtime", observation.runtime ?: JSONObject.NULL)
            .put("status", when { processSupervisor.isClosing -> "cancelled"; result.exitCode == -2 -> "timed_out"; result.exitCode == 0 -> "exited"; else -> "failed" })
            .put("exit_code", result.exitCode)
            .put("timed_out", result.exitCode == -2)
            .put("stdout", stdout)
            .put("stderr", stderr)
            .put("stdout_truncated", result.outputTruncated || rawStdout.length > MAX_OUTPUT_CHARS || (mergeStderr && result.stderrTruncated))
            .put("stderr_truncated", !mergeStderr && (result.stderrTruncated || result.stderr.length > MAX_OUTPUT_CHARS))
            .put("output_truncated", result.outputTruncated || result.stderrTruncated || rawStdout.length > MAX_OUTPUT_CHARS || result.stderr.length > MAX_OUTPUT_CHARS)
            .also { json ->
                if (usedProotFallback) {
                    json.put(
                        "hint",
                        "The host BusyBox prerequisite was missing. CNAI retried the existing Debian rootfs with its bundled PRoot runtime using the app UID; no reinstall or download was needed.",
                    )
                } else {
                    androidCommandNotFoundHint(environment, result.exitCode, executionContext.linuxReady)
                        ?.let { json.put("hint", it) }
                }
            }
            .toString()
    }

    fun fileTool(name: String, args: JSONObject): String =
        fileToolResult(name, args).content

    fun fileToolResult(name: String, args: JSONObject): AgentModelClient.ToolResult {
        return try {
            val environment = normalizeEnvironment(args.optString("environment", "android"))
            val rootfsPath = rootfsPathFor(environment)
            val identity = args.optString("identity").ifBlank {
                defaultIdentity(environment)
            }.let(::normalizeIdentity)
            environmentPreflight(identity, environment, rootfsPath)?.let {
                return AgentModelClient.ToolResult(it)
            }
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
            fun checkActive() {
                if (processSupervisor.isClosing) throw FileToolException("CANCELLED", "文件操作已取消")
                if (identity == "root" && !rootAvailable()) throw FileToolException("ROOT_REQUIRED", "Root 授权已不可用")
                if (System.nanoTime() >= deadline) throw FileToolException("FILE_TIMEOUT", "文件操作达到时间预算，请缩小范围")
            }
            val cwd = normalizeCwd(args.optString("cwd").takeIf(String::isNotEmpty), environment, identity)
            val backend = if (environment == TerminalEnvironment.ANDROID && identity == "user") {
                LocalFileToolBackend(
                    workspace = File(cwd),
                    home = File(executionContext.userWorkspacePath),
                    isCancelled = { checkActive(); false },
                )
            } else {
                val mounts = sharedMountsFor(environment)
                ShellFileToolBackend(
                    environment = if (environment.isLinux) "linux" else "android",
                    identity = identity,
                    cwd = cwd,
                    home = if (environment.isLinux) "/root" else USER_STORAGE,
                    ensureActive = ::checkActive,
                ) { command, input, outputLimit ->
                    checkActive()
                    val timeout = ((deadline - System.nanoTime()) / 1_000_000_000L + 1).coerceIn(1, 20)
                    val initialBackend = LinuxEnvironmentPaths.backendOf(rootfsPath)
                    val first = runOneShotShell(
                        processSupervisor = processSupervisor,
                        identity = identity,
                        command = command,
                        timeoutSeconds = timeout,
                        stdin = input,
                        environment = environment,
                        linuxRootfsPath = rootfsPath,
                        linuxSharedMounts = mounts,
                        maxOutputBytes = outputLimit,
                    )
                    if (shouldRetryLinuxWithProot(
                            environment = environment,
                            backend = initialBackend,
                            identity = identity,
                            exitCode = first.exitCode,
                            stderr = first.stderr.decodeToString(),
                            prootAvailable = ProotCommandBuilder.available(),
                        )
                    ) {
                        runOneShotShell(
                            processSupervisor = processSupervisor,
                            identity = "user",
                            command = command,
                            timeoutSeconds = timeout,
                            stdin = input,
                            environment = environment,
                            linuxRootfsPath = rootfsPath,
                            linuxBackend = LinuxExecutionBackend.PROOT,
                            linuxSharedMounts = mounts,
                            maxOutputBytes = outputLimit,
                        )
                    } else {
                        first
                    }
                }
            }
            val detailed = FileToolDispatcher.executeDetailed(backend, name, args)
            val content = attachLinuxPathHintIfNeeded(
                rawResult = detailed.content,
                environment = environment,
                args = args,
                linuxReady = executionContext.linuxReady,
            )
            AgentModelClient.ToolResult(
                content = content,
                command = detailed.activityPayload?.encodeForWire(),
            )
        } catch (failure: FileToolException) {
            AgentModelClient.ToolResult(errorJson(failure.code, failure.message ?: "文件操作失败"))
        } catch (_: IllegalArgumentException) {
            AgentModelClient.ToolResult(errorJson("INVALID_ARGUMENT", "文件环境、路径或参数无效"))
        } catch (failure: org.json.JSONException) {
            AgentModelClient.ToolResult(errorJson("INVALID_ARGUMENT", failure.message ?: "文件参数缺失或类型错误"))
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            AgentModelClient.ToolResult(errorJson("CANCELLED", "文件操作已取消"))
        } catch (_: java.io.IOException) {
            AgentModelClient.ToolResult(errorJson("FILE_IO_ERROR", "文件环境不可访问"))
        }
    }

    private fun normalizeIdentity(identity: String): String {
        val normalized = identity.lowercase()
        require(normalized == "root" || normalized == "user") {
            "identity 仅支持 root/user"
        }
        return normalized
    }

    private fun normalizeEnvironment(environment: String): TerminalEnvironment =
        when (environment.ifBlank { TerminalEnvironment.ANDROID.wireName }.lowercase()) {
            TerminalEnvironment.ANDROID.wireName -> TerminalEnvironment.ANDROID
            SELECTED_LINUX_WIRE_NAME -> executionContext.linuxEnvironment
            TerminalEnvironment.UBUNTU.wireName -> TerminalEnvironment.UBUNTU
            TerminalEnvironment.DEBIAN.wireName -> TerminalEnvironment.DEBIAN
            TerminalEnvironment.ALPINE.wireName -> TerminalEnvironment.ALPINE
            else -> throw IllegalArgumentException("environment 仅支持 android/linux/ubuntu/debian/alpine")
        }

    private fun environmentPreflight(
        identity: String,
        environment: TerminalEnvironment,
        rootfsPath: String? = rootfsPathFor(environment),
    ): String? = when {
        environment.isLinux && identity != "root" && LinuxEnvironmentPaths.backendOf(rootfsPath) != LinuxExecutionBackend.PROOT ->
            errorJson("LINUX_ENVIRONMENT_REQUIRES_ROOT", "Linux 工具环境仅支持 root identity")
        environment.isLinux && !LinuxEnvironmentPaths.rootfsReady(rootfsPath) ->
            errorJson(
                "LINUX_ENVIRONMENT_NOT_READY",
                "Linux 工具环境尚未安装，请先在设置中完成环境配置",
            )
        identity == "root" && !rootAvailable() -> errorJson("ROOT_REQUIRED", "Root 授权不可用")
        environment.isLinux && LinuxEnvironmentPaths.backendOf(rootfsPath) == LinuxExecutionBackend.PROOT && identity == "root" ->
            errorJson("INVALID_IDENTITY", "免 Root Linux 使用普通应用身份，请使用 identity=user")
        else -> null
    }

    private fun defaultIdentity(environment: TerminalEnvironment): String =
        executionContext.identityFor(environment, rootAvailable())

    private fun shouldAutoCreateDir(safeCwd: String, environment: TerminalEnvironment, identity: String): Boolean {
        if (environment.isLinux) {
            return safeCwd == executionContext.linuxWorkspacePath ||
                safeCwd.startsWith("${executionContext.linuxWorkspacePath}/")
        }
        val workspace = executionContext.androidWorkspaceFor(identity)
        return safeCwd == workspace || safeCwd.startsWith("$workspace/")
    }

    private fun normalizeCwd(cwd: String?, environment: TerminalEnvironment, identity: String): String {
        val defaultCwd = if (environment.isLinux) executionContext.effectiveLinuxCwd else executionContext.androidCwdFor(identity)
        val requested = cwd.orEmpty().ifEmpty { defaultCwd }
        require('\u0000' !in requested && requested.length <= 4096) { "工作目录无效或过长" }
        val environmentPath = when {
            requested == "~" || requested.startsWith("~/") || requested.startsWith("/") -> requested
            else -> "$defaultCwd/$requested"
        }
        return if (environment.isLinux) {
            val value = when { environmentPath == "~" -> "/root"; environmentPath.startsWith("~/") -> "/root/${environmentPath.removePrefix("~/")}"; else -> environmentPath }
            value
        } else if (identity == "user") {
            val value = when { environmentPath == "~" -> defaultCwd; environmentPath.startsWith("~/") -> "$defaultCwd/${environmentPath.removePrefix("~/")}"; else -> environmentPath }
            File(value).canonicalPath
        } else normalizePath(environmentPath)
    }

    private fun normalizePath(path: String): String {
        val raw = path
        require(raw.isNotEmpty() && '\u0000' !in raw) { "path 无效" }
        val effective = when {
            raw == "~" -> USER_STORAGE
            raw.startsWith("~/") -> USER_STORAGE + "/" + raw.removePrefix("~/")
            raw.startsWith("/") -> raw
            else -> "${TerminalRuntime.ROOT_WORKSPACE_PATH}/$raw"
        }
        // Root 可见的链接未必对 App UID 可见，交给目标 Shell 按真实命名空间解析。
        return effective
    }

    private fun startSessionProcess(
        identity: String,
        environment: TerminalEnvironment,
        rootfsPath: String?,
    ): Process? =
        processSupervisor.startShellProcess(
            identity = identity,
            command = null,
            mergeStderr = false,
            environment = environment,
            linuxRootfsPath = rootfsPath,
            linuxSharedMounts = sharedMountsFor(environment),
        )

    /** 共享挂载只在 Linux 会话建立时解析；Android 环境不涉及。 */
    private fun sharedMountsFor(environment: TerminalEnvironment): List<SharedFolderMount> =
        if (environment.isLinux) linuxSharedMountsProvider() else emptyList()

    private fun rootfsPathFor(environment: TerminalEnvironment): String? =
        executionContext.rootfsPathFor(environment)

    private fun runText(
        identity: String,
        command: String,
        timeoutSeconds: Long,
        environment: TerminalEnvironment,
        linuxBackend: LinuxExecutionBackend? = null,
    ): ShellTextResult {
        val result = runProcess(
            identity = identity,
            command = command,
            timeoutSeconds = timeoutSeconds,
            stdin = null,
            environment = environment,
            linuxBackend = linuxBackend,
            maxOutputBytes = MAX_COMMAND_OUTPUT_BYTES,
        )
        return ShellTextResult(
            exitCode = result.exitCode,
            output = result.output.decodeToString().trimEnd(),
            stderr = result.stderr.decodeToString().trimEnd(),
            outputTruncated = result.outputTruncated,
            stderrTruncated = result.stderrTruncated,
        )
    }

    private fun runProcess(
        identity: String,
        command: String,
        timeoutSeconds: Long,
        stdin: ByteArray?,
        environment: TerminalEnvironment,
        maxOutputBytes: Int = Int.MAX_VALUE,
        linuxBackend: LinuxExecutionBackend? = null,
    ): OneShotShellResult =
        runOneShotShell(
            processSupervisor = processSupervisor,
            identity = identity,
            command = command,
            timeoutSeconds = timeoutSeconds,
            stdin = stdin,
            environment = environment,
            linuxRootfsPath = rootfsPathFor(environment),
            linuxBackend = linuxBackend,
            linuxSharedMounts = sharedMountsFor(environment),
            maxOutputBytes = maxOutputBytes,
        )

    private fun String.truncateForJson(): String =
        if (length <= MAX_OUTPUT_CHARS) this else take(MAX_OUTPUT_CHARS) + "\n...[truncated]"

    private fun errorJson(code: String, message: String): String =
        JSONObject()
            .put("ok", false)
            .put("code", code)
            .put("message", message.take(300))
            .toString()

    private data class ShellTextResult(
        val exitCode: Int,
        val output: String,
        val stderr: String,
        val outputTruncated: Boolean = false,
        val stderrTruncated: Boolean = false,
    )
    private data class SessionCommandResult(
        val exitCode: Int,
        val stdout: String,
        val stderr: String,
        val cwd: String?,
        val timedOut: Boolean
    )

    private class TerminalSession(
        val id: String,
        val identity: String,
        val environment: TerminalEnvironment,
        val rootfsPath: String?,
        var cwd: String,
        val createdAt: Long,
        val process: Process,
        val stdout: ByteArrayOutputCollector,
        val stderr: ByteArrayOutputCollector
    ) {
        val lock = Any()

        var runtime: JSONObject? = null

        @Volatile
        var closed: Boolean = false

        lateinit var stdoutThread: Thread
        lateinit var stderrThread: Thread
        lateinit var waiterThread: Thread
    }

}
