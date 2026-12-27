package com.cndrih.cnai.agent.terminal

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalToolArgumentNormalizerTest {
    @Test
    fun knownLinuxAliasesInSessionIdBecomeExplicitEnvironmentForOneShotExec() {
        listOf("linux", "ubuntu", "debian", "alpine").forEach { alias ->
            val original = JSONObject()
                .put("action", "exec")
                .put("command", "printf cnai")
                .put("session_id", alias)
            val normalized = JSONObject(
                TerminalToolArgumentNormalizer.normalizeArguments("terminal", original.toString()),
            )

            assertEquals(alias, normalized.getString("environment"))
            assertEquals(alias, normalized.getString("session_id"))
            assertEquals("exec", normalized.getString("action"))
            assertEquals("printf cnai", normalized.getString("command"))
        }
    }

    @Test
    fun omittedActionUsesTheTerminalOneShotDefault() {
        val original = JSONObject()
            .put("command", "printf cnai")
            .put("session_id", "linux")
        val normalized = JSONObject(
            TerminalToolArgumentNormalizer.normalizeArguments("terminal", original.toString()),
        )

        assertEquals("linux", normalized.getString("environment"))
        assertEquals("linux", normalized.getString("session_id"))
    }

    @Test
    fun knownAliasTakesPrecedenceOverConflictingEnvironmentLikeTheRuntime() {
        val original = JSONObject()
            .put("action", "exec")
            .put("command", "printf cnai")
            .put("environment", "android")
            .put("session_id", "ubuntu")
        val normalized = JSONObject(
            TerminalToolArgumentNormalizer.normalizeArguments("terminal", original.toString()),
        )

        assertEquals("ubuntu", normalized.getString("environment"))
        assertEquals("ubuntu", normalized.getString("session_id"))
    }

    @Test
    fun persistentSessionsUnknownIdsAndNonExecActionsAreUnchanged() {
        val persistent = JSONObject()
            .put("action", "exec")
            .put("command", "pwd")
            .put("session_id", "term_123456")
        val persistentJson = persistent.toString()
        assertEquals(
            persistentJson,
            TerminalToolArgumentNormalizer.normalizeArguments("terminal", persistentJson),
        )

        val unknown = JSONObject()
            .put("action", "exec")
            .put("command", "pwd")
            .put("session_id", "not-a-session")
        val unknownJson = unknown.toString()
        assertEquals(
            unknownJson,
            TerminalToolArgumentNormalizer.normalizeArguments("terminal", unknownJson),
        )

        val open = JSONObject()
            .put("action", "open")
            .put("session_id", "linux")
        val openJson = open.toString()
        assertEquals(openJson, TerminalToolArgumentNormalizer.normalizeArguments("terminal", openJson))
    }

    @Test
    fun otherToolsAndMalformedArgumentsAreLeftUntouched() {
        val terminalJson = JSONObject().put("session_id", "linux").put("command", "pwd").toString()
        assertEquals(
            terminalJson,
            TerminalToolArgumentNormalizer.normalizeArguments("terminal_job", terminalJson),
        )
        assertEquals(
            "{not-json",
            TerminalToolArgumentNormalizer.normalizeArguments("terminal", "{not-json"),
        )
    }
}
