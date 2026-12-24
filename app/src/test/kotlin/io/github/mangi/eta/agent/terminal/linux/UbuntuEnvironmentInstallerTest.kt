package io.github.mangi.eta.agent.terminal.linux

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UbuntuEnvironmentInstallerTest {
    @Test
    fun androidBuildHelperDocumentsEmbeddedSdkToolchain() {
        val notice = UbuntuEnvironmentInstaller.ANDROID_BUILD_NOTICE

        assertTrue(notice.startsWith("#!/bin/sh\n"))
        assertTrue(notice.contains("ANDROID_HOME=/opt/android-sdk"))
        assertTrue(notice.contains("sdkmanager, aapt, aapt2, aidl, zipalign, apksigner, d8"))
        assertTrue(notice.contains("qemu-user-static"))
        assertTrue(notice.contains("./gradlew assembleDebug"))
        assertFalse(notice.contains("not provisioned"))
    }
}
