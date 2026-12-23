package io.github.mangi.eta.agent.terminal.linux

import io.github.mangi.eta.core.logFailure

import android.content.Context
import io.github.mangi.eta.agent.runtime.AgentExecutionService
import io.github.mangi.eta.agent.terminal.ShellProcessSupervisor
import io.github.mangi.eta.agent.terminal.TerminalEnvironment
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID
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
    @Volatile private var active: Session? = null

    fun isRunning(): Boolean = active?.process?.isAlive == true

    suspend fun start(context: Context): Boolean = withContext(Dispatchers.IO) {
        synchronized(lock) {
            if (active?.process?.isAlive == true) return@withContext true
        }
        val rootfs = UbuntuEnvironmentPaths.rootfsDir(context.applicationContext)
        if (!FileMarker.isReady(rootfs, UbuntuEnvironmentPaths.DESKTOP_MARKER)) return@withContext false

        val id = "cnai-ubuntu-desktop:${UUID.randomUUID()}"
        if (!AgentExecutionService.acquire(context.applicationContext, id) {
                stop()
            }
        ) return@withContext false

        val supervisor = ShellProcessSupervisor()
        val command = """
            set -e
            mkdir -p /root/.vnc
            chmod 0700 /root/.vnc
            tigervncserver :1 -localhost yes -geometry 1280x800 -depth 24 -SecurityTypes None
            exec websockify --web=/usr/share/novnc 127.0.0.1:6080 127.0.0.1:5901
        """.trimIndent()
        val process = supervisor.startShellProcess(
            identity = "user",
            command = command,
            mergeStderr = true,
            environment = TerminalEnvironment.UBUNTU,
            linuxRootfsPath = rootfs.absolutePath,
        )
        if (process == null) {
            AgentExecutionService.release(id)
            return@withContext false
        }

        val session = Session(id, supervisor, process)
        synchronized(lock) {
            active?.let { previous ->
                previous.supervisor.terminateAndReap(previous.process)
                previous.supervisor.unregisterProcess(previous.process)
                AgentExecutionService.release(previous.id)
            }
            active = session
        }

        thread(name = "cnai-ubuntu-desktop-output", isDaemon = true) {
            runCatching {
                process.inputStream.use { input ->
                    val buffer = ByteArray(8 * 1024)
                    // Drain the child process stdout so it never blocks on a full pipe.
                    while (input.read(buffer) != -1) {
                        // Intentionally discard output.
                    }
                }
            }.logFailure("UbuntuDesktopSessionManager", "process.inputStream.use { input ->")
        }
        thread(name = "cnai-ubuntu-desktop-watch", isDaemon = true) {
            runCatching { process.waitFor() }.logFailure("UbuntuDesktopSessionManager", "process.waitFor()")
            val ownsSession = synchronized(lock) {
                if (active === session) {
                    active = null
                    true
                } else false
            }
            supervisor.retireExitedProcess(process)
            if (ownsSession) AgentExecutionService.release(id)
        }

        for (attempt in 0 until 60) {
            if (!process.isAlive) break
            val ready = runCatching {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress("127.0.0.1", 6080), 300)
                    true
                }
            }.getOrDefault(false)
            if (ready) return@withContext true
            delay(250)
        }
        stop()
        false
    }

    fun stop() {
        val session = synchronized(lock) {
            active.also { active = null }
        } ?: return
        session.supervisor.terminateAndReap(session.process)
        session.supervisor.unregisterProcess(session.process)
        AgentExecutionService.release(session.id)
    }
}

private object FileMarker {
    fun isReady(root: java.io.File, marker: String): Boolean =
        java.io.File(root, marker).isFile
}
