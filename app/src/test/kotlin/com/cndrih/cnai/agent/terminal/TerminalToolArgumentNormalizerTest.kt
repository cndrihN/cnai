package com.cndrih.cnai.agent.terminal

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class TerminalToolArgumentNormalizerTest {
    @Test fun aliasesInSessionIdBecomeEnvironment() {
        listOf("linux", "ubuntu", "debian", "alpine").forEach { alias ->
            val original = JSONObject().put("action", "exec").put("command", "printf cnai").put("session_id", alias)
            val result = JSONObject(TerminalToolArgumentNormalizer.normalizeArguments("terminal", original.toString()))
            assertEquals(alias, result.getString("environment"))
            assertEquals(alias, result.getString("session_id"))
            assertEquals("exec", result.getString("action"))
        }
    }

    @Test fun blankOrOmittedActionDefaultsToExec() {
        listOf(
            JSONObject().put("command", "printf cnai").put("session_id", "linux"),
            JSONObject().put("command", "printf cnai").put("action", ""),
        ).forEach { original ->
            val result = JSONObject(TerminalToolArgumentNormalizer.normalizeArguments("terminal", original.toString()))
            assertEquals("exec", result.getString("action"))
        }
    }

    @Test fun omittedEnvironmentIsInferredForLinuxToolProbe() {
        val command = "printf marker; for tool in sh bash tar grep git ssh scp jq; do if command -v \\"$tool\\"; then :; fi; done"
        val original = JSONObject().put("action", "").put("command", command)
        val result = JSONObject(TerminalToolArgumentNormalizer.normalizeArguments("terminal", original.toString()))
        assertEquals("exec", result.getString("action"))
        assertEquals("linux", result.getString("environment"))
    }

    @Test fun explicitEnvironmentIsPreserved() {
        val original = JSONObject().put("action", "").put("command", "git status").put("environment", "android")
        val result = JSONObject(TerminalToolArgumentNormalizer.normalizeArguments("terminal", original.toString()))
        assertEquals("exec", result.getString("action"))
        assertEquals("android", result.getString("environment"))
    }

    @Test fun knownAliasOverridesConflictingEnvironment() {
        val original = JSONObject().put("action", "exec").put("command", "printf cnai")
            .put("environment", "android").put("session_id", "ubuntu")
        val result = JSONObject(TerminalToolArgumentNormalizer.normalizeArguments("terminal", original.toString()))
        assertEquals("ubuntu", result.getString("environment"))
    }

    @Test fun persistentUnknownAndNonExecCallsArePreserved() {
        val persistent = JSONObject().put("action", "exec").put("command", "pwd").put("session_id", "term_123456")
        assertEquals(persistent.toString(), TerminalToolArgumentNormalizer.normalizeArguments("terminal", persistent.toString()))
        val unknown = JSONObject().put("action", "exec").put("command", "pwd").put("session_id", "not-a-session")
        assertEquals(unknown.toString(), TerminalToolArgumentNormalizer.normalizeArguments("terminal", unknown.toString()))
        val open = JSONObject().put("action", "open").put("session_id", "linux")
        assertEquals(open.toString(), TerminalToolArgumentNormalizer.normalizeArguments("terminal", open.toString()))
    }

    @Test fun otherToolsAndMalformedArgumentsArePreserved() {
        val json = JSONObject().put("session_id", "linux").put("command", "pwd").toString()
        assertEquals(json, TerminalToolArgumentNormalizer.normalizeArguments("terminal_job", json))
        assertEquals("{not-json", TerminalToolArgumentNormalizer.normalizeArguments("terminal", "{not-json"))
    }
}
