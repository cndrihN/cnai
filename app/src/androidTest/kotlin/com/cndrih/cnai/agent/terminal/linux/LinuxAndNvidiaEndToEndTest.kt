package com.cndrih.cnai.agent.terminal.linux

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.cndrih.cnai.agent.model.provider.AgentModelClient
import com.cndrih.cnai.agent.model.provider.AgentModelFailure
import com.cndrih.cnai.agent.model.TerminalToolFailureGuard
import com.cndrih.cnai.agent.model.provider.AgentProviderClient
import com.cndrih.cnai.agent.model.provider.ProviderClientFactory
import com.cndrih.cnai.agent.model.provider.ProviderEvent
import com.cndrih.cnai.agent.model.provider.ProviderRequest
import com.cndrih.cnai.agent.model.provider.ProviderRequestPurpose
import com.cndrih.cnai.agent.model.provider.ProviderResponse
import com.cndrih.cnai.agent.runtime.AgentRunController
import com.cndrih.cnai.agent.terminal.RootShellTerminalController
import com.cndrih.cnai.agent.terminal.TerminalToolArgumentNormalizer
import com.cndrih.cnai.agent.terminal.TerminalExecutionContext
import com.cndrih.cnai.core.AndroidAgentLogger
import com.cndrih.cnai.ui.app.TerminalSessionHost
import com.cndrih.cnai.ui.screens.ubuntu.UbuntuDesktopActivity
import com.cndrih.cnai.agent.model.catalog.AgentToolCatalog
import com.cndrih.cnai.agent.terminal.LinuxDistribution
import com.cndrih.cnai.agent.terminal.LinuxExecutionBackend
import com.cndrih.cnai.agent.terminal.TerminalEnvironment
import com.cndrih.cnai.agent.terminal.terminalEnvironment
import com.cndrih.cnai.agent.tool.AgentToolCapabilities
import com.cndrih.cnai.data.model.Model
import com.cndrih.cnai.data.datastore.SettingsDataStore
import com.cndrih.cnai.data.model.ModelSource
import com.cndrih.cnai.data.model.ModelReasoningCapabilities
import com.cndrih.cnai.data.model.ReasoningEffort
import com.cndrih.cnai.data.model.OpenAiCompatibleProviderSetting
import com.cndrih.cnai.data.model.ProviderSourceTypes
import com.cndrih.cnai.data.model.ProviderTypes
import com.cndrih.cnai.data.provider.NvidiaModelCapabilityProbe
import com.cndrih.cnai.data.provider.NvidiaModelCapabilityDiscovery
import com.cndrih.cnai.data.repository.LinuxEnvironmentSettingsRepository
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters

/**
 * End-to-end device tests for the app's actual ARM64 PRoot runtimes.
 *
 * The tests deliberately install from the same assets/download paths as the UI and execute
 * commands through InstallerShellRunner. They are not tests of a mocked archive extractor.
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class LinuxAndNvidiaEndToEndTest {
    @Test
    fun test01_ubuntuEmbeddedInstallAndDesktopLaunch() {
        Log.i(TAG, "UBUNTU_E2E_STAGE=START api=${Build.VERSION.SDK_INT} abis=${Build.SUPPORTED_ABIS.joinToString()}")
        assertTrue(
            "Ubuntu rootfs needs ARM64 execution support. API=${Build.VERSION.SDK_INT}, ABIs=${Build.SUPPORTED_ABIS.joinToString()}",
            UbuntuEnvironmentInstaller.supportsArm64Rootfs(Build.SUPPORTED_ABIS.toList(), Build.VERSION.SDK_INT),
        )
        assertTrue("CNAI PRoot native runtime is unavailable", ProotCommandBuilder.available())
        Log.i(TAG, "UBUNTU_E2E_STAGE=PROOT_AVAILABLE")

        val installer = UbuntuEnvironmentInstaller(context)
        Log.i(TAG, "UBUNTU_E2E_STAGE=BASE_INSTALL_BEGIN")
        val installed = runBlocking(Dispatchers.IO) { installer.installBase() }
        Log.i(TAG, "UBUNTU_E2E_STAGE=BASE_INSTALL_END installed=$installed")
        assertTrue("Embedded Ubuntu install failed: ${installer.lastErrorMessage()}", installed)
        assertTrue("Ubuntu rootfs readiness marker or guest shell is missing", installer.status().baseReady)

        Log.i(TAG, "UBUNTU_E2E_STAGE=TOOLS_INSTALL_BEGIN")
        assertTrue("Ubuntu tools setup failed: ${installer.lastErrorMessage()}", runBlocking(Dispatchers.IO) {
            installer.installTools()
        })
        Log.i(TAG, "UBUNTU_E2E_STAGE=TOOLS_INSTALL_END")
        Log.i(TAG, "UBUNTU_E2E_STAGE=DESKTOP_INSTALL_BEGIN")
        assertTrue("Ubuntu desktop setup failed: ${installer.lastErrorMessage()}", runBlocking(Dispatchers.IO) {
            installer.installDesktop()
        })
        Log.i(TAG, "UBUNTU_E2E_STAGE=DESKTOP_INSTALL_END")

        val rootfs = UbuntuEnvironmentPaths.rootfsDir(context)
        val tigerVncStartup = File(rootfs, "root/.config/tigervnc/xstartup")
        assertTrue(
            "TigerVNC 1.13+ startup script is missing or not executable at ${tigerVncStartup.path}",
            tigerVncStartup.isFile && tigerVncStartup.canExecute(),
        )
        assertTrue(
            "TigerVNC startup script does not launch XFCE",
            tigerVncStartup.readText().contains("startxfce4"),
        )
        Log.i(TAG, "UBUNTU_E2E_STAGE=SHELL_CHECK_BEGIN")
        val shellCheck = runBlocking(Dispatchers.IO) {
            InstallerShellRunner.run(
                command = "set -eu; printf '%s\\n' CNAI_UBUNTU_PROOT_OK; command -v sh; command -v tar; command -v git; command -v curl",
                timeoutSeconds = 60,
                environment = TerminalEnvironment.UBUNTU,
                linuxRootfsPath = rootfs.absolutePath,
            )
        }
        assertEquals("Ubuntu PRoot shell failed: ${shellCheck.output}", 0, shellCheck.exitCode)
        assertTrue(shellCheck.output.contains("CNAI_UBUNTU_PROOT_OK"))
        Log.i(TAG, "UBUNTU_E2E_STAGE=SHELL_CHECK_END")
        Log.i(TAG, "UBUNTU_E2E_STAGE=WEB_DEV_TOOLCHAIN_BEGIN")
        assertUbuntuWebDevToolchain(rootfs)
        assertUbuntuAndroidSdkSupport(rootfs)
        assertUbuntuDocumentMediaSecurityTools(rootfs)
        assertUbuntuExplicitTerminalEnvironmentRouting(rootfs)
        Log.i(TAG, "UBUNTU_E2E_STAGE=WEB_DEV_TOOLCHAIN_END")

        var desktopActivity: UbuntuDesktopActivity? = null
        try {
            Log.i(TAG, "UBUNTU_E2E_STAGE=DESKTOP_LAUNCH_BEGIN")
            val launched = runBlocking(Dispatchers.IO) { UbuntuDesktopSessionManager.start(context) }
            assertTrue(
                "Ubuntu XFCE/VNC/noVNC launch failed: \${UbuntuDesktopSessionManager.lastStartErrorMessage()}",
                launched,
            )
            assertTrue("Desktop process or verified noVNC page is not ready", UbuntuDesktopSessionManager.isRunning())

            // isRunning() is called by the real Activity on the UI thread. This assertion catches
            // accidental socket/HTTP probes on the main thread, which Android rejects.
            var runningOnMainThread = false
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                runningOnMainThread = UbuntuDesktopSessionManager.isRunning()
            }
            assertTrue("Ubuntu desktop readiness must be safe to query from the UI thread", runningOnMainThread)

            val launchIntent = Intent(context, UbuntuDesktopActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val activity = InstrumentationRegistry.getInstrumentation()
                .startActivitySync(launchIntent) as UbuntuDesktopActivity
            desktopActivity = activity
            val pageDeadline = System.currentTimeMillis() + 30_000L
            while (
                !activity.desktopPageLoaded &&
                activity.desktopPageError == null &&
                System.currentTimeMillis() < pageDeadline
            ) {
                SystemClock.sleep(100)
            }
            assertTrue(
                "Ubuntu desktop Activity did not render noVNC: error=" + activity.desktopPageError +
                    ", url=" + activity.desktopWebViewUrl,
                activity.desktopPageLoaded,
            )
            assertTrue(
                "Ubuntu desktop WebView opened an unexpected page: " + activity.desktopWebViewUrl,
                activity.desktopWebViewUrl.startsWith(UbuntuDesktopActivity.DESKTOP_PAGE_URL),
            )
            val canvasDeadline = System.currentTimeMillis() + 30_000L
            while (
                !activity.desktopCanvasReady &&
                activity.desktopCanvasError == null &&
                System.currentTimeMillis() < canvasDeadline
            ) {
                SystemClock.sleep(100)
            }
            val desktopDiagnostics = UbuntuDesktopSessionManager.diagnosticSnapshot(context)
            Log.i(
                TAG,
                "UBUNTU_E2E_VNC_DIAGNOSTICS webview=" + activity.desktopCanvasDiagnostic +
                    " backend=" + desktopDiagnostics,
            )
            assertTrue(
                "noVNC HTML loaded, but a connected non-empty Ubuntu desktop framebuffer never arrived. " +
                    "WebView=" + activity.desktopCanvasDiagnostic + "; backend=" + desktopDiagnostics,
                activity.desktopCanvasReady,
            )
            Log.i(TAG, "UBUNTU_E2E_STAGE=DESKTOP_WEBVIEW_RENDERED_AND_VNC_CANVAS_READY")
        } finally {
            desktopActivity?.let { activity ->
                InstrumentationRegistry.getInstrumentation().runOnMainSync { activity.finish() }
            }
            UbuntuDesktopSessionManager.stop()
        }
    }

    private fun assertUbuntuWebDevToolchain(rootfs: File) {
        val command = """
            set -eu
            command -v php php8.3 php8.4 composer node npm yarn apache2ctl mysqld mysql mysqladmin ffmpeg cmake jadx
            test "$(php8.3 -r 'echo PHP_MAJOR_VERSION . "." . PHP_MINOR_VERSION;')" = "8.3"
            test "$(php8.4 -r 'echo PHP_MAJOR_VERSION . "." . PHP_MINOR_VERSION;')" = "8.4"
            test "$(php -r 'echo PHP_MAJOR_VERSION . "." . PHP_MINOR_VERSION;')" = "8.4"
            php8.3 -r 'exit(extension_loaded("mysqli") && extension_loaded("curl") && extension_loaded("mbstring") && extension_loaded("xml") && extension_loaded("zip") ? 0 : 1);'
            php8.4 -r 'exit(extension_loaded("mysqli") && extension_loaded("curl") && extension_loaded("mbstring") && extension_loaded("xml") && extension_loaded("zip") ? 0 : 1);'
            composer --version --no-ansi
            node --version
            npm --version
            yarn --version
            apache2ctl -t
            php-fpm8.3 -t
            php-fpm8.4 -t
            mysqld --version
            mysql --version
            ffmpeg -version | head -n 1
            cmake --version | head -n 1
            jadx --version
            rm -rf /tmp/cnai-mysql-tool-smoke
            mkdir -p /tmp/cnai-mysql-tool-smoke
            chown -R mysql:mysql /tmp/cnai-mysql-tool-smoke
            trap 'mysqladmin --no-defaults --socket=/tmp/cnai-mysql-tool-smoke/mysql.sock -uroot shutdown >/dev/null 2>&1 || true; rm -rf /tmp/cnai-mysql-tool-smoke' EXIT
            mysqld --no-defaults --user=mysql --datadir=/tmp/cnai-mysql-tool-smoke --initialize-insecure --log-error=/tmp/cnai-mysql-tool-smoke/initialize.log
            mysqld --no-defaults --user=mysql --datadir=/tmp/cnai-mysql-tool-smoke --socket=/tmp/cnai-mysql-tool-smoke/mysql.sock --pid-file=/tmp/cnai-mysql-tool-smoke/mysql.pid --skip-networking --log-error=/tmp/cnai-mysql-tool-smoke/server.log &
            for attempt in $(seq 1 30); do
              if mysqladmin --no-defaults --socket=/tmp/cnai-mysql-tool-smoke/mysql.sock -uroot ping >/dev/null 2>&1; then
                break
              fi
              sleep 1
            done
            mysqladmin --no-defaults --socket=/tmp/cnai-mysql-tool-smoke/mysql.sock -uroot ping
            test "$(mysql --no-defaults --socket=/tmp/cnai-mysql-tool-smoke/mysql.sock -uroot -Nse 'SELECT 1')" = "1"
            mysqladmin --no-defaults --socket=/tmp/cnai-mysql-tool-smoke/mysql.sock -uroot shutdown
            rm -rf /tmp/cnai-mysql-tool-smoke
            trap - EXIT
            printf '%s\n' CNAI_UBUNTU_WEB_DEV_TOOLCHAIN_OK
        """.trimIndent()
        val result = runBlocking(Dispatchers.IO) {
            InstallerShellRunner.run(
                command = command,
                timeoutSeconds = 180,
                environment = TerminalEnvironment.UBUNTU,
                linuxRootfsPath = rootfs.absolutePath,
            )
        }
        assertEquals(
            "Ubuntu ARM64 web-development tools failed: exit=" + result.exitCode + " output=" + result.output,
            0,
            result.exitCode,
        )
        assertTrue(result.output.contains("CNAI_UBUNTU_WEB_DEV_TOOLCHAIN_OK"))
        Log.i(TAG, "Ubuntu web-development toolchain smoke passed: " + result.output.takeLast(5000))
    }

    private fun assertUbuntuAndroidSdkSupport(rootfs: File) {
        val sdkManager = File(rootfs, "opt/android-sdk/cmdline-tools/latest/bin/sdkmanager")
        val acceptedLicense = File(rootfs, "opt/android-sdk/licenses/android-sdk-license")
        val acceptanceHelper = File(rootfs, "usr/local/bin/cnai-android-sdk-accept-licenses")
        val gradleInit = File(rootfs, "root/.gradle/init.d/cnai-android-google-maven.init.gradle")

        assertTrue("Embedded Android SDK manager is missing", sdkManager.isFile && sdkManager.canExecute())
        assertTrue(
            "Android SDK licence was not accepted in the Ubuntu image build",
            acceptedLicense.isFile && acceptedLicense.length() > 0L,
        )
        assertTrue("CNAI SDK licence acceptance helper is missing", acceptanceHelper.isFile && acceptanceHelper.canExecute())
        assertTrue("Global Google Maven Gradle init script is missing", gradleInit.isFile)
        assertTrue(
            "Gradle init script does not configure AndroidX dependencies",
            gradleInit.readText().contains("dependencyResolutionManagement.repositories"),
        )
        assertTrue(
            "Gradle init script does not configure plugin repositories",
            gradleInit.readText().contains("pluginManagement.repositories"),
        )

        // Exercise the yes -> sdkmanager pipe against a fake SDK manager so this test
        // does not alter the production SDK or rely on live Google licence prompt text.
        val fixturePath = "/tmp/cnai-android-sdk-acceptance-e2e"
        val fixture = File(rootfs, fixturePath.removePrefix("/"))
        fixture.deleteRecursively()
        assertTrue("Could not create SDK acceptance test fixture", fixture.mkdirs())
        val fakeSdkManager = File(fixture, "fake-sdkmanager")
        fakeSdkManager.writeText(
            """
                #!/bin/sh
                printf '%s\n' "§@" > /tmp/cnai-android-sdk-acceptance-e2e/arguments.txt
                IFS= read -r answer
                printf '%s\n' "§answer" > /tmp/cnai-android-sdk-acceptance-e2e/answer.txt
                mkdir -p "§ANDROID_SDK_ROOT/licenses"
                printf '%s\n' accepted-by-instrumentation > "§ANDROID_SDK_ROOT/licenses/android-sdk-license"
            """.trimIndent().replace('§', 36.toChar()) + "\n",
        )
        assertTrue("Could not make fake sdkmanager executable", fakeSdkManager.setExecutable(true, false))
        val licenseCommand = """
            set -eu
            ANDROID_SDK_ROOT=${fixturePath}/sdk ANDROID_SDKMANAGER=${fixturePath}/fake-sdkmanager /usr/local/bin/cnai-android-sdk-accept-licenses
            grep -Fx -- '--licenses' ${fixturePath}/arguments.txt
            grep -Fx -- '--sdk_root=${fixturePath}/sdk' ${fixturePath}/arguments.txt
            test "$(cat ${fixturePath}/answer.txt)" = "y"
            test -s ${fixturePath}/sdk/licenses/android-sdk-license
            printf '%s\n' CNAI_ANDROID_SDK_LICENSE_ACCEPTANCE_OK
        """.trimIndent()
        val licenseResult = runBlocking(Dispatchers.IO) {
            InstallerShellRunner.run(
                command = licenseCommand,
                timeoutSeconds = 60,
                environment = TerminalEnvironment.UBUNTU,
                linuxRootfsPath = rootfs.absolutePath,
            )
        }
        assertEquals(
            "Android SDK acceptance helper did not pass yes to sdkmanager: ${licenseResult.output}",
            0,
            licenseResult.exitCode,
        )
        assertTrue(
            "Android SDK acceptance helper did not finish: ${licenseResult.output}",
            licenseResult.output.contains("CNAI_ANDROID_SDK_LICENSE_ACCEPTANCE_OK"),
        )

        // Run a real Gradle settings initialization to verify the repositories are injected
        // before settings evaluation for both plugin and AndroidX/Material dependency resolution.
        val projectPath = "/tmp/cnai-android-google-maven-e2e"
        val project = File(rootfs, projectPath.removePrefix("/"))
        project.deleteRecursively()
        assertTrue("Could not create Google Maven Gradle fixture", project.mkdirs())
        File(project, "settings.gradle").writeText("rootProject.name = 'cnai-google-maven-e2e'\n")
        File(project, "verify.init.gradle").writeText(
            """
                gradle.settingsEvaluated { settings ->
                    def expected = 'https://dl.google.com/dl/android/maven2/'
                    def dependencyUrls = settings.dependencyResolutionManagement.repositories.collect {
                        it.hasProperty('url') ? it.url.toString() : ''
                    }
                    def pluginUrls = settings.pluginManagement.repositories.collect {
                        it.hasProperty('url') ? it.url.toString() : ''
                    }
                    if (!dependencyUrls.contains(expected)) {
                        throw new GradleException("Google Maven is missing from dependency repositories: " + dependencyUrls)
                    }
                    if (!pluginUrls.contains(expected)) {
                        throw new GradleException("Google Maven is missing from plugin repositories: " + pluginUrls)
                    }
                    println("CNAI_ANDROID_GOOGLE_MAVEN_OK")
                }
            """.trimIndent() + "\n",
        )
        val gradleResult = runBlocking(Dispatchers.IO) {
            InstallerShellRunner.run(
                command = "gradle --no-daemon --offline -p ${projectPath} -I ${projectPath}/verify.init.gradle -q help",
                timeoutSeconds = 120,
                environment = TerminalEnvironment.UBUNTU,
                linuxRootfsPath = rootfs.absolutePath,
            )
        }
        assertEquals(
            "Gradle did not apply CNAI's Google Maven defaults: ${gradleResult.output}",
            0,
            gradleResult.exitCode,
        )
        assertTrue(
            "Google Maven was not available to Gradle settings: ${gradleResult.output}",
            gradleResult.output.contains("CNAI_ANDROID_GOOGLE_MAVEN_OK"),
        )
        fixture.deleteRecursively()
        project.deleteRecursively()
        Log.i(TAG, "Ubuntu Android SDK licence acceptance and Google Maven E2E checks passed")
    }

    private fun assertUbuntuDocumentMediaSecurityTools(rootfs: File) {
        val result = runBlocking(Dispatchers.IO) {
            InstallerShellRunner.run(
                command = "cnai-tool-smoke-test",
                timeoutSeconds = 480,
                environment = TerminalEnvironment.UBUNTU,
                linuxRootfsPath = rootfs.absolutePath,
            )
        }
        assertEquals(
            "Ubuntu document/media/security/RE tools failed: exit=" + result.exitCode + " output=" + result.output,
            0,
            result.exitCode,
        )
        assertTrue(
            "Ubuntu PDF and security tool smoke did not complete: " + result.output,
            result.output.contains("CNAI_UBUNTU_SECURITY_TOOLS_OK"),
        )
        Log.i(TAG, "Ubuntu document/media/security tool smoke passed: " + result.output.takeLast(6000))
    }

    private fun assertUbuntuExplicitTerminalEnvironmentRouting(rootfs: File) {
        val workspace = File(context.filesDir, "terminal-e2e-alt-workspace").apply { mkdirs() }
        val executionContext = TerminalExecutionContext(
            linuxEnvironment = TerminalEnvironment.DEBIAN,
            linuxRootfsPath = null,
            userWorkspacePath = workspace.absolutePath,
            linuxRootfsPaths = mapOf(TerminalEnvironment.UBUNTU to rootfs.absolutePath),
        )
        val controller = RootShellTerminalController(
            logger = AndroidAgentLogger,
            rootAvailable = { false },
            executionContext = executionContext,
        )
        try {
            val result = JSONObject(
                controller.executeTool(
                    "terminal",
                    JSONObject()
                        .put("action", "exec")
                        .put("environment", "ubuntu")
                        .put("identity", "user")
                        .put("command", "printf CNAI_UBUNTU_EXPLICIT_ENVIRONMENT_OK"),
                ),
            )
            assertTrue("Explicit Ubuntu terminal selection failed: " + result, result.optBoolean("ok"))
            assertEquals("ubuntu", result.optString("environment"))
            assertTrue(result.optString("stdout").contains("CNAI_UBUNTU_EXPLICIT_ENVIRONMENT_OK"))
            Log.i(TAG, "Explicit distro routing passed; the saved default remained debian")
        } finally {
            controller.closeAll()
        }
    }

    @Test
    fun test09_ubuntuStorageVirtualizationAndUsbTools() {
        val rootfs = UbuntuEnvironmentPaths.rootfsDir(context)
        val smokeTest = File(rootfs, "usr/local/bin/cnai-disk-tools-smoke-test")
        assertTrue(
            "Embedded Ubuntu disk/virtualization/USB smoke test is missing",
            smokeTest.isFile && smokeTest.canExecute(),
        )

        val result = runBlocking(Dispatchers.IO) {
            InstallerShellRunner.run(
                command = "cnai-disk-tools-smoke-test",
                timeoutSeconds = 900,
                environment = TerminalEnvironment.UBUNTU,
                linuxRootfsPath = rootfs.absolutePath,
            )
        }
        assertEquals(
            "Ubuntu storage/virtualization/USB tools failed: exit=" + result.exitCode +
                " output=" + result.output.takeLast(16_000),
            0,
            result.exitCode,
        )
        assertTrue(
            "Ubuntu storage/virtualization/USB smoke-test completion marker is missing",
            result.output.contains("CNAI_UBUNTU_DISK_TOOLS_OK"),
        )
        Log.i(TAG, "Ubuntu disk recovery, filesystem, image conversion, virtualization and MTP tool E2E passed")
    }

    @Test
    fun test10_ubuntuAndroidBootImageToolsRoundTrip() {
        val rootfs = UbuntuEnvironmentPaths.rootfsDir(context)
        val command = """
            set -eu
            command -v mkbootimg
            command -v unpackbootimg
            command -v mkbootfs
            TEST_ROOT="$(mktemp -d /tmp/cnai-boot-image-e2e.XXXXXX)"
            trap 'rm -rf "${'$'}TEST_ROOT"' EXIT
            mkdir -p "${'$'}TEST_ROOT/ramdisk-root/etc"
            printf 'CNAI instrumentation ramdisk\n' > "${'$'}TEST_ROOT/ramdisk-root/etc/init.rc"
            printf 'CNAI instrumentation kernel\n' > "${'$'}TEST_ROOT/kernel.bin"
            mkbootfs "${'$'}TEST_ROOT/ramdisk-root" > "${'$'}TEST_ROOT/ramdisk.cpio"
            gzip -n -c "${'$'}TEST_ROOT/ramdisk.cpio" > "${'$'}TEST_ROOT/ramdisk.cpio.gz"
            mkbootimg --kernel "${'$'}TEST_ROOT/kernel.bin" \
                --ramdisk "${'$'}TEST_ROOT/ramdisk.cpio.gz" \
                --header_version 0 --pagesize 4096 \
                --output "${'$'}TEST_ROOT/boot.img"
            unpackbootimg --boot_img "${'$'}TEST_ROOT/boot.img" --out "${'$'}TEST_ROOT/unpacked"
            cmp "${'$'}TEST_ROOT/kernel.bin" "${'$'}TEST_ROOT/unpacked/kernel"
            cmp "${'$'}TEST_ROOT/ramdisk.cpio.gz" "${'$'}TEST_ROOT/unpacked/ramdisk"
            printf '%s\n' CNAI_ANDROID_BOOT_IMAGE_TOOLS_OK
        """.trimIndent()
        val result = runBlocking(Dispatchers.IO) {
            InstallerShellRunner.run(
                command = command,
                timeoutSeconds = 120,
                environment = TerminalEnvironment.UBUNTU,
                linuxRootfsPath = rootfs.absolutePath,
            )
        }
        assertEquals(
            "Android boot-image tooling failed inside Ubuntu: " + result.output.takeLast(8_000),
            0,
            result.exitCode,
        )
        assertTrue(
            "Android boot-image round trip did not complete: " + result.output,
            result.output.contains("CNAI_ANDROID_BOOT_IMAGE_TOOLS_OK"),
        )
        Log.i(TAG, "Ubuntu mkbootimg, unpackbootimg and mkbootfs instrumentation passed")
    }

    @Test
    fun test02_debianDownloadExtractionToolsAndShell() {
        selectProotDistribution(LinuxDistribution.DEBIAN)
        val installer = DebianEnvironmentInstaller(context)
        val downloadedBytes = AtomicInteger(0)
        val installResult = runBlocking(Dispatchers.IO) {
            installer.installBase { progress ->
                if (progress.stage == DebianInstallStage.DOWNLOADING) {
                    downloadedBytes.set(progress.downloadedBytes.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                }
            }
        }
        assertTrue("Debian rootfs download did not transfer bytes", downloadedBytes.get() > 0)
        assertTrue("Debian base install failed: $installResult", installResult is DebianInstallResult.BaseInstalled ||
            installResult is DebianInstallResult.AlreadyReady)

        val toolsResult = runBlocking(Dispatchers.IO) { installer.installTools() }
        assertTrue("Debian agent-tools installation failed: $toolsResult", toolsResult is DebianInstallResult.ToolsInstalled ||
            toolsResult is DebianInstallResult.AlreadyReady)
        assertEquals("Debian tools marker was not committed", DebianEnvironmentState.READY, installer.status().state)

        assertDistributionShell(
            distribution = LinuxDistribution.DEBIAN,
            marker = "CNAI_DEBIAN_TOOLS_OK",
        )
    }

    @Test
    fun test03_alpineDownloadExtractionToolsAndShell() {
        selectProotDistribution(LinuxDistribution.ALPINE)
        val installer = AlpineEnvironmentInstaller(context)
        val downloadedBytes = AtomicInteger(0)
        val installResult = runBlocking(Dispatchers.IO) {
            installer.installBase { progress ->
                if (progress.stage == AlpineInstallStage.DOWNLOADING) {
                    downloadedBytes.set(progress.downloadedBytes.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                }
            }
        }
        assertTrue("Alpine rootfs download did not transfer bytes", downloadedBytes.get() > 0)
        assertTrue("Alpine base install failed: $installResult", installResult is AlpineInstallResult.BaseInstalled ||
            installResult is AlpineInstallResult.AlreadyReady)

        val toolsResult = runBlocking(Dispatchers.IO) { installer.installTools() }
        assertTrue("Alpine agent-tools installation failed: $toolsResult", toolsResult is AlpineInstallResult.ToolsInstalled ||
            toolsResult is AlpineInstallResult.AlreadyReady)
        val rootfs = AlpineEnvironmentPaths.rootfsDir(context)
        assertTrue("Alpine common-tools marker was not committed", AlpineEnvironmentPaths.commonToolsReady(rootfs.absolutePath))

        assertDistributionShell(
            distribution = LinuxDistribution.ALPINE,
            marker = "CNAI_ALPINE_TOOLS_OK",
        )
    }

    @Test
    fun test04_agentCatalogExposesTerminalFilesBrowserAndWebTools() {
        val catalog = AgentToolCatalog.build(
            terminalTools = true,
            browserTools = true,
            deviceDirectTools = false,
            deviceSensitiveReadTools = false,
            deviceSensitiveActionTools = false,
            skillGitHubDiscovery = true,
            skillGitHubInstall = true,
            memoryTools = false,
            capabilities = AgentToolCapabilities(rootAvailable = false),
            disabledTools = emptySet(),
        )
        val names = (0 until catalog.length()).mapNotNull { index ->
            catalog.optJSONObject(index)?.optJSONObject("function")?.optString("name")
                ?.takeIf(String::isNotBlank)
        }.toSet()
        val expected = setOf(
            "terminal", "terminal_job", "terminal_daemon",
            "read_file", "write_file", "edit_file", "stat_file",
            "list_directory", "glob_files", "grep_files",
            "browser_use", "web_search", "fetch_url",
        )
        val missing = expected - names
        assertTrue(
            "CNAI did not expose its complete Linux/filesystem/browser/web tool set: missing=$missing available=$names",
            missing.isEmpty(),
        )
        val terminalFunction = (0 until catalog.length())
            .mapNotNull { index -> catalog.optJSONObject(index)?.optJSONObject("function") }
            .first { it.optString("name") == "terminal" }
        val actions = terminalFunction.optJSONObject("parameters")
            ?.optJSONObject("properties")
            ?.optJSONObject("action")
            ?.optJSONArray("enum")
        val interactiveActions = (0 until (actions?.length() ?: 0)).mapNotNull { actions?.optString(it) }.toSet()
        val requiredInteractiveActions = setOf(
            "interactive_open",
            "interactive_read",
            "interactive_write",
            "interactive_resize",
            "interactive_close",
        )
        assertTrue(
            "AI terminal tool is missing interactive PTY actions: \${requiredInteractiveActions - interactiveActions}",
            interactiveActions.containsAll(requiredInteractiveActions),
        )
        Log.i(TAG, "CNAI model tool catalog passed, including interactive PTY actions: \${requiredInteractiveActions.sorted()}")
    }

    @Test
    fun test05_nvidiaContextCapabilitiesAndLinuxToolExecutionOnAllDistributions() {
        val apiKey = InstrumentationRegistry.getArguments().getString("nvidiaApiKey").orEmpty().trim()
        assumeTrue("CNAI_NVIDIA_KEY is not available to this workflow run; skipping the live NVIDIA test.", apiKey.isNotBlank())

        val discoveredIds = fetchNvidiaModelIds(apiKey)
        assertFalse("NVIDIA /v1/models returned an empty model list", discoveredIds.isEmpty())
        val chatCandidateIds = discoveredIds
            .filter(::isLikelyNvidiaChatModel)
            .sortedWith(
                compareByDescending<String> { nvidiaChatModelScore(it) }
                    .thenBy { it },
            )
        assertTrue(
            "NVIDIA /v1/models returned no chat-capable model candidates. Available IDs: ${discoveredIds.joinToString()}",
            chatCandidateIds.isNotEmpty(),
        )
        Log.i(
            TAG,
            "NVIDIA returned ${discoveredIds.size} models; prioritised chat candidates: ${chatCandidateIds.joinToString()}",
        )
        val glm53FlashId = discoveredIds.firstOrNull { it.equals("z-ai/glm-5.3-flash", ignoreCase = true) }
        val prioritizedModelIds = buildList {
            glm53FlashId?.let(::add)
            chatCandidateIds.forEach { if (it !in this) add(it) }
        }.take(MAX_NVIDIA_MODELS_TO_PROBE)
        val models = prioritizedModelIds.mapIndexed { index, modelId ->
            Model(
                id = "nvidia-redroid-e2e-$index",
                modelId = modelId,
                displayName = modelId,
                source = ModelSource.CATALOG,
            )
        }
        val provider = OpenAiCompatibleProviderSetting(
            id = "nvidia-redroid-e2e",
            name = "NVIDIA Redroid E2E",
            baseUrl = NVIDIA_BASE_URL,
            sourceType = ProviderSourceTypes.NVIDIA,
            apiKey = apiKey,
            models = models,
        )
        Log.i(TAG, "NVIDIA /v1/models returned ${discoveredIds.size} model IDs; probing ${models.size} representative models")

        // Resolve NVIDIA hosted context separately from upstream architecture limits.
        // Never report an upstream maximum as the actual deployed endpoint limit.
        val metadataCandidates = models
            .filter { NvidiaModelCapabilityDiscovery.buildPageUrl(it.modelId) != null }
            .take(MAX_NVIDIA_METADATA_MODELS)
        val metadataResults = runBlocking(Dispatchers.IO) {
            coroutineScope {
                metadataCandidates.map { model ->
                    async(Dispatchers.IO) {
                        model.modelId to runCatching { NvidiaModelCapabilityDiscovery.discover(model.modelId) }
                    }
                }.awaitAll()
            }
        }
        var hostedContextCount = 0
        var upstreamContextCount = 0
        val metadataErrors = mutableListOf<String>()
        for ((modelId, result) in metadataResults) {
            val metadata = result.getOrNull()
            if (metadata == null) {
                result.exceptionOrNull()?.let { failure ->
                    metadataErrors += "$modelId: ${failure.javaClass.simpleName}: ${failure.message.orEmpty().take(120)}"
                }
                continue
            }
            val hosted = metadata.contextWindow
            val upstream = metadata.upstreamContextWindow
            if (hosted != null) hostedContextCount++
            if (upstream != null) upstreamContextCount++
            Log.i(
                TAG,
                "NVIDIA context model=$modelId hosted=${hosted ?: "unknown"} " +
                    "upstream=${upstream ?: "unknown"} source=${metadata.contextSource ?: "unpublished"}",
            )
        }
        assertTrue(
            "NVIDIA capability discovery did not find a hosted or upstream context limit. Errors=${metadataErrors.joinToString()}",
            hostedContextCount + upstreamContextCount > 0,
        )

        // Probe a bounded sample concurrently. A model returning false or unknown is a
        // legitimate capability result, not a Linux runtime failure.
        data class ProbeResult(val model: Model, val supportsTools: Boolean?, val error: String? = null)
        val probeSemaphore = Semaphore(PROBE_CONCURRENCY)
        val probes = runBlocking(Dispatchers.IO) {
            coroutineScope {
                models.map { model ->
                    async(Dispatchers.IO) {
                        probeSemaphore.withPermit {
                            runCatching {
                                NvidiaModelCapabilityProbe.probeToolCallingOnlyDetailed(provider, model)
                            }.fold(
                                onSuccess = {
                                    ProbeResult(
                                        model = model,
                                        supportsTools = it.supportsTools,
                                        error = it.diagnostic.take(320),
                                    )
                                },
                                onFailure = { failure ->
                                    ProbeResult(
                                        model = model,
                                        supportsTools = null,
                                        error = "${failure.javaClass.simpleName}: ${failure.message.orEmpty().take(240)}",
                                    )
                                },
                            )
                        }
                    }
                }.awaitAll()
            }
        }
        val toolCapable = probes.filter { it.supportsTools == true }
        toolCapable.forEach { Log.i(TAG, "NVIDIA function calling confirmed model=${it.model.modelId} detail=${it.error.orEmpty()}") }
        val unsupported = probes.filter { it.supportsTools == false }
        val unknown = probes.filter { it.supportsTools == null }
        Log.i(
            TAG,
            "NVIDIA probe summary: tool-capable=${toolCapable.size}, unsupported=${unsupported.size}, " +
                "unknown=${unknown.size}, metadata-hosted-context=$hostedContextCount, " +
                "metadata-upstream-context=$upstreamContextCount",
        )
        unsupported.forEach {
            Log.i(TAG, "NVIDIA model=${it.model.modelId} function_calling=unsupported detail=${it.error.orEmpty()}")
        }
        unknown.forEach {
            Log.w(TAG, "NVIDIA model=${it.model.modelId} function_calling=unverified detail=${it.error.orEmpty()}")
        }
        assertTrue(
            "No sampled NVIDIA chat model confirmed OpenAI-compatible function calling. Probe results=" +
                probes.joinToString { "${it.model.modelId}=${it.supportsTools ?: "unknown"} [${it.error.orEmpty()}]" },
            toolCapable.isNotEmpty(),
        )

        // Use one confirmed tool-capable NVIDIA model through CNAI's production chat loop
        // against each installed PRoot distribution. Verify the actual guest binaries, not
        // only the returned tool-call JSON.
        Log.i(
            TAG,
            "NVIDIA streaming function-call candidates: " +
                toolCapable.joinToString { it.model.modelId },
        )

        fun nvidiaTerminalConfig(model: Model): AgentModelClient.ModelConfig {
            val normalizedId = model.modelId.lowercase()
            // NVIDIA documents this request-level control for Nemotron 3.5 Lightning
            // and Qwen4. Both default to hidden reasoning, which can consume the entire
            // tool-call completion budget before a function call is emitted.
            val supportsThinkingToggle = normalizedId in setOf(
                "nvidia/nemotron-3.5-lightning-30b-a3b",
                "qwen/qwen4-35b-a3b",
            )
            val reasoningRequestFormat = if (supportsThinkingToggle) {
                NvidiaModelCapabilityDiscovery.NVIDIA_CHAT_TEMPLATE_THINKING
            } else {
                model.reasoningRequestFormat
            }
            val disableThinking = supportsThinkingToggle
            val extraBody = if (normalizedId == "nvidia/nemotron-3.5-lightning-30b-a3b") {
                // NVIDIA recommends force_nonempty_content for coding-agent tool turns.
                JSONObject().put(
                    "chat_template_kwargs",
                    JSONObject().put("force_nonempty_content", true),
                ).toString()
            } else {
                ""
            }
            return AgentModelClient.ModelConfig(
                providerId = provider.id,
                providerName = provider.name,
                providerType = ProviderTypes.OPENAI_COMPATIBLE,
                providerSourceType = ProviderSourceTypes.NVIDIA,
                baseUrl = provider.baseUrl,
                apiKey = provider.apiKey,
                model = model.modelId,
                modelDisplayName = model.displayName,
                supportsToolCalling = true,
                // NVIDIA's API documents up to 32K for Nemotron 3.5 Lightning. Thinking
                // is disabled for these tool-first E2E calls so useful function output gets
                // the completion budget, rather than a hidden reasoning trace.
                maxOutputTokens = 8_192,
                reasoningRequestFormat = reasoningRequestFormat,
                reasoningCapabilities = if (disableThinking) {
                    ModelReasoningCapabilities(defaultEnabled = true, canDisable = true)
                } else {
                    model.effectiveReasoningCapabilities
                },
                reasoningEffort = if (disableThinking) ReasoningEffort.OFF else ReasoningEffort.DEFAULT,
                thinkingEnabled = !disableThinking,
                extraBodyJson = extraBody,
                systemPrompt = "You are an Android/Linux development assistant. Use available tools when asked.",
                terminalTools = true,
                browserTools = false,
                deviceDirectTools = false,
                deviceSensitiveReadTools = false,
                deviceSensitiveActionTools = false,
                autoCompactionEnabled = false,
                subagentTools = false,
            )
        }

        // Prefer general chat models for the multi-turn tool round-trip. Reasoning-only
        // variants can spend the whole completion budget on hidden reasoning after the
        // terminal result, even though a one-shot function-call probe succeeds.
        val productionToolCandidates = toolCapable.map { it.model }.filterNot { model ->
            val id = model.modelId.lowercase()
            "reasoning" in id || "thinking" in id || "super-vl" in id
        }
        Log.i(
            TAG,
            "NVIDIA production tool candidates: " +
                productionToolCandidates.joinToString { it.modelId },
        )
        assertTrue(
            "NVIDIA confirmed function calling but returned no general chat model for the live tool round-trip: " +
                toolCapable.joinToString { it.model.modelId },
            productionToolCandidates.isNotEmpty(),
        )

        val preflightFailures = mutableListOf<String>()
        val demoModel = productionToolCandidates.asSequence().firstNotNullOfOrNull { candidate ->
            val preflightCalls = AtomicInteger(0)
            val invalidPreflightCall = AtomicReference<String?>(null)
            val preflightMarker = "CNAI_NVIDIA_STREAM_TOOL_PREFLIGHT_OK"
            val preflightExecutor = AgentModelClient.ToolExecutor { call ->
                val arguments = if (call.name == "terminal") {
                    runCatching { JSONObject(call.argumentsJson.ifBlank { "{}" }) }.getOrNull()
                } else {
                    null
                }
                val action = arguments?.optString("action").orEmpty().ifBlank { "exec" }
                val environment = arguments?.optString("environment").orEmpty()
                val command = arguments?.optString("command").orEmpty()
                val valid = call.name == "terminal" &&
                    arguments != null &&
                    action == "exec" &&
                    environment == "linux" &&
                    command.contains(preflightMarker)
                if (valid) {
                    preflightCalls.incrementAndGet()
                    AgentModelClient.ToolResult(
                        JSONObject()
                            .put("ok", true)
                            .put("exit_code", 0)
                            .put("environment", "linux")
                            .put("stdout", preflightMarker)
                            .toString(),
                    )
                } else {
                    val detail = "name=${call.name}, arguments=${call.argumentsJson.take(300)}"
                    invalidPreflightCall.compareAndSet(null, detail)
                    AgentModelClient.ToolResult(
                        JSONObject()
                            .put("ok", false)
                            .put("error", "Preflight requires terminal action=exec, environment=linux, and the exact marker.")
                            .toString(),
                    )
                }
            }
            val attempt = runCatching {
                AgentModelClient.complete(
                    config = nvidiaTerminalConfig(candidate),
                    prompt = "Call terminal exactly once with action=exec, environment=linux, and " +
                        "command=printf '$preflightMarker'. After the tool result is returned, reply only OK.",
                    toolExecutor = preflightExecutor,
                    capabilitiesProvider = { AgentToolCapabilities(rootAvailable = false) },
                    toolFilter = ::terminalOnly,
                    // Live NVIDIA tool-call models can spend a few rounds reasoning before their first function call.
                    // Six gives them room to invoke the required terminal tool and return a final confirmation.
                    maxRounds = 6,
                )
            }
            if (attempt.isSuccess && preflightCalls.get() > 0 && invalidPreflightCall.get() == null) {
                Log.i(TAG, "NVIDIA production streaming tool preflight passed model=${candidate.modelId}")
                candidate
            } else {
                val response = attempt.getOrNull()
                val failure = attempt.exceptionOrNull()
                val detail = when {
                    failure != null ->
                        "${failure.javaClass.simpleName}: ${failure.message.orEmpty().take(240)}"
                    else ->
                        "no valid terminal call; invalid=${invalidPreflightCall.get().orEmpty()}; " +
                            "content=${response?.content.orEmpty().take(180)}; " +
                            "stop=${response?.stopReason.orEmpty()}; " +
                            "transcript=${response?.transcript?.takeLast(3)?.joinToString { message ->
                                "role=${message.role}, text=${message.content.take(100)}, " +
                                    "toolCalls=${message.toolCallsJson.take(180)}"
                            }.orEmpty()}"
                }
                preflightFailures += "${candidate.modelId}: $detail"
                Log.w(TAG, "NVIDIA production streaming tool preflight failed model=${candidate.modelId}: $detail")
                null
            }
        }
        assertNotNull(
            "No NVIDIA model completed a real CNAI streaming terminal-tool invocation. " +
                "Preflight failures=${preflightFailures.joinToString(" | ")}",
            demoModel,
        )
        val selectedDemoModel = requireNotNull(demoModel)

        val distributions = listOf(
            LinuxDistribution.UBUNTU,
            LinuxDistribution.DEBIAN,
            LinuxDistribution.ALPINE,
        )
        for (distribution in distributions) {
            selectProotDistribution(distribution)
            val toolInvocations = AtomicInteger(0)
            val successfulToolCalls = AtomicInteger(0)
            val lastExitCode = AtomicReference<Int?>(null)
            val lastOutput = AtomicReference("")
            val rejected = AtomicReference<String?>(null)
            val marker = "CNAI_${distribution.wireName.uppercase()}_AI_TOOL_OK"

            val executor = AgentModelClient.ToolExecutor { call ->
                toolInvocations.incrementAndGet()
                if (call.name != "terminal") {
                    rejected.set("Unexpected function name: ${call.name}")
                    AgentModelClient.ToolResult(JSONObject().put("ok", false).put("error", "Unexpected tool").toString())
                } else {
                    // Mirror the production AgentLoop dispatch path: models may put a recognized
                    // Linux environment alias in session_id, which must be normalized before validation.
                    val normalizedArgumentsJson = TerminalToolArgumentNormalizer.normalizeArguments(
                        call.name,
                        call.argumentsJson,
                    )
                    val arguments = runCatching {
                        JSONObject(normalizedArgumentsJson.ifBlank { "{}" })
                    }.getOrNull()
                    if (arguments == null) {
                        rejected.set(
                            "Terminal arguments were not valid JSON: raw=${call.argumentsJson.take(300)}",
                        )
                        AgentModelClient.ToolResult(JSONObject().put("ok", false).put("error", "Invalid arguments").toString())
                    } else {
                        val action = arguments.optString("action").ifBlank { "exec" }
                        val environment = arguments.optString("environment")
                        val command = arguments.optString("command")
                        if (action != "exec" || environment != "linux" || !command.contains(marker)) {
                            rejected.set(
                                "Model did not request the expected Linux terminal action: " +
                                    "raw=${call.argumentsJson.take(300)}, normalized=${normalizedArgumentsJson.take(300)}",
                            )
                            AgentModelClient.ToolResult(
                                JSONObject().put("ok", false)
                                    .put("error", "Use action=exec, environment=linux, and include the requested marker.")
                                    .toString(),
                            )
                        } else {
                            successfulToolCalls.incrementAndGet()
                            rejected.set(null)
                            val rootfs = rootfsFor(distribution)
                            val result = runBlocking(Dispatchers.IO) {
                                InstallerShellRunner.run(
                                    command = command,
                                    timeoutSeconds = 90,
                                    environment = distribution.terminalEnvironment,
                                    linuxRootfsPath = rootfs.absolutePath,
                                )
                            }
                            lastExitCode.set(result.exitCode)
                            lastOutput.set(result.output)
                            AgentModelClient.ToolResult(
                                JSONObject()
                                    .put("ok", result.exitCode == 0)
                                    .put("exit_code", result.exitCode)
                                    .put("environment", distribution.wireName)
                                    .put("stdout", result.output)
                                    .toString(),
                            )
                        }
                    }
                }
            }
            val config = nvidiaTerminalConfig(selectedDemoModel)
            val requiredBinaries = buildList {
                addAll(
                    listOf(
                        "sh", "bash", "tar", "grep", "git", "curl", "jq", "ssh", "scp",
                        "find", "file", "sed", "gawk", "ps", "gzip", "unzip", "xz", "zip",
                    ),
                )
                // Ubuntu's pinned desktop rootfs does not install the OpenSSL CLI;
                // Debian and Alpine do, and their dedicated shell E2E checks verify it.
                if (distribution != LinuxDistribution.UBUNTU) add("openssl")
            }
            // A compact loop avoids forcing the model to emit a long repeated command string.
            // The command still verifies every required binary and fails on the first missing tool.
            val binaryList = requiredBinaries.joinToString(" ")
            val verificationCommand =
                "printf '%s\\n' '$marker'; for tool in $binaryList; do " +
                    "if command -v \"\$tool\" >/dev/null 2>&1; then " +
                    "printf 'TOOL_OK:%s\\n' \"\$tool\"; " +
                    "else printf 'TOOL_MISSING:%s\\n' \"\$tool\"; exit 127; fi; done"
            val prompt =
                "Call terminal once with action=exec, environment=linux, and command exactly: " +
                    "$verificationCommand. After the command result, reply only DONE. Do not call another tool."
            Log.i(TAG, "NVIDIA live tool E2E starting model=${selectedDemoModel.modelId} linux=${distribution.wireName} thinking=${config.effectiveReasoningEffort} maxOutput=${config.maxOutputTokens}")
            val delegateProvider = ProviderClientFactory.getClient(config)
            // NVIDIA's preliminary probe confirms the model supports function calls, but
            // auto-selection may still answer in plain text for a long verification prompt.
            // Require the named terminal function only until the guest command is executed;
            // subsequent AgentLoop rounds use the provider's normal automatic selection.
            val liveProvider = object : AgentProviderClient {
                override val id: String = delegateProvider.id
                override val capabilities = delegateProvider.capabilities

                override fun complete(
                    request: ProviderRequest,
                    runController: AgentRunController,
                    onEvent: (ProviderEvent) -> Unit,
                ): ProviderResponse {
                    val forceInitialTerminal = toolInvocations.get() == 0 &&
                        request.purpose == ProviderRequestPurpose.CHAT &&
                        request.effectiveTools.any { it.name == "terminal" }
                    if (!forceInitialTerminal) {
                        return delegateProvider.complete(request, runController, onEvent)
                    }
                    val extraBody = runCatching {
                        JSONObject(request.config.extraBodyJson.ifBlank { "{}" })
                    }.getOrElse { JSONObject() }
                    extraBody.put(
                        "tool_choice",
                        JSONObject()
                            .put("type", "function")
                            .put("function", JSONObject().put("name", "terminal")),
                    )
                    Log.i(TAG, "NVIDIA E2E requiring named terminal call for initial live round model=${config.model}")
                    return delegateProvider.complete(
                        request.copy(config = request.config.copy(extraBodyJson = extraBody.toString())),
                        runController,
                        onEvent,
                    )
                }
            }
            val response = try {
                AgentModelClient.complete(
                    config = config,
                    prompt = prompt,
                    toolExecutor = executor,
                    provider = liveProvider,
                    capabilitiesProvider = { AgentToolCapabilities(rootAvailable = false) },
                    toolFilter = ::terminalOnly,
                    // Give live models room to reason, emit the terminal call, and confirm its result.
                    maxRounds = 6,
                )
            } catch (failure: Throwable) {
                throw AssertionError(
                    "${distribution.wireName}: NVIDIA agent loop failed after terminalInvocations=${toolInvocations.get()}, " +
                        "exitCode=${lastExitCode.get()}, output=${lastOutput.get().take(1_000)}",
                    failure,
                )
            }
            assertTrue("${distribution.wireName}: NVIDIA returned an empty chat response", response.content.isNotBlank())
            assertTrue(
                "${distribution.wireName}: NVIDIA did not invoke terminal; response=${response.content.take(500)}, " +
                    "stop=${response.stopReason}, rejected=${rejected.get().orEmpty()}, " +
                    "terminalInvocations=${toolInvocations.get()}, transcript=" +
                    response.transcript.takeLast(3).joinToString { message ->
                        "text=${message.content.take(120)}, tools=${message.toolCallsJson.take(240)}"
                    },
                toolInvocations.get() > 0,
            )
            assertTrue(
                "${distribution.wireName}: terminal was called but its arguments were invalid: ${rejected.get()}",
                successfulToolCalls.get() > 0 && rejected.get() == null,
            )
            assertEquals("${distribution.wireName}: terminal command failed: ${lastOutput.get()}", 0, lastExitCode.get())
            assertTrue("${distribution.wireName}: terminal marker missing: ${lastOutput.get()}", lastOutput.get().contains(marker))
            assertTrue("${distribution.wireName}: model/tool argument rejected: ${rejected.get()}", rejected.get() == null)
            val missing = requiredBinaries.filterNot { lastOutput.get().contains("TOOL_OK:$it") }
            assertTrue("${distribution.wireName}: guest Linux tools missing: $missing; output=${lastOutput.get()}", missing.isEmpty())
            Log.i(
                TAG,
                "NVIDIA live tool E2E passed model=${demoModel.modelId} linux=${distribution.wireName} " +
                    "calls=${successfulToolCalls.get()} invocations=${toolInvocations.get()} " +
                        "binaries=${requiredBinaries.size} hosted-context=discovered",
            )
        }
        Log.i(
            TAG,
            "NVIDIA live E2E passed: ${probes.size} sampled models, ${toolCapable.size} function-call capable, " +
                "Linux distributions=${distributions.joinToString { it.wireName }}",
        )
    }

    @Test
    fun test06_aiTerminalSupportsGitHubDeviceAuthThroughPersistentPty() {
        selectProotDistribution(LinuxDistribution.UBUNTU)
        val rootfs = UbuntuEnvironmentPaths.rootfsDir(context)
        val fakeGhScript = listOf(
            "#!/bin/sh",
            "if [ \"\$1\" != auth ] || [ \"\$2\" != login ]; then exit 64; fi",
            "if [ ! -t 0 ]; then echo CNAI_GH_NOT_A_TTY; exit 65; fi",
            "printf '%s\\n' 'CNAI_GH_DEVICE_URL=https://github.com/login/device'",
            "printf '%s\\n' 'CNAI_GH_DEVICE_CODE=ABCD-EFGH'",
            "printf '%s\\n' 'CNAI_GH_WAITING_FOR_APPROVAL'",
            "IFS= read -r approval",
            "if [ \"\$approval\" != approved ]; then exit 66; fi",
            "printf '%s\\n' 'CNAI_GH_AUTH_SUCCESS'",
        ).joinToString("\n")
        val installFakeGh = (
            "mkdir -p /workspace/.cnai-gh-e2e/bin && " +
                "cat > /workspace/.cnai-gh-e2e/bin/gh <<'CNAI_GH_E2E'\n" +
                fakeGhScript + "\nCNAI_GH_E2E\n" +
                "chmod 0755 /workspace/.cnai-gh-e2e/bin/gh"
        )
        val installed = runBlocking(Dispatchers.IO) {
            InstallerShellRunner.run(
                command = installFakeGh,
                timeoutSeconds = 45,
                environment = TerminalEnvironment.UBUNTU,
                linuxRootfsPath = rootfs.absolutePath,
            )
        }
        assertEquals("Unable to prepare the isolated fake gh CLI: " + installed.output, 0, installed.exitCode)

        val console = TerminalSessionHost.get(context).console
        var terminal = RootShellTerminalController(
            logger = AndroidAgentLogger,
            rootAvailable = { false },
            executionContext = TerminalExecutionContext(
                linuxEnvironment = TerminalEnvironment.UBUNTU,
                linuxRootfsPath = rootfs.absolutePath,
            ),
            interactiveTerminalProvider = { console },
        )
        var sessionId: String? = null
        try {
            val opened = JSONObject(
                terminal.executeTool(
                    "terminal",
                    JSONObject()
                        .put("action", "interactive_open")
                        .put("environment", "linux")
                        .put("cwd", "/workspace")
                        .put("cols", 100)
                        .put("rows", 32),
                ),
            )
            assertTrue("AI terminal could not open its interactive PTY: " + opened, opened.optBoolean("ok"))
            val openedSessionId = opened.optString("session_id")
            sessionId = openedSessionId
            assertTrue("interactive_open did not return a pty_ session id: " + opened, openedSessionId.startsWith("pty_"))
            assertTrue("PTY was not registered with the visible CNAI Terminal UI", opened.optBoolean("visible_in_cnai_terminal"))

            val pathSet = JSONObject(
                terminal.executeTool(
                    "terminal",
                    JSONObject()
                        .put("action", "interactive_write")
                        .put("session_id", openedSessionId)
                        .put("input", "export PATH=/workspace/.cnai-gh-e2e/bin:\$PATH\n"),
                ),
            )
            assertTrue("Could not write PATH into the live PTY: " + pathSet, pathSet.optBoolean("ok"))
            val commandSent = JSONObject(
                terminal.executeTool(
                    "terminal",
                    JSONObject()
                        .put("action", "interactive_write")
                        .put("session_id", openedSessionId)
                        .put("input", "gh auth login\n"),
                ),
            )
            assertTrue("Could not send gh auth login into the live PTY: " + commandSent, commandSent.optBoolean("ok"))

            // Simulate the AgentLocalTools instance being disposed after a model turn. The
            // app-scoped ConsoleStore PTY must remain available to the next turn.
            terminal.close()
            terminal = RootShellTerminalController(
                logger = AndroidAgentLogger,
                rootAvailable = { false },
                executionContext = TerminalExecutionContext(
                    linuxEnvironment = TerminalEnvironment.UBUNTU,
                    linuxRootfsPath = rootfs.absolutePath,
                ),
                interactiveTerminalProvider = { console },
            )
            val resized = JSONObject(
                terminal.executeTool(
                    "terminal",
                    JSONObject()
                        .put("action", "interactive_resize")
                        .put("session_id", openedSessionId)
                        .put("cols", 92)
                        .put("rows", 28),
                ),
            )
            assertTrue("The PTY did not survive a new AI tool controller or resize: " + resized, resized.optBoolean("ok"))

            val prompt = awaitInteractiveOutput(terminal, openedSessionId, "CNAI_GH_WAITING_FOR_APPROVAL")
            assertTrue("The fake gh CLI did not expose the browser URL: " + prompt, prompt.optString("output").contains("https://github.com/login/device"))
            assertTrue("The interactive tool did not redact a GitHub device code: " + prompt, prompt.optBoolean("redacted_sensitive_data"))
            assertTrue("The model-facing PTY output leaked the GitHub device code", !prompt.optString("output").contains("ABCD-EFGH"))

            var visibleText = ""
            val visibleDeadline = System.currentTimeMillis() + 10_000L
            while (System.currentTimeMillis() < visibleDeadline) {
                visibleText = console.uiState.value.frame.lines.joinToString("\n") { line ->
                    line.cells.joinToString("") { cell -> cell.text }
                }
                if (visibleText.contains("ABCD-EFGH")) break
                SystemClock.sleep(100)
            }
            assertTrue(
                "The user's live CNAI Terminal screen must retain the real device code while tool output redacts it. Screen=" + visibleText,
                visibleText.contains("ABCD-EFGH"),
            )

            val approvalSent = JSONObject(
                terminal.executeTool(
                    "terminal",
                    JSONObject()
                        .put("action", "interactive_write")
                        .put("session_id", openedSessionId)
                        .put("input", "approved\n"),
                ),
            )
            assertTrue("The PTY rejected the user's approval input: " + approvalSent, approvalSent.optBoolean("ok"))
            val completed = awaitInteractiveOutput(terminal, openedSessionId, "CNAI_GH_AUTH_SUCCESS")
            assertTrue("Fake gh auth login did not finish after interactive input: " + completed, completed.optString("output").contains("CNAI_GH_AUTH_SUCCESS"))
            Log.i(TAG, "INTERACTIVE_GH_E2E=PASSED pty=" + openedSessionId + " prompt_code_redacted=true ui_code_visible=true")
        } finally {
            sessionId?.let { id ->
                runCatching {
                    terminal.executeTool("terminal", JSONObject().put("action", "interactive_close").put("session_id", id))
                }
            }
            terminal.close()
        }
    }

    @Test
    fun test07_terminalRecoversStaleSessionAndStopsRepeatedFailureLoops() {
        val previousRun = RootShellTerminalController(logger = AndroidAgentLogger, rootAvailable = { false })
        val currentRun = RootShellTerminalController(logger = AndroidAgentLogger, rootAvailable = { false })
        try {
            val opened = JSONObject(previousRun.executeTool(
                "terminal",
                JSONObject().put("action", "open").put("command", "")
                    .put("environment", "android").put("identity", "user"),
            ))
            assertTrue(opened.toString(), opened.optBoolean("ok"))
            val oldSession = opened.getString("session_id")

            val missing = JSONObject(currentRun.executeTool(
                "terminal", JSONObject().put("action", "exec").put("environment", "android"),
            ))
            assertFalse(missing.toString(), missing.optBoolean("ok"))
            assertEquals("COMMAND_REQUIRED", missing.optString("code"))

            val recovered = JSONObject(currentRun.executeTool(
                "terminal",
                JSONObject().put("action", "exec")
                    .put("command", "printf CNAI_STALE_SESSION_RECOVERY_OK")
                    .put("session_id", oldSession)
                    .put("environment", "android").put("identity", "user"),
            ))
            assertTrue(recovered.toString(), recovered.optBoolean("ok"))
            assertEquals("CNAI_STALE_SESSION_RECOVERY_OK", recovered.optString("stdout"))
            assertTrue(recovered.optBoolean("stale_session_id_ignored"))
            assertEquals("one_shot", recovered.optString("session_recovery"))

            val guard = TerminalToolFailureGuard()
            fun call(id: String) = AgentModelClient.ToolCall(
                id = id, name = "terminal",
                argumentsJson = JSONObject().put("action", "exec").put("session_id", id).toString(),
            )
            fun failureResult(code: String) = AgentModelClient.ToolResult(
                content = JSONObject().put("ok", false).put("code", code).toString(),
            )
            assertFalse(guard.record(call("term_one"), failureResult("SESSION_NOT_FOUND")))
            assertTrue(guard.record(call("term_two"), failureResult("SESSION_ID_REQUIRED")))
            assertTrue(guard.isBlocked)
            Log.i(TAG, "TERMINAL_STALE_SESSION_AND_LOOP_GUARD=PASSED")
        } finally {
            previousRun.closeAll()
            currentRun.closeAll()
        }
    }

    @Test
    fun test08_glm53FlashUsesDocumentedReasoningAndExecutesUbuntuTerminal() {
        val apiKey = InstrumentationRegistry.getArguments().getString("nvidiaApiKey").orEmpty().trim()
        assumeTrue("NVIDIA API key is unavailable; skipping live GLM test.", apiKey.isNotBlank())
        val listedModelId = fetchNvidiaModelIds(apiKey).firstOrNull {
            it.equals("z-ai/glm-5.3-flash", ignoreCase = true)
        }
        assumeTrue("z-ai/glm-5.3-flash is not listed for this NVIDIA account.", listedModelId != null)
        selectProotDistribution(LinuxDistribution.UBUNTU)
        val glmId = requireNotNull(listedModelId)
        val caps = ModelReasoningCapabilities(
            supportedEfforts = listOf(ReasoningEffort.LOW, ReasoningEffort.HIGH, ReasoningEffort.MAX),
            defaultEffort = ReasoningEffort.MAX,
            defaultEnabled = true,
            mandatory = true,
        )
        val model = Model(
            id = "nvidia-glm53-flash-live-e2e",
            modelId = glmId,
            displayName = glmId,
            toolCall = true,
            reasoning = true,
            reasoningCapabilities = caps,
            reasoningRequestFormat = Model.NVIDIA_GLM53_FLASH_REASONING_REQUEST_FORMAT,
            source = ModelSource.CATALOG,
        )
        val provider = OpenAiCompatibleProviderSetting(
            id = "nvidia-glm53-flash-live-e2e",
            name = "NVIDIA GLM-5.3-Flash E2E",
            baseUrl = NVIDIA_BASE_URL,
            sourceType = ProviderSourceTypes.NVIDIA,
            apiKey = apiKey,
            models = listOf(model),
        )
        val choice = JSONObject().put("type", "function")
            .put("function", JSONObject().put("name", "terminal"))
        val config = AgentModelClient.ModelConfig(
            providerId = provider.id,
            providerName = provider.name,
            providerType = ProviderTypes.OPENAI_COMPATIBLE,
            providerSourceType = ProviderSourceTypes.NVIDIA,
            baseUrl = provider.baseUrl,
            apiKey = apiKey,
            model = glmId,
            modelDisplayName = glmId,
            supportsToolCalling = true,
            maxOutputTokens = 8_192,
            reasoningRequestFormat = Model.NVIDIA_GLM53_FLASH_REASONING_REQUEST_FORMAT,
            reasoningCapabilities = caps,
            reasoningEffort = ReasoningEffort.MAX,
            thinkingEnabled = true,
            extraBodyJson = JSONObject().put("tool_choice", choice).toString(),
            systemPrompt = "You are a Linux development assistant. Use terminal when asked.",
            terminalTools = true,
            browserTools = false,
            deviceDirectTools = false,
            deviceSensitiveReadTools = false,
            deviceSensitiveActionTools = false,
            autoCompactionEnabled = false,
            subagentTools = false,
        )
        val marker = "CNAI_GLM53_FLASH_TERMINAL_TOOL_OK"
        val calls = AtomicInteger(0)
        val accepted = AtomicInteger(0)
        val rejectedCall = AtomicReference<String?>(null)
        val exitCode = AtomicReference<Int?>(null)
        val output = AtomicReference("")
        val rootfs = rootfsFor(LinuxDistribution.UBUNTU)
        val response = try {
            AgentModelClient.complete(
                config = config,
                prompt = "Call terminal exactly once with action=exec, environment=linux and command `git --version >/dev/null 2>&1 && printf '$marker'`. Do not supply session_id. Then reply only OK.",
                toolExecutor = AgentModelClient.ToolExecutor { call ->
                    calls.incrementAndGet()
                    val normalizedArguments = TerminalToolArgumentNormalizer.normalizeArguments(call.name, call.argumentsJson)
                    val args = runCatching { JSONObject(normalizedArguments.ifBlank { "{}" }) }.getOrNull()
                    val command = args?.optString("command").orEmpty()
                    val suppliedSessionId = args?.optString("session_id").orEmpty().trim()
                    // Match RootShellTerminalController: a stale term_... ID is ignored for one-shot exec.
                    val sessionIsRecoverable = suppliedSessionId.isBlank() || suppliedSessionId.startsWith("term_")
                    val valid = call.name == "terminal" && args != null &&
                        args.optString("action").ifBlank { "exec" } == "exec" &&
                        args.optString("environment") == "linux" && sessionIsRecoverable && command.contains(marker)
                    if (!valid) {
                        rejectedCall.compareAndSet(
                            null,
                            "name=${call.name}, arguments=${call.argumentsJson.take(500)}",
                        )
                        AgentModelClient.ToolResult(
                            JSONObject().put("ok", false)
                                .put("code", if (command.isBlank()) "COMMAND_REQUIRED" else "INVALID_TOOL_ARGUMENTS")
                                .put("message", "GLM terminal call must include a non-empty command and environment=linux.")
                                .toString(),
                        )
                    } else {
                        accepted.incrementAndGet()
                        val shell = runBlocking(Dispatchers.IO) {
                            InstallerShellRunner.run(
                                command = command,
                                timeoutSeconds = 60,
                                environment = LinuxDistribution.UBUNTU.terminalEnvironment,
                                linuxRootfsPath = rootfs.absolutePath,
                            )
                        }
                        exitCode.set(shell.exitCode)
                        output.set(shell.output)
                        AgentModelClient.ToolResult(
                            JSONObject().put("ok", shell.exitCode == 0)
                                .put("code", if (shell.exitCode == 0) "OK" else "COMMAND_FAILED")
                                .put("exit_code", shell.exitCode)
                                .put("stdout", shell.output.take(4_000))
                                                                .toString(),
                        )
                    }
                },
                capabilitiesProvider = { AgentToolCapabilities(rootAvailable = false) },
                toolFilter = ::terminalOnly,
                maxRounds = 6,
            )
        } catch (failure: Throwable) {
            val providerFailure = generateSequence(failure as Throwable?) { it.cause }
                .filterIsInstance<AgentModelFailure>()
                .firstOrNull()
            if (providerFailure?.code == "NVIDIA_FUNCTION_NOT_AVAILABLE_FOR_ACCOUNT") {
                Log.w(TAG, "GLM53_FLASH_TOOL_E2E=ACCOUNT_FUNCTION_UNAVAILABLE")
                assumeTrue("The NVIDIA account lists GLM-5.3-Flash but has no hosted chat-function entitlement.", false)
            }
            throw AssertionError(
                "GLM-5.3-Flash live request failed: " +
                    generateSequence(failure as Throwable?) { it.cause }.mapNotNull { it.message }.joinToString(" | "),
                failure,
            )
        }
        assertTrue("GLM did not invoke terminal; response=${response.content.take(300)}", calls.get() > 0)
        assertTrue(
            "GLM emitted no valid terminal command; last rejected call=${rejectedCall.get().orEmpty()}",
            accepted.get() > 0,
        )
        assertEquals("GLM terminal execution failed: ${output.get()}", 0, exitCode.get())
        assertTrue(output.get(), output.get().contains(marker))
        Log.i(TAG, "GLM53_FLASH_TOOL_E2E=PASSED reasoning=clear_thinking+max")
    }

    private fun awaitInteractiveOutput(
        terminal: RootShellTerminalController,
        sessionId: String,
        marker: String,
    ): JSONObject {
        val deadline = System.currentTimeMillis() + 15_000L
        var last = JSONObject()
        while (System.currentTimeMillis() < deadline) {
            last = JSONObject(
                terminal.executeTool(
                    "terminal",
                    JSONObject()
                        .put("action", "interactive_read")
                        .put("session_id", sessionId)
                        .put("max_chars", 12_000),
                ),
            )
            if (last.optBoolean("ok") && last.optString("output").contains(marker)) return last
            Thread.sleep(100)
        }
        throw AssertionError("Interactive PTY did not reach " + marker + "; last output=" + last.toString().take(1_500))
    }

    private fun isLikelyNvidiaChatModel(modelId: String): Boolean {
        val id = modelId.lowercase()
        val nonChatMarkers = listOf(
            "embed", "embedding", "rerank", "ranker", "detector", "classifier",
            "calibration", "gliner", "reward", "guard", "safety", "moderation",
        )
        if (nonChatMarkers.any(id::contains)) return false
        val chatMarkers = listOf(
            "gpt-oss", "instruct", "chat", "nemotron", "llama", "qwen", "deepseek",
            "mistral", "mixtral", "kimi", "minimax", "gemma", "starcoder", "glm",
        )
        return chatMarkers.any(id::contains)
    }

    private fun nvidiaChatModelScore(modelId: String): Int {
        val id = modelId.lowercase()
        return when {
            "glm-5.3-flash" in id -> 145
            "gpt-oss" in id -> 130
            "nemotron" in id -> 125
            "llama" in id && "instruct" in id -> 120
            "llama" in id || "qwen" in id || "deepseek" in id -> 110
            "instruct" in id || "chat" in id -> 105
            "mistral" in id || "mixtral" in id -> 90
            "kimi" in id || "minimax" in id -> 80
            "gemma" in id -> 70
            "starcoder" in id -> 60
            else -> 0
        }
    }

    private fun assertDistributionShell(distribution: LinuxDistribution, marker: String) {
        val rootfs = rootfsFor(distribution)
        val result = runBlocking(Dispatchers.IO) {
            InstallerShellRunner.run(
                command = "set -eu; printf '%s\\n' $marker; " +
                    "command -v sh; command -v bash; command -v tar; command -v grep; command -v git; " +
                    "command -v curl; command -v jq; command -v ssh; command -v scp; command -v find; " +
                    "command -v file; command -v sed; command -v gawk; command -v ps; command -v gzip; " +
                    "command -v unzip; command -v xz; command -v zip; command -v openssl",
                timeoutSeconds = 60,
                environment = distribution.terminalEnvironment,
                linuxRootfsPath = rootfs.absolutePath,
            )
        }
        assertEquals("${distribution.wireName} command launch failed: ${result.output}", 0, result.exitCode)
        assertTrue("${distribution.wireName} shell did not return its marker", result.output.contains(marker))
    }

    private fun selectProotDistribution(distribution: LinuxDistribution) {
        runBlocking(Dispatchers.IO) {
            LinuxEnvironmentSettingsRepository.selectBackend(distribution, LinuxExecutionBackend.PROOT)
            LinuxEnvironmentSettingsRepository.select(distribution)
        }
    }

    private fun rootfsFor(distribution: LinuxDistribution) = when (distribution) {
        LinuxDistribution.UBUNTU -> UbuntuEnvironmentPaths.rootfsDir(context)
        else -> LinuxEnvironmentPaths.rootfsDir(context, distribution, LinuxExecutionBackend.PROOT)
    }

    private fun terminalOnly(allTools: JSONArray): JSONArray = JSONArray().also { filtered ->
        for (index in 0 until allTools.length()) {
            val tool = allTools.optJSONObject(index) ?: continue
            if (tool.optJSONObject("function")?.optString("name") == "terminal") {
                filtered.put(tool)
            }
        }
    }

    private fun fetchNvidiaModelIds(apiKey: String): List<String> {
        val client = OkHttpClient.Builder()
            .callTimeout(45, TimeUnit.SECONDS)
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .build()
        val request = Request.Builder()
            .url("$NVIDIA_BASE_URL/models")
            .header("Authorization", "Bearer $apiKey")
            .header("Accept", "application/json")
            .get()
            .build()
        val response = client.newCall(request).execute()
        val responseCode = response.code
        val responseSuccessful = response.isSuccessful
        val body = response.use { it.body.string() }
        assertTrue("NVIDIA /v1/models returned HTTP $responseCode", responseSuccessful)
        val entries = JSONObject(body).optJSONArray("data")
        assertNotNull("NVIDIA /v1/models did not contain a data array", entries)
        return (0 until requireNotNull(entries).length())
            .mapNotNull { index -> entries.optJSONObject(index)?.optString("id")?.trim() }
            .filter(String::isNotBlank)
            .distinct()
            .sorted()
    }

    companion object {
        private const val TAG = "CNAI_AndroidE2E"
        private const val NVIDIA_BASE_URL = "https://integrate.api.nvidia.com/v1"
        private const val TOOL_MARKER = "CNAI_NVIDIA_LINUX_TOOL_OK"
        private const val MAX_NVIDIA_MODELS_TO_PROBE = 10
        private const val MAX_NVIDIA_METADATA_MODELS = 3
        private const val PROBE_CONCURRENCY = 4

        private lateinit var context: Context
        private var previousDownloadApprovalRequired: Boolean = true

        @JvmStatic
        @BeforeClass
        fun prepareAppAndLinuxStorage() {
            context = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
            runBlocking(Dispatchers.IO) {
                previousDownloadApprovalRequired = SettingsDataStore.settings().requireDownloadApproval
                SettingsDataStore.updateSettings { it.copy(requireDownloadApproval = false) }
            }
            UbuntuDesktopSessionManager.stop()
            UbuntuEnvironmentPaths.rootfsDir(context).deleteRecursively()
            LinuxEnvironmentPaths.rootfsDir(context, LinuxDistribution.DEBIAN, LinuxExecutionBackend.PROOT)
                .deleteRecursively()
            LinuxEnvironmentPaths.rootfsDir(context, LinuxDistribution.ALPINE, LinuxExecutionBackend.PROOT)
                .deleteRecursively()
            com.cndrih.cnai.agent.terminal.TerminalRuntime.initialize(context)
            runBlocking(Dispatchers.IO) {
                LinuxEnvironmentSettingsRepository.initialize(context)
                LinuxEnvironmentSettingsRepository.selectBackend(LinuxDistribution.UBUNTU, LinuxExecutionBackend.PROOT)
                LinuxEnvironmentSettingsRepository.selectBackend(LinuxDistribution.DEBIAN, LinuxExecutionBackend.PROOT)
                LinuxEnvironmentSettingsRepository.selectBackend(LinuxDistribution.ALPINE, LinuxExecutionBackend.PROOT)
            }
        }

        @JvmStatic
        @AfterClass
        fun cleanLinuxStorage() {
            cleanup("Restore download approval setting") {
                runBlocking(Dispatchers.IO) {
                    SettingsDataStore.updateSettings { it.copy(requireDownloadApproval = previousDownloadApprovalRequired) }
                }
            }
            cleanup("Stop Ubuntu desktop") { UbuntuDesktopSessionManager.stop() }
            cleanup("Remove Ubuntu rootfs") { UbuntuEnvironmentPaths.rootfsDir(context).deleteRecursively() }
            cleanup("Remove Debian rootfs") {
                LinuxEnvironmentPaths.rootfsDir(context, LinuxDistribution.DEBIAN, LinuxExecutionBackend.PROOT)
                    .deleteRecursively()
            }
            cleanup("Remove Alpine rootfs") {
                LinuxEnvironmentPaths.rootfsDir(context, LinuxDistribution.ALPINE, LinuxExecutionBackend.PROOT)
                    .deleteRecursively()
            }
        }

        private inline fun cleanup(label: String, action: () -> Unit) {
            try {
                action()
            } catch (failure: Throwable) {
                Log.w(TAG, "Unable to complete test cleanup: $label", failure)
            }
        }
    }
}
