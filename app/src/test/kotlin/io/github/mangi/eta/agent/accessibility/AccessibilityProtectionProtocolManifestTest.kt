package io.github.mangi.eta.agent.accessibility

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val APPLICATION_ID = "com.cndrih.cnai"

/**
 * The Xposed system hook and the app share these protocol identifiers, while the
 * signature permission and content provider are declared in AndroidManifest.xml.
 * A mismatch silently drops control broadcasts and health checks, so keep them in sync.
 */
class AccessibilityProtectionProtocolManifestTest {
    @Test
    fun `protocol identifiers match the manifest declarations`() {
        val manifest = readManifest()

        assertTrue(
            "Signature permission must match the manifest",
            manifest.contains("android:name=\"${AccessibilityProtectionProtocol.PERMISSION}\""),
        )
        assertTrue(
            "Health provider authority must match the manifest",
            manifest.contains("android:authorities=\"${AccessibilityProtectionProtocol.HEALTH_AUTHORITY}\""),
        )
        assertEquals("com.cndrih.cnai", APPLICATION_ID)
        assertTrue(
            AccessibilityProtectionProtocol.PERMISSION.startsWith("$APPLICATION_ID.permission."),
        )
        assertTrue(
            AccessibilityProtectionProtocol.HEALTH_AUTHORITY.startsWith("$APPLICATION_ID."),
        )
        assertTrue(
            AccessibilityProtectionProtocol.ACTION_SET.startsWith("$APPLICATION_ID.action."),
        )
        assertTrue(
            AccessibilityProtectionProtocol.ACTION_RECOVER.startsWith("$APPLICATION_ID.action."),
        )
    }

    private fun readManifest(): String {
        var dir: File? = File("").absoluteFile
        repeat(6) {
            val candidate = listOf(
                File(dir, "app/src/main/AndroidManifest.xml"),
                File(dir, "AndroidManifest.xml"),
            ).firstOrNull { it.isFile }
            if (candidate != null) return candidate.readText(Charsets.UTF_8)
            dir = dir?.parentFile
        }
        error("AndroidManifest.xml not found relative to ${File("").absolutePath}")
    }
}
