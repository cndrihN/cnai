package com.cndrih.cnai.agent.runtime

import android.content.SharedPreferences
import com.cndrih.cnai.agent.model.provider.AgentModelClient
import com.cndrih.cnai.agent.runtime.ipc.AgentRuntimeWire
import com.cndrih.cnai.config.Prefs
import com.cndrih.cnai.data.model.CustomBody
import com.cndrih.cnai.data.model.ReasoningEffort
import java.lang.reflect.Proxy
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentRuntimePolicyTest {
    @Test
    fun fastChatPolicyRoutesPlainConversationWithoutAgentFeatures() {
        assertTrue(AgentFastChatPolicy.shouldUse(runRequest("Hey")))
        assertTrue(AgentFastChatPolicy.shouldUse(runRequest("What is a VLAN?")))
        assertTrue(AgentFastChatPolicy.shouldUse(runRequest("Why does a computer need RAM?")))

        assertFalse(AgentFastChatPolicy.shouldUse(runRequest("Open Settings and turn on Wi-Fi")))
        assertFalse(AgentFastChatPolicy.shouldUse(runRequest("Search my downloads for the PDF")))
        assertFalse(AgentFastChatPolicy.shouldUse(runRequest("Fix my code")))
        assertFalse(AgentFastChatPolicy.shouldUse(runRequest("Run the script")))
        assertFalse(AgentFastChatPolicy.shouldUse(runRequest("Delete it")))
        assertFalse(AgentFastChatPolicy.shouldUse(runRequest("What do you remember about my preferences?")))
        assertFalse(AgentFastChatPolicy.shouldUse(runRequest("What is the latest NVIDIA model today?")))
        assertFalse(AgentFastChatPolicy.shouldUse(runRequest("What did we discuss last time?")))
        assertFalse(AgentFastChatPolicy.shouldUse(runRequest("Please do this for me.")))
        assertFalse(AgentFastChatPolicy.shouldUse(runRequest("Can you do it?")))
        assertFalse(AgentFastChatPolicy.shouldUse(runRequest("Use tools to inspect my Ubuntu environment.")))
        assertFalse(AgentFastChatPolicy.shouldUse(runRequest("Use the terminal and run pwd.")))
        assertFalse(AgentFastChatPolicy.shouldUse(runRequest("Could you use CLI commands?")))
    }

    @Test
    fun fastChatPolicyExcludesAttachmentsToolHistoryAndSpecialSessions() {
        val image = AgentModelClient.ModelImage(
            reference = "content://test/image",
            mimeType = "image/png",
            bytes = 16,
        )
        val toolHistory = listOf(
            AgentModelClient.ConversationMessage(
                role = "assistant",
                toolCallsJson = """[{"id":"call-1","type":"function"}]""",
            ),
        )

        assertFalse(AgentFastChatPolicy.shouldUse(runRequest("Describe this", images = listOf(image))))
        assertFalse(AgentFastChatPolicy.shouldUse(runRequest("Continue", history = toolHistory)))
        assertFalse(AgentFastChatPolicy.shouldUse(runRequest("Hey"), roleplayActive = true))
        assertFalse(AgentFastChatPolicy.shouldUse(runRequest("Hey"), projectActive = true))
        assertFalse(AgentFastChatPolicy.shouldUse(runRequest("Hey"), scheduledTask = true))
        assertFalse(AgentFastChatPolicy.shouldUse(runRequest("Hey", operation = AgentRuntimeWire.OP_COMPACT)))
    }

    private fun runRequest(
        prompt: String,
        images: List<AgentModelClient.ModelImage> = emptyList(),
        history: List<AgentModelClient.ConversationMessage> = emptyList(),
        operation: String = AgentRuntimeWire.OP_CHAT,
    ): AgentRuntimeWire.RunRequest = AgentRuntimeWire.RunRequest(
        runId = "fast-chat-test",
        prompt = prompt,
        config = modelConfig(false, false, false),
        images = images,
        history = history,
        operation = operation,
    )
    @Test
    fun unavailablePreferencesFailClosed() {
        assertEquals(
            AgentRuntimePolicy.Permissions(
                terminalTools = false,
                browserTools = false,
                autoCompaction = false,
                subagentTools = false,
                virtualDisplay = false,
            ),
            AgentRuntimePolicy.permissions(null),
        )
    }

    @Test
    fun missingKeysUseConfiguredCapabilityDefaults() {
        val preferences = booleanPreferences { _, default -> default }

        assertEquals(
            AgentRuntimePolicy.Permissions(
                terminalTools = true,
                browserTools = true,
                deviceDirectTools = true,
                deviceSensitiveReadTools = true,
                deviceSensitiveActionTools = true,
                subagentTools = true,
                virtualDisplay = true,
            ),
            AgentRuntimePolicy.permissions(preferences),
        )
    }

    @Test
    fun preferenceReadFailuresFailClosedForEveryCapability() {
        val preferences = booleanPreferences { _, _ -> error("remote preferences unavailable") }

        assertEquals(
            AgentRuntimePolicy.Permissions(
                terminalTools = false,
                browserTools = false,
                autoCompaction = false,
                subagentTools = false,
                virtualDisplay = false,
            ),
            AgentRuntimePolicy.permissions(preferences),
        )
    }

    @Test
    fun automaticCompactionRequiresBothLocalSettingAndRequestSelection() {
        for (localEnabled in listOf(false, true)) {
            val preferences = booleanPreferences { key, default ->
                if (key == Prefs.Keys.AGENT_AUTO_COMPACTION_ENABLED) localEnabled else default
            }
            val permissions = AgentRuntimePolicy.permissions(preferences)
            for (requested in listOf(false, true)) {
                val config = modelConfig(false, false, false).copy(autoCompactionEnabled = requested)
                assertEquals(localEnabled && requested, AgentRuntimePolicy.constrain(config, permissions).autoCompactionEnabled)
            }
        }
    }

    @Test
    fun callerCannotEnableCapabilitiesThatRuntimeDidNotAuthorize() {
        val constrained = AgentRuntimePolicy.constrain(
            config = modelConfig(
                terminalTools = true,
                browserTools = true,
                thinking = true,
            ).copy(
                deviceDirectTools = true,
                deviceSensitiveReadTools = true,
                deviceSensitiveActionTools = true,
                subagentTools = true,
            ),
            permissions = AgentRuntimePolicy.Permissions(
                terminalTools = false,
                browserTools = false,
                subagentTools = false,
            ),
        )

        assertFalse(constrained.terminalTools)
        assertFalse(constrained.browserTools)
        assertTrue(constrained.thinkingEnabled)
        assertEquals(ReasoningEffort.DEFAULT, constrained.reasoningEffort)
        assertFalse(constrained.deviceDirectTools)
        assertFalse(constrained.deviceSensitiveReadTools)
        assertFalse(constrained.deviceSensitiveActionTools)
        assertFalse(constrained.subagentTools)
    }

    @Test
    fun explicitReasoningInRequestIsNotSuppressedByRuntimePermissions() {
        val preferences = booleanPreferences { _, default -> default }
        val permissions = AgentRuntimePolicy.permissions(preferences)
        val constrained = AgentRuntimePolicy.constrain(
            config = modelConfig(
                terminalTools = false,
                browserTools = false,
                thinking = true,
            ).copy(reasoningEffort = ReasoningEffort.HIGH),
            permissions = permissions,
        )

        assertTrue(constrained.thinkingEnabled)
        assertEquals(ReasoningEffort.HIGH, constrained.reasoningEffort)
    }

    @Test
    fun runtimePermissionDoesNotOverrideCallerFeatureSelection() {
        val constrained = AgentRuntimePolicy.constrain(
            config = modelConfig(
                terminalTools = false,
                browserTools = true,
                thinking = false,
            ).copy(subagentTools = false),
            permissions = AgentRuntimePolicy.Permissions(
                terminalTools = true,
                browserTools = true,
                subagentTools = true,
            ),
        )

        assertFalse(constrained.terminalTools)
        assertTrue(constrained.browserTools)
        assertFalse(constrained.thinkingEnabled)
        assertFalse(constrained.subagentTools)
    }

    @Test
    fun disabledThinkingCannotBeReenabledThroughCustomRequestBody() {
        val constrained = AgentRuntimePolicy.constrain(
            config = modelConfig(
                terminalTools = false,
                browserTools = false,
                thinking = false,
            ).copy(
                extraBodyJson = """{"thinking":{"budget_tokens":4096},"temperature":0.2,"generation_config":{"thinking_level":"high","thinking_summaries":"auto","max_output_tokens":4096}}""",
                customBody = listOf(
                    CustomBody("reasoning_effort", JsonPrimitive("high")),
                    CustomBody(
                        "metadata",
                        JsonObject(
                            mapOf(
                                "enable_thinking" to JsonPrimitive(true),
                                "safe" to JsonPrimitive("kept"),
                            )
                        ),
                    ),
                ),
            ),
            permissions = AgentRuntimePolicy.Permissions(
                terminalTools = false,
                browserTools = false,
            ),
        )

        assertFalse(constrained.thinkingEnabled)
        val extra = JSONObject(constrained.extraBodyJson)
        assertFalse(extra.has("thinking"))
        assertEquals(0.2, extra.getDouble("temperature"), 0.0)
        val generation = extra.getJSONObject("generation_config")
        assertFalse(generation.has("thinking_level"))
        assertFalse(generation.has("thinking_summaries"))
        assertEquals(4096, generation.getInt("max_output_tokens"))
        assertEquals(listOf("metadata"), constrained.customBody.map { it.key })
        val metadata = constrained.customBody.single().value as JsonObject
        assertFalse("enable_thinking" in metadata)
        assertEquals(JsonPrimitive("kept"), metadata["safe"])
    }

    private fun modelConfig(
        terminalTools: Boolean,
        browserTools: Boolean,
        thinking: Boolean,
    ): AgentModelClient.ModelConfig =
        AgentModelClient.ModelConfig(
            baseUrl = "https://example.invalid/v1",
            apiKey = "test-key",
            model = "test-model",
            systemPrompt = "",
            terminalTools = terminalTools,
            browserTools = browserTools,
            thinkingEnabled = thinking,
        )

    private fun booleanPreferences(
        getBoolean: (key: String, default: Boolean) -> Boolean,
    ): SharedPreferences =
        Proxy.newProxyInstance(
            javaClass.classLoader,
            arrayOf(SharedPreferences::class.java),
        ) { proxy, method, arguments ->
            when (method.name) {
                "getBoolean" -> getBoolean(
                    arguments?.get(0) as String,
                    arguments[1] as Boolean,
                )
                "equals" -> proxy === arguments?.firstOrNull()
                "hashCode" -> System.identityHashCode(proxy)
                "toString" -> "BooleanSharedPreferences"
                else -> error("Unexpected SharedPreferences method: ${method.name}")
            }
        } as SharedPreferences
}
