package com.cndrih.cnai.agent.tool.device

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Debug
import android.os.Process
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import org.json.JSONArray
import org.json.JSONObject

/**
 * Bounded Android memory diagnostics for CNAI-owned processes.
 *
 * Android deliberately restricts cross-app process visibility. This class never reads another
 * package's procfs files, dumps another app's heap, or writes into another process.
 */
internal class AndroidMemoryDiagnostics(context: Context) {
    private val appContext = context.applicationContext
    private val activityManager =
        appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    private val logFile = File(appContext.filesDir, "diagnostics/android-memory.jsonl")
    private val lock = Any()

    fun execute(args: JSONObject): JSONObject =
        when (args.optString("action", "inspect")) {
            "inspect" -> inspect()
            "processes" -> processes()
            "inspect_process" -> inspectProcess(args.optInt("process_id", Process.myPid()))
            "inject_context" -> injectContext()
            "log" -> recordSnapshot()
            "history" -> history(args.optInt("max_records", DEFAULT_HISTORY_RECORDS))
            "clear" -> clearHistory()
            else -> error("INVALID_ARGUMENT", "Unsupported Android memory action")
        }

    private fun inspect(): JSONObject {
        val system = ActivityManager.MemoryInfo().also(activityManager::getMemoryInfo)
        val runtime = Runtime.getRuntime()
        val ownMemory = Debug.MemoryInfo()
        try {
            Debug.getMemoryInfo(ownMemory)
        } catch (failure: Exception) {
            Log.w(TAG, "Unable to read CNAI process memory details", failure)
        }
        val processName = appContext.applicationInfo.processName
            .takeIf { it.isNotBlank() } ?: appContext.packageName

        return JSONObject()
            .put("ok", true)
            .put("scope", "CNAI current Android process only")
            .put("package_name", appContext.packageName)
            .put("process_name", processName)
            .put("pid", Process.myPid())
            .put("uid", Process.myUid())
            .put("is_64_bit", Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && Process.is64Bit())
            .put("uptime_ms", SystemClock.elapsedRealtime())
            .put("system_memory", JSONObject()
                .put("total_bytes", system.totalMem)
                .put("available_bytes", system.availMem)
                .put("threshold_bytes", system.threshold)
                .put("low_memory", system.lowMemory))
            .put("java_heap", JSONObject()
                .put("used_bytes", (runtime.totalMemory() - runtime.freeMemory()).coerceAtLeast(0L))
                .put("allocated_bytes", runtime.totalMemory())
                .put("free_bytes", runtime.freeMemory())
                .put("max_bytes", runtime.maxMemory()))
            .put("native_heap", JSONObject()
                .put("allocated_bytes", Debug.getNativeHeapAllocatedSize())
                .put("size_bytes", Debug.getNativeHeapSize())
                .put("free_bytes", Debug.getNativeHeapFreeSize()))
            .put("process_memory", memoryInfoJson(ownMemory))
            .put("proc_status", readOwnProcStatus())
            .put("cross_process_access", false)
    }

    @Suppress("DEPRECATION")
    private fun visibleOwnedProcesses(): List<ActivityManager.RunningAppProcessInfo> {
        val packageName = appContext.packageName
        val visible = activityManager.runningAppProcesses.orEmpty()
            .filter { process ->
                process.uid == Process.myUid() &&
                    (process.processName == packageName || process.processName.startsWith(packageName + ":"))
            }
            .distinctBy { it.pid }
            .toMutableList()

        val ownPid = Process.myPid()
        if (visible.none { it.pid == ownPid }) {
            visible += ActivityManager.RunningAppProcessInfo().apply {
                pid = ownPid
                uid = Process.myUid()
                processName = appContext.applicationInfo.processName
                    .takeIf { it.isNotBlank() } ?: packageName
                importance = ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
            }
        }
        return visible
    }

    @Suppress("DEPRECATION")
    private fun processes(): JSONObject {
        val visible = visibleOwnedProcesses()
        val pids = visible.map { it.pid }.toIntArray()
        val memory = runCatching {
            activityManager.getProcessMemoryInfo(pids)?.toList().orEmpty()
        }.getOrDefault(emptyList())
        val entries = JSONArray()
        visible.forEachIndexed { index, process ->
            val item = JSONObject()
                .put("pid", process.pid)
                .put("uid", process.uid)
                .put("process_name", process.processName)
                .put("importance", process.importance)
            memory.getOrNull(index)?.let { item.put("memory", memoryInfoJson(it)) }
            entries.put(item)
        }
        return JSONObject()
            .put("ok", true)
            .put("scope", "CNAI package processes only; Android may hide auxiliary processes")
            .put("package_name", appContext.packageName)
            .put("process_count", entries.length())
            .put("processes", entries)
            .put("cross_process_access", false)
    }

    @Suppress("DEPRECATION")
    private fun inspectProcess(requestedPid: Int): JSONObject {
        val process = visibleOwnedProcesses().firstOrNull { it.pid == requestedPid }
            ?: return error(
                "PROCESS_SCOPE_RESTRICTED",
                "Only PIDs belonging to the CNAI package can be inspected.",
            )
        if (requestedPid == Process.myPid()) {
            return inspect().put("inspection", "own_process")
        }
        val memory = runCatching {
            activityManager.getProcessMemoryInfo(intArrayOf(requestedPid)).firstOrNull()
        }.getOrNull()
        return JSONObject()
            .put("ok", true)
            .put("scope", "CNAI package process only")
            .put("inspection", "app_owned_process")
            .put("package_name", appContext.packageName)
            .put("process_name", process.processName)
            .put("pid", process.pid)
            .put("uid", process.uid)
            .put("memory", memory?.let(::memoryInfoJson) ?: JSONObject.NULL)
            .put("procfs_details", "Only the current process may be inspected through /proc/self.")
            .put("cross_process_access", false)
    }

    private fun injectContext(): JSONObject {
        val report = inspect()
        val system = report.getJSONObject("system_memory")
        val javaHeap = report.getJSONObject("java_heap")
        val nativeHeap = report.getJSONObject("native_heap")
        val processMemory = report.getJSONObject("process_memory")
        val summary = buildString {
            append("Android memory snapshot for CNAI only. ")
            append("System available ").append(system.optLong("available_bytes"))
                .append(" of ").append(system.optLong("total_bytes")).append(" bytes. ")
            append("CNAI PID ").append(report.optInt("pid"))
                .append(", PSS ").append(processMemory.optInt("total_pss_kb")).append(" kB. ")
            append("Java heap used ").append(javaHeap.optLong("used_bytes"))
                .append(" of ").append(javaHeap.optLong("max_bytes")).append(" bytes. ")
            append("Native heap allocated ").append(nativeHeap.optLong("allocated_bytes")).append(" bytes. ")
            append("This summary is returned as tool context; it does not inject into another process.")
        }
        return JSONObject()
            .put("ok", true)
            .put("injected_context", summary)
            .put("report", report)
    }

    private fun recordSnapshot(): JSONObject {
        val snapshot = inspect().put("recorded_at_ms", System.currentTimeMillis())
        val line = (snapshot.toString() + "\n").toByteArray(Charsets.UTF_8)
        synchronized(lock) {
            val parent = logFile.parentFile
            if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.isDirectory) {
                return error("MEMORY_LOG_UNAVAILABLE", "Could not create CNAI's private diagnostics directory.")
            }
            if (logFile.exists() && logFile.length() + line.size > MAX_LOG_BYTES) {
                val retained = runCatching {
                    logFile.readLines(Charsets.UTF_8).takeLast(RETAINED_LOG_RECORDS)
                }.getOrDefault(emptyList())
                runCatching {
                    logFile.writeText(
                        retained.joinToString("\n", postfix = if (retained.isEmpty()) "" else "\n"),
                        Charsets.UTF_8,
                    )
                }.getOrElse {
                    return error("MEMORY_LOG_WRITE_FAILED", "Could not rotate CNAI's bounded memory log.")
                }
            }
            return runCatching {
                FileOutputStream(logFile, true).use { it.write(line) }
                JSONObject()
                    .put("ok", true)
                    .put("recorded_at_ms", snapshot.optLong("recorded_at_ms"))
                    .put("log_file", "app-private/diagnostics/android-memory.jsonl")
                    .put("log_bytes", logFile.length())
                    .put("snapshot", snapshot)
            }.getOrElse {
                error("MEMORY_LOG_WRITE_FAILED", it.message ?: "Could not append the memory snapshot.")
            }
        }
    }

    private fun history(requestedLimit: Int): JSONObject = synchronized(lock) {
        if (!logFile.isFile) {
            return@synchronized JSONObject()
                .put("ok", true)
                .put("log_file", "app-private/diagnostics/android-memory.jsonl")
                .put("count", 0)
                .put("records", JSONArray())
        }
        val limit = requestedLimit.coerceIn(1, MAX_HISTORY_RECORDS)
        val lines = runCatching {
            logFile.readLines(Charsets.UTF_8).takeLast(limit)
        }.getOrElse {
            return@synchronized error("MEMORY_LOG_READ_FAILED", it.message ?: "Could not read the memory log.")
        }
        val records = JSONArray()
        lines.forEach { line ->
            runCatching { JSONObject(line) }.getOrNull()?.let(records::put)
        }
        JSONObject()
            .put("ok", true)
            .put("log_file", "app-private/diagnostics/android-memory.jsonl")
            .put("count", records.length())
            .put("records", records)
    }

    private fun clearHistory(): JSONObject = synchronized(lock) {
        if (logFile.exists() && !logFile.delete()) {
            return@synchronized error("MEMORY_LOG_CLEAR_FAILED", "Could not delete CNAI's private memory log.")
        }
        JSONObject()
            .put("ok", true)
            .put("cleared", true)
            .put("log_file", "app-private/diagnostics/android-memory.jsonl")
    }

    private fun memoryInfoJson(info: Debug.MemoryInfo): JSONObject =
        JSONObject()
            .put("total_pss_kb", info.totalPss)
            .put("dalvik_pss_kb", info.dalvikPss)
            .put("native_pss_kb", info.nativePss)
            .put("other_pss_kb", info.otherPss)
            .put("private_dirty_kb", info.totalPrivateDirty)
            .put("shared_dirty_kb", info.totalSharedDirty)
            .put("private_clean_kb", info.totalPrivateClean)
            .put("shared_clean_kb", info.totalSharedClean)
            .put("swappable_pss_kb", info.totalSwappablePss)

    private fun readOwnProcStatus(): JSONObject {
        val allowed = setOf(
            "Name", "State", "Threads", "VmPeak", "VmSize", "VmHWM", "VmRSS",
            "RssAnon", "RssFile", "RssShmem", "VmData", "VmStk", "VmSwap",
        )
        val result = JSONObject()
        try {
            File("/proc/self/status").useLines { lines ->
                lines.forEach { line ->
                    val key = line.substringBefore(':')
                    if (key in allowed) result.put(key, line.substringAfter(':').trim())
                }
            }
        } catch (failure: Exception) {
            Log.w(TAG, "Unable to read CNAI's own /proc/self/status", failure)
        }
        return result
    }

    private fun error(code: String, message: String) =
        JSONObject().put("ok", false).put("code", code).put("message", message)

    companion object {
        private const val TAG = "AndroidMemoryDiagnostics"
        private const val DEFAULT_HISTORY_RECORDS = 20
        private const val MAX_HISTORY_RECORDS = 100
        private const val MAX_LOG_BYTES = 512 * 1024L
        private const val RETAINED_LOG_RECORDS = 80
    }
}
