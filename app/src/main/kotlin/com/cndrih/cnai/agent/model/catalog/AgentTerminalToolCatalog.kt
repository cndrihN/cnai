package com.cndrih.cnai.agent.model.catalog

import org.json.JSONArray
import org.json.JSONObject

internal object AgentTerminalToolCatalog {
    val names = setOf("terminal", "terminal_job", "terminal_daemon")

    fun appendTo(tools: JSONArray) {
        tools.put(
            AgentToolSchema.function(
                name = "terminal",
                description = "Execute shell commands in the selected environment. Default to action=exec for one-shot work; combine related read-only checks into one command. Set environment=linux to use the saved Linux distro; set environment=ubuntu, debian or alpine to target that exact ready rootfs without changing the saved default. Android is only for host commands. Never put linux, ubuntu, debian or alpine in session_id: those are environment names, not session IDs. For one-shot exec omit session_id. A persistent session_id must be copied exactly from a successful action=open result (it starts with term_). If a known environment name is accidentally placed in session_id, the runtime corrects it to one-shot execution; other unknown IDs are rejected. Linux-specific commands and guest paths are automatically routed to the saved Linux selection when environment is omitted; inspect linux_environment_inventory and the returned environment/routing_hint. When a suitable ready alternative exists, pass its exact distro name (ubuntu/debian/alpine) to terminal, terminal_job or terminal_daemon. Pass environment=android explicitly for Android host-shell work. The execution context reports expected paths present, not proven launchability; check command -v/import availability and the real exit_code/stderr for each operation. Discover missing tools read-only before guessing: run command -v NAME, type -a NAME, whereis NAME, print PATH, inspect /usr/bin /usr/sbin /usr/local/bin /opt with ls/find, and query existing package metadata with dpkg -S or dpkg-query -L (do not run apt-file update because it fetches network data). Use find /usr/bin /usr/sbin /usr/local/bin /opt -maxdepth 3 -type f -executable -print for a bounded binary inventory; do not blindly scan /proc or /sys. " +
                    "Network clients include SSH/SCP/SFTP (ssh, scp, sftp), FTP/FTPS (ftp, lftp), SMB/CIFS (smbclient, smbget, mount.cifs), Telnet, NFS utilities, DNS/IP diagnostics, curl/wget, netcat, socat, nmap, mtr, iperf3, tcpdump and traceroute when present. PRoot may not permit kernel mounts or packet capture; use smbclient/lftp/ssh clients when mount/capture privileges are unavailable. Only access systems the user is authorized to use. Never put passwords, tokens or private keys in command arguments or output. " +
                    "If a required command is missing, first inspect command -v in every usable=true environment listed in linux_environment_inventory and choose an existing alternative before installing anything. Never select ready=true but usable=false (for example, a chroot that requires unavailable Root). If it is absent everywhere, reason which ready distro is best for the task, ABI and package availability; do not silently change the saved default. Before ANY command that may download or write network-fetched content (apt/apt-get/cn-apt/apk update or install, dpkg of remote files, curl/wget, git clone/fetch, pip, npm, Yarn, Composer, sdkmanager, artifact installers or package bootstrap scripts), stop and ask the user for explicit permission in chat in a separate turn. State the exact distro, packages/artifacts, repositories/registries, commands, side effects and expected size when known. Do not invoke the download/install command in the same turn as the request for consent. Continue only after a clear affirmative response in a later turn, and obtain fresh consent for each distinct download plan. If the user declines, check for already-installed alternatives across ready distros and use one if suitable; otherwise stop and explain the blocker. Do not let terminal_job, terminal_daemon or an interactive PTY bypass this rule. Never treat path presence as proof that a command launches; check exit_code and stderr for every real invocation. Never blindly run curl | sh or put credentials in URLs. For GitHub use gh (repos, clone, issues, pull requests, checks/runs, releases and gh api) alongside git; first check gh auth status and do not assume the CLI is authenticated. For any command that reads from a terminal, launches a TUI/REPL, or waits for a device code, password/passphrase, confirmation or other live stdin prompt (including gh auth login, ssh, gpg, ftp clients, Python/Node REPLs and interactive installers), use action=interactive_open, then interactive_write and interactive_read with the returned pty_... session_id. This is a real persistent PTY displayed in CNAI's Terminal screen; it remains alive across model turns. Do not run such commands with action=exec or terminal_job. Direct the user to CNAI's Terminal screen for codes and prompts. interactive_read deliberately redacts GitHub device codes and access tokens from model output; never ask users to paste credentials into chat. Users may type sensitive answers directly into the visible Terminal UI. Close finished PTYs with action=interactive_close. For development, use git status/diff/log before edits; PHP 8.3/8.4 with php8.3/php8.4 (php defaults to 8.4), Composer, Node.js with node/npm and Yarn; Apache via apache2ctl/apache2 and MySQL via mysqld/mysql/mysqladmin; ffmpeg/ffprobe, cmake and JADX (jadx) are on PATH when present. Run services only when needed and verify actual startup/readiness. Python with python3/venv/pip; OpenJDK 21 with java/javac; Gradle 9.9.4 (prefer a project's ./gradlew wrapper); and standalone Kotlin 2.4.21 CLI (kotlinc, kotlin, kapt, kotlinc-js) on the ARM64 JVM. The embedded Android SDK provides sdkmanager, aapt/aapt2, aidl, zipalign, apksigner and d8. Use ANDROID_HOME=/opt/android-sdk only when the Linux context reports the SDK ready. Office/document formats: use LibreOffice Writer/Calc/Impress/Base in headless mode for DOC/DOCX/ODT/RTF, XLS/XLSX/XLSM/ODS/CSV, PPT/PPTX/ODP and PDF conversion. For structured edits use python-docx, openpyxl for XLSX, xlrd for legacy XLS reading, xlwt for legacy XLS writing, odfpy for ODF and pandas for tabular analysis when the runtime context confirms the module is installed. Use isolated LibreOffice profiles for concurrent conversions and never overwrite the source without an explicit request. For Access MDB files use mdb-tables, mdb-schema, mdb-export, mdb-json and mdb-sql to inspect/query/export; mdb-import is limited and must be tested on a backup copy first—do not claim full Access/VBA/form/report editing support. Multimedia: use ffprobe -v error -show_format -show_streams -of json FILE before transcoding; use ffmpeg for video/audio conversion, extraction, trim, resampling, scale, thumbnails and codecs; mediainfo for metadata; sox/flac/metaflac/oggenc/oggdec/opusenc/opusdec/lame for specialist audio operations. Preserve originals and write outputs to a separate directory. Reverse engineering and binary analysis tools include radare2 (r2), rabin2 and YARA (yara); use these installed CLIs for authorized static inspection and signature matching. General file processing includes file/stat/find/rg, jq/yq, XMLStarlet, PDF text/info/rendering (pdftotext/pdfinfo/pdftoppm), qpdf/Ghostscript, 7-Zip, tar/zip, gzip/bzip2/xz/zstd/lz4/brotli/pigz, cpio, dos2unix, rename and xxd when present. Select the matching parser/converter for the file format; inspect size/type first and avoid dumping binary data into the conversation. apktool is for APK inspection/decompilation in this environment; do not assume it can rebuild every APK. " +
                    "Ubuntu ARM64 desktop applications include GIMP, Krita, Inkscape and Audacity. Start the Ubuntu desktop session first, then launch GUI apps with DISPLAY=:1 (for example DISPLAY=:1 gimp) using terminal_daemon or a background command; a headless terminal without the running VNC/XFCE session cannot display GUI windows. Office editing is available through LibreOffice Writer, LibreOffice Calc, LibreOffice Impress, LibreOffice Draw and LibreOffice Base; Access MDB files are handled with mdbtools, not Microsoft Access/VBA. PDF export: run cn-pdf-export INPUT [OUTPUT.pdf]; it prefers LibreOffice and falls back to python-docx plus fpdf2 when /proc is missing. The fallback retains readable text and tables but not every Word layout element; verify the generated PDF with pdfinfo/pdftotext. When returning a generated local file for user preview, put its full absolute path in inline code; the chat view detects readable files under /storage/emulated/0 or CNAI's private files directory and renders supported media previews. Packaged ARM64 security CLIs: OWASP ZAP (zap.sh -cmd), Wapiti, Nikto, Nuclei, Skipfish Modernized (skipfish-modernized; not the obsolete 2012 binary), SQLMap, WPScan (wpscan), Gobuster, ffuf, Nmap, Metasploit Framework (msfconsole/msfvenom), OpenVAS/GVM (openvas), Trivy, Grype, Syft, OSV-Scanner (osv-scanner), Lynis, OpenSCAP (oscap) and TuxCare Radar (tuxcare-radar). Use cn-security-tools inventory --json to check the exact installed path/status and vendor integration state before calling any tool; all ready local CLIs are available to terminal, terminal_job and terminal_daemon. The Ubuntu image and Android instrumentation tests fail if a required local CLI is absent or cannot start. Nuclei templates, OpenVAS feeds, Trivy/Grype/OSV vulnerability databases and TuxCare's tenant credentials and vulnerability databases require separate, explicitly approved setup/update actions; configure the tenant API key/access token and portal URL in /etc/tuxcare-radar/radar.yaml before scanning. WPScan is packaged as a Ruby gem; install it with the explicit user-approved command gem install wpscan; vulnerability database lookups require the user's WPScan API token. Vendor/remote states: Arachni is archived and marked obsolete upstream, so it is not installed as a production tool; Burp Suite has an official Linux ARM64 installer but its proprietary installer/edition must be supplied under PortSwigger's terms; Nessus needs a Tenable account/activation and its published Ubuntu AArch64 support matrix currently stops at Ubuntu 24.04, not this Ubuntu 26.04 rootfs; Qualys VMDR is hosted and needs a tenant-downloaded ARM Cloud Agent plus ActivationId/CustomerId/POD URL; Rapid7 InsightVM Security Console/Containerized Scan Engine are x86_64-only and must run on an external supported host; Acunetix and Invicti require proprietary installer/license and vendor confirmation of this ARM64 guest. Never represent these vendor/remote products as installed if the inventory marks them unavailable. Only scan systems the user is authorized to assess; do not run intrusive scans or brute-force tests without explicit scope and approval. The Ubuntu PRoot launcher automatically exports Android SDK variables when the SDK is present. Do not open a persistent shell just to inspect tools or run independent commands; use action=exec with a text command and no session_id. Use action=open only when shell state must persist; copy the exact term_... session_id from its successful result, never substitute an environment name. If open fails, do not repeat the same open call; use one-shot exec and diagnose instead. Use terminal_job for long-running commands and terminal_daemon for services. Prefer file tools for known file reads, writes and searches.",
                parameters = parameters(
                    commandProperties()
                        .put("action", action("exec", "open", "close", "interactive_open", "interactive_read", "interactive_write", "interactive_resize", "interactive_close", "check_root")
                            .put("description", "exec 执行非交互命令；open 创建旧式持久 Shell；interactive_open 创建可向用户显示的真实 PTY，后续用 interactive_read/write/resize/close 操作；close 关闭旧式 Shell；check_root 检测 Root 授权。遇到 gh auth login、密码、设备码、TUI、REPL 或任意 stdin 提示必须使用 interactive_*。"))
                        .put("session_id", text("open/exec/close 使用 action=open 返回的 term_...；interactive_read/write/resize/close 必须原样复制 interactive_open 返回的 pty_...。绝不能把 linux/ubuntu/debian/alpine/android 环境名当作 session_id。")),
                    "action",
                    "command",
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
        .put("environment", text("执行环境。linux 使用已保存的默认发行版；ubuntu/debian/alpine 精确选择对应的已就绪 rootfs，不会更改默认设置；android 仅用于宿主系统命令。优先查看 linux_environment_inventory 并选用已就绪环境。")
            .put("enum", JSONArray(listOf("android", "linux", "ubuntu", "debian", "alpine"))))
        .put("identity", text("可选宿主身份（android 已授 Root 默认 root，否则 user；linux 模拟 root 无宿主特权）。")
            .put("enum", JSONArray(listOf("user", "root"))))
        .put("cwd", text("可选工作目录，默认当前环境工作区。"))

    private fun commandProperties(): JSONObject = executionProperties()
        .put("command", text("所有 action 都必须提供此字段。action=exec 时必须是非空完整 Shell 命令；open/close/interactive_*/check_root 不执行命令时传空字符串。不要遗漏 command，也不要把环境名或 session_id 当作命令。"))
        .put("timeout_ms", integer("命令超时毫秒，默认 30000，最多 180000。超时会终止命令；会话命令超时也会关闭会话。"))
        .put("merge_stderr", bool("是否把 stderr 合并到 stdout，默认 false。"))
        .put("input", text("interactive_write 要原样送入 PTY stdin 的文本；包含换行符时即为回车；可以发送 Ctrl-C、方向键/功能键转义序列。不要在模型输出中包含用户密码或私钥。"))
        .put("max_chars", integer("interactive_read 返回的输出尾部字符数，默认 12000，最大 16000；GitHub 设备码和访问令牌会自动脱敏。"))
        .put("cols", integer("interactive_open/resize 使用的 PTY 字符列数，默认 100，范围 40-240。"))
        .put("rows", integer("interactive_open/resize 使用的 PTY 字符行数，默认 32，范围 10-100。"))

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
