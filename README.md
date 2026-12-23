# CNAI Agent

**CNAI Agent** is an Android system-level AI agent distribution maintained in this repository. It combines configurable LLM providers with Android device actions, GUI automation, a mobile terminal and Linux environment, long-term memory, Skills, MCP integrations, Subagents and scheduled tasks.

This distribution is based on the open-source **Eta** Android agent by [Mangi-11](https://github.com/Mangi-11/Eta). The upstream project remains credited; this repository carries CNAI branding, its own update channel and its own build releases. CNAI is an independent community fork and is not an official Mangi-11 project.

## Download

Install the latest build from [CNAI Agent Releases](https://github.com/cndrihN/cnai/releases). Each automated build publishes the debug APK and SHA-256 checksum. A signed release APK is also attached when release-signing secrets have been configured for this repository.

## Requirements

- Android 11 (API 30) or newer. Some visual effects use platform shader APIs only on Android 13+ and fall back to compatible surfaces on older versions.
- ARM64 device build.
- Configure an LLM provider and API key in the app before using model-powered features.
- Root and compatible LSPosed/ROM integrations unlock additional system-level functions; many agent features work without root.

## Build and release

GitHub Actions builds and tests the app, verifies APK signatures and publishes APK assets to this repository's Releases page. To import the newest upstream Eta source, run **CNAI Agent - Build and Release** from Actions and enable the refresh_upstream input. Normal pushes build the current CNAI source without overwriting local customizations.

To publish a consistently upgradeable signed release APK, configure the repository Actions secrets ETA_RELEASE_KEYSTORE_BASE64, ETA_RELEASE_STORE_PASSWORD, ETA_RELEASE_KEY_ALIAS and ETA_RELEASE_KEY_PASSWORD with a persistent signing keystore. Without these secrets, CI publishes the installable debug APK only.

## Package compatibility

The Android application ID is `com.cndrih.cnai`. The internal Kotlin namespace remains `io.github.mangi.eta` to preserve the upstream source and integration package layout. CNAI Agent therefore installs as a separate app from upstream Eta. Debug builds use the CI debug signing key; builds signed with different keys may require uninstalling the previous build before installing an update. Use the persistent release signing key for upgradeable release builds.

## Ubuntu ARM64 desktop

CNAI Agent can install an isolated **Ubuntu 26.04.1 LTS ARM64** user-space environment from the official [Ubuntu Base archive](https://download.cdimage.ubuntu.com/ubuntu-base/releases/26.04.1/release/). The downloaded archive is SHA-256 verified before extraction and runs rootlessly with the app's existing PRoot runtime.

Open **Terminal → Linux environment → Ubuntu 26.04 (ARM64)** and install Ubuntu Base, the command-line toolset, then the optional XFCE desktop. The desktop packages include TigerVNC and noVNC; the app starts the display bridge on loopback only and opens the session in an embedded Android WebView.

This is an Android-hosted Linux user space, not a native boot of Ubuntu Desktop: it shares the Android kernel and device drivers. It uses a lightweight XFCE session rather than bundling the multi-gigabyte GNOME Desktop ISO. Keep sufficient free storage available for packages and updates.

## XAPK packages

GitHub Actions creates a universal ARM64 **.xapk** alongside the APK. Each XAPK contains a `manifest.json`, the verified app `base.apk`, and an install note; the matching SHA-256 sidecar is published with it. Devices without an XAPK installer can extract `base.apk` and install it as a normal APK.

## License and attribution

The source is distributed under the upstream [GNU GPL v3.0 license](LICENSE). Original authorship and upstream notices are retained in the imported source tree. See [Eta upstream](https://github.com/Mangi-11/Eta) for the original project.
