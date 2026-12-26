package com.cndrih.cnai.agent.terminal.linux

import android.content.Context
import android.os.Build
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.cndrih.cnai.agent.model.provider.AgentModelClient
import com.cndrih.cnai.agent.model.provider.AgentProviderClient
import com.cndrih.cnai.agent.model.provider.ProviderClientFactory
import com.cndrih.cnai.agent.model.provider.ProviderEvent
import com.cndrih.cnai.agent.model.provider.ProviderRequest
import com.cndrih.cnai.agent.model.provider.ProviderRequestPurpose
import com.cndrih.cnai.agent.model.provider.ProviderResponse
import com.cndrih.cnai.agent.runtime.AgentRunController
import com.cndrih.cnai.agent.model.catalog.AgentToolCatalog
import com.cndrih.cnai.agent.terminal.LinuxDistribution
import com.cndrih.cnai.agent.terminal.LinuxExecutionBackend
import com.cndrih.cnai.agent.terminal.TerminalEnvironment
import com.cndrih.cnai.agent.terminal.terminalEnvironment
import com.cndrih.cnai.agent.tool.AgentToolCapabilities
import com.cndrih.cnai.data.model.Model
import com.cndrih.cnai.data.model.ModelSource
import com.cndrih.cnai.data.model.ModelReasoningCapabilities
import com.cndrih.cnai.data.model.ReasoningEffort
import com.cndrih.cnai.data.model.OpenAiCompatibleProviderSetting
import com.cndrih.cnai.data.model.ProviderSourceTypes
import com.cndrih.cnai.data.model.ProviderTypes
import com.cndrih.cnai.data.provider.NvidiaModelCapabilityProbe
import com.cndrih.cnai.data.provider.NvidiaModelCapabilityDiscovery
import com.cndrih.cnai.data.repository.LinuxEnvironmentSettingsRepository
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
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
        Log.i(TAG, "UBUNTU_E2E_STAGE=START api=${Build.VERSION.SDK_INT} abis=${Build.SUPPORTED_ABIS.joinToString()}")
        assertTrue(
            "Ubuntu rootfs needs ARM64 execution support. API=${Build.VERSION.SDK_INT}, ABIs=${Build.SUPPORTED_ABIS.joinToString()}",
            UbuntuEnvironmentInstaller.supportsArm64Rootfs(Build.SUPPORTED_ABIS.toList(), Build.VERSION.SDK_INT),
        )
        assertTrue("CNAI PRoot native runtime is unavailable", ProotCommandBuilder.available())
        Log.i(TAG, "UBUNTU_E2E_STAGE=PROOT_AVAILABLE")

        val installer = UbuntuEnvironmentInstaller(context)
        Log.i(TAG, "UBUNTU_E2E_STAGE=BASE_INSTALL_BEGIN")
        val installed = runBlocking(Dispatchers.IO) { installer.installBase() }
        Log.i(TAG, "UBUNTU_E2E_STAGE=BASE_INSTALL_END installed=$installed")
        assertTrue("Embedded Ubuntu install failed: ${installer.lastErrorMessage()}", installed)
        assertTrue("Ubuntu rootfs readiness marker or guest shell is missing", installer.status().baseReady)

        Log.i(TAG, "UBUNTU_E2E_STAGE=TOOLS_INSTALL_BEGIN")
        assertTrue("Ubuntu tools setup failed: ${installer.lastErrorMessage()}", runBlocking(Dispatchers.IO) {
            installer.installTools()
        })
        Log.i(TAG, "UBUNTU_E2E_STAGE=TOOLS_INSTALL_END")
        Log.i(TAG, "UBUNTU_E2E_STAGE=DESKTOP_INSTALL_BEGIN")
        assertTrue("Ubuntu desktop setup failed: ${installer.lastErrorMessage()}", runBlocking(Dispatchers.IO) {
            installer.installDesktop()
        })
        Log.i(TAG, "UBUNTU_E2E_STAGE=DESKTOP_INSTALL_END")

        val rootfs = UbuntuEnvironmentPaths.rootfsDir(context)
        val tigerVncStartup = File(rootfs, "root/.config/tigervnc/xstartup")
        assertTrue(
            "TigerVNC 1.13+ startup script is missing or not executable at ${tigerVncStartup.path}",
            tigerVncStartup.isFile && tigerVncStartup.canExecute(),
        )
        assertTrue(
            "TigerVNC startup script does not launch XFCE",
            tigerVncStartup.readText().contains("startxfce4"),
        )
        Log.i(TAG, "UBUNTU_E2E_STAGE=SHELL_CHECK_BEGIN")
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
        Log.i(TAG, "UBUNTU_E2E_STAGE=SHELL_CHECK_END")

        try {
            Log.i(TAG, "UBUNTU_E2E_STAGE=DESKTOP_LAUNCH_BEGIN")
            val launched = runBlocking(Dispatchers.IO) { UbuntuDesktopSessionManager.start(context) }
            assertTrue(
                "Ubuntu XFCE/VNC/noVNC launch failed: ${UbuntuDesktopSessionManager.lastStartErrorMessage()}",
                launched,
            )
            assertTrue("Desktop process exited or VNC/noVNC ports did not stay ready", UbuntuDesktopSessionManager.isRunning())
            Log.i(TAG, "UBUNTU_E2E_STAGE=DESKTOP_LAUNCH_END")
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
    fun test04_agentCatalogExposesTerminalFilesBrowserAndWebTools() {
        val catalog = AgentToolCatalog.build(
            terminalTools = true,
            browserTools = true,
            deviceDirectTools = false,
            deviceSensitiveReadTools = false,
            deviceSensitiveActionTools = false,
            skillGitHubDiscovery = true,
            skillGitHubInstall = true,
            memoryTools = false,
            capabilities = AgentToolCapabilities(rootAvailable = false),
            disabledTools = emptySet(),
        )
        val names = (0 until catalog.length()).mapNotNull { index ->
            catalog.optJSONObject(index)?.optJSONObject("function")?.optString("name")
                ?.takeIf(String::isNotBlank)
        }.toSet()
        val expected = setOf(
            "terminal", "terminal_job", "terminal_daemon",
            "read_file", "write_file", "edit_file", "stat_file",
            "list_directory", "glob_files", "grep_files",
            "browser_use", "web_search", "fetch_url",
        )
        val missing = expected - names
        assertTrue(
            "CNAI did not expose its complete Linux/filesystem/browser/web tool set: missing=$missing available=$names",
            missing.isEmpty(),
        )
        Log.i(TAG, "CNAI model tool catalog passed: ${expected.sorted().joinToString()}")
    }

    @Test
    fun test05_nvidiaContextCapabilitiesAndLinuxToolExecutionOnAllDistributions() {
        val apiKey = InstrumentationRegistry.getArguments().getString("nvidiaApiKey").orEmpty().trim()
        assumeTrue("CNAI_NVIDIA_KEY is not available to this workflow run; skipping the live NVIDIA test.", apiKey.isNotBlank())

        val discoveredIds = fetchNvidiaModelIds(apiKey)
        assertFalse("NVIDIA /v1/models returned an empty model list", discoveredIds.isEmpty())
        val chatCandidateIds = discoveredIds
            .filter(::isLikelyNvidiaChatModel)
            .sortedWith(
                compareByDescending<String> { nvidiaChatModelScore(it) }
                    .thenBy { it },
            )
        assertTrue(
            "NVIDIA /v1/models returned no chat-capable model candidates. Available IDs: ${discoveredIds.joinToString()}",
            chatCandidateIds.isNotEmpty(),
        )
        Log.i(
            TAG,
            "NVIDIA returned ${discoveredIds.size} models; prioritised chat candidates: ${chatCandidateIds.joinToString()}",
        )
        val models = chatCandidateIds.take(MAX_NVIDIA_MODELS_TO_PROBE).mapIndexed { index, modelId ->
            Model(
                id = "nvidia-redroid-e2e-$index",
                modelId = modelId,
                displayName = modelId,
                source = ModelSource.CATALOG,
            )
        }
        val provider = OpenAiCompatibleProviderSetting(
            id = "nvidia-redroid-e2e",
            name = "NVIDIA Redroid E2E",
            baseUrl = NVIDIA_BASE_URL,
            sourceType = ProviderSourceTypes.NVIDIA,
            apiKey = apiKey,
            models = models,
        )
        Log.i(TAG, "NVIDIA /v1/models returned ${discoveredIds.size} model IDs; probing ${models.size} representative models")

        // Resolve NVIDIA hosted context separately from upstream architecture limits.
        // Never report an upstream maximum as the actual deployed endpoint limit.
        val metadataCandidates = models
            .filter { NvidiaModelCapabilityDiscovery.buildPageUrl(it.modelId) != null }
            .take(MAX_NVIDIA_METADATA_MODELS)
        val metadataResults = runBlocking(Dispatchers.IO) {
            coroutineScope {
                metadataCandidates.map { model ->
                    async(Dispatchers.IO) {
                        model.modelId to runCatching { NvidiaModelCapabilityDiscovery.discover(model.modelId) }
                    }
                }.awaitAll()
            }
        }
        var hostedContextCount = 0
        var upstreamContextCount = 0
        val metadataErrors = mutableListOf<String>()
        for ((modelId, result) in metadataResults) {
            val metadata = result.getOrNull()
            if (metadata == null) {
                result.exceptionOrNull()?.let { failure ->
                    metadataErrors += "$modelId: ${failure.javaClass.simpleName}: ${failure.message.orEmpty().take(120)}"
                }
                continue
            }
            val hosted = metadata.contextWindow
            val upstream = metadata.upstreamContextWindow
            if (hosted != null) hostedContextCount++
            if (upstream != null) upstreamContextCount++
            Log.i(
                TAG,
                "NVIDIA context model=$modelId hosted=${hosted ?: "unknown"} " +
                    "upstream=${upstream ?: "unknown"} source=${metadata.contextSource ?: "unpublished"}",
            )
        }
        assertTrue(
            "NVIDIA capability discovery did not find a hosted or upstream context limit. Errors=${metadataErrors.joinToString()}",
            hostedContextCount + upstreamContextCount > 0,
        )

        // Probe a bounded sample concurrently. A model returning false or unknown is a
        // legitimate capability result, not a Linux runtime failure.
        data class ProbeResult(val model: Model, val supportsTools: Boolean?, val error: String? = null)
        val probeSemaphore = Semaphore(PROBE_CONCURRENCY)
        val probes = runBlocking(Dispatchers.IO) {
            coroutineScope {
                models.map { model ->
                    async(Dispatchers.IO) {
                        probeSemaphore.withPermit {
                            runCatching {
                                NvidiaModelCapabilityProbe.probeToolCallingOnlyDetailed(provider, model)
                            }.fold(
                                onSuccess = {
                                    ProbeResult(
                                        model = model,
                                        supportsTools = it.supportsTools,
                                        error = it.diagnostic.take(320),
                                    )
                                },
                                onFailure = { failure ->
                                    ProbeResult(
                                        model = model,
                                        supportsTools = null,
                                        error = "${failure.javaClass.simpleName}: ${failure.message.orEmpty().take(240)}",
                                    )
                                },
                            )
                        }
                    }
                }.awaitAll()
            }
        }
        val toolCapable = probes.filter { it.supportsTools == true }
        toolCapable.forEach { Log.i(TAG, "NVIDIA function calling confirmed model=${it.model.modelId} detail=${it.error.orEmpty()}") }
        val unsupported = probes.filter { it.supportsTools == false }
        val unknown = probes.filter { it.supportsTools == null }
        Log.i(
            TAG,
            "NVIDIA probe summary: tool-capable=${toolCapable.size}, unsupported=${unsupported.size}, " +
                "unknown=${unknown.size}, metadata-hosted-context=$hostedContextCount, " +
                "metadata-upstream-context=$upstreamContextCount",
        )
        unsupported.forEach {
            Log.i(TAG, "NVIDIA model=${it.model.modelId} function_calling=unsupported detail=${it.error.orEmpty()}")
        }
        unknown.forEach {
            Log.w(TAG, "NVIDIA model=${it.model.modelId} function_calling=unverified detail=${it.error.orEmpty()}")
        }
        assertTrue(
            "No sampled NVIDIA chat model confirmed OpenAI-compatible function calling. Probe results=" +
                probes.joinToString { "${it.model.modelId}=${it.supportsTools ?: "unknown"} [${it.error.orEmpty()}]" },
            toolCapable.isNotEmpty(),
        )

        // Use one confirmed tool-capable NVIDIA model through CNAI's production chat loop
        // against each installed PRoot distribution. Verify the actual guest binaries, not
        // only the returned tool-call JSON.
        Log.i(
            TAG,
            "NVIDIA streaming function-call candidates: " +
                toolCapable.joinToString { it.model.modelId },
        )

        fun nvidiaTerminalConfig(model: Model): AgentModelClient.ModelConfig {
            val normalizedId = model.modelId.lowercase()
            // NVIDIA documents this request-level control for Nemotron 3.5 Lightning
            // and Qwen4. Both default to hidden reasoning, which can consume the entire
            // tool-call completion budget before a function call is emitted.
            val supportsThinkingToggle = normalizedId in setOf(
                "nvidia/nemotron-3.5-lightning-30b-a3b",
                "qwen/qwen4-35b-a3b",
            )
            val reasoningRequestFormat = if (supportsThinkingToggle) {
                NvidiaModelCapabilityDiscovery.NVIDIA_CHAT_TEMPLATE_THINKING
            } else {
                model.reasoningRequestFormat
            }
            val disableThinking = supportsThinkingToggle
            val extraBody = if (normalizedId == "nvidia/nemotron-3.5-lightning-30b-a3b") {
                // NVIDIA recommends force_nonempty_content for coding-agent tool turns.
                JSONObject().put(
                    "chat_template_kwargs",
                    JSONObject().put("force_nonempty_content", true),
                ).toString()
            } else {
                ""
            }
            return AgentModelClient.ModelConfig(
                providerId = provider.id,
                providerName = provider.name,
                providerType = ProviderTypes.OPENAI_COMPATIBLE,
                providerSourceType = ProviderSourceTypes.NVIDIA,
                baseUrl = provider.baseUrl,
                apiKey = provider.apiKey,
                model = model.modelId,
                modelDisplayName = model.displayName,
                supportsToolCalling = true,
                // NVIDIA's API documents up to 32K for Nemotron 3.5 Lightning. Thinking
                // is disabled for these tool-first E2E calls so useful function output gets
                // the completion budget, rather than a hidden reasoning trace.
                maxOutputTokens = 8_192,
                reasoningRequestFormat = reasoningRequestFormat,
                reasoningCapabilities = if (disableThinking) {
                    ModelReasoningCapabilities(defaultEnabled = true, canDisable = true)
                } else {
                    model.effectiveReasoningCapabilities
                },
                reasoningEffort = if (disableThinking) ReasoningEffort.OFF else ReasoningEffort.DEFAULT,
                thinkingEnabled = !disableThinking,
                extraBodyJson = extraBody,
                systemPrompt = "You are an Android/Linux development assistant. Use available tools when asked.",
                terminalTools = true,
                browserTools = false,
                deviceDirectTools = false,
                deviceSensitiveReadTools = false,
                deviceSensitiveActionTools = false,
                autoCompactionEnabled = false,
                subagentTools = false,
            )
        }

        // Prefer general chat models for the multi-turn tool round-trip. Reasoning-only
        // variants can spend the whole completion budget on hidden reasoning after the
        // terminal result, even though a one-shot function-call probe succeeds.
        val productionToolCandidates = toolCapable.map { it.model }.filterNot { model ->
            val id = model.modelId.lowercase()
            "reasoning" in id || "thinking" in id || "super-vl" in id
        }
        Log.i(
            TAG,
            "NVIDIA production tool candidates: " +
                productionToolCandidates.joinToString { it.modelId },
        )
        assertTrue(
            "NVIDIA confirmed function calling but returned no general chat model for the live tool round-trip: " +
                toolCapable.joinToString { it.model.modelId },
            productionToolCandidates.isNotEmpty(),
        )

        val preflightFailures = mutableListOf<String>()
        val demoModel = productionToolCandidates.asSequence().firstNotNullOfOrNull { candidate ->
            val preflightCalls = AtomicInteger(0)
            val invalidPreflightCall = AtomicReference<String?>(null)
            val preflightMarker = "CNAI_NVIDIA_STREAM_TOOL_PREFLIGHT_OK"
            val preflightExecutor = AgentModelClient.ToolExecutor { call ->
                val arguments = if (call.name == "terminal") {
                    runCatching { JSONObject(call.argumentsJson.ifBlank { "{}" }) }.getOrNull()
                } else {
                    null
                }
                val action = arguments?.optString("action").orEmpty()
                val environment = arguments?.optString("environment").orEmpty()
                val command = arguments?.optString("command").orEmpty()
                val valid = call.name == "terminal" &&
                    arguments != null &&
                    action == "exec" &&
                    environment == "linux" &&
                    command.contains(preflightMarker)
                if (valid) {
                    preflightCalls.incrementAndGet()
                    AgentModelClient.ToolResult(
                        JSONObject()
                            .put("ok", true)
                            .put("exit_code", 0)
                            .put("environment", "linux")
                            .put("stdout", preflightMarker)
                            .toString(),
                    )
                } else {
                    val detail = "name=${call.name}, arguments=${call.argumentsJson.take(300)}"
                    invalidPreflightCall.compareAndSet(null, detail)
                    AgentModelClient.ToolResult(
                        JSONObject()
                            .put("ok", false)
                            .put("error", "Preflight requires terminal action=exec, environment=linux, and the exact marker.")
                            .toString(),
                    )
                }
            }
            val attempt = runCatching {
                AgentModelClient.complete(
                    config = nvidiaTerminalConfig(candidate),
                    prompt = "Call terminal exactly once with action=exec, environment=linux, and " +
                        "command=printf '$preflightMarker'. After the tool result is returned, reply only OK.",
                    toolExecutor = preflightExecutor,
                    capabilitiesProvider = { AgentToolCapabilities(rootAvailable = false) },
                    toolFilter = ::terminalOnly,
                    maxRounds = 3,
                )
            }
            if (attempt.isSuccess && preflightCalls.get() > 0 && invalidPreflightCall.get() == null) {
                Log.i(TAG, "NVIDIA production streaming tool preflight passed model=${candidate.modelId}")
                candidate
            } else {
                val response = attempt.getOrNull()
                val failure = attempt.exceptionOrNull()
                val detail = when {
                    failure != null ->
                        "${failure.javaClass.simpleName}: ${failure.message.orEmpty().take(240)}"
                    else ->
                        "no valid terminal call; invalid=${invalidPreflightCall.get().orEmpty()}; " +
                            "content=${response?.content.orEmpty().take(180)}; " +
                            "stop=${response?.stopReason.orEmpty()}; " +
                            "transcript=${response?.transcript?.takeLast(3)?.joinToString { message ->
                                "role=${message.role}, text=${message.content.take(100)}, " +
                                    "toolCalls=${message.toolCallsJson.take(180)}"
                            }.orEmpty()}"
                }
                preflightFailures += "${candidate.modelId}: $detail"
                Log.w(TAG, "NVIDIA production streaming tool preflight failed model=${candidate.modelId}: $detail")
                null
            }
        }
        assertNotNull(
            "No NVIDIA model completed a real CNAI streaming terminal-tool invocation. " +
                "Preflight failures=${preflightFailures.joinToString(" | ")}",
            demoModel,
        )
        val selectedDemoModel = requireNotNull(demoModel)

        val distributions = listOf(
            LinuxDistribution.UBUNTU,
            LinuxDistribution.DEBIAN,
            LinuxDistribution.ALPINE,
        )
        for (distribution in distributions) {
            selectProotDistribution(distribution)
            val toolCalls = AtomicInteger(0)
            val lastExitCode = AtomicReference<Int?>(null)
            val lastOutput = AtomicReference("")
            val rejected = AtomicReference<String?>(null)
            val marker = "CNAI_${distribution.wireName.uppercase()}_AI_TOOL_OK"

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
                        if (action != "exec" || environment != "linux" || !command.contains(marker)) {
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
            val config = nvidiaTerminalConfig(selectedDemoModel)
            val requiredBinaries = listOf(
                "sh", "bash", "tar", "grep", "git", "curl", "jq", "ssh", "scp",
                "find", "file", "sed", "gawk", "ps", "gzip", "unzip", "xz", "zip", "openssl",
            )
            // A compact loop avoids forcing the model to emit a long repeated command string.
            // The command still verifies every required binary and fails on the first missing tool.
            val binaryList = requiredBinaries.joinToString(" ")
            val verificationCommand =
                "printf '%s\\n' '$marker'; for tool in $binaryList; do " +
                    "if command -v \"\$tool\" >/dev/null 2>&1; then " +
                    "printf 'TOOL_OK:%s\\n' \"\$tool\"; " +
                    "else printf 'TOOL_MISSING:%s\\n' \"\$tool\"; exit 127; fi; done"
            val prompt =
                "Call terminal once with action=exec, environment=linux, and command exactly: " +
                    "$verificationCommand. After the command result, reply only DONE. Do not call another tool."
            Log.i(TAG, "NVIDIA live tool E2E starting model=${selectedDemoModel.modelId} linux=${distribution.wireName} thinking=${config.effectiveReasoningEffort} maxOutput=${config.maxOutputTokens}")
            val delegateProvider = ProviderClientFactory.getClient(config)
            // NVIDIA's preliminary probe confirms the model supports function calls, but
            // auto-selection may still answer in plain text for a long verification prompt.
            // Require the named terminal function only until the guest command is executed;
            // subsequent AgentLoop rounds use the provider's normal automatic selection.
            val liveProvider = object : AgentProviderClient {
                override val id: String = delegateProvider.id
                override val capabilities = delegateProvider.capabilities

                override fun complete(
                    request: ProviderRequest,
                    runController: AgentRunController,
                    onEvent: (ProviderEvent) -> Unit,
                ): ProviderResponse {
                    val forceInitialTerminal = toolCalls.get() == 0 &&
                        request.purpose == ProviderRequestPurpose.CHAT &&
                        request.effectiveTools.any { it.name == "terminal" }
                    if (!forceInitialTerminal) {
                        return delegateProvider.complete(request, runController, onEvent)
                    }
                    val extraBody = runCatching {
                        JSONObject(request.config.extraBodyJson.ifBlank { "{}" })
                    }.getOrElse { JSONObject() }
                    extraBody.put(
                        "tool_choice",
                        JSONObject()
                            .put("type", "function")
                            .put("function", JSONObject().put("name", "terminal")),
                    )
                    Log.i(TAG, "NVIDIA E2E requiring named terminal call for initial live round model=${config.model}")
                    return delegateProvider.complete(
                        request.copy(config = request.config.copy(extraBodyJson = extraBody.toString())),
                        runController,
                        onEvent,
                    )
                }
            }
            val response = try {
                AgentModelClient.complete(
                    config = config,
                    prompt = prompt,
                    toolExecutor = executor,
                    provider = liveProvider,
                    capabilitiesProvider = { AgentToolCapabilities(rootAvailable = false) },
                    toolFilter = ::terminalOnly,
                    maxRounds = 3,
                )
            } catch (failure: Throwable) {
                throw AssertionError(
                    "${distribution.wireName}: NVIDIA agent loop failed after terminalCalls=${toolCalls.get()}, " +
                        "exitCode=${lastExitCode.get()}, output=${lastOutput.get().take(1_000)}",
                    failure,
                )
            }
            assertTrue("${distribution.wireName}: NVIDIA returned an empty chat response", response.content.isNotBlank())
            assertTrue(
                "${distribution.wireName}: NVIDIA did not invoke terminal; response=${response.content.take(500)}, " +
                    "stop=${response.stopReason}, transcript=${response.transcript.takeLast(3).joinToString { it.content.take(120) }}",
                toolCalls.get() > 0,
            )
            assertEquals("${distribution.wireName}: terminal command failed: ${lastOutput.get()}", 0, lastExitCode.get())
            assertTrue("${distribution.wireName}: terminal marker missing: ${lastOutput.get()}", lastOutput.get().contains(marker))
            assertTrue("${distribution.wireName}: model/tool argument rejected: ${rejected.get()}", rejected.get() == null)
            val missing = requiredBinaries.filterNot { lastOutput.get().contains("TOOL_OK:$it") }
            assertTrue("${distribution.wireName}: guest Linux tools missing: $missing; output=${lastOutput.get()}", missing.isEmpty())
            Log.i(
                TAG,
                "NVIDIA live tool E2E passed model=${demoModel.modelId} linux=${distribution.wireName} " +
                    "calls=${toolCalls.get()} binaries=${requiredBinaries.size} hosted-context=discovered",
            )
        }
        Log.i(
            TAG,
            "NVIDIA live E2E passed: ${probes.size} sampled models, ${toolCapable.size} function-call capable, " +
                "Linux distributions=${distributions.joinToString { it.wireName }}",
        )
    }

    private fun isLikelyNvidiaChatModel(modelId: String): Boolean {
        val id = modelId.lowercase()
        val nonChatMarkers = listOf(
            "embed", "embedding", "rerank", "ranker", "detector", "classifier",
            "calibration", "gliner", "reward", "guard", "safety", "moderation",
        )
        if (nonChatMarkers.any(id::contains)) return false
        val chatMarkers = listOf(
            "gpt-oss", "instruct", "chat", "nemotron", "llama", "qwen", "deepseek",
            "mistral", "mixtral", "kimi", "minimax", "gemma", "starcoder",
        )
        return chatMarkers.any(id::contains)
    }

    private fun nvidiaChatModelScore(modelId: String): Int {
        val id = modelId.lowercase()
        return when {
            "gpt-oss" in id -> 130
            "nemotron" in id -> 125
            "llama" in id && "instruct" in id -> 120
            "llama" in id || "qwen" in id || "deepseek" in id -> 110
            "instruct" in id || "chat" in id -> 105
            "mistral" in id || "mixtral" in id -> 90
            "kimi" in id || "minimax" in id -> 80
            "gemma" in id -> 70
            "starcoder" in id -> 60
            else -> 0
        }
    }

    private fun assertDistributionShell(distribution: LinuxDistribution, marker: String) {
        val rootfs = rootfsFor(distribution)
        val result = runBlocking(Dispatchers.IO) {
            InstallerShellRunner.run(
                command = "set -eu; printf '%s\\n' $marker; " +
                    "command -v sh; command -v bash; command -v tar; command -v grep; command -v git; " +
                    "command -v curl; command -v jq; command -v ssh; command -v scp; command -v find; " +
                    "command -v file; command -v sed; command -v gawk; command -v ps; command -v gzip; " +
                    "command -v unzip; command -v xz; command -v zip; command -v openssl",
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
        private const val MAX_NVIDIA_MODELS_TO_PROBE = 10
        private const val MAX_NVIDIA_METADATA_MODELS = 3
        private const val PROBE_CONCURRENCY = 4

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
