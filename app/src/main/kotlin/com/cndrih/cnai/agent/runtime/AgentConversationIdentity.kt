package com.cndrih.cnai.agent.runtime

import java.security.MessageDigest
import com.cndrih.cnai.core.CnNamingCompatibility
import com.cndrih.cnai.agent.runtime.archive.AgentExternalArchivePayload
import com.cndrih.cnai.agent.runtime.ipc.AgentRuntimeWire
import com.cndrih.cnai.agent.runtime.ipc.AgentUiHandoffPayload

/** 入口、归档与浏览器共同使用的会话身份；外部归档标识保持已发布算法不变。 */
internal object AgentConversationIdentity {
    const val EXTERNAL_ARCHIVE_PREFIX = "archive-"

    fun fromHandoff(handoff: AgentRuntimeWire.EntryHandoff?, fallbackRunId: String): String {
        if (handoff?.source == AgentRuntimeWire.AGENT_UI_HANDOFF_SOURCE) {
            AgentUiHandoffPayload.from(handoff.payload).conversationId.takeIf(String::isNotBlank)?.let { return it }
        } else if (handoff != null) {
            AgentExternalArchivePayload.from(handoff.payload)?.let { payload ->
                return archiveConversationId(handoff.source, payload.conversationKey)
            }
        }
        return "run:$fallbackRunId"
    }

    fun archiveConversationId(source: String, conversationKey: String): String {
        val isVoiceSource = source == AgentRuntimeWire.CN_VOICE_HANDOFF_SOURCE ||
            source == CnNamingCompatibility.legacyVoiceHandoffSource
        val prefix = if (isVoiceSource) "assistant-" else EXTERNAL_ARCHIVE_PREFIX
        val digestSource = if (isVoiceSource) CnNamingCompatibility.legacyVoiceHandoffSource else source
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$digestSource:$conversationKey".toByteArray(Charsets.UTF_8))
            .take(12)
            .joinToString(separator = "") { byte -> "%02x".format(byte) }
        return prefix + digest
    }
}
