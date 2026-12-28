# CNAI Ubuntu ARM64 security tools

The embedded Ubuntu 26.04 ARM64 rootfs contains the open-source local command-line tools and their dependency runtimes. The inventory and doctor commands are:

- `cn-security-tools inventory` — show each tool's detected path and support state.
- `cn-security-tools inventory --json` — machine-readable inventory for AI models.
- `cn-security-tools doctor` — exit non-zero if any required packaged local CLI is absent; optional upstream tools are reported separately.
- `cnai-tool-smoke-test` — version/help checks, package inventory checks, PDF export checks, and a loopback-only Nmap test.

## Packaged local CLI tools

OWASP ZAP, Wapiti, Nikto, Nuclei, SQLMap, WPScan, Gobuster, ffuf, Nmap, Metasploit Framework, OpenVAS scanner/GVM, Trivy, Grype, Syft, OSV-Scanner, Lynis, OpenSCAP and TuxCare Radar. Skipfish Modernized v3.1.0 is an optional source-built tool: CNAI uses the maintainer's immutable release upload and verifies its SHA-256 when GitLab is reachable; if the upstream host blocks the build runner, the rootfs remains buildable and the inventory reports `optional_upstream_unavailable`.

Skipfish Modernized is a separately maintained community modernization of the historical Skipfish code. When its immutable upstream release is reachable, it is built and installed as `skipfish-modernized`, not as the obsolete original `skipfish` executable. GitLab availability is outside CNAI's control, so the tool is optional and never blocks the rootfs build; its inventory status clearly distinguishes it from required packaged CLIs. Arachni's upstream repository is archived and marks the scanner obsolete, so CNAI does not install it as a production-ready tool.

## Vendor / remote-only products

- **Burp Suite:** PortSwigger offers a native Linux ARM64 installer. Its proprietary installer and edition are not redistributed in the APK. Supply the official installer and choose Community or a licensed Professional edition.
- **Nessus:** requires a Tenable account, licensed installer and activation. The published Nessus 10.12 AArch64 Ubuntu support matrix lists Ubuntu 18.04 through 24.04, not 26.04; CNAI does not force an unsupported host install.
- **Qualys VMDR:** VMDR is hosted. A Qualys ARM Cloud Agent can run on ARM Linux, but the installer must be downloaded by the customer from their tenant and activated using their ActivationId, CustomerId and POD URL.
- **Rapid7 InsightVM:** the Security Console and Containerized Scan Engine are documented for x86_64. Run them on an external supported host and connect using an authorized remote API.
- **Acunetix and Invicti:** proprietary installers and activation are required. Obtain vendor confirmation that the exact Linux ARM64 guest is supported before attempting installation.
- **Arachni:** archived / upstream-obsolete. It is intentionally not installed as a supported scanner.

No tenant credentials, API keys, activation IDs, vulnerability feeds or proprietary installers are embedded. TuxCare Radar is installed, but its tenant API key/access token and portal configuration must be configured in `/etc/tuxcare-radar/radar.yaml` before any scan. Scanner database/template updates are separate network operations and require approval. Only scan targets that are explicitly within your authorization; CI uses localhost-only checks.
