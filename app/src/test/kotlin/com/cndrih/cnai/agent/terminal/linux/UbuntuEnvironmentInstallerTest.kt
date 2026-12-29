package com.cndrih.cnai.agent.terminal.linux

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
        assertTrue(notice.contains("cnai-android-sdk-accept-licenses"))
        assertTrue(notice.contains("Google Maven for AndroidX, Compose Material 3 and Material Components"))
        assertTrue(notice.contains("qemu-user on ARM64"))
        assertTrue(notice.contains("GitHub CLI (gh)"))
        assertTrue(notice.contains("SSH/SCP/SFTP"))
        assertTrue(notice.contains("FTP/FTPS"))
        assertTrue(notice.contains("SMB/CIFS"))
        assertTrue(notice.contains("OpenJDK 21"))
        assertTrue(notice.contains("Gradle 9.9.4"))
        assertTrue(notice.contains("Kotlin CLI 2.4.21"))
        assertTrue(notice.contains("7z"))
        assertTrue(notice.contains("mdb-import"))
        assertTrue(notice.contains("PDF utilities"))
        assertTrue(notice.contains("LibreOffice Writer/Calc/Impress/Base"))
        assertTrue(notice.contains("DOC/DOCX/ODT/RTF"))
        assertTrue(notice.contains("XLS/XLSX/XLSM/ODS/CSV"))
        assertTrue(notice.contains("PPT/PPTX/ODP"))
        assertTrue(notice.contains("MDBTools"))
        assertTrue(notice.contains("FFmpeg/ffprobe"))
        assertTrue(notice.contains("apt-file package ownership search"))
        assertTrue(notice.contains("MediaInfo"))
        assertTrue(notice.contains("./gradlew assembleDebug"))
        assertFalse(notice.contains("not provisioned"))
    }
    @Test
    fun androidSdkLicenseHelperAcceptsHeadlessLicencesAndVerifiesTheSdkRoot() {
        val script = UbuntuEnvironmentInstaller.ANDROID_SDK_LICENSE_ACCEPTANCE_SCRIPT

        assertTrue(script.startsWith("#!/usr/bin/env bash\\n"))
        assertTrue(script.contains("SDKMANAGER"))
        assertTrue(script.contains("yes |"))
        assertTrue(script.contains("--sdk_root="))
        assertTrue(script.contains("--licenses"))
        assertTrue(script.contains("android-sdk-license"))
        // Keep sdkmanager's exit code as the pipeline result when it closes stdin after acceptance.
        assertFalse(script.contains("set -o pipefail"))
    }

    @Test
    fun gradleDefaultsAddGoogleMavenForPluginsAndAndroidXDependencies() {
        val initScript = UbuntuEnvironmentInstaller.ANDROID_GOOGLE_MAVEN_INIT_SCRIPT

        assertTrue(initScript.contains("gradle.beforeSettings"))
        assertTrue(initScript.contains("settings.pluginManagement.repositories"))
        assertTrue(initScript.contains("settings.dependencyResolutionManagement.repositories"))
        assertTrue(initScript.contains("google()"))
        assertTrue(initScript.contains("mavenCentral()"))
        assertTrue(initScript.contains("gradlePluginPortal()"))
    }

    @Test
    fun completeBundledRootfsMakesBaseToolsAndDesktopReadyInOneStep() {
        val notInstalled = UbuntuEnvironmentInstaller.statusForEmbeddedBundle(baseReady = false)
        assertFalse(notInstalled.baseReady)
        assertFalse(notInstalled.toolsReady)
        assertFalse(notInstalled.desktopReady)

        val unpacked = UbuntuEnvironmentInstaller.statusForEmbeddedBundle(baseReady = true)
        assertTrue(unpacked.baseReady)
        assertTrue(unpacked.toolsReady)
        assertTrue(unpacked.desktopReady)

        val requiresAndroidBuildMigration = UbuntuEnvironmentInstaller.statusForEmbeddedBundle(
            baseReady = true,
            androidBuildSupportReady = false,
        )
        assertTrue(requiresAndroidBuildMigration.baseReady)
        assertFalse("Old rootfs installs must expose the tools migration action", requiresAndroidBuildMigration.toolsReady)
        assertTrue(requiresAndroidBuildMigration.desktopReady)
    }

    @Test
    fun compilerRecoveryHelpersNeverDownloadMissingToolchains() {
        val scripts = listOf(
            UbuntuEnvironmentInstaller.OFFLINE_GRADLE_INSTALLER_SCRIPT,
            UbuntuEnvironmentInstaller.OFFLINE_KOTLIN_INSTALLER_SCRIPT,
        )

        scripts.forEach { script ->
            assertTrue(script.contains("runtime downloads are disabled"))
            assertFalse(script.contains("curl"))
            assertFalse(script.contains("wget"))
            assertFalse(script.contains("apt-get"))
        }
    }

}
