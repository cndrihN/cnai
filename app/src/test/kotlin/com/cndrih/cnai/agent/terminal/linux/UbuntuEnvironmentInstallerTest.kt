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
        assertTrue(notice.contains("qemu-user"))
        assertTrue(notice.contains("GitHub CLI (gh)"))
        assertTrue(notice.contains("SSH/SCP/SFTP"))
        assertTrue(notice.contains("FTP/FTPS"))
        assertTrue(notice.contains("SMB/CIFS"))
        assertTrue(notice.contains("OpenJDK 21"))
        assertTrue(notice.contains("Gradle 9.9.4"))
        assertTrue(notice.contains("Kotlin CLI 2.4.21"))
        assertTrue(notice.contains("7z"))
        assertTrue(notice.contains("PDF utilities"))
        assertTrue(notice.contains("LibreOffice Writer/Calc/Impress/Base"))
        assertTrue(notice.contains("DOC/DOCX/ODT/RTF"))
        assertTrue(notice.contains("XLS/XLSX/XLSM/ODS/CSV"))
        assertTrue(notice.contains("PPT/PPTX/ODP"))
        assertTrue(notice.contains("mdbtools"))
        assertTrue(notice.contains("FFmpeg/ffprobe"))
        assertTrue(notice.contains("apt-file package ownership search"))
        assertTrue(notice.contains("MediaInfo"))
        assertTrue(notice.contains("./gradlew assembleDebug"))
        assertFalse(notice.contains("not provisioned"))
    }
    @Test
    fun ubuntuReadinessChecksMatchTheBundledRootfsToolNames() {
        val paths = UbuntuEnvironmentInstaller.BUNDLED_TOOL_PATHS

        assertTrue(paths.contains("usr/bin/7z"))
        assertFalse(paths.contains("usr/bin/7zz"))
        assertTrue(paths.contains("usr/bin/xmlstarlet"))
        assertTrue(paths.contains("usr/bin/java"))
        assertTrue(paths.contains("opt/gradle-9.9.4/bin/gradle"))
        assertTrue(paths.contains("opt/kotlin-compiler-2.4.21/kotlinc/lib/kotlin-compiler.jar"))
        assertTrue(paths.contains("opt/android-sdk/platforms/android-37.2/android.jar"))
        assertTrue(paths.contains("usr/bin/soffice"))
        assertTrue(paths.contains("usr/bin/mdb-tables"))
        assertTrue(paths.contains("usr/bin/ffmpeg"))
        assertTrue(UbuntuEnvironmentInstaller.BUNDLED_DESKTOP_PATHS.contains("usr/bin/startxfce4"))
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
