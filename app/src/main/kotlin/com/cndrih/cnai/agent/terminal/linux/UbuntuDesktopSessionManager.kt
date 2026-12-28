package com.cndrih.cnai.agent.terminal.linux

import com.cndrih.cnai.core.logFailure

import android.content.Context
import com.cndrih.cnai.agent.runtime.AgentExecutionService
import com.cndrih.cnai.agent.terminal.ShellProcessSupervisor
import com.cndrih.cnai.agent.terminal.TerminalEnvironment
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.UUID
import org.json.JSONObject
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Owns the local-only VNC/noVNC process while the desktop is open. */
internal object UbuntuDesktopSessionManager {
    private data class Session(
        val id: String,
        val supervisor: ShellProcessSupervisor,
        val process: Process,
    )

    private val lock = Any()
    private val outputLock = Any()
    private val outputTail = StringBuilder()
    @Volatile private var active: Session? = null
    @Volatile private var servicesReady = false
    @Volatile private var lastStartError: String? = null

    /** Safe on the main thread: network probes are completed by start() on Dispatchers.IO. */
    fun isRunning(): Boolean = active?.process?.isAlive == true && servicesReady

    fun lastStartErrorMessage(): String? = lastStartError

    suspend fun start(context: Context): Boolean = withContext(Dispatchers.IO) {
        synchronized(lock) {
            if (active?.process?.isAlive == true && servicesReady) return@withContext true
        }
        lastStartError = null
        synchronized(outputLock) { outputTail.setLength(0) }

        val rootfs = UbuntuEnvironmentPaths.rootfsDir(context.applicationContext)
        if (!FileMarker.isReady(rootfs, UbuntuEnvironmentPaths.DESKTOP_MARKER)) {
            lastStartError = "Ubuntu's desktop packages are not installed at the current revision. Reinstall the XFCE desktop component, then retry."
            return@withContext false
        }

        val id = "cnai-ubuntu-desktop:${UUID.randomUUID()}"
        if (!AgentExecutionService.acquire(context.applicationContext, id) { stop() }) {
            lastStartError = "Another CNAI execution is still active. Stop the running task and retry the desktop."
            return@withContext false
        }

        val supervisor = ShellProcessSupervisor()
        val command = ubuntuDesktopLaunchCommand()
        val process = supervisor.startShellProcess(
            identity = "user",
            command = command,
            mergeStderr = true,
            environment = TerminalEnvironment.UBUNTU,
            linuxRootfsPath = rootfs.absolutePath,
        )
        if (process == null) {
            AgentExecutionService.release(id)
            lastStartError = "CNAI could not start the Ubuntu PRoot desktop process. Check the Linux runtime and retry."
            return@withContext false
        }

        val session = Session(id, supervisor, process)
        synchronized(lock) {
            servicesReady = false
            active?.let { previous ->
                previous.supervisor.terminateAndReap(previous.process)
                previous.supervisor.unregisterProcess(previous.process)
                AgentExecutionService.release(previous.id)
            }
            active = session
        }

        thread(name = "cnai-ubuntu-desktop-output", isDaemon = true) {
            runCatching {
                process.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        synchronized(outputLock) {
                            outputTail.append(line).append('\n')
                            if (outputTail.length > MAX_OUTPUT_CHARS) {
                                outputTail.delete(0, outputTail.length - MAX_OUTPUT_CHARS)
                            }
                        }
                    }
                }
            }.logFailure("UbuntuDesktopSessionManager", "process.inputStream.bufferedReader().useLines")
        }
        thread(name = "cnai-ubuntu-desktop-watch", isDaemon = true) {
            runCatching { process.waitFor() }.logFailure("UbuntuDesktopSessionManager", "process.waitFor()")
            val ownsSession = synchronized(lock) {
                if (active === session) {
                    active = null
                    servicesReady = false
                    true
                } else false
            }
            supervisor.retireExitedProcess(process)
            if (ownsSession) AgentExecutionService.release(id)
        }

        for (attempt in 0 until 120) {
            if (!process.isAlive) break
            if (desktopServicesReady()) {
                synchronized(lock) {
                    if (active === session && process.isAlive) servicesReady = true
                }
                if (isRunning()) return@withContext true
            }
            delay(250)
        }

        val processOutput = synchronized(outputLock) { outputTail.toString().takeLast(MAX_OUTPUT_CHARS) }
        val logs = listOf(
            "root/.vnc/tigervnc-start.log",
            "root/.vnc/xfce.log",
            "root/.config/tigervnc/xfce.log",
        ).mapNotNull { relative ->
            val file = File(rootfs, relative)
            runCatching {
                if (file.isFile) "--- $relative ---\n${file.readText().takeLast(3_500)}" else null
            }.getOrNull()
        }
        lastStartError = buildString {
            append("The Ubuntu desktop did not expose a ready VNC server (5901) and a loadable noVNC page (6080/vnc.html).")
            if (processOutput.isNotBlank()) append("\n\nLauncher output:\n").append(processOutput)
            logs.forEach { append("\n").append(it) }
            if (processOutput.isBlank() && logs.isEmpty()) {
                append("\nNo launcher output was captured. Reinstall or update the XFCE desktop component and retry.")
            }
        }.takeLast(MAX_OUTPUT_CHARS)
        stop()
        false
    }

    /** Snapshot the live VNC/WebSocket side while the Activity is visible; used for diagnostics and E2E failures. */
    fun diagnosticSnapshot(context: Context): String {
        val rootfs = UbuntuEnvironmentPaths.rootfsDir(context.applicationContext)
        val session = active
        val processOutput = synchronized(outputLock) { outputTail.toString().takeLast(MAX_OUTPUT_CHARS) }
        val banner = readVncProtocolBanner()
        val logs = listOf(
            "root/.vnc/tigervnc-start.log",
            "root/.vnc/xfce.log",
            "root/.config/tigervnc/xfce.log",
        ).mapNotNull { relative ->
            val file = File(rootfs, relative)
            runCatching {
                if (file.isFile) "--- $relative ---\n" + file.readText().takeLast(4_000) else null
            }.getOrNull()
        }
        return buildString {
            append("process_alive=").append(session?.process?.isAlive == true)
            append(", services_ready=").append(servicesReady)
            append(", vnc_port=").append(isPortReady(VNC_PORT))
            append(", vnc_banner=").append(JSONObject.quote(banner))
            append(", novnc_port=").append(isPortReady(NOVNC_PORT))
            append(", novnc_page=").append(isNoVncPageReady())
            if (processOutput.isNotBlank()) append("\n--- launcher/websockify output ---\n").append(processOutput)
            logs.forEach { append("\n").append(it) }
        }.takeLast(MAX_OUTPUT_CHARS * 2)
    }

    private fun readVncProtocolBanner(): String = runCatching {
        Socket().use { socket ->
            socket.connect(InetSocketAddress("127.0.0.1", VNC_PORT), 250)
            socket.soTimeout = 700
            val buffer = ByteArray(12)
            var offset = 0
            while (offset < buffer.size) {
                val read = socket.getInputStream().read(buffer, offset, buffer.size - offset)
                if (read < 0) break
                offset += read
            }
            buffer.copyOf(offset).decodeToString()
        }
    }.getOrDefault("unavailable")

    fun stop() {
        val session = synchronized(lock) {
            servicesReady = false
            active.also { active = null }
        } ?: return
        session.supervisor.terminateAndReap(session.process)
        session.supervisor.unregisterProcess(session.process)
        AgentExecutionService.release(session.id)
    }

    /**
     * The launcher waits for the VNC listener before starting websockify.
     * Do not probe RFB here: this readiness loop runs every 250 ms, and repeated
     * connections that stop before the RFB handshake can trigger TigerVNC's
     * failed-client blacklist before noVNC gets its first connection.
     */
    private fun desktopServicesReady(): Boolean =
        isPortReady(NOVNC_PORT) && isNoVncPageReady()

    /** A listening TCP socket is not enough: TigerVNC must return its RFB protocol greeting. */
    private fun isVncProtocolReady(): Boolean = readVncProtocolBanner().startsWith("RFB ")

    /** Verify the actual noVNC HTML, not merely that websockify has bound its TCP port. */
    private fun isNoVncPageReady(): Boolean = runCatching {
        val connection = URL("http://127.0.0.1:$NOVNC_PORT/vnc.html").openConnection() as HttpURLConnection
        connection.requestMethod = "GET"
        connection.connectTimeout = 700
        connection.readTimeout = 900
        connection.useCaches = false
        try {
            val status = connection.responseCode
            val html = if (status in 200..299) {
                connection.inputStream.bufferedReader().use { it.readText().take(16_384) }
            } else ""
            status in 200..299 && html.contains("noVNC", ignoreCase = true)
        } finally {
            connection.disconnect()
        }
    }.getOrDefault(false)

    private fun isPortReady(port: Int): Boolean = runCatching {
        Socket().use { socket ->
            socket.connect(InetSocketAddress("127.0.0.1", port), 300)
            true
        }
    }.getOrDefault(false)

    private const val VNC_PORT = 5901
    private const val NOVNC_PORT = 6080
    private const val MAX_OUTPUT_CHARS = 12_000
}

private object FileMarker {
    fun isReady(root: File, marker: String): Boolean = File(root, marker).isFile
}


/**
 * Build the guest-side desktop launcher. PRoot can expose the Android kernel hostname
 * while the guest has its own /etc/hostname, so map both names before TigerVNC calls
 * getaddrinfo()/getfqdn(). This also repairs existing installations on every launch.
 */
internal fun ubuntuDesktopLaunchCommand(): String = """
    set -eu
    export DISPLAY=:1

    # Keep the guest hostname and PRoot-visible kernel hostname resolvable for TigerVNC.
    # TigerVNC migrates ~/.vnc into ~/.config/tigervnc on first startup.
    # Its migration fails if ~/.config does not exist in the fresh rootfs.
    mkdir -p /etc /root/.config/tigervnc /root/.vnc /tmp/.X11-unix

    # Repair desktop sessions created by earlier CNAI builds. TigerVNC 1.13+
    # resolves the startup script from ~/.config/tigervnc, not ~/.vnc.
    if [ ! -x /root/.config/tigervnc/xstartup ]; then
      cat > /root/.config/tigervnc/xstartup <<'CNAI_XSTARTUP'
    #!/bin/sh
    unset SESSION_MANAGER
    unset DBUS_SESSION_BUS_ADDRESS
    exec dbus-launch --exit-with-session startxfce4 >>/root/.config/tigervnc/xfce.log 2>&1
    CNAI_XSTARTUP
      chmod 0700 /root/.config/tigervnc/xstartup
    fi
    if [ ! -x /root/.vnc/xstartup ]; then
      cp /root/.config/tigervnc/xstartup /root/.vnc/xstartup
      chmod 0700 /root/.vnc/xstartup
    fi

    desktop_hostname=cnai-ubuntu
    runtime_hostname="¤(hostname 2>/dev/null || true)"
    if [ -z "¤runtime_hostname" ]; then
      runtime_hostname="¤(python3 -c 'import socket; print(socket.gethostname())' 2>/dev/null || cat /proc/sys/kernel/hostname 2>/dev/null || true)"
    fi
    case "¤runtime_hostname" in
      ""|*[!A-Za-z0-9.-]*) runtime_hostname="" ;;
    esac
    printf '%s\n' "¤desktop_hostname" > /etc/hostname
    hosts_tmp="¤(mktemp /etc/hosts.cnai.XXXXXX)"
    {
      printf '127.0.0.1 localhost\n'
      if [ -n "¤runtime_hostname" ] &&
          [ "¤runtime_hostname" != "¤desktop_hostname" ] &&
          [ "¤runtime_hostname" != localhost ] &&
          [ "¤runtime_hostname" != localhost.localdomain ]; then
        printf '127.0.1.1 %s.localdomain %s %s\n' "¤desktop_hostname" "¤desktop_hostname" "¤runtime_hostname"
      else
        printf '127.0.1.1 %s.localdomain %s\n' "¤desktop_hostname" "¤desktop_hostname"
      fi
      if [ -f /etc/hosts ]; then
        awk '!/^[[:space:]]*127[.]0[.]0[.]1[[:space:]]/ && !/^[[:space:]]*127[.]0[.]1[.]1[[:space:]]/' /etc/hosts
      fi
    } > "¤hosts_tmp"
    mv "¤hosts_tmp" /etc/hosts
    export HOSTNAME="¤desktop_hostname"

    chmod 0700 /root/.vnc
    chmod 1777 /tmp /tmp/.X11-unix
    for required in tigervncserver websockify python3 pgrep startxfce4 dbus-launch xset; do
      command -v "¤required" >/dev/null 2>&1 || {
        echo "Missing required desktop command: ¤required"
        exit 69
      }
    done
    tigervncserver -kill :1 >/dev/null 2>&1 || true
    rm -f /tmp/.X1-lock /tmp/.X11-unix/X1 /root/.vnc/*:1.pid
    : > /root/.vnc/tigervnc-start.log
    if ! tigervncserver :1 -localhost yes -geometry 1280x800 -depth 24 -SecurityTypes None >>/root/.vnc/tigervnc-start.log 2>&1; then
      cat /root/.vnc/tigervnc-start.log
      exit 70
    fi
    echo "TigerVNC server process started; waiting for the X display and XFCE session."
    ready=0
    attempt=0
    vnc_ready=0
    while [ "¤attempt" -lt 40 ]; do
      # Probe the VNC listener at most once. Repeated half-open RFB probes can
      # be treated as failed clients and blacklist websockify's local connection.
      if [ "¤vnc_ready" -ne 1 ] && python3 -c 'import socket,sys; s=socket.socket(); s.settimeout(.3); sys.exit(0 if s.connect_ex(("127.0.0.1",5901)) == 0 else 1)'; then
        vnc_ready=1
      fi
      if [ "¤vnc_ready" -eq 1 ] && \
          pgrep -x xfce4-session >/dev/null 2>&1 && \
          pgrep -x xfce4-panel >/dev/null 2>&1 && \
          DISPLAY=:1 xset -q >/dev/null 2>&1; then
        ready=1
        break
      fi
      attempt=$((attempt + 1))
      sleep 0.5
    done
    if [ "¤ready" -ne 1 ]; then
      echo "XFCE or the VNC display did not become ready."
      cat /root/.vnc/tigervnc-start.log 2>/dev/null || true
      cat /root/.vnc/xfce.log 2>/dev/null || true
      for log in /root/.vnc/*.log; do
        [ -f "¤log" ] || continue
        echo "--- ¤log ---"
        tail -n 80 "¤log"
      done
      exit 71
    fi
    echo "XFCE session, panel, X server, and VNC display are ready on :1."
    exec websockify --web=/usr/share/novnc 127.0.0.1:6080 127.0.0.1:5901
""".trimIndent().replace('¤', '$')
