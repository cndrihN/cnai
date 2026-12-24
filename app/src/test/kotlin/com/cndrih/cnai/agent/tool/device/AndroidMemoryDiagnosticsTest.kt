package com.cndrih.cnai.agent.tool.device

import android.os.Process
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AndroidMemoryDiagnosticsTest {
    @Test
    fun inspectionReportsOnlyTheCurrentCNAIProcessAndItsMemory() {
        val context = RuntimeEnvironment.getApplication()
        val result = AndroidMemoryDiagnostics(context).execute(JSONObject().put("action", "inspect"))

        assertTrue(result.optBoolean("ok"))
        assertEquals(context.packageName, result.getString("package_name"))
        assertEquals(Process.myPid(), result.getInt("pid"))
        assertTrue(result.has("system_memory"))
        assertTrue(result.has("java_heap"))
        assertTrue(result.has("native_heap"))
        assertTrue(result.has("process_memory"))
        assertFalse(result.optBoolean("cross_process_access"))
    }

    @Test
    fun processListingContainsOnlyProcessesOwnedByCNAI() {
        val context = RuntimeEnvironment.getApplication()
        val result = AndroidMemoryDiagnostics(context).execute(JSONObject().put("action", "processes"))
        val processes = result.getJSONArray("processes")

        assertTrue(result.optBoolean("ok"))
        assertTrue(processes.length() >= 1)
        for (index in 0 until processes.length()) {
            val name = processes.getJSONObject(index).getString("process_name")
            assertTrue(name == context.packageName || name.startsWith(context.packageName + ":"))
        }
    }

    @Test
    fun arbitraryProcessIdsAreRejected() {
        val result = AndroidMemoryDiagnostics(RuntimeEnvironment.getApplication())
            .execute(JSONObject().put("action", "inspect_process").put("process_id", Process.myPid() + 10_000))

        assertFalse(result.optBoolean("ok"))
        assertEquals("PROCESS_SCOPE_RESTRICTED", result.getString("code"))
    }

    @Test
    fun memoryContextCanBeInjectedIntoTheCurrentToolTurn() {
        val result = AndroidMemoryDiagnostics(RuntimeEnvironment.getApplication())
            .execute(JSONObject().put("action", "inject_context"))

        assertTrue(result.optBoolean("ok"))
        assertTrue(result.getString("injected_context").contains("Android memory snapshot for CNAI"))
        assertTrue(result.has("report"))
    }

    @Test
    fun memorySnapshotsCanBeLoggedReadAndCleared() {
        val diagnostics = AndroidMemoryDiagnostics(RuntimeEnvironment.getApplication())
        diagnostics.execute(JSONObject().put("action", "clear"))

        repeat(3) { diagnostics.execute(JSONObject().put("action", "log")) }
        val history = diagnostics.execute(JSONObject().put("action", "history").put("max_records", 2))
        assertTrue(history.optBoolean("ok"))
        assertEquals(2, history.getJSONArray("records").length())

        val cleared = diagnostics.execute(JSONObject().put("action", "clear"))
        assertTrue(cleared.optBoolean("cleared"))
        assertEquals(0, diagnostics.execute(JSONObject().put("action", "history")).getInt("count"))
    }
}
