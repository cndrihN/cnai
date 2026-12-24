package io.github.mangi.eta.agent.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalExecutionProbeTest {
    @Test
    fun scriptDiscoversCommandsFromPathInsteadOfAClosedAllowlist() {
        val script = TerminalExecutionProbe.script("probe-token")

        assertTrue(script.contains("eta_probe_file in"))
        assertTrue(script.contains("command -v"))
        assertTrue(script.contains("for eta_probe_dir do"))
        assertTrue(script.contains("procfs_uid"))
        assertTrue(script.contains("ps_usable"))
    }

    @Test
    fun extractKeepsGuestAndProcfsIdentitySeparateAndReportsObservedCommands() {
        val marker = "probe-token"
        val raw = """
            visible-before
            $marker:begin
            uid=0
            procfs_uid=10359
            uid_map_available=false
            boot_time_available=false
            ps_usable=false
            kernel_release=4.14.186
            executable=/usr/bin/bash
            provider=bash
            command=sh
            command=git
            command=node
            command=git
            command=eta-ps
            $marker:end
            visible-after
        """.trimIndent()

        val result = TerminalExecutionProbe.extract(raw, marker, "user", TerminalEnvironment.UBUNTU)
        val runtime = requireNotNull(result.runtime)
        val commands = runtime.getJSONArray("available_commands").let { array ->
            (0 until array.length()).map { index -> array.getString(index) }
        }

        assertTrue(result.text.contains("visible-before"))
        assertTrue(result.text.contains("visible-after"))
        assertEquals(0, runtime.getInt("uid"))
        assertEquals("guest", runtime.getString("uid_scope"))
        assertEquals(10359, runtime.getInt("procfs_uid"))
        assertFalse(runtime.getBoolean("uid_map_available"))
        assertFalse(runtime.getBoolean("ps_usable"))
        assertEquals("eta-ps", runtime.getString("process_inspector"))
        assertEquals("4.14.186", runtime.getString("kernel_release"))
        assertTrue(runtime.getString("kernel_scope").contains("Android host kernel"))
        assertEquals(listOf("eta-ps", "git", "node", "sh"), commands)
    }
}
