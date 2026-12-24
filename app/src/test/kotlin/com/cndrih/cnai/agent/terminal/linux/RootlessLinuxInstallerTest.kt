package com.cndrih.cnai.agent.terminal.linux

import java.io.File
import java.nio.file.Files
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.runBlocking
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.tar.TarConstants
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.tukaani.xz.LZMA2Options
import org.tukaani.xz.XZOutputStream

class RootlessLinuxInstallerTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun expandedArchiveLimitSupportsBundledDesktopRootfs() {
        assertEquals(8L * 1024 * 1024 * 1024, RootlessLinuxInstaller.MAX_EXPANDED_BYTES)
    }

    @Test fun gzipExtractionPreservesExecutableHardlinksAndGuestAbsoluteLinks() = runBlocking {
        val archive = archive(false) {
            file("bin/tool", "hello", 493)
            link("bin/alias", "/bin/tool", TarConstants.LF_SYMLINK)
            link("bin/chain", "bin/hard", TarConstants.LF_LINK)
            link("bin/hard", "bin/tool", TarConstants.LF_LINK)
        }
        val root = temporary.newFolder("rootfs")
        RootlessLinuxInstaller.extract(archive, root, xz = false)
        assertEquals("hello", File(root, "bin/alias").readText())
        assertEquals("hello", File(root, "bin/hard").readText())
        assertEquals("hello", File(root, "bin/chain").readText())
        assertTrue(File(root, "bin/tool").canExecute())
        assertFalse(Files.readSymbolicLink(File(root, "bin/alias").toPath()).isAbsolute)
        val moved = File(temporary.root, "moved")
        assertTrue(root.renameTo(moved))
        assertEquals("hello", File(moved, "bin/alias").readText())
    }

    @Test fun ubuntuX11CompatibilitySymlinkReplacesAnEmptyDirectoryPlaceholder() = runBlocking {
        val archive = archive(false) {
            directory("usr/bin/X11/")
            file("usr/bin/tool", "hello")
            link("usr/bin/X11", ".", TarConstants.LF_SYMLINK)
        }
        val root = temporary.newFolder("ubuntu-rootfs")

        RootlessLinuxInstaller.extract(archive, root, xz = false)

        val x11 = File(root, "usr/bin/X11").toPath()
        assertTrue(Files.isSymbolicLink(x11))
        assertEquals(".", Files.readSymbolicLink(x11).toString())
        assertEquals("hello", File(root, "usr/bin/X11/tool").readText())
    }

    @Test fun bundledUbuntuRootfsExtractsEndToEndWhenArchiveIsProvided() = runBlocking {
        val archivePath = System.getenv("CNAI_UBUNTU_ROOTFS_ARCHIVE")
        org.junit.Assume.assumeTrue(
            "CI-only integration test: provide CNAI_UBUNTU_ROOTFS_ARCHIVE",
            !archivePath.isNullOrBlank() && File(archivePath).isFile,
        )
        val archive = File(requireNotNull(archivePath))
        val root = temporary.newFolder("bundled-ubuntu-rootfs")

        RootlessLinuxInstaller.extract(archive, root, xz = false)

        val osRelease = File(root, "etc/os-release")
        assertTrue("Ubuntu rootfs must contain /etc/os-release", osRelease.isFile)
        val releaseText = osRelease.readText()
        assertTrue("Expected Ubuntu distribution metadata", releaseText.contains("ID=ubuntu"))
        assertTrue("Expected Ubuntu 26.04 release metadata", releaseText.contains("VERSION_ID=\"26.04\""))
        assertTrue("Rootfs must contain an executable /bin/sh", File(root, "bin/sh").canExecute())

        val x11 = File(root, "usr/bin/X11").toPath()
        if (Files.exists(x11, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            assertTrue("If present, /usr/bin/X11 must be a symlink", Files.isSymbolicLink(x11))
            assertTrue("The /usr/bin/X11 symlink must resolve", x11.toFile().exists())
            assertTrue(
                "The /usr/bin/X11 symlink must have a non-empty target",
                Files.readSymbolicLink(x11).toString().isNotEmpty(),
            )
        }
    }

    @Test fun symlinkEntryDoesNotDeleteANonEmptyDirectory() = runBlocking {
        val archive = archive(false) {
            directory("usr/bin/X11/")
            file("usr/bin/X11/keep.txt", "keep")
            link("usr/bin/X11", ".", TarConstants.LF_SYMLINK)
        }
        val root = temporary.newFolder("protected-rootfs")

        val failure = org.junit.Assert.assertThrows(java.io.IOException::class.java) {
            runBlocking { RootlessLinuxInstaller.extract(archive, root, xz = false) }
        }

        assertTrue(failure.message.orEmpty().contains("non-empty directory"))
        assertEquals("keep", File(root, "usr/bin/X11/keep.txt").readText())
    }

    @Test fun hardlinkExtractionFallsBackToCopyWhenFilesystemRejectsLinks() {
        val source = temporary.newFile("perl5.40.1").apply {
            writeText("perl executable")
            setExecutable(true, false)
        }
        val target = File(temporary.root, "perl")
        RootlessLinuxInstaller.createHardLinkOrCopy(target.toPath(), source.toPath()) { _, _ ->
            throw java.io.IOException("Operation not permitted")
        }

        assertEquals("perl executable", target.readText())
        assertTrue(target.canExecute())
        assertFalse(Files.isSameFile(target.toPath(), source.toPath()))
    }

    @Test fun xzExtractionStripsTheDebianRootfsPrefix() = runBlocking {
        val archive = archive(true) { file("rootfs/etc/issue", "Debian") }
        val root = temporary.newFolder("rootfs")
        RootlessLinuxInstaller.extract(archive, root, xz = true, stripComponents = 1)
        assertEquals("Debian", File(root, "etc/issue").readText())
        assertFalse(File(root, "rootfs").exists())
    }

    @Test fun streamingExtractionConsumesTheCompleteCompressedAssetForChecksum() = runBlocking {
        val archive = archive(false) { file("etc/issue", "Ubuntu 26.04.1") }
        val expected = MessageDigest.getInstance("SHA-256")
            .digest(archive.readBytes())
            .toHexString()
        val digest = MessageDigest.getInstance("SHA-256")
        val root = temporary.newFolder("streamed-rootfs")

        archive.inputStream().use { input ->
            RootlessLinuxInstaller.extract(
                input = DigestInputStream(input, digest),
                destination = root,
                xz = false,
            )
        }

        assertEquals(expected, digest.digest().toHexString())
        assertEquals("Ubuntu 26.04.1", File(root, "etc/issue").readText())
    }

    @Test fun rejectsTraversalWithoutWritingOutsideDestination() {
        val archive = archive(false) { file("../outside", "bad") }
        val failure = assertThrows(RootlessInstallFailure::class.java) {
            runBlocking { RootlessLinuxInstaller.extract(archive, temporary.newFolder("rootfs"), false) }
        }
        assertEquals("ARCHIVE_ENTRY_FAILED", failure.code)
        assertTrue(failure.message.orEmpty().contains("../outside"))
        assertFalse(File(temporary.root, "outside").exists())
    }

    @Test fun rejectsEscapingSymlinks() {
        val archive = archive(false) { link("escape", "../../outside", TarConstants.LF_SYMLINK) }
        val failure = assertThrows(RootlessInstallFailure::class.java) {
            runBlocking { RootlessLinuxInstaller.extract(archive, temporary.newFolder("rootfs"), false) }
        }
        assertEquals("ARCHIVE_SYMLINK_FAILED", failure.code)
        assertTrue(failure.message.orEmpty().contains("escape"))
        assertTrue(failure.message.orEmpty().contains("../../outside"))
        assertFalse(File(temporary.root, "outside").exists())
    }

    @Test fun archiveLinksCannotRedirectLaterFileWrites() {
        val archive = archive(false) {
            link("directory", "../outside", TarConstants.LF_SYMLINK)
            file("directory/sensitive", "bad")
        }
        val failure = assertThrows(RootlessInstallFailure::class.java) {
            runBlocking { RootlessLinuxInstaller.extract(archive, temporary.newFolder("rootfs"), false) }
        }
        assertEquals("ARCHIVE_SYMLINK_FAILED", failure.code)
        assertTrue(failure.message.orEmpty().contains("directory"))
        assertTrue(failure.message.orEmpty().contains("../outside"))
        assertFalse(File(temporary.root, "outside/sensitive").exists())
    }

    private fun ByteArray.toHexString(): String =
        joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private fun archive(xz: Boolean, content: TarArchiveOutputStream.() -> Unit): File {
        val file = temporary.newFile(if (xz) "archive.tar.xz" else "archive.tar.gz")
        val output = if (xz) XZOutputStream(file.outputStream(), LZMA2Options()) else GZIPOutputStream(file.outputStream())
        TarArchiveOutputStream(output).use { it.content() }
        return file
    }

    private fun TarArchiveOutputStream.directory(name: String) {
        putArchiveEntry(TarArchiveEntry(name).apply { mode = 493 })
        closeArchiveEntry()
    }

    private fun TarArchiveOutputStream.file(name: String, value: String, mode: Int = 420) {
        val bytes = value.toByteArray()
        putArchiveEntry(TarArchiveEntry(name).apply { size = bytes.size.toLong(); this.mode = mode })
        write(bytes)
        closeArchiveEntry()
    }

    private fun TarArchiveOutputStream.link(name: String, target: String, type: Byte) {
        putArchiveEntry(TarArchiveEntry(name, type).apply { linkName = target })
        closeArchiveEntry()
    }
}
