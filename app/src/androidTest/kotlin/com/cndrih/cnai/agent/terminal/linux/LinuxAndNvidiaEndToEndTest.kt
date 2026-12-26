package com.cndrih.cnai.agent.terminal.linux

import android.content.Context
import android.os.Build
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.cndrih.cnai.agent.model.provider.AgentModelClient
import com.cndrih.cnai.agent.terminal.LinuxDistribution
import com.cndrih.cnai.agent.terminal.LinuxExecutionBackend
import com.cndrih.cnai.agent.terminal.TerminalEnvironment
import com.cndrih.cnai.agent.terminal.terminalEnvironment
import com.cndrih.cnai.agent.tool.AgentToolCapabilities
import com.cndrih.cnai.data.model.Model
import com.cndrih.cnai.data.model.ModelSource
import com.cndrih.cnai.data.model.OpenAiCompatibleProviderSetting
import com.cndrih.cnai.data.model.ProviderSourceTypes
import com.cndrih.cnai.data.model.ProviderTypes
import com.cndrih.cnai.data.provider.NvidiaModelCapabilityProbe
import com.cndrih.cnai.data.repository.LinuxEnvironmentSettingsRepository
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters

/**
 * End-to-end device tests for the app's actual ARM64 PRoot runtimes.
 *
 * The tests deliberately install from the same assets/download paths as the UI and execute
 * commands through InstallerShellRunner. They are not tests of a mocked archive extractor.
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class LinuxAndNvidiaEndToEndTest {
    @Test
    fun test01_ubuntuEmbeddedInstallAndDesktopLaunch() {
        assertTrue(
            "Ubuntu rootfs needs ARM64 execution support. API=${Build.VERSION.SDK_INT}, ABIs=${Build.SUPPORTED_ABIS.joinToString()}",
            UbuntuEnvironmentInstaller.supportsArm64Rootfs(Build.SUPPORTED_ABIS.toList(), Build.VERSION.SDK_INT),
        )
        assertTrue("CNAI PRoot native runtime is unavailable", ProotCommandBuilder.available())

        val installer = UbuntuEnvironmentInstaller(context)
        val installed = runBlocking(Dispatchers.IO) { installer.installBase() }
        assertTrue("Embedded Ubuntu install failed: ${installer.lastErrorMessage()}", installed)
        assertTrue("Ubuntu rootfs readiness marker or guest shell is missing", installer.status().baseReady)

        assertTrue("Ubuntu tools setup failed: ${installer.lastErrorMessage()}", runBlocking(Dispatchers.IO) {
            installer.installTools()
        })
        assertTrue("Ubuntu desktop setup failed: ${installer.lastErrorMessage()}", runBlocking(Dispatchers.IO) {
            installer.installDesktop()
        })

        val rootfs = UbuntuEnvironmentPaths.rootfsDir(context)
        val shellCheck = runBlocking(Dispatchers.IO) {
            InstallerShellRunner.run(
                command = "set -eu; printf '%s\\n' CNAI_UBUNTU_PROOT_OK; command -v sh; command -v tar; command -v git; command -v curl",
                timeoutSeconds = 60,
                environment = TerminalEnvironment.UBUNTU,
                linuxRootfsPath = rootfs.absolutePath,
            )
        }
        assertEquals("Ubuntu PRoot shell failed: ${shellCheck.output}", 0, shellCheck.exitCode)
        assertTrue(shellCheck.output.contains("CNAI_UBUNTU_PROOT_OK"))

        try {
            val launched = runBlocking(Dispatchers.IO) { UbuntuDesktopSessionManager.start(context) }
            assertTrue(
                "Ubuntu XFCE/VNC/noVNC launch failed: ${UbuntuDesktopSessionManager.lastStartErrorMessage()}",
                launched,
            )
            assertTrue("Desktop process exited or VNC/noVNC ports did not stay ready", UbuntuDesktopSessionManager.isRunning())
        } finally {
            UbuntuDesktopSessionManager.stop()
        }
    }

    @Test
    fun test02_debianDownloadExtractionToolsAndShell() {
        selectProotDistribution(LinuxDistribution.DEBIAN)
        val installer = DebianEnvironmentInstaller(context)
        val downloadedBytes = AtomicInteger(0)
        val installResult = runBlocking(Dispatchers.IO) {
            installer.installBase { progress ->
                if (progress.stage == DebianInstallStage.DOWNLOADING) {
                    downloadedBytes.set(progress.downloadedBytes.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                }
            }
        }
        assertTrue("Debian rootfs download did not transfer bytes", downloadedBytes.get() > 0)
        assertTrue("Debian base install failed: $installResult", installResult is DebianInstallResult.BaseInstalled ||
            installResult is DebianInstallResult.AlreadyReady)

        val toolsResult = runBlocking(Dispatchers.IO) { installer.installTools() }
        assertTrue("Debian agent-tools installation failed: $toolsResult", toolsResult is DebianInstallResult.ToolsInstalled ||
            toolsResult is DebianInstallResult.AlreadyReady)
        assertEquals("Debian tools marker was not committed", DebianEnvironmentState.READY, installer.status().state)

        assertDistributionShell(
            distribution = LinuxDistribution.DEBIAN,
            marker = "CNAI_DEBIAN_TOOLS_OK",
        )
    }

    @Test
    fun test03_alpineDownloadExtractionToolsAndShell() {
        selectProotDistribution(LinuxDistribution.ALPINE)
        val installer = AlpineEnvironmentInstaller(context)
        val downloadedBytes = AtomicInteger(0)
        val installResult = runBlocking(Dispatchers.IO) {
            installer.installBase { progress ->
                if (progress.stage == AlpineInstallStage.DOWNLOADING) {
                    downloadedBytes.set(progress.downloadedBytes.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                }
            }
        }
        assertTrue("Alpine rootfs download did not transfer bytes", downloadedBytes.get() > 0)
        assertTrue("Alpine base install failed: $installResult", installResult is AlpineInstallResult.BaseInstalled ||
            installResult is AlpineInstallResult.AlreadyReady)

        val toolsResult = runBlocking(Dispatchers.IO) { installer.installTools() }
        assertTrue("Alpine agent-tools installation failed: $toolsResult", toolsResult is AlpineInstallResult.ToolsInstalled ||
            toolsResult is AlpineInstallResult.AlreadyReady)
        val rootfs = AlpineEnvironmentPaths.rootfsDir(context)
        assertTrue("Alpine common-tools marker was not committed", AlpineEnvironmentPaths.commonToolsReady(rootfs.absolutePath))

        assertDistributionShell(
            distribution = LinuxDistribution.ALPINE,
            marker = "CNAI_ALPINE_TOOLS_OK",
        )
    }

    @Test
    fun test04_nvidiaEveryListedModelChatsAndUsesLinuxToolsWhenToolCallingIsSupported() {
        val apiKey = InstrumentationRegistry.getArguments().getString("nvidiaApiKey").orEmpty().trim()
        assumeTrue("CNAI_NVIDIA_KEY is not available to this workflow run; skipping the live NVIDIA test.", apiKey.isNotBlank())

        val modelIds = fetchNvidiaModelIds(apiKey)
        assertFalse("NVIDIA /v1/models returned an empty model list", modelIds.isEmpty())
        Log.i(TAG, "NVIDIA live E2E discovered ${modelIds.size} model IDs")

        val models = modelIds.mapIndexed { index, modelId ->
            Model(
                id = "nvidia-e2e-$index",
                modelId = modelId,
                displayName = modelId,
                source = ModelSource.CATALOG,
            )
        }
        val provider = OpenAiCompatibleProviderSetting(
            id = "nvidia-emulator-e2e",
            name = "NVIDIA E2E",
            baseUrl = NVIDIA_BASE_URL,
            sourceType = ProviderSourceTypes.NVIDIA,
            apiKey = apiKey,
            models = models,
        )

        val unsupported = mutableListOf<String>()
        val errors = mutableListOf<String>()
        var toolCapableCount = 0
        for ((index, model) in models.withIndex()) {
            val distribution = LinuxDistribution.entries[index % LinuxDistribution.entries.size]
            selectProotDistribution(distribution)

            try {
                val probe = runBlocking(Dispatchers.IO) {
                    NvidiaModelCapabilityProbe.probeToolCallingOnly(provider, model)
                }
                val toolCalls = AtomicInteger(0)
                val lastExitCode = AtomicReference<Int?>(null)
                val lastOutput = AtomicReference("")
                val rejected = AtomicReference<String?>(null)

                val executor = AgentModelClient.ToolExecutor { call ->
                    if (call.name != "terminal") {
                        rejected.set("Unexpected function name: ${call.name}")
                        AgentModelClient.ToolResult(JSONObject().put("ok", false).put("error", "Unexpected tool").toString())
                    } else {
                        val arguments = runCatching { JSONObject(call.argumentsJson.ifBlank { "{}" }) }.getOrNull()
                        if (arguments == null) {
                            rejected.set("Terminal arguments were not valid JSON")
                            AgentModelClient.ToolResult(JSONObject().put("ok", false).put("error", "Invalid arguments").toString())
                        } else {
                            val action = arguments.optString("action")
                            val environment = arguments.optString("environment")
                            val command = arguments.optString("command")
                            if (action != "exec" || environment != "linux" || !command.contains(TOOL_MARKER)) {
                                rejected.set("Model did not request the expected Linux terminal action")
                                AgentModelClient.ToolResult(
                                    JSONObject().put("ok", false)
                                        .put("error", "Use action=exec, environment=linux, and include the requested marker.")
                                        .toString(),
                                )
                            } else {
                                toolCalls.incrementAndGet()
                                val rootfs = rootfsFor(distribution)
                                val result = runBlocking(Dispatchers.IO) {
                                    InstallerShellRunner.run(
                                        command = command,
                                        timeoutSeconds = 90,
                                        environment = distribution.terminalEnvironment,
                                        linuxRootfsPath = rootfs.absolutePath,
                                    )
                                }
                                lastExitCode.set(result.exitCode)
                                lastOutput.set(result.output)
                                AgentModelClient.ToolResult(
                                    JSONObject()
                                        .put("ok", result.exitCode == 0)
                                        .put("exit_code", result.exitCode)
                                        .put("environment", distribution.wireName)
                                        .put("stdout", result.output)
                                        .toString(),
                                )
                            }
                        }
                    }
                }

                val config = AgentModelClient.ModelConfig(
                    providerId = provider.id,
                    providerName = provider.name,
                    providerType = ProviderTypes.OPENAI_COMPATIBLE,
                    providerSourceType = ProviderSourceTypes.NVIDIA,
                    baseUrl = provider.baseUrl,
                    apiKey = provider.apiKey,
                    model = model.modelId,
                    modelDisplayName = model.displayName,
                    supportsToolCalling = probe,
                    systemPrompt = "You are an Android/Linux development assistant. Use available tools when asked.",
                    terminalTools = true,
                    browserTools = false,
                    deviceDirectTools = false,
                    deviceSensitiveReadTools = false,
                    deviceSensitiveActionTools = false,
                    autoCompactionEnabled = false,
                    subagentTools = false,
                )

                val prompt = if (probe == false) {
                    "Reply with a brief plain-text confirmation that this model can answer a chat message."
                } else {
                    "You must use the terminal tool before replying. Call terminal exactly with action=exec, " +
                        "environment=linux, and a command that prints '$TOOL_MARKER' and runs: " +
                        "command -v sh; command -v tar; command -v grep; command -v git; command -v curl. " +
                        "Do not answer until the terminal result has been returned."
                }
                val response = AgentModelClient.complete(
                    config = config,
                    prompt = prompt,
                    toolExecutor = executor,
                    capabilitiesProvider = { AgentToolCapabilities(rootAvailable = false) },
                    toolFilter = ::terminalOnly,
                    maxRounds = 4,
                )

                assertTrue("Model returned an empty chat response", response.content.isNotBlank())
                if (probe == false) {
                    unsupported += model.modelId
                } else if (toolCalls.get() == 0 || lastExitCode.get() != 0 ||
                    !lastOutput.get().contains(TOOL_MARKER) || rejected.get() != null
                ) {
                    errors += "${model.modelId}: tool_probe=$probe, tool_calls=${toolCalls.get()}, exit=${lastExitCode.get()}, issue=${rejected.get()}"
                } else {
                    toolCapableCount++
                }
                Log.i(
                    TAG,
                    "NVIDIA model=${model.modelId} probe=$probe toolCalls=${toolCalls.get()} " +
                        "linux=${distribution.wireName} exit=${lastExitCode.get()}",
                )
            } catch (failure: Throwable) {
                if (failure is kotlinx.coroutines.CancellationException) throw failure
                errors += "${model.modelId}: ${failure.javaClass.simpleName}: ${failure.message.orEmpty().take(180)}"
            }
        }

        assertTrue(
            "NVIDIA models failed Linux tool execution: ${errors.joinToString("; ")}",
            errors.isEmpty(),
        )
        assertTrue(
            "These NVIDIA models did not confirm function-calling support: ${unsupported.joinToString()}",
            unsupported.isEmpty(),
        )
        assertTrue("No NVIDIA model completed a real Linux terminal tool call", toolCapableCount > 0)
        Log.i(TAG, "NVIDIA live E2E passed: ${models.size} models, ${toolCapableCount} real Linux tool calls")
    }

    private fun assertDistributionShell(distribution: LinuxDistribution, marker: String) {
        val rootfs = rootfsFor(distribution)
        val result = runBlocking(Dispatchers.IO) {
            InstallerShellRunner.run(
                command = "set -eu; printf '%s\\n' $marker; command -v sh; command -v tar; command -v grep; command -v git; command -v curl",
                timeoutSeconds = 60,
                environment = distribution.terminalEnvironment,
                linuxRootfsPath = rootfs.absolutePath,
            )
        }
        assertEquals("${distribution.wireName} command launch failed: ${result.output}", 0, result.exitCode)
        assertTrue("${distribution.wireName} shell did not return its marker", result.output.contains(marker))
    }

    private fun selectProotDistribution(distribution: LinuxDistribution) {
        runBlocking(Dispatchers.IO) {
            LinuxEnvironmentSettingsRepository.selectBackend(distribution, LinuxExecutionBackend.PROOT)
            LinuxEnvironmentSettingsRepository.select(distribution)
        }
    }

    private fun rootfsFor(distribution: LinuxDistribution) = when (distribution) {
        LinuxDistribution.UBUNTU -> UbuntuEnvironmentPaths.rootfsDir(context)
        else -> LinuxEnvironmentPaths.rootfsDir(context, distribution, LinuxExecutionBackend.PROOT)
    }

    private fun terminalOnly(allTools: JSONArray): JSONArray = JSONArray().also { filtered ->
        for (index in 0 until allTools.length()) {
            val tool = allTools.optJSONObject(index) ?: continue
            if (tool.optJSONObject("function")?.optString("name") == "terminal") {
                filtered.put(tool)
            }
        }
    }

    private fun fetchNvidiaModelIds(apiKey: String): List<String> {
        val client = OkHttpClient.Builder()
            .callTimeout(45, TimeUnit.SECONDS)
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .build()
        val request = Request.Builder()
            .url("$NVIDIA_BASE_URL/models")
            .header("Authorization", "Bearer $apiKey")
            .header("Accept", "application/json")
            .get()
            .build()
        val response = client.newCall(request).execute()
        val responseCode = response.code
        val responseSuccessful = response.isSuccessful
        val body = response.use { it.body.string() }
        assertTrue("NVIDIA /v1/models returned HTTP $responseCode", responseSuccessful)
        val entries = JSONObject(body).optJSONArray("data")
        assertNotNull("NVIDIA /v1/models did not contain a data array", entries)
        return (0 until requireNotNull(entries).length())
            .mapNotNull { index -> entries.optJSONObject(index)?.optString("id")?.trim() }
            .filter(String::isNotBlank)
            .distinct()
            .sorted()
    }

    companion object {
        private const val TAG = "CNAI_AndroidE2E"
        private const val NVIDIA_BASE_URL = "https://integrate.api.nvidia.com/v1"
        private const val TOOL_MARKER = "CNAI_NVIDIA_LINUX_TOOL_OK"

        private lateinit var context: Context

        @JvmStatic
        @BeforeClass
        fun prepareAppAndLinuxStorage() {
            context = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
            UbuntuDesktopSessionManager.stop()
            UbuntuEnvironmentPaths.rootfsDir(context).deleteRecursively()
            LinuxEnvironmentPaths.rootfsDir(context, LinuxDistribution.DEBIAN, LinuxExecutionBackend.PROOT)
                .deleteRecursively()
            LinuxEnvironmentPaths.rootfsDir(context, LinuxDistribution.ALPINE, LinuxExecutionBackend.PROOT)
                .deleteRecursively()
            com.cndrih.cnai.agent.terminal.TerminalRuntime.initialize(context)
            runBlocking(Dispatchers.IO) {
                LinuxEnvironmentSettingsRepository.initialize(context)
                LinuxEnvironmentSettingsRepository.selectBackend(LinuxDistribution.UBUNTU, LinuxExecutionBackend.PROOT)
                LinuxEnvironmentSettingsRepository.selectBackend(LinuxDistribution.DEBIAN, LinuxExecutionBackend.PROOT)
                LinuxEnvironmentSettingsRepository.selectBackend(LinuxDistribution.ALPINE, LinuxExecutionBackend.PROOT)
            }
        }

        @JvmStatic
        @AfterClass
        fun cleanLinuxStorage() {
            cleanup("Stop Ubuntu desktop") { UbuntuDesktopSessionManager.stop() }
            cleanup("Remove Ubuntu rootfs") { UbuntuEnvironmentPaths.rootfsDir(context).deleteRecursively() }
            cleanup("Remove Debian rootfs") {
                LinuxEnvironmentPaths.rootfsDir(context, LinuxDistribution.DEBIAN, LinuxExecutionBackend.PROOT)
                    .deleteRecursively()
            }
            cleanup("Remove Alpine rootfs") {
                LinuxEnvironmentPaths.rootfsDir(context, LinuxDistribution.ALPINE, LinuxExecutionBackend.PROOT)
                    .deleteRecursively()
            }
        }

        private inline fun cleanup(label: String, action: () -> Unit) {
            try {
                action()
            } catch (failure: Throwable) {
                Log.w(TAG, "Unable to complete test cleanup: $label", failure)
            }
        }
    }
}
