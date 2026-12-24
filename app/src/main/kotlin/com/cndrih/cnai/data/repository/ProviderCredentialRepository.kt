package com.cndrih.cnai.data.repository

import android.content.Context
import com.cndrih.cnai.R
import com.cndrih.cnai.agent.auth.EncryptedProviderCredentialStorage
import com.cndrih.cnai.agent.auth.LiveProviderOAuthClient
import com.cndrih.cnai.agent.auth.ProviderAccountSummary
import com.cndrih.cnai.agent.auth.ProviderAuthException
import com.cndrih.cnai.agent.auth.ProviderCredentialSessions
import com.cndrih.cnai.agent.auth.ProviderCredentialBinding
import com.cndrih.cnai.agent.auth.ProviderLoginPrompt
import com.cndrih.cnai.agent.runtime.AgentRunController
import com.cndrih.cnai.core.AppStrings

/** 仅由 Eta 主进程初始化和访问；调用方在 I/O 线程执行，不将返回的令牌写入配置。 */
internal object ProviderCredentialRepository {
    @Volatile private var sessions: ProviderCredentialSessions? = null

    @Synchronized
    fun init(context: Context) {
        if (sessions != null) return
        sessions = ProviderCredentialSessions(EncryptedProviderCredentialStorage(context), LiveProviderOAuthClient())
    }

    fun account(providerId: String, authMode: String): ProviderAccountSummary? =
        sessions().account(providerId, authMode)

    fun binding(providerId: String, authMode: String): ProviderCredentialBinding = sessions().binding(providerId, authMode)

    fun isCurrent(binding: ProviderCredentialBinding): Boolean = sessions().isCurrent(binding)

    fun login(providerId: String, authMode: String, controller: AgentRunController,
        onPrompt: (ProviderLoginPrompt) -> Unit): ProviderAccountSummary =
        sessions().login(providerId, authMode, controller, onPrompt)

    fun accessToken(providerId: String, authMode: String, controller: AgentRunController,
        rejectedAccessToken: String? = null): String =
        sessions().accessToken(providerId, authMode, controller, rejectedAccessToken)

    fun disconnect(providerId: String, authMode: String, controller: AgentRunController): Boolean? =
        sessions().disconnect(providerId, authMode, controller)

    fun forget(providerId: String) = sessions().forget(providerId)

    private fun sessions(): ProviderCredentialSessions = sessions
        ?: throw ProviderAuthException(
            "oauth_not_initialized",
            AppStrings.get(
                R.string.repo_err_auth_service_not_ready,
                "登录服务尚未就绪，请重新打开 Eta",
            ),
        )
}
