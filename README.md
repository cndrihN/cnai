<p align="center">
  <img src="docs/cnai-logo.svg" alt="CNAI app logo" width="160" />
</p>

<h1 align="center">CNAI</h1>

<p align="center"><strong>Your Android AI agent.</strong></p>

CNAI is an Android system-level AI agent with configurable model providers, device actions, GUI automation, a mobile terminal and Linux environment, long-term memory, Skills, MCP integrations, Subagents and scheduled tasks.

## Download

Get the latest installable APK or universal XAPK from [CNAI Releases](https://github.com/cndrihN/cnai/releases). Release assets include SHA-256 checksum files.

**Current app version:** 1.0

## Features

- Connect supported LLM providers using your own endpoints, API keys and models.
- Use Android device tools and GUI automation for tasks that need app or system interaction.
- Work with an integrated terminal and ARM64 Ubuntu Linux environment.
- Extend the agent with Skills, MCP servers, Subagents and scheduled tasks.
- Keep conversation context and long-term memory on device.

## Requirements

- Android 11 (API 30) or newer.
- ARM64 device.
- Configure a model provider and API key before using model-powered features.
- Root or compatible LSPosed/ROM integrations unlock additional system-level capabilities; many features work without root.

## Build and release

GitHub Actions runs unit tests, builds the Android APK, verifies and packages the installable outputs, then publishes them to the repository's Releases page. The workflow is **CNAI - Build and Release**.

For signed, upgradeable release builds, configure these repository Actions secrets with a persistent signing keystore:

- `CNAI_RELEASE_KEYSTORE_BASE64`
- `CNAI_RELEASE_STORE_PASSWORD`
- `CNAI_RELEASE_KEY_ALIAS`
- `CNAI_RELEASE_KEY_PASSWORD`

Without signing secrets, the workflow still publishes a debug APK.

## Package

- Application ID: `com.cndrih.cnai`
- App name: `CNAI`
- App version: `1.0`
- Architecture: ARM64

## License

CNAI is distributed under the GNU GPL v3.0 license in [LICENSE](LICENSE). Required third-party copyright and license notices are retained in [docs/THIRD_PARTY_NOTICES.md](docs/THIRD_PARTY_NOTICES.md).
