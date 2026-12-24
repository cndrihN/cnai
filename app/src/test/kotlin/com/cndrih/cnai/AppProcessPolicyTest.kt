package com.cndrih.cnai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppProcessPolicyTest {
    @Test
    fun `仅主进程初始化完整 Runtime 依赖`() {
        assertTrue(AppProcessPolicy.shouldInitializeFullRuntime("com.cndrih.cnai", "com.cndrih.cnai"))
        assertFalse(AppProcessPolicy.shouldInitializeFullRuntime("com.cndrih.cnai:voice", "com.cndrih.cnai"))
        assertFalse(AppProcessPolicy.shouldInitializeFullRuntime("com.cndrih.cnai:voice_session", "com.cndrih.cnai"))
    }
}
