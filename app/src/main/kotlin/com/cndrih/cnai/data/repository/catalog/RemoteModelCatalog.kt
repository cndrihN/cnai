package com.cndrih.cnai.data.repository.catalog

import com.cndrih.cnai.agent.auth.ProviderCredentialBinding
import com.cndrih.cnai.data.model.GeminiProviderSetting
import com.cndrih.cnai.data.model.AnthropicProviderSetting
import com.cndrih.cnai.data.model.CustomProviderSetting
import com.cndrih.cnai.data.model.Model
import com.cndrih.cnai.data.model.OpenAiCompatibleProviderSetting
import com.cndrih.cnai.data.model.ProviderSetting
import com.cndrih.cnai.data.model.runtimeProviderType

/** 目录属于发起读取时的连接与账号；导入确认时必须再次核对，不能套用到后来切换的账号。 */
internal class RemoteModelCatalog(
    val models: List<Model>,
    val connection: ProviderSetting,
    val accountBinding: ProviderCredentialBinding?,
) {
    fun matches(provider: ProviderSetting): Boolean =
        connection.id == provider.id && connection.authMode == provider.authMode &&
            connection.runtimeProviderType == provider.runtimeProviderType &&
            connection.baseUrl.trim().trimEnd('/') == provider.baseUrl.trim().trimEnd('/') &&
            connection.apiKey == provider.apiKey && connection.customHeaders == provider.customHeaders &&
            connection.sourceType == provider.sourceType && connection.isEnabled == provider.isEnabled &&
            connection.endpointMode() == provider.endpointMode() &&
            (connection as? AnthropicProviderSetting)?.anthropicVersion ==
            (provider as? AnthropicProviderSetting)?.anthropicVersion

    override fun toString(): String = "RemoteModelCatalog(modelCount=${models.size}, connection=redacted)"

    private fun ProviderSetting.endpointMode(): String? = when (this) {
        is OpenAiCompatibleProviderSetting -> endpointMode
        is CustomProviderSetting -> endpointMode
        is AnthropicProviderSetting, is GeminiProviderSetting -> null
    }
}
