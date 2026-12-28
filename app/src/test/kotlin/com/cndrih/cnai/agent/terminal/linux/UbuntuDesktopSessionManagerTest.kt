package com.cndrih.cnai.agent.terminal.linux

import org.junit.Assert.assertTrue
import org.junit.Test

class UbuntuDesktopSessionManagerTest {
    @Test
    fun hostnameIsConfiguredAndResolvableBeforeTigerVncStarts() {
        val command = ubuntuDesktopLaunchCommand()

        val hostsSetup = command.indexOf("mv \"\$hosts_tmp\" /etc/hosts")
        val vncStart = command.indexOf("tigervncserver :1 -localhost yes")

        assertTrue("hostname setup must run before TigerVNC", hostsSetup >= 0 && hostsSetup < vncStart)
        assertTrue(command.contains("printf '%s\\n' \"\$desktop_hostname\" > /etc/hostname"))
        assertTrue(command.contains("desktop_hostname=cnai-ubuntu"))
        assertTrue(command.contains("printf '127.0.1.1 %s.localdomain %s"))
        assertTrue(command.contains("runtime_hostname"))
        assertTrue(command.contains("socket.gethostname()"))
        assertTrue(command.contains("awk '!/^[[:space:]]*127[.]0[.]0[.]1"))
        val configSetup = command.indexOf("mkdir -p /etc /root/.config/tigervnc /root/.vnc /tmp/.X11-unix")
        assertTrue("TigerVNC XDG parent must be created before migration", configSetup >= 0 && configSetup < vncStart)

        assertTrue("The startup loop must cache its first successful VNC probe", command.contains("vnc_ready=0"))
        assertTrue("The VNC TCP probe must run only before readiness is cached", command.contains("[ \"\$vnc_ready\" -ne 1 ] && python3 -c"))
        val cachedVncCheck = command.indexOf("[ \"\$vnc_ready\" -eq 1 ]")
        val xfceSessionCheck = command.indexOf("pgrep -x xfce4-session")
        assertTrue(
            "XFCE readiness must reuse the cached VNC probe before checking the session",
            cachedVncCheck >= 0 && xfceSessionCheck > cachedVncCheck,
        )
        assertTrue("The startup loop must contain only one VNC probe", command.split("s.connect_ex((").size == 2)
    }
}
