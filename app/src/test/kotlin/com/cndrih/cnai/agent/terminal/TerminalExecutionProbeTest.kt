package com.cndrih.cnai.agent.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalExecutionProbeTest {
    @Test
    fun scriptUsesFastTargetedCommandChecksWithoutWalkingEveryPathEntry() {
        val script = TerminalExecutionProbe.script("probe-token")

        assertTrue(script.contains("command -v"))
        assertTrue(script.contains("for cnai_probe_command in"))
        assertTrue(script.contains("cn-android-build"))
        assertTrue(script.contains("aapt2"))
        assertTrue(script.contains("apksigner"))
        assertTrue(script.contains("dig"))
        assertTrue(script.contains("socat"))
        assertTrue(script.contains("lsof"))
        assertTrue(script.contains("strace"))
        assertTrue(script.contains("tcpdump"))
        assertTrue(script.contains("tree"))
        assertTrue(script.contains("ssh"))
        assertTrue(script.contains("sftp"))
        assertTrue(script.contains("ftp"))
        assertTrue(script.contains("lftp"))
        assertTrue(script.contains("smbclient"))
        assertTrue(script.contains("telnet"))
        assertTrue(script.contains("gh"))
        assertTrue(script.contains("git-lfs"))
        assertTrue(script.contains("nmap"))
        assertTrue(script.contains("iperf3"))
        assertTrue(script.contains("kotlinc"))
        assertTrue(script.contains("kotlin"))
        assertTrue(script.contains("kapt"))
        assertTrue(script.contains("7zz"))
        assertTrue(script.contains("pdfinfo"))
        assertTrue(script.contains("pdftotext"))
        assertTrue(script.contains("qpdf"))
        assertTrue(script.contains("gs"))
        assertTrue(script.contains("yq"))
        assertTrue(script.contains("xml"))
        assertTrue(script.contains("lz4"))
        assertTrue(script.contains("brotli"))
        assertTrue(script.contains("dos2unix"))
        assertTrue(script.contains("xxd"))
        assertTrue(script.contains("soffice"))
        assertTrue(script.contains("mdb-tables"))
        assertTrue(script.contains("mdb-schema"))
        assertTrue(script.contains("mdb-export"))
        assertTrue(script.contains("mdb-json"))
        assertTrue(script.contains("ffmpeg"))
        assertTrue(script.contains("ffprobe"))
        assertTrue(script.contains("mediainfo"))
        assertTrue(script.contains("sox"))
        assertTrue(script.contains("flac"))
        assertTrue(script.contains("oggenc"))
        assertTrue(script.contains("opusenc"))
        assertTrue(script.contains("lame"))
        assertTrue(script.contains("apt-file"))
        assertFalse(script.contains("for eta_probe_dir do"))
        assertFalse(script.contains("eta_probe_file"))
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
            command=cn-ps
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
        assertEquals("cn-ps", runtime.getString("process_inspector"))
        assertEquals("4.14.186", runtime.getString("kernel_release"))
        assertTrue(runtime.getString("kernel_scope").contains("Android host kernel"))
        assertEquals(listOf("cn-ps", "git", "node", "sh"), commands)
    }
}
