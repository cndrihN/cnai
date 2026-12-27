package com.cndrih.cnai.agent.terminal

/** App-scoped PTY bridge used by the AI terminal tool for commands that prompt for input. */
internal interface InteractiveTerminalBridge {
    fun open(
        environment: TerminalEnvironment,
        identity: String,
        cwd: String?,
        cols: Int,
        rows: Int,
    ): String?

    fun write(sessionId: String, input: String): Boolean
    fun read(sessionId: String, maxChars: Int): InteractiveTerminalSnapshot?
    fun resize(sessionId: String, cols: Int, rows: Int): Boolean
    fun close(sessionId: String): Boolean
}

internal data class InteractiveTerminalSnapshot(
    val output: String,
    val running: Boolean,
    val truncated: Boolean,
    val redactedSensitiveData: Boolean,
    val totalChars: Int,
)
