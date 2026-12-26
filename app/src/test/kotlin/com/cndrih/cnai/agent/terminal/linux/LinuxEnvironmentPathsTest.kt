package com.cndrih.cnai.agent.terminal.linux

import org.junit.Assert.assertEquals
import com.cndrih.cnai.core.CnNamingCompatibility
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.nio.file.Paths

class LinuxEnvironmentPathsTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun markerAloneDoesNotMeanRootfsIsReady() {
        val rootfs = temporaryFolder.newFolder("marker-only")
        File(rootfs, "etc").mkdirs()
        File(rootfs, LinuxEnvironmentPaths.READY_MARKER).createNewFile()

        assertFalse(LinuxEnvironmentPaths.rootfsReady(rootfs.absolutePath))
    }

    @Test
    fun validatesShellAndEnvLauncherBeforeReportingReady() {
        val rootfs = temporaryFolder.newFolder("incomplete")
        File(rootfs, "etc").mkdirs()
        File(rootfs, "bin").mkdirs()
        File(rootfs, "bin/sh").apply {
            writeText("#!/bin/sh\nexit 0\n")
            setExecutable(true)
        }
        File(rootfs, LinuxEnvironmentPaths.READY_MARKER).createNewFile()

        assertFalse(LinuxEnvironmentPaths.rootfsReady(rootfs.absolutePath))

        File(rootfs, "usr/bin").mkdirs()
        File(rootfs, "usr/bin/env").apply {
            writeText("#!/bin/sh\nexec \"\$@\"\n")
            setExecutable(true)
        }
        assertTrue(LinuxEnvironmentPaths.rootfsReady(rootfs.absolutePath))
    }

    @Test
    fun acceptsLegacyMarkerAndAbsoluteAlpineBusyboxShellLink() {
        val rootfs = temporaryFolder.newFolder("alpine")
        File(rootfs, "etc").mkdirs()
        File(rootfs, "bin").mkdirs()
        File(rootfs, "bin/busybox").apply {
            writeText("busybox")
            setExecutable(true)
        }
        Files.createSymbolicLink(File(rootfs, "bin/sh").toPath(), Paths.get("/bin/busybox"))
        File(rootfs, LinuxEnvironmentPaths.LEGACY_READY_MARKER).createNewFile()

        assertTrue(LinuxEnvironmentPaths.rootfsReady(rootfs.absolutePath))
    }

    @Test
    fun newInstallMarkerUsesCnNamespaceAndKeepsLegacyCompatibility() {
        assertEquals(".cnai-environment-ready", LinuxEnvironmentPaths.READY_MARKER)
        assertTrue(LinuxEnvironmentPaths.READY_MARKERS.contains(CnNamingCompatibility.legacyEnvironmentReadyMarker))
        assertTrue(LinuxEnvironmentPaths.READY_MARKERS.contains(CnNamingCompatibility.legacyCnEnvironmentReadyMarker))
    }

    @Test
    fun migratesPreviouslyAcceptedCnMarkerWithoutLosingRootfsReadiness() {
        val rootfs = temporaryFolder.newFolder("previous-cn-marker")
        File(rootfs, "etc").mkdirs()
        File(rootfs, "bin/sh").apply {
            parentFile?.mkdirs()
            writeText("#!/bin/sh\\nexit 0\\n")
            setExecutable(true)
        }
        File(rootfs, "usr/bin/env").apply {
            parentFile?.mkdirs()
            writeText("#!/bin/sh\\nexit 0\\n")
            setExecutable(true)
        }
        File(rootfs, CnNamingCompatibility.legacyCnEnvironmentReadyMarker).createNewFile()

        assertTrue(LinuxEnvironmentPaths.rootfsReady(rootfs.absolutePath))
        assertTrue(File(rootfs, LinuxEnvironmentPaths.READY_MARKER).isFile)
    }
}
