# CNAI Agent

**CNAI Agent** is an Android system-level AI agent distribution maintained in this repository. It combines configurable LLM providers with Android device actions, GUI automation, a mobile terminal and Linux environment, long-term memory, Skills, MCP integrations, Subagents and scheduled tasks.

This distribution is based on the open-source **Eta** Android agent by [Mangi-11](https://github.com/Mangi-11/Eta). The upstream project remains credited; this repository carries CNAI branding, its own update channel and its own build releases. CNAI is an independent community fork and is not an official Mangi-11 project.

## Download

Install the latest build from [CNAI Agent Releases](https://github.com/cndrihN/cnai/releases). Each automated build publishes the debug APK and SHA-256 checksum. A signed release APK is also attached when release-signing secrets have been configured for this repository.

## Requirements

- Android 14 (API 34) or newer. The upstream project sets minimum SDK to 34.
- ARM64 device build.
- Configure an LLM provider and API key in the app before using model-powered features.
- Root and compatible LSPosed/ROM integrations unlock additional system-level functions; many agent features work without root.

## Build and release

GitHub Actions builds and tests the app, verifies APK signatures and publishes APK assets to this repository's Releases page. To import the newest upstream Eta source, run **CNAI Agent - Build and Release** from Actions and enable the refresh_upstream input. Normal pushes build the current CNAI source without overwriting local customizations.

To publish a consistently upgradeable signed release APK, configure the repository Actions secrets ETA_RELEASE_KEYSTORE_BASE64, ETA_RELEASE_STORE_PASSWORD, ETA_RELEASE_KEY_ALIAS and ETA_RELEASE_KEY_PASSWORD with a persistent signing keystore. Without these secrets, CI publishes the installable debug APK only.

## Package compatibility

The Android application ID and internal namespace remain io.github.mangi.eta for compatibility with upstream Android/Xposed integrations. This means CNAI Agent is not installed side-by-side with an existing Eta installation. Debug builds use the CI debug signing key; moving between builds signed by different keys may require uninstalling the old build first.

## License and attribution

The source is distributed under the upstream [GNU GPL v3.0 license](LICENSE). Original authorship and upstream notices are retained in the imported source tree. See [Eta upstream](https://github.com/Mangi-11/Eta) for the original project.
