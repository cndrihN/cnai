<p align="center">
  <img src="docs/cnai-logo.svg" alt="CNAI logo" width="148" />
</p>

<h1 align="center">CNAI</h1>

<p align="center"><strong>Your Android AI agent, Linux workstation and automation companion.</strong></p>

<p align="center">
  <a href="https://github.com/cndrihN/cnai/actions/workflows/cnai-build.yml">
    <img src="https://github.com/cndrihN/cnai/actions/workflows/cnai-build.yml/badge.svg?branch=main" alt="CNAI build and release" />
  </a>
  <a href="https://github.com/cndrihN/cnai/actions/workflows/cnai-redroid-android-e2e.yml">
    <img src="https://github.com/cndrihN/cnai/actions/workflows/cnai-redroid-android-e2e.yml/badge.svg?branch=main" alt="CNAI Android end-to-end tests" />
  </a>
  <a href="LICENSE">
    <img src="https://img.shields.io/badge/License-GPL--3.0-blue.svg" alt="GPL 3.0 license" />
  </a>
  <img src="https://img.shields.io/badge/Android-11%2B-3DDC84?logo=android&logoColor=white" alt="Android 11 and newer" />
  <img src="https://img.shields.io/badge/Architecture-ARM64-informational" alt="ARM64" />
</p>

<p align="center">
  <a href="https://github.com/cndrihN/cnai/releases">Download</a> ·
  <a href="#features">Features</a> ·
  <a href="#linux-environments">Linux environments</a> ·
  <a href="#getting-started">Getting started</a> ·
  <a href="#testing-and-verification">Test results</a> ·
  <a href="#developer">Developer</a>
</p>

CNAI is an open-source Android AI agent built to connect capable language models to your phone, apps, files, browser, terminal and Linux environments. It combines a conversational agent with tool execution, device automation, persistent context, extensibility and an ARM64 Linux workstation that can run directly on a compatible Android device.

CNAI can work as a regular AI assistant without Root. Optional Root, Accessibility and LSPosed integrations expose additional device and system capabilities where the Android version and ROM support them.

---

## Screenshots

<p align="center">
  <img src="docs/Screenshots/chat_breeno_analysis.jpg" alt="CNAI chat and model reasoning" width="32%" />
  <img src="docs/Screenshots/terminal_tui.jpg" alt="CNAI terminal" width="32%" />
  <img src="docs/Screenshots/settings.jpg" alt="CNAI settings" width="32%" />
</p>
<p align="center">
  <img src="docs/Screenshots/assistant_wake.jpg" alt="CNAI voice assistant" width="32%" />
  <img src="docs/Screenshots/vibe_coding.jpg" alt="CNAI coding workflow" width="32%" />
  <img src="docs/Screenshots/characters.jpg" alt="CNAI character library" width="32%" />
</p>

## Download and installation

Download the latest available APK or XAPK from **[CNAI Releases](https://github.com/cndrihN/cnai/releases)**.

| Package | Description |
| --- | --- |
| Release APK | Optimized release build. It is signed with the configured persistent release keystore when release-signing secrets are available. |
| Debug APK | Installable debug build produced by CI. It is available even when release signing is not configured. |
| Universal ARM64 XAPK | A single-base-APK XAPK bundle for XAPK-compatible installers. |

**Large release downloads:** The Ubuntu desktop root filesystem is embedded in the application, so APK/XAPK files are several gigabytes. GitHub Release uploads that exceed the per-file size limit are split into numbered `.part-NNN` files. Download every part and its matching `.parts.json` manifest into the same folder, along with the supplied `assemble_cnai_release.py` and `package_release_assets.py` utilities, then run:

```bash
python3 assemble_cnai_release.py
```

The assembler reconstructs each asset and verifies each part and the complete file using SHA-256. Do not try to install an individual `.part` file. Install the reconstructed APK, or use a compatible XAPK installer for the XAPK.

For a direct APK download, you can verify its checksum and install it with ADB:

```bash
sha256sum -c CNAI-v1.0-release.apk.sha256
adb install -r CNAI-v1.0-release.apk
```

The filename will vary by release. A debug APK and a release APK may have different signing certificates; Android may require uninstalling one before installing the other.

## Features

### AI chat and model providers

- Connect built-in providers or configure a custom endpoint and model.
- Stream responses, use model reasoning controls where supported, and choose the active provider/model from the chat interface.
- Attach images, files and folders as context.
- Edit messages, regenerate or branch from responses, queue follow-up messages, interrupt an active run and compact long conversation context.
- Use provider-specific request settings, custom headers and custom request-body fields where supported.
- Keep conversation history and runtime state on device.

**Built-in provider catalog:** OpenAI, Anthropic, Google Gemini, xAI, DeepSeek, Alibaba DashScope / Bailian, Volcengine, Zhipu AI, Tencent Hunyuan, Kimi / Moonshot, MiniMax, Xiaomi MiMo, StepFun, OpenRouter, SiliconFlow and NVIDIA. Additional custom providers can be configured.

**Supported API families include** OpenAI Chat Completions, OpenAI Responses, Anthropic Messages, Gemini GenerateContent, Gemini Interactions and Vertex AI. The provider and selected model determine which features are available. In particular, function/tool calling and reasoning support are not universal across every model or account.

### Agent tools and Android interaction

CNAI exposes tools to the model through a capability-aware tool catalog. Depending on enabled tools, permissions, device support and Root state, the agent can:

- Inspect the current device and available app context.
- Launch apps and perform supported device or UI actions.
- Observe screen content and use screenshots or accessibility information.
- Perform GUI interaction through Android Accessibility.
- Use local files, folders, workspace storage and file search.
- Run terminal commands and manage interactive terminal sessions.
- Open the integrated browser and use configured web tools.
- Use supported phone, system and personal-context tools.
- Run supported actions through MCP tools and installed Skills.

The Tools screen separates current-device capabilities from the broader tool catalog. Tools can be enabled or disabled individually or by group. A tool is only offered to the model when its requirements and permission state allow it.

### Linux terminal and desktop

CNAI includes three Linux distributions:

- **Ubuntu 26.04.1 ARM64** — a full desktop-oriented image embedded in the APK.
- **Debian 13 ARM64** — a downloadable root filesystem with a common development/agent tool profile.
- **Alpine Linux 3.24.1 ARM64** — a lightweight downloadable root filesystem with a common development/agent tool profile.

Use the terminal, file browser, workspace, shared-folder controls and background task interface to work with your selected environment. Ubuntu also includes an XFCE desktop session that can be viewed through the app's desktop/VNC interface.

Linux execution supports PRoot for rootless use and root-backed execution paths where a compatible device and permissions are available. PRoot's simulated root identity is confined to the Linux environment; it does not grant Android Root privileges.

### Skills, MCP and subagents

- Enable built-in Skills and import user Skills from ZIP packages.
- Add MCP servers by URL and discover their available tools.
- Configure supported MCP authentication modes, including Bearer credentials and OAuth.
- Host supported MCP tools from CNAI and inspect server calls.
- Configure Subagents for delegated work.
- Enable or disable tools and Skills according to the task and permissions available.

### Memory, characters and scheduled work

- Manage persistent agent memory separately from individual conversations.
- Use optional character/persona profiles with character context, worldbooks and separate story memory.
- Import and export supported Character Card JSON and PNG formats.
- Create scheduled tasks, review their status and enable or disable schedules.
- Back up and restore supported CNAI application data.

### Voice, image generation and browser

- Use the CNAI digital-assistant entry and assistant overlay where the Android device supports the required voice-assistant role and permissions.
- Configure supported speech recognition and speech synthesis providers.
- Configure image-generation integrations and browse generated images in the gallery.
- Browse pages with the built-in WebView browser and expose configured web tools to the agent.

### Optional system integrations

On compatible devices, optional Root and LSPosed integrations add system-level capabilities such as deeper GUI/device control, system enhancement hooks and supported ROM-specific assistant/search integrations. These integrations are device-, Android-version- and ROM-dependent. They are not prerequisites for ordinary chat, custom model providers or rootless Linux use.

---

## Linux environments

CNAI keeps the Android host and Linux guest environments separate. Linux root filesystems are installed into CNAI-managed storage; the Android operating system is not replaced.

| Distribution | Version / image | Install method | Intended use |
| --- | --- | --- | --- |
| Ubuntu | 26.04.1 ARM64 desktop rootfs | Bundled inside the APK and extracted locally | Full desktop, development, documents, media, reverse engineering and security tooling |
| Debian | 13 ARM64 | Downloaded, SHA-256 verified and extracted | General-purpose command line, development and agent workloads |
| Alpine | 3.24.1 ARM64 | Downloaded, SHA-256 verified and extracted | Lightweight command line and agent workloads |

### Ubuntu desktop image

Ubuntu is the most complete packaged environment. Its compressed ARM64 root filesystem is included in the APK, so first-time base installation extracts the image from the application instead of downloading the operating system. The installer verifies the embedded SHA-256 checksum before marking the environment ready.

The desktop image includes XFCE, XFCE Terminal, TigerVNC, noVNC, Websockify, X11 utilities and D-Bus support. The app manages the desktop session; the desktop services are not automatically started just because the APK has been installed.

#### Development and web stack

| Area | Included tools |
| --- | --- |
| Java / Android | OpenJDK 21, Android SDK command-line tools, Android platform/build tools, ADB, Gradle 9.9.4 and Kotlin compiler 2.4.21 |
| PHP | PHP 8.3 and PHP 8.4 CLI/FPM with common extensions including cURL, mbstring, XML, ZIP, BCMath, MySQL, GD, Intl, SOAP and OPcache |
| Web development | Apache HTTP Server 2, Composer, MySQL server and client, Node.js, npm and Yarn |
| Android analysis | JADX 1.5.7, Apktool and ADB |
| Python | Python 3, pip and venv, with python-docx, fpdf, odf, openpyxl, pandas, pefile, xlrd and xlwt modules |
| Build tools | GCC/build-essential, Clang, CMake, Ninja, pkg-config and QEMU user-mode support |

PHP 8.4 is selected as the default PHP CLI. Both PHP versions remain available explicitly as `php8.3` and `php8.4`. Apache and MySQL are installed but are not automatically started during image construction; start and configure services when you need them.

#### Security, auditing and penetration-testing CLIs

The Ubuntu image packages the following local command-line tools:

| Category | Tools |
| --- | --- |
| Web application assessment | OWASP ZAP 2.17.1, Wapiti, Nikto, Nuclei 3.11.1, SQLMap and WPScan 4.2.1 |
| Discovery and fuzzing | Nmap, Gobuster and ffuf |
| Exploitation framework | Metasploit Framework (`msfconsole`, `msfvenom`) |
| Vulnerability assessment | OpenVAS scanner / GVM, Trivy 0.77.0, Grype 0.124.0 and OSV-Scanner 2.8.1 |
| SBOM and supply-chain analysis | Syft 1.58.0 |
| Host auditing and compliance | Lynis, OpenSCAP and TuxCare Radar |
| Optional scanner | Skipfish Modernized 3.1.0, when its upstream release archive is reachable |

TuxCare Radar's CLI is installed, but its tenant API key and portal configuration must be supplied in `/etc/tuxcare-radar/radar.yaml`. WPScan's database/API features may require a user-provided token. Vulnerability databases, OpenVAS feeds and scanner templates may need separate network updates.

#### Reverse engineering and file analysis

- Radare2 (`r2`) and `rabin2`
- YARA
- JADX, Apktool and ADB
- MDBTools (`mdb-tables`, `mdb-schema`)
- QEMU user-mode tools, `file`, `xxd` and common archive tools

#### Office, documents, graphics and media

- LibreOffice Writer, Calc, Impress and Draw
- GIMP, Inkscape, Krita and Audacity
- ImageMagick, FFmpeg / ffprobe, SoX, LAME, FLAC, Opus and Vorbis utilities
- Ghostscript, Poppler utilities (`pdfinfo`, `pdftotext`, `pdftoppm`) and qpdf
- Mediainfo, MDBTools, Python document/spreadsheet libraries and common archive formats

#### Networking and system administration

Ubuntu also includes common administration and network utilities such as OpenSSH client, Git/Git LFS, curl/wget, jq, ripgrep, fd, tree, rsync, tcpdump, socat, netcat, telnet, traceroute, whois, DNS utilities, iproute2, net-tools, iperf3, mtr, SMB/CIFS tools and NFS client utilities.

### Debian and Alpine common tool profile

Debian and Alpine are lighter environments. Their common agent/development profile includes:

- Bash, CA certificates, coreutils, curl, diffutils, `file`, findutils and gawk.
- Git, grep, gzip, jq, less, OpenSSL and OpenSSH client.
- Patch, procps, ripgrep, rsync and sed.
- SQLite, tar, unzip, util-linux, wget, xz, zip and zstd.
- `fd` (Alpine) or `fd-find` (Debian).

The package profile uses APT on Debian and APK on Alpine. CNAI installs helper commands `cn-apt` and `cn-apk` for package operations.

Additional environment profiles can install:

| Optional profile | Ubuntu | Debian | Alpine |
| --- | --- | --- | --- |
| Python via `uv` | Available | Available | Available |
| Node.js / npm | Available | Available | Available through the distribution package profile |
| SSH | OpenSSH client/server | OpenSSH client/server | OpenSSH |

The managed Python tool is `uv` 0.12.7; the managed Node.js tool for Ubuntu/Debian is 26.8.1. Alpine uses its `nodejs-current` and `npm` packages. These optional profiles are installed separately from the common baseline.

### Security tool availability boundaries

Not every security product can be redistributed as a local ARM64 executable:

- **Skipfish Modernized** is optional because the upstream archive can be unavailable to build runners.
- **Arachni** is not included as a supported scanner; its upstream project is archived and marked obsolete.
- **Burp Suite** requires the official PortSwigger installer and edition selection.
- **Nessus** requires a Tenable account, installer and activation. Confirm the vendor's supported OS matrix before installing it into a newer Ubuntu guest.
- **Qualys VMDR** is a hosted service; the customer must obtain and activate the appropriate agent from their tenant.
- **Rapid7 InsightVM** console/scan-engine components require an external supported x86-64 host.
- **Acunetix and Invicti** require vendor installers and activation; confirm ARM64 guest support with the vendor.

CNAI's inventory tool distinguishes installed local tools, optional unavailable upstream software and vendor-managed products. It does not create placeholder commands for proprietary products that are not installed.

### Linux safety and storage notes

- Ubuntu, Debian and Alpine installations use an approval prompt for environment extraction or package installation. A global setting controls whether approval is required; a denied operation does not proceed.
- Ubuntu base extraction does not need an operating-system download, but Debian/Alpine installation and package updates need network access.
- Allow substantial free storage. The bundled Ubuntu image makes the APK large, and extracting a desktop filesystem requires additional private app storage.
- The Linux workspace is available as `/workspace`. Shared folders and Android file import/export are controlled by app permissions and the selected backend.
- Only scan devices and services for which you have explicit authorization. CNAI's CI scanner smoke tests target a loopback-only local fixture, not public systems.

---

## Getting started

### 1. Install CNAI

Install a release APK on a compatible ARM64 Android device running Android 11 / API 30 or newer. If Android asks, allow installation from the app or file manager you used to open the APK.

### 2. Configure an AI provider

1. Open **Settings → Model Providers**.
2. Select a built-in provider or add a custom provider.
3. Enter the API credential and, for custom providers, the base URL and supported API protocol.
4. Add or import the model ID you intend to use.
5. Select the provider and model for the chat.

Use the endpoint and model identifier supplied by your provider. Keep API credentials private. Some providers or account tiers do not expose tool calling for every model.

### 3. Start a conversation

Return to the chat screen and send a message. Attach files or images when relevant. Select the model and reasoning options that the selected provider exposes. When the model requests a tool, CNAI checks the tool's availability and required permissions before dispatching it.

### 4. Enable the tools you need

Open the **Tools** page to review current-device and all available capabilities. Enable the tools you want the agent to use. For GUI automation, enable CNAI's Accessibility service and grant the relevant Android permissions. Root-only and ROM-specific capabilities remain unavailable unless the device has the required integration.

### 5. Install a Linux environment

Open **Linux Environment** from the terminal/environment area.

1. Choose Ubuntu, Debian or Alpine.
2. Select PRoot for rootless use, or a root-backed backend if your device and permissions support it.
3. Install the base environment and then its common tools.
4. Read and approve the installation prompt. Debian/Alpine downloads and package installation need an internet connection; Ubuntu extracts its embedded image.
5. Open the terminal or file/workspace browser and start working.

Example commands:

```bash
pwd
uname -a
git --version
python3 --version
```

Ubuntu's desktop session can be started from the Ubuntu environment interface when the desktop image is installed.

### 6. Extend the agent

- **Skills:** Open Skills, enable a built-in Skill or import a Skill ZIP package.
- **MCP:** Open MCP Servers, add a server URL, choose its authentication mode and discover tools.
- **Subagents:** Configure delegated agent roles and their available tools.
- **Scheduled tasks:** Create a task, set its schedule and verify Android notification/battery settings.
- **Memory:** Open Memory to review or edit persistent agent memory.
- **Characters:** Create or import a character card, configure its context/worldbook and start a character conversation.
- **Voice and image generation:** Configure their providers in the corresponding settings screens before use.

### Permissions and optional integrations

Grant permissions only for features you intend to use. Depending on your Android version and enabled capabilities, CNAI may request notifications, microphone, overlay, Accessibility, file access, location, calendar, usage access or local-network access. Android may also restrict long-running background work through battery and vendor process-management settings.

Root and LSPosed are optional. Advanced integrations require the correct module scope, compatible system components and user-granted authorization. A successful app installation does not imply that every ROM-specific hook is supported.

---

## Testing and verification

CNAI uses Kotlin unit tests, Android instrumentation tests, Ubuntu image validation and Linux/security-tool smoke tests.

### Recorded test results

| Test suite | Verified result | Evidence |
| --- | --- | --- |
| Android unit tests (`:app:testDebugUnitTest`) | **2,498 tests** across 367 suites; 0 failures, 0 errors, 1 skipped | [Build run #395 and XML report artifact](https://github.com/cndrihN/cnai/actions/runs/52419516658) |
| Android device instrumentation | **13 passed**, 0 failures, 0 errors, 0 skipped | [Oracle ReDroid E2E run #81](https://github.com/cndrihN/cnai/actions/runs/52414979582) |
| Ubuntu / Debian / Alpine E2E | Embedded Ubuntu install/desktop launch; Debian and Alpine download, extraction, tool installation and shell execution | [E2E run #81](https://github.com/cndrihN/cnai/actions/runs/52414979582) |
| Download approval UI | Approve, deny, MCP download approval, global switch disable while pending and disabled-policy behaviour | [E2E run #81](https://github.com/cndrihN/cnai/actions/runs/52414979582) |
| NVIDIA tool execution | Live model capability checks and terminal execution, including GLM-5.3-Flash reasoning/Ubuntu terminal coverage | [E2E run #81](https://github.com/cndrihN/cnai/actions/runs/52414979582) |

The 13 on-device instrumentation tests ran on an Android 12 / API 31 ARM64 ReDroid target. They cover:

1. Ubuntu embedded installation and desktop launch.
2. Debian base download, extraction, common tools and shell.
3. Alpine base download, extraction, common tools and shell.
4. Agent tool catalog exposure for terminal, files, browser and web tools.
5. NVIDIA context/capabilities and Linux tool execution across the distributions.
6. GitHub device authentication through a persistent interactive PTY.
7. Stale terminal-session recovery and repeated-failure loop protection.
8. GLM-5.3-Flash reasoning and Ubuntu terminal execution.
9. Five download-approval dialog cases covering approve, deny, MCP downloads and policy changes.

The Ubuntu image build also runs `cn-security-tools doctor` and `cnai-tool-smoke-test`. The smoke test checks required command availability, version/help output, the security-tool inventory, document/PDF conversion and local-only scanner fixtures. It does not perform live vulnerability scans against public systems.

**Verification snapshots are tied to the linked workflow runs.** Use the live CI badges above for the state of newer commits; a test report from an earlier run is not a guarantee that a later commit has passed.

---

## Build from source

### Requirements

- JDK 25.
- Android SDK with platform `android-37.2` and the build tools used by the project.
- Android NDK `30.0.16248370`.
- Python 3 for repository validation and packaging scripts.
- An ARM64 Android device/emulator for connected instrumentation tests.

### Build and test

```bash
git clone https://github.com/cndrihN/cnai.git
cd cnai

# Run the Android unit test suite
./gradlew --no-daemon --no-configuration-cache :app:testDebugUnitTest

# Build the debug APK
./gradlew --no-daemon --no-configuration-cache :app:assembleDebug

# Run instrumentation tests on a connected Android device
./gradlew --no-daemon --no-configuration-cache :app:connectedDebugAndroidTest
```

The project also includes repository-level Python tests and validators:

```bash
python3 -m unittest discover -s scripts -p 'test_*.py' -v
python3 -m py_compile scripts/validate-ubuntu-rootfs.py
```

The Android app's Ubuntu asset is generated from `.github/ubuntu/Dockerfile`. CI validates the ARM64 root filesystem, its SHA-256 checksum and archive structure before embedding it into the APK. The release workflow builds Debug and, when valid signing secrets are configured, a signed Release APK; it verifies the embedded Ubuntu asset and APK signature before packaging release artifacts.

### Release signing

Configure these GitHub Actions repository secrets to produce a persistent signed Release APK:

- `CNAI_RELEASE_KEYSTORE_BASE64`
- `CNAI_RELEASE_STORE_PASSWORD`
- `CNAI_RELEASE_KEY_ALIAS`
- `CNAI_RELEASE_KEY_PASSWORD`

Without valid release-signing secrets, CI still builds the Debug APK. Keep the keystore and passwords private; never commit them to the repository.

---

## Project details

| Property | Value |
| --- | --- |
| Application | CNAI |
| Application ID | `com.cndrih.cnai` |
| Current app version | `1.0` |
| Minimum Android version | Android 11 / API 30 |
| Target Android SDK | API 37 |
| Packaged ABI | `arm64-v8a` |
| Linux desktop image | Ubuntu 26.04.1 ARM64 |
| Other Linux environments | Debian 13 ARM64, Alpine 3.24.1 ARM64 |
| Primary language | Kotlin |
| UI | Jetpack Compose with Miuix components |
| License | GNU GPL v3.0 |

## Documentation

- [Agent runtime](docs/AGENT_RUNTIME.md)
- [Rootless Linux support](docs/ROOTLESS_SUPPORT.md)
- [Native terminal and PTY](docs/TERMINAL_NATIVE.md)
- [Voice architecture and providers](docs/VOICE.md)
- [Character cards and worldbooks](docs/CHARACTERS.md)
- [Technical architecture](docs/TECHNICAL.md)
- [Ubuntu security tool inventory and support boundaries](.github/ubuntu/SECURITY_TOOLS.md)
- [Third-party notices](docs/THIRD_PARTY_NOTICES.md)

## Developer

**CNdrih** — developer and maintainer of CNAI.

Portfolio: [casper-cv.vercel.app](https://casper-cv.vercel.app/)

Source repository: [github.com/cndrihN/cnai](https://github.com/cndrihN/cnai)

## License

CNAI is distributed under the [GNU General Public License v3.0](LICENSE). Third-party copyright and license notices are preserved in [docs/THIRD_PARTY_NOTICES.md](docs/THIRD_PARTY_NOTICES.md).