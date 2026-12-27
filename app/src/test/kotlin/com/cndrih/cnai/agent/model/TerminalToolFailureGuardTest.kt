package com.cndrih.cnai.agent.model

import com.cndrih.cnai.agent.model.provider.AgentModelClient
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalToolFailureGuardTest {
    private fun call(id: String, args: String = """{"action":"exec"}""") =
        AgentModelClient.ToolCall(id = id, name = "terminal", argumentsJson = args)

    private fun failure(code: String) = AgentModelClient.ToolResult(
        content = JSONObject().put("ok", false).put("code", code).toString(),
    )

    @Test
    fun repeatedSessionFailuresBlockEvenWhenSessionIdAndCodeChange() {
        val guard = TerminalToolFailureGuard()
        assertFalse(guard.record(call("one", """{"action":"exec","session_id":"term_one"}"""), failure("SESSION_NOT_FOUND")))
        assertTrue(guard.record(call("two", """{"action":"exec","session_id":"term_two"}"""), failure("SESSION_ID_REQUIRED")))
    }

    @Test
    fun repeatedMissingCommandErrorsBlockEvenWhenArgumentsChange() {
        val guard = TerminalToolFailureGuard()
        assertFalse(guard.record(call("one"), failure("COMMAND_REQUIRED")))
        assertTrue(guard.record(call("two", """{"action":"exec","session_id":"term_made_up"}"""), failure("INVALID_ARGUMENT")))
    }

    @Test
    fun terminalSuccessResetsFailureCounter() {
        val guard = TerminalToolFailureGuard()
        assertFalse(guard.record(call("one"), failure("COMMAND_REQUIRED")))
        assertFalse(guard.record(
            call("two", """{"action":"exec","command":"printf ok"}"""),
            AgentModelClient.ToolResult(content = """{"ok":true}"""),
        ))
        assertFalse(guard.isBlocked)
    }
}
