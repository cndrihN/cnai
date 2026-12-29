package com.cndrih.cnai.agent.terminal.linux

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.cndrih.cnai.data.datastore.SettingsDataStore
import com.cndrih.cnai.agent.tool.ToolExecutionDecision
import org.json.JSONObject
import com.cndrih.cnai.ui.MainActivity
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DownloadApprovalDialogE2ETest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    @Test
    fun enabledPolicyShowsDialogAndApproveAllowsRequest() {
        val previous = setApprovalRequired(true)
        try {
            launchMainActivity()
            val device = UiDevice.getInstance(instrumentation)
            val result = CompletableFuture.supplyAsync {
                runBlocking {
                    DownloadApprovalCoordinator.requestApproval(
                        source = "Instrumentation test",
                        environment = "Ubuntu ARM64",
                        operation = "apt-get install curl",
                    )
                }
            }
            val approve = device.wait(Until.findObject(By.text("Approve & continue")), 20_000L)
            assertNotNull("Approval dialog did not appear", approve)
            approve!!.click()
            assertTrue("Approval did not release the download", result.get(10, TimeUnit.SECONDS))
            assertTrue("Approval request was not cleared", awaitNoPendingRequest())
        } finally {
            DownloadApprovalCoordinator.pending.value?.let {
                DownloadApprovalCoordinator.respond(it.id, approved = false)
            }
            setApprovalRequired(previous)
        }
    }

    @Test
    fun longOperationKeepsActionsVisibleAndOutsideTapDoesNotDismiss() {
        val previous = setApprovalRequired(true)
        try {
            launchMainActivity()
            val device = UiDevice.getInstance(instrumentation)
            val operation = buildString {
                repeat(80) { index ->
                    append("line-")
                    append(index.toString().padStart(2, '0'))
                    append(": python3 -c 'print(")
                    append("approval-scroll-preview-")
                    append(index)
                    append(")'\\n")
                }
            }
            val result = CompletableFuture.supplyAsync {
                runBlocking {
                    DownloadApprovalCoordinator.requestApproval(
                        source = "terminal",
                        environment = "linux",
                        operation = operation,
                    )
                }
            }

            val approve = device.wait(Until.findObject(By.text("Approve & continue")), 20_000L)
            assertNotNull("Approve button must remain visible for long operations", approve)
            assertNotNull(
                "Disapprove button must remain visible for long operations",
                device.findObject(By.text("Disapprove")),
            )

            // A tap in the dimmed area must not resolve or dismiss a security approval request.
            device.click(1, device.displayHeight / 2)
            Thread.sleep(350L)
            assertFalse("Outside tap must not resolve the pending request", result.isDone)
            assertNotNull(
                "Approval prompt must remain visible after an outside tap",
                device.findObject(By.text("Approve & continue")),
            )

            // Scroll the operation preview; the fixed action row must remain available.
            val centerX = device.displayWidth / 2
            device.swipe(
                centerX,
                (device.displayHeight * 0.62f).toInt(),
                centerX,
                (device.displayHeight * 0.38f).toInt(),
                12,
            )
            assertNotNull(
                "Approve button must remain available after scrolling the operation",
                device.findObject(By.text("Approve & continue")),
            )
            assertNotNull(
                "Disapprove button must remain available after scrolling the operation",
                device.findObject(By.text("Disapprove")),
            )

            device.findObject(By.text("Approve & continue"))!!.click()
            assertTrue("Explicit approval did not release the request", result.get(10, TimeUnit.SECONDS))
        } finally {
            DownloadApprovalCoordinator.pending.value?.let {
                DownloadApprovalCoordinator.respond(it.id, approved = false)
            }
            setApprovalRequired(previous)
        }
    }

    @Test
    fun mcpDownloadToolUsesTheSameApprovalDialog() {
        val previous = setApprovalRequired(true)
        try {
            launchMainActivity()
            val device = UiDevice.getInstance(instrumentation)
            val result = CompletableFuture.supplyAsync {
                LinuxDownloadConsentGate("ubuntu").evaluate(
                    "mcp_vendor_download_file",
                    JSONObject().put("url", "https://example.invalid/tool.zip"),
                )
            }
            val approve = device.wait(Until.findObject(By.text("Approve & continue")), 20_000L)
            assertNotNull("MCP download did not show the global approval dialog", approve)
            approve!!.click()
            assertTrue(
                "Approved MCP download was not released",
                result.get(10, TimeUnit.SECONDS) == ToolExecutionDecision.Allow,
            )
        } finally {
            DownloadApprovalCoordinator.pending.value?.let {
                DownloadApprovalCoordinator.respond(it.id, approved = false)
            }
            setApprovalRequired(previous)
        }
    }

    @Test
    fun disapproveButtonCancelsRequest() {
        val previous = setApprovalRequired(true)
        try {
            launchMainActivity()
            val device = UiDevice.getInstance(instrumentation)
            val result = CompletableFuture.supplyAsync {
                runBlocking {
                    DownloadApprovalCoordinator.requestApproval(
                        source = "Instrumentation test",
                        environment = "Debian ARM64",
                        operation = "apt-get install nmap",
                    )
                }
            }
            val deny = device.wait(Until.findObject(By.text("Disapprove")), 20_000L)
            assertNotNull("Disapprove button did not appear", deny)
            deny!!.click()
            assertFalse("A denied request must not proceed", result.get(10, TimeUnit.SECONDS))
        } finally {
            DownloadApprovalCoordinator.pending.value?.let {
                DownloadApprovalCoordinator.respond(it.id, approved = false)
            }
            setApprovalRequired(previous)
        }
    }

    @Test
    fun disablingPolicyWhileDialogIsPendingAutoApprovesAndClearsIt() {
        val previous = setApprovalRequired(true)
        try {
            launchMainActivity()
            val device = UiDevice.getInstance(instrumentation)
            val result = CompletableFuture.supplyAsync {
                runBlocking {
                    DownloadApprovalCoordinator.requestApproval(
                        source = "Instrumentation test",
                        environment = "Ubuntu ARM64",
                        operation = "apt-get install jq",
                    )
                }
            }
            val deny = device.wait(Until.findObject(By.text("Disapprove")), 20_000L)
            assertNotNull("Approval dialog did not appear before policy was disabled", deny)
            setApprovalRequired(false)
            assertTrue(
                "Disabling the global switch should release the pending request",
                result.get(10, TimeUnit.SECONDS),
            )
            assertTrue("Pending dialog was not cleared after policy disable", awaitNoPendingRequest())
        } finally {
            DownloadApprovalCoordinator.pending.value?.let {
                DownloadApprovalCoordinator.respond(it.id, approved = false)
            }
            setApprovalRequired(previous)
        }
    }

    @Test
    fun disabledPolicyAutoApprovesWithoutDialog() {
        val previous = setApprovalRequired(false)
        try {
            launchMainActivity()
            val result = runBlocking {
                DownloadApprovalCoordinator.requestApproval(
                    source = "Instrumentation test",
                    environment = "Ubuntu ARM64",
                    operation = "curl -fL https://example.invalid/tool.tar.gz",
                )
            }
            assertTrue("Disabled policy must auto-approve", result)
            assertTrue(
                "Disabled policy must not leave an approval dialog pending",
                DownloadApprovalCoordinator.pending.value == null,
            )
        } finally {
            setApprovalRequired(previous)
        }
    }

    private fun setApprovalRequired(value: Boolean): Boolean = runBlocking {
        val previous = SettingsDataStore.settings().requireDownloadApproval
        SettingsDataStore.updateSettings { it.copy(requireDownloadApproval = value) }
        previous
    }

    private fun launchMainActivity() {
        context.startActivity(
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        )
        Thread.sleep(800L)
    }

    private fun awaitNoPendingRequest(): Boolean {
        val deadline = System.currentTimeMillis() + 5_000L
        while (System.currentTimeMillis() < deadline) {
            if (DownloadApprovalCoordinator.pending.value == null) return true
            Thread.sleep(50L)
        }
        return false
    }
}
