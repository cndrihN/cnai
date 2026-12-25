package com.cndrih.cnai.agent.model.catalog

import org.json.JSONArray
import org.json.JSONObject

internal object AgentTerminalToolCatalog {
    val names = setOf("terminal", "terminal_job", "terminal_daemon")

    fun appendTo(tools: JSONArray) {
        tools.put(
            AgentToolSchema.function(
                name = "terminal",
                description = "Execute shell commands in the selected environment. Default to action=exec for one-shot work; combine related read-only checks into one command. Set environment=linux for development, GitHub, SSH/SCP/SFTP, network protocols, Ubuntu tools and /workspace; Android is only for host commands. Never put linux, ubuntu, debian or alpine in session_id: those are environment names, not session IDs. For one-shot exec omit session_id. A persistent session_id must be copied exactly from a successful action=open result (it starts with term_). If a known environment name is accidentally placed in session_id, the runtime corrects it to one-shot execution; other unknown IDs are rejected. Linux-specific commands and guest paths are automatically routed to the selected Linux rootfs when environment is omitted; inspect the returned environment and routing_hint. Pass environment=android explicitly for Android host-shell work. The execution context lists commands and file-processing modules verified in the selected Linux rootfs; use only those installed and check command -v/import availability when needed. Discover missing tools before guessing: run command -v NAME, type -a NAME, whereis NAME, print PATH, inspect /usr/bin /usr/sbin /usr/local/bin /opt with ls/find, and query package ownership with dpkg -S or dpkg-query -L; run apt-file update and apt-file search BINARY when the package owning a missing executable is unknown. Use find /usr/bin /usr/sbin /usr/local/bin /opt -maxdepth 3 -type f -executable -print for a bounded binary inventory; do not blindly scan /proc or /sys. " +
                    "Network clients include SSH/SCP/SFTP (ssh, scp, sftp), FTP/FTPS (ftp, lftp), SMB/CIFS (smbclient, smbget, mount.cifs), Telnet, NFS utilities, DNS/IP diagnostics, curl/wget, netcat, socat, nmap, mtr, iperf3, tcpdump and traceroute when present. PRoot may not permit kernel mounts or packet capture; use smbclient/lftp/ssh clients when mount/capture privileges are unavailable. Only access systems the user is authorized to use. Never put passwords, tokens or private keys in command arguments or output. " +
                    "For missing Linux tools: identify the distribution using /etc/os-release and check its package manager. In CNAI Ubuntu use cn-apt install PACKAGE (and cn-apt update); Debian/Ubuntu use apt-get update && apt-get install PACKAGE; Alpine uses apk add PACKAGE; Fedora/RHEL uses dnf install PACKAGE; Arch uses pacman -S PACKAGE; openSUSE uses zypper install PACKAGE. Check the package with apt-cache search/policy or the equivalent first. If the package is unavailable, prefer an official upstream release for the correct uname -m architecture; download to /tmp, verify the published SHA-256/signature, extract under /opt or ~/.local/opt, add a symlink in ~/.local/bin or /usr/local/bin where permitted, then verify --version and command -v. Never blindly run curl | sh, never assume a download is executable or compatible, and never put credentials in URLs. Re-probe after installation and report privilege/network failures honestly. For GitHub use gh (repos, clone, issues, pull requests, checks/runs, releases and gh api) alongside git; first check gh auth status and do not assume the CLI is authenticated. For development, use git status/diff/log before edits; Python with python3/venv/pip; Node.js with node/npm; OpenJDK 21 with java/javac; Gradle 9.9.4 (prefer a project's ./gradlew wrapper); and standalone Kotlin 2.4.21 CLI (kotlinc, kotlin, kapt, kotlinc-js) on the ARM64 JVM. The embedded Android SDK provides sdkmanager, aapt/aapt2, aidl, zipalign, apksigner and d8. Use ANDROID_HOME=/opt/android-sdk only when the Linux context reports the SDK ready. Office/document formats: use LibreOffice Writer/Calc/Impress/Base in headless mode for DOC/DOCX/ODT/RTF, XLS/XLSX/XLSM/ODS/CSV, PPT/PPTX/ODP and PDF conversion. For structured edits use python-docx, openpyxl for XLSX, xlrd for legacy XLS reading, xlwt for legacy XLS writing, odfpy for ODF and pandas for tabular analysis when the runtime context confirms the module is installed. Use isolated LibreOffice profiles for concurrent conversions and never overwrite the source without an explicit request. For Access MDB files use mdb-tables, mdb-schema, mdb-export, mdb-json and mdb-sql to inspect/query/export; mdb-import is limited and must be tested on a backup copy first—do not claim full Access/VBA/form/report editing support. Multimedia: use ffprobe -v error -show_format -show_streams -of json FILE before transcoding; use ffmpeg for video/audio conversion, extraction, trim, resampling, scale, thumbnails and codecs; mediainfo for metadata; sox/flac/metaflac/oggenc/oggdec/opusenc/opusdec/lame for specialist audio operations. Preserve originals and write outputs to a separate directory. General file processing includes file/stat/find/rg, jq/yq, XMLStarlet, PDF text/info/rendering (pdftotext/pdfinfo/pdftoppm), qpdf/Ghostscript, 7-Zip, tar/zip, gzip/bzip2/xz/zstd/lz4/brotli/pigz, cpio, dos2unix, rename and xxd when present. Select the matching parser/converter for the file format; inspect size/type first and avoid dumping binary data into the conversation. apktool is for APK inspection/decompilation in this environment; do not assume it can rebuild every APK. " +
                    "The Ubuntu PRoot launcher automatically exports Android SDK variables when the SDK is present. Do not open a persistent shell just to inspect tools or run independent commands; use action=exec with a text command and no session_id. Use action=open only when shell state must persist; copy the exact term_... session_id from its successful result, never substitute an environment name. If open fails, do not repeat the same open call; use one-shot exec and diagnose instead. Use terminal_job for long-running commands and terminal_daemon for services. Prefer file tools for known file reads, writes and searches.",
                parameters = parameters(
                    commandProperties()
                        .put("action", action("exec", "open", "close", "check_root")
                            .put("description", "默认 exec 执行命令；open 创建持久 Shell；close 关闭会话；check_root 用固定的 su -c 'id -u' 检测并更新 Root 授权，不需要 command，可能显示系统授权请求。"))
                        .put("session_id", text("仅限 action=exec/close 复用的真实持久会话 ID，必须原样复制 action=open 成功结果中的 term_... 值。绝不能填 linux、ubuntu、debian、alpine 或 android；它们是环境名。一次性 exec 请省略 session_id。")),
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
        .put("environment", text("执行环境。linux 表示在应用当前选中的发行版（Ubuntu、Debian 或 Alpine）中运行；android 仅用于宿主系统命令。可识别的 Linux 工具/路径在省略此字段时也会自动选择 Linux。")
            .put("enum", JSONArray(listOf("android", "linux"))))
        .put("identity", text("可选宿主身份（android 已授 Root 默认 root，否则 user；linux 模拟 root 无宿主特权）。")
            .put("enum", JSONArray(listOf("user", "root"))))
        .put("cwd", text("可选工作目录，默认当前环境工作区。"))

    private fun commandProperties(): JSONObject = executionProperties()
        .put("command", text("action=exec 时必填的完整 Shell 命令字符串；使用实际环境支持的 Shell 语法。不要只提供环境名或 session_id。"))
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
