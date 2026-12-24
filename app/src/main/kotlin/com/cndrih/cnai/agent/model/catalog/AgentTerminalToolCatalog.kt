package com.cndrih.cnai.agent.model.catalog

import org.json.JSONArray
import org.json.JSONObject

internal object AgentTerminalToolCatalog {
    val names = setOf("terminal", "terminal_job", "terminal_daemon")

    fun appendTo(tools: JSONArray) {
        tools.put(
            AgentToolSchema.function(
                name = "terminal",
                description = "Execute shell commands in the selected environment. Default to action=exec for one-shot work; combine related read-only checks into one command. Set environment=linux for development, GitHub, network protocols and /workspace; Android is only for host commands. The execution context lists commands verified in the selected Linux rootfs; use only those installed commands and check command -v when needed. " +
                    "Network clients include SSH/SCP/SFTP (ssh, scp, sftp), FTP/FTPS (ftp, lftp), SMB/CIFS (smbclient, smbget, mount.cifs), Telnet, NFS utilities, DNS/IP diagnostics, curl/wget, netcat, socat, nmap, mtr, iperf3, tcpdump and traceroute when present. PRoot may not permit kernel mounts or packet capture; use smbclient/lftp/ssh clients when mount/capture privileges are unavailable. Only access systems the user is authorized to use. Never put passwords, tokens or private keys in command arguments or output. " +
                    "For GitHub use gh (repos, clone, issues, pull requests, checks/runs, releases and gh api) alongside git; first check gh auth status and do not assume the CLI is authenticated. For development, use git status/diff/log before edits; Python with python3/venv/pip; Node.js with node/npm; OpenJDK 21 with java/javac; Gradle 9.9.4 (prefer a project's ./gradlew wrapper); and standalone Kotlin 2.4.21 CLI (kotlinc, kotlin, kapt, kotlinc-js) on the ARM64 JVM. The embedded Android SDK provides sdkmanager, aapt/aapt2, aidl, zipalign, apksigner and d8. Use ANDROID_HOME=/opt/android-sdk only when the Linux context reports the SDK ready. File processing includes file/find/rg, jq/yq, XMLStarlet, PDF text/info/rendering (pdftotext/pdfinfo/pdftoppm), qpdf/Ghostscript, 7-Zip, tar/zip, gzip/bzip2/xz/zstd/lz4/brotli/pigz, cpio, dos2unix, rename and xxd when present. Select the matching parser/converter for the file format; inspect size/type first and avoid dumping binary data into the conversation. apktool is for APK inspection/decompilation in this environment; do not assume it can rebuild every APK. " +
                    "The Ubuntu PRoot launcher automatically exports Android SDK variables when the SDK is present. Do not open a persistent shell just to inspect tools or run independent commands; use action=open only when state must persist. Reuse only the session_id returned by a successful open and close it when finished. If open fails, use one-shot exec and diagnose instead of repeating it. Use terminal_job for long-running commands and terminal_daemon for services. Prefer file tools for known file reads, writes and searches.",
                parameters = parameters(
                    commandProperties()
                        .put("action", action("exec", "open", "close", "check_root")
                            .put("description", "默认 exec 执行命令；open 创建持久 Shell；close 关闭会话；check_root 用固定的 su -c 'id -u' 检测并更新 Root 授权，不需要 command，可能显示系统授权请求。"))
                        .put("session_id", text("open 返回的会话 ID。exec 沿用会话的目录、环境和身份；切换目录请在会话中执行 cd。")),
                ),
            ),
        )
        tools.put(
            AgentToolSchema.function(
                name = "terminal_job",
                description = "启动可在本次回复结束后继续运行的后台命令。start 立即返回 job_id，完成或失败时发送系统通知；返回的 completion_notifications_enabled 表示当前通知是否可用。" +
                    "list 查看任务，read 查看当前状态和日志，wait 在需要结果时等待，stop 终止任务。" +
                    "日志保存为文件，read 返回 output_path；预览截断时可用 read_file 分页读取完整日志。" +
                    "后台命令使用独立 Shell；不继承 terminal 会话。启动后可继续其他工作或回复用户，不必轮询等待。",
                parameters = parameters(
                    executionProperties()
                        .put("action", action("start", "list", "read", "wait", "stop"))
                        .put("command", text("start 要执行的完整命令。"))
                        .put("description", text("可选的简短任务说明，用于列表和完成通知。"))
                        .put("timeout_ms", integer("start 的命令运行上限，默认 600000 毫秒；0 表示不设超时。"))
                        .put("job_id", text("start 或 list 返回的任务 ID；read、wait、stop 使用。"))
                        .put("active_only", bool("list 是否只返回运行中的任务，默认 true。"))
                        .put("max_bytes", integer("read 返回的日志尾部字节数，默认 16000，最多 65536；完整日志保存在 output_path。"))
                        .put("wait_ms", integer("wait 最长等待毫秒数，默认 30000，最多 60000；等待超时不会停止命令。")),
                    "action",
                ),
            ),
        )
        tools.put(
            AgentToolSchema.function(
                name = "terminal_daemon",
                description = "管理需要跨 Agent 运行保留的后台服务，例如 Web 服务。start 启动并返回 task_id，" +
                    "list 查看任务，logs 读取日志，stop 停止任务。服务不会随当前运行结束自动回收，" +
                    "但仍可能因进程退出、系统回收、权限变化或设备重启而终止。",
                parameters = parameters(
                    executionProperties()
                        .put("action", action("start", "list", "logs", "stop"))
                        .put("command", text("start 要执行的命令，使用实际环境支持的 Shell 语法。"))
                        .put("task_id", text("start 或 list 返回的任务 ID；logs、stop 使用。")),
                    "action",
                ),
            ),
        )
    }

    private fun executionProperties(): JSONObject = JSONObject()
        .put("environment", text("执行环境（默认 android；linux 表示在应用当前选中的发行版中运行，可为 Ubuntu、Debian 或 Alpine）。")
            .put("enum", JSONArray(listOf("android", "linux"))))
        .put("identity", text("可选宿主身份（android 已授 Root 默认 root，否则 user；linux 模拟 root 无宿主特权）。")
            .put("enum", JSONArray(listOf("user", "root"))))
        .put("cwd", text("可选工作目录，默认当前环境工作区。"))

    private fun commandProperties(): JSONObject = executionProperties()
        .put("command", text("要执行的命令，使用实际环境支持的 Shell 语法。"))
        .put("timeout_ms", integer("命令超时毫秒，默认 30000，最多 180000。超时会终止命令；会话命令超时也会关闭会话。"))
        .put("merge_stderr", bool("是否把 stderr 合并到 stdout，默认 false。"))

    private fun parameters(properties: JSONObject, vararg required: String): JSONObject = JSONObject()
        .put("type", "object")
        .put("properties", properties)
        .put("required", JSONArray(required.toList()))
        .put("additionalProperties", false)

    private fun action(vararg values: String): JSONObject = text("要执行的动作。")
        .put("enum", JSONArray(values.toList()))

    private fun text(description: String) = JSONObject().put("type", "string").put("description", description)
    private fun bool(description: String) = JSONObject().put("type", "boolean").put("description", description)
    private fun integer(description: String) = JSONObject().put("type", "integer").put("description", description)
}
