package com.cndrih.cnai.agent.terminal

import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import com.cndrih.cnai.agent.terminal.linux.AlpineEnvironmentPaths
import com.cndrih.cnai.agent.terminal.linux.LinuxEnvironmentPaths
import com.cndrih.cnai.agent.terminal.linux.SharedFolderMount

class TerminalExecutionContextTest {
    @get:Rule val temporary = TemporaryFolder()

    private fun makeReadyRootfs(rootfs: File) {
        File(rootfs, "etc").mkdirs()
        File(rootfs, "bin/sh").apply {
            parentFile?.mkdirs()
            writeText("#!/bin/sh\nexit 0\n")
            setExecutable(true)
        }
        File(rootfs, "usr/bin/env").apply {
            parentFile?.mkdirs()
            writeText("#!/bin/sh\nexit 0\n")
            setExecutable(true)
        }
    }

    @Test fun withoutLinuxEnvironmentBothIdentitiesUseThePrivateWorkspace() {
        val context = TerminalExecutionContext(TerminalEnvironment.DEBIAN, null, "/cn/workspace")
        assertEquals("root", context.identityFor(TerminalEnvironment.ANDROID, true))
        assertEquals("user", context.identityFor(TerminalEnvironment.ANDROID, false))
        assertEquals("/cn/workspace", context.androidWorkspaceFor("root"))
        assertEquals("/cn/workspace", context.androidWorkspaceFor("user"))
        assertTrue(context.description(true).contains("identity=root"))
        assertTrue(context.description(false).contains("identity=user"))
    }

    @Test fun ordinaryAndroidAndProotShareThePrivateWorkspace() {
        val workspace = File(temporary.root, "terminal-user/workspace").path
        val context = TerminalExecutionContext(
            linuxEnvironment = TerminalEnvironment.DEBIAN,
            linuxRootfsPath = File(temporary.root, "terminal-user/proot/debian/rootfs").path,
            userWorkspacePath = workspace,
        )

        assertEquals(workspace, context.androidWorkspaceFor("user"))
        assertEquals(workspace, context.androidWorkspaceFor("root"))
        assertEquals(LinuxExecutionBackend.PROOT, context.linuxBackend)
        assertEquals("user", context.linuxIdentity)
        assertEquals("/workspace", context.linuxWorkspacePath)
        assertEquals(workspace, context.linuxHostWorkspacePath)
        assertFalse(context.linuxReady)
    }

    @Test fun chrootRootShellSharesTheLinuxWorkspace() {
        val workspace = File(temporary.root, "terminal-user/workspace").path
        val context = TerminalExecutionContext(
            linuxEnvironment = TerminalEnvironment.ALPINE,
            linuxRootfsPath = File(temporary.root, "terminal/alpine/rootfs").path,
            userWorkspacePath = workspace,
        )

        assertEquals(LinuxExecutionBackend.CHROOT, context.linuxBackend)
        assertEquals("root", context.linuxIdentity)
        assertEquals("/data/local/tmp/cn", context.linuxHostWorkspacePath)
        // Root Shell 与 Linux /workspace 落在同一物理目录；App 身份无权访问，只能用私有工作区。
        assertEquals("/data/local/tmp/cn", context.androidWorkspaceFor("root"))
        assertEquals(workspace, context.androidWorkspaceFor("user"))
        assertEquals("/data/local/tmp/cn", context.androidCwdFor("root"))
    }

    @Test fun legacyProotKeepsTheExistingPrivateWorkspace() {
        val workspace = File(temporary.root, "terminal/workspace").path
        val context = TerminalExecutionContext(
            linuxEnvironment = TerminalEnvironment.DEBIAN,
            linuxRootfsPath = File(temporary.root, "terminal/proot/debian/rootfs").path,
            userWorkspacePath = workspace,
        )

        assertEquals(workspace, context.androidWorkspaceFor("user"))
        assertEquals("user", context.linuxIdentity)
        assertEquals(workspace, context.linuxHostWorkspacePath)
    }

    @Test fun descriptionReportsSelectedEnvironmentAndEscapesPaths() {
        val rootfs = File(temporary.root, "terminal-user/proot/debian/rootfs").apply { mkdirs() }
        File(rootfs, LinuxEnvironmentPaths.READY_MARKER).writeText("ready")
        makeReadyRootfs(rootfs)
        val workspace = File(temporary.root, "work\n\"space").path
        val context = TerminalExecutionContext(TerminalEnvironment.DEBIAN, rootfs.path, workspace)

        val description = context.description(rootAvailable = false)
        assertTrue(context.linuxReady)
        assertFalse(context.linuxCommonToolsReady)
        assertTrue(context.linuxInstalledProfiles.isEmpty())
        assertTrue(description.contains("linux: debian (backend=proot, identity=user, ready=true, common_tools=false, profiles=none"))
        assertTrue(description.contains(JSONObject.quote(workspace)))
        assertFalse(description.contains(workspace))
        assertFalse(description.contains(rootfs.path))

        File(rootfs, AlpineEnvironmentPaths.COMMON_TOOLS_MARKER).writeText("toolset=${AlpineEnvironmentPaths.TOOLSET_REVISION}\n")
        File(rootfs, AlpineEnvironmentPaths.PYTHON_TOOLS_MARKER).writeText("profile=${AlpineEnvironmentPaths.PYTHON_TOOLS_REVISION}\n")
        File(rootfs, AlpineEnvironmentPaths.APK_ANALYSIS_MARKER).writeText("profile=${AlpineEnvironmentPaths.APK_ANALYSIS_REVISION}\n")
        assertTrue(context.linuxCommonToolsReady)
        assertEquals(listOf("python", "apk_analysis"), context.linuxInstalledProfiles)
        assertTrue(
            context.description(rootAvailable = false)
                .contains("ready=true, common_tools=true, profiles=python/apk_analysis"),
        )
    }

    @Test fun bundledUbuntuIsAReadyRootlessExecutionEnvironment() {
        val rootfs = File(temporary.root, "terminal-user/proot/ubuntu-26.04.1/rootfs").apply { mkdirs() }
        File(rootfs, ".cnai-ubuntu-ready").writeText("version=26.04.1\n")
        makeReadyRootfs(rootfs)
        File(rootfs, ".cnai-ubuntu-tools-ready").writeText("toolset=prebundled\n")
        val context = TerminalExecutionContext(
            linuxEnvironment = TerminalEnvironment.UBUNTU,
            linuxRootfsPath = rootfs.path,
            userWorkspacePath = File(temporary.root, "workspace").path,
        )

        assertEquals(LinuxExecutionBackend.PROOT, context.linuxBackend)
        assertEquals("user", context.linuxIdentity)
        assertTrue(context.linuxReady)
        assertTrue(context.linuxCommonToolsReady)
        assertTrue(context.description(rootAvailable = false).contains("linux: ubuntu (backend=proot"))
    }

    @Test fun ubuntuContextReportsOnlyVerifiedBundledAndroidBuildTools() {
        val rootfs = temporary.newFolder("ubuntu-build-tools")
        File(rootfs, ".cnai-ubuntu-ready").writeText("version=26.04.1\n")
        makeReadyRootfs(rootfs)
        File(rootfs, ".cnai-ubuntu-tools-ready").writeText("toolset=prebundled\n")
        val expectedPaths = listOf(
            "usr/bin/java", "usr/bin/javac", "usr/bin/qemu-x86_64",
            "usr/lib/jvm/java-21-openjdk-arm64/bin/java",
            "usr/lib/jvm/java-21-openjdk-arm64/bin/javac",
            "usr/local/bin/gradle", "usr/local/bin/kotlinc",
            "usr/local/bin/kotlin", "usr/local/bin/kapt", "usr/local/bin/sdkmanager",
            "opt/gradle-9.9.4/bin/gradle",
            "opt/kotlin-compiler-2.4.21/kotlinc/lib/kotlin-compiler.jar",
            "usr/local/bin/aapt", "usr/local/bin/aapt2", "usr/local/bin/aidl",
            "usr/local/bin/zipalign", "usr/local/bin/apksigner",
            "usr/local/bin/d8", "usr/local/bin/cnai-android-sdk-tool",
            "opt/android-sdk/build-tools/37.0.0",
            "opt/android-sdk/platforms/android-37.2/android.jar",
        )
        expectedPaths.forEach { relative ->
            val entry = File(rootfs, relative)
            if (relative.endsWith("android.jar") || relative.endsWith("/java") ||
                relative.endsWith("/javac") || relative.endsWith("/bin/gradle") ||
                relative.endsWith("kotlin-compiler.jar") || relative.startsWith("usr/local/bin/") ||
                relative == "usr/bin/qemu-x86_64"
            ) {
                entry.parentFile?.mkdirs()
                entry.writeText("present")
            } else {
                entry.mkdirs()
            }
        }

        val context = TerminalExecutionContext(
            linuxEnvironment = TerminalEnvironment.UBUNTU,
            linuxRootfsPath = rootfs.path,
            userWorkspacePath = File(temporary.root, "ubuntu-workspace").path,
        )
        val description = context.description(rootAvailable = false)

        assertTrue(description.contains("android_build_toolchain: status=ready"))
        assertTrue(description.contains("ANDROID_HOME=/opt/android-sdk"))
        assertTrue(description.contains("aapt2"))
        assertTrue(description.contains("apksigner"))
        assertTrue(description.contains("build_tools=37.0.0"))
        assertTrue(description.contains("jdk=OpenJDK 21"))
        assertTrue(description.contains("gradle=9.9.4"))
        assertTrue(description.contains("kotlin_cli=2.4.21"))
        assertTrue(description.contains("kotlinc"))
    }

    @Test fun descriptionAdvertisesOnlyVerifiedLinuxCliCommands() {
        val rootfs = temporary.newFolder("ubuntu-network-cli")
        File(rootfs, ".cnai-ubuntu-ready").writeText("version=26.04.1\n")
        makeReadyRootfs(rootfs)
        val installed = listOf(
            "usr/bin/gh", "usr/bin/git", "usr/bin/python3", "usr/bin/node",
            "usr/bin/ssh", "usr/bin/sftp", "usr/bin/ftp", "usr/bin/lftp",
            "usr/bin/smbclient", "usr/bin/nmap", "usr/bin/dig",
            "usr/local/bin/kotlinc", "usr/local/bin/kotlin",
            "usr/bin/7z", "usr/bin/pdfinfo", "usr/bin/pdftotext",
            "usr/bin/qpdf", "usr/bin/gs", "usr/bin/yq", "usr/bin/xmlstarlet",
            "usr/bin/lz4", "usr/bin/brotli", "usr/bin/pigz", "usr/bin/cpio",
            "usr/bin/dos2unix", "usr/bin/xxd",
            "usr/bin/soffice", "usr/bin/mdb-tables", "usr/bin/mdb-schema",
            "usr/bin/mdb-export", "usr/bin/mdb-json", "usr/bin/mdb-sql",
            "usr/bin/mdb-import", "usr/bin/apt-file",
            "usr/bin/php", "usr/bin/php8.3", "usr/bin/php8.4", "usr/bin/composer",
            "usr/bin/node", "usr/bin/npm", "usr/bin/yarn",
            "usr/sbin/apache2", "usr/sbin/apache2ctl", "usr/sbin/mysqld",
            "usr/bin/mysql", "usr/bin/mysqladmin", "usr/sbin/php-fpm8.3", "usr/sbin/php-fpm8.4",
            "usr/local/bin/jadx", "usr/bin/cmake", "usr/bin/ffmpeg", "usr/bin/ffprobe",
            "usr/bin/mediainfo", "usr/bin/sox", "usr/bin/flac", "usr/bin/metaflac",
            "usr/bin/oggenc", "usr/bin/oggdec", "usr/bin/opusenc", "usr/bin/opusdec",
            "usr/bin/lame", "usr/lib/python3/dist-packages/docx",
            "usr/lib/python3/dist-packages/openpyxl", "usr/lib/python3/dist-packages/xlrd",
            "usr/lib/python3/dist-packages/xlwt", "usr/lib/python3/dist-packages/odf",
            "usr/lib/python3/dist-packages/pandas",
        )
        installed.forEach { relative ->
            File(rootfs, relative).apply {
                parentFile?.mkdirs()
                writeText("present")
            }
        }
        val description = TerminalExecutionContext(
            linuxEnvironment = TerminalEnvironment.UBUNTU,
            linuxRootfsPath = rootfs.path,
            userWorkspacePath = File(temporary.root, "verified-cli-workspace").path,
        ).description(rootAvailable = false)

        assertTrue(description.contains("linux_cli_paths_present:"))
        assertTrue(description.contains("does not prove launchability or dependencies"))
        assertTrue(description.contains("gh"))
        assertTrue(description.contains("ssh"))
        assertTrue(description.contains("sftp"))
        assertTrue(description.contains("ftp"))
        assertTrue(description.contains("smbclient"))
        assertTrue(description.contains("nmap"))
        assertTrue(description.contains("kotlinc"))
        assertTrue(description.contains("7zip"))
        assertTrue(description.contains("pdfinfo"))
        assertTrue(description.contains("qpdf"))
        assertTrue(description.contains("ghostscript"))
        assertTrue(description.contains("office_processing"))
        assertTrue(description.contains("LibreOffice"))
        assertTrue(description.contains("python-docx"))
        assertTrue(description.contains("openpyxl"))
        assertTrue(description.contains("xlrd"))
        assertTrue(description.contains("odfpy"))
        assertTrue(description.contains("database_processing"))
        assertTrue(description.contains("mdb-tables"))
        assertTrue(description.contains("mdb-export"))
        assertTrue(description.contains("apt-file"))
        assertTrue(description.contains("media_processing"))
        assertTrue(description.contains("ffmpeg"))
        assertTrue(description.contains("ffprobe"))
        assertTrue(description.contains("php8.3"))
        assertTrue(description.contains("php8.4"))
        assertTrue(description.contains("composer"))
        assertTrue(description.contains("yarn"))
        assertTrue(description.contains("apache2ctl"))
        assertTrue(description.contains("mysqld"))
        assertTrue(description.contains("mysqladmin"))
        assertTrue(description.contains("php-fpm8.4"))
        assertTrue(description.contains("jadx"))
        assertTrue(description.contains("web_services"))
        assertTrue(description.contains("mediainfo"))
        assertTrue(description.contains("opusenc"))
        assertTrue(description.contains("yq"))
        assertTrue(description.contains("xmlstarlet"))
        assertFalse(description.contains("iperf3"))
        assertFalse(description.contains("tcpdump"))
    }

    @Test fun readyAlternateDistroCanBeSelectedWithoutChangingSavedDefault() {
        val ubuntuRootfs = File(temporary.root, "terminal-user/proot/ubuntu/rootfs").apply { mkdirs() }
        File(ubuntuRootfs, ".cnai-ubuntu-ready").writeText("version=26.04.1\\n")
        makeReadyRootfs(ubuntuRootfs)
        File(ubuntuRootfs, "usr/bin/php8.4").apply {
            parentFile?.mkdirs()
            writeText("present")
            setExecutable(true)
        }
        val context = TerminalExecutionContext(
            linuxEnvironment = TerminalEnvironment.DEBIAN,
            linuxRootfsPath = null,
            userWorkspacePath = File(temporary.root, "alternate-workspace").path,
            linuxRootfsPaths = mapOf(TerminalEnvironment.UBUNTU to ubuntuRootfs.path),
        )

        assertFalse(context.isLinuxEnvironmentReady(TerminalEnvironment.DEBIAN))
        assertTrue(context.isLinuxEnvironmentReady(TerminalEnvironment.UBUNTU))
        assertEquals(ubuntuRootfs.path, context.rootfsPathFor(TerminalEnvironment.UBUNTU))
        assertEquals("user", context.identityFor(TerminalEnvironment.UBUNTU, rootAvailable = false))
        assertEquals(TerminalEnvironment.DEBIAN, context.linuxEnvironment)

        val description = context.description(rootAvailable = false)
        assertTrue(description.contains("linux_environment_inventory:"))
        assertTrue(description.contains("ubuntu: ready=true usable=true backend=proot commands=php8.4"))
        assertTrue(description.contains("debian: ready=false usable=false backend=not_configured commands=none"))
    }

    @Test fun readyChrootAlternativeIsNotSelectableWithoutHostRoot() {
        val rootfs = File(temporary.root, "terminal/debian/rootfs").apply { mkdirs() }
        File(rootfs, LinuxEnvironmentPaths.READY_MARKER).writeText("ready")
        makeReadyRootfs(rootfs)
        File(rootfs, "usr/bin/git").apply {
            parentFile?.mkdirs()
            writeText("present")
            setExecutable(true)
        }
        val context = TerminalExecutionContext(
            linuxEnvironment = TerminalEnvironment.ALPINE,
            linuxRootfsPath = null,
            userWorkspacePath = File(temporary.root, "root-required-workspace").path,
            linuxRootfsPaths = mapOf(TerminalEnvironment.DEBIAN to rootfs.path),
        )

        val withoutRoot = context.description(rootAvailable = false)
        assertTrue(withoutRoot.contains("debian: ready=true usable=false backend=chroot commands=none reason=root_required"))
        val withRoot = context.description(rootAvailable = true)
        assertTrue(withRoot.contains("debian: ready=true usable=true backend=chroot commands=git"))
    }

    @Test fun descriptionIncludesConfiguredSharedFolderMappings() {
        val context = TerminalExecutionContext(
            linuxEnvironment = TerminalEnvironment.DEBIAN,
            linuxRootfsPath = File(temporary.root, "terminal-user/proot/debian/rootfs").path,
            userWorkspacePath = "/cn/workspace",
            sharedMounts = listOf(
                SharedFolderMount(name = "Download", sourcePath = "/sdcard/Download"),
                SharedFolderMount(name = "repos", sourcePath = "/sdcard/Projects"),
            ),
        )
        val description = context.description(rootAvailable = false)
        assertTrue(description.contains("\"/workspace/mounts/Download\" <-> \"/sdcard/Download\""))
        assertTrue(description.contains("\"/workspace/mounts/repos\" <-> \"/sdcard/Projects\""))
        assertTrue(description.contains("shared_mounts:"))
    }

    @Test fun chrootDescriptionExplainsTheSharedWorkspaceAndPrivateFallback() {
        val context = TerminalExecutionContext(
            linuxEnvironment = TerminalEnvironment.ALPINE,
            linuxRootfsPath = File(temporary.root, "terminal/alpine/rootfs").path,
            userWorkspacePath = "/cn/workspace",
        )
        val rooted = context.description(rootAvailable = true)
        assertTrue(rooted.contains("android (host-only): identity=root, cwd=\"/data/local/tmp/cn\""))
        assertTrue(rooted.contains("workspace_bind: Linux \"/workspace\" <-> Android \"/data/local/tmp/cn\""))
        assertTrue(context.description(rootAvailable = false).contains("android (host-only): identity=user, cwd=\"/cn/workspace\""))
    }

    @Test fun linuxEnvironmentHintsFireOnlyWhenAndroidFailsOnLinuxCommandOrPath() {
        assertTrue(
            RootShellTerminalController.androidCommandNotFoundHint(
                TerminalEnvironment.ANDROID,
                exitCode = 127,
                linuxReady = true,
            )!!.contains("environment=\"linux\""),
        )
        assertEquals(
            null,
            RootShellTerminalController.androidCommandNotFoundHint(
                TerminalEnvironment.ANDROID,
                exitCode = 127,
                linuxReady = false,
            ),
        )
        assertEquals(
            null,
            RootShellTerminalController.androidCommandNotFoundHint(
                TerminalEnvironment.DEBIAN,
                exitCode = 127,
                linuxReady = true,
            ),
        )

        val notFound = JSONObject()
            .put("ok", false)
            .put("tool", "read_file")
            .put("code", "FILE_NOT_FOUND")
            .put("message", "文件或目录不存在")
            .toString()
        val withHint = JSONObject(
            RootShellTerminalController.attachLinuxPathHintIfNeeded(
                rawResult = notFound,
                environment = TerminalEnvironment.ANDROID,
                args = JSONObject().put("path", "/workspace/app.py"),
                linuxReady = true,
            ),
        )
        assertTrue(withHint.optString("hint").contains("environment=\"linux\""))

        val androidPathUnchanged = JSONObject(
            RootShellTerminalController.attachLinuxPathHintIfNeeded(
                rawResult = notFound,
                environment = TerminalEnvironment.ANDROID,
                args = JSONObject().put("path", "/sdcard/missing.txt"),
                linuxReady = true,
            ),
        )
        assertFalse(androidPathUnchanged.has("hint"))
    }
}
