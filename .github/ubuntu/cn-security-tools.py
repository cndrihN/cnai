#!/usr/bin/env python3
"""Inventory and non-invasive readiness checks for CNAI's embedded ARM64 Ubuntu security tools."""
from __future__ import annotations

import argparse
import json
import shutil
import sys
from pathlib import Path

OPTIONAL_LOCAL_COMMANDS = {"skipfish-modernized"}


def tool_status(command: str, path: str | None) -> str:
    if path:
        return "ready"
    if command in OPTIONAL_LOCAL_COMMANDS:
        return "optional_upstream_unavailable"
    return "missing_required_cli"


LOCAL_TOOLS = [
    ("OWASP ZAP", "zap.sh"),
    ("Wapiti", "wapiti"),
    ("Nikto", "nikto"),
    ("Nuclei", "nuclei"),
    ("Skipfish Modernized", "skipfish-modernized"),
    ("SQLMap", "sqlmap"),
    ("WPScan", "wpscan"),
    ("Gobuster", "gobuster"),
    ("ffuf", "ffuf"),
    ("Nmap", "nmap"),
    ("Metasploit Framework", "msfconsole"),
    ("Metasploit Venom", "msfvenom"),
    ("OpenVAS scanner", "openvas"),
    ("Trivy", "trivy"),
    ("Grype", "grype"),
    ("Syft", "syft"),
    ("OSV-Scanner", "osv-scanner"),
    ("Lynis", "lynis"),
    ("OpenSCAP", "oscap"),
    ("TuxCare Radar", "tuxcare-radar"),
]

def locate(*candidates: str) -> str | None:
    for candidate in candidates:
        found = shutil.which(candidate)
        if found:
            return found
        path = Path(candidate)
        if path.is_file():
            return str(path)
    return None

def inventory() -> list[dict[str, str | None]]:
    items: list[dict[str, str | None]] = []
    for name, command in LOCAL_TOOLS:
        path = locate(command)
        note = "Installed CLI. Run only against systems in an explicitly authorized scope."
        if command == "tuxcare-radar":
            note = (
                "Installed CLI. A customer API key must be configured in "
                "/etc/tuxcare-radar/radar.yaml before a scan can run."
            )
        elif command in {"nuclei", "openvas", "trivy", "grype", "osv-scanner"}:
            note = "Installed CLI. Vulnerability databases/templates/feeds may need a separately approved update."
        items.append({
            "name": name, "command": command, "path": path,
            "status": tool_status(command, path),
            "note": (
                note if path else
                "Optional community source was blocked or unavailable; this scanner was not installed."
                if command in OPTIONAL_LOCAL_COMMANDS else
                "Required ARM64 CLI was not found in PATH."
            ),
        })

    # These products are deliberately not treated as bundled local tools.
    burp = locate("burpsuite", "/opt/BurpSuiteCommunity/BurpSuiteCommunity",
                  "/opt/BurpSuitePro/BurpSuitePro")
    nessus = locate("nessuscli", "/opt/nessus/sbin/nessuscli")
    qualys = locate("/usr/local/qualys/cloud-agent/bin/qualys-cloud-agent.sh")
    acunetix = locate("acunetix", "/opt/acunetix/acunetix")
    invicti = locate("invicti", "/opt/invicti/invicti")
    items.extend([
        {
            "name": "Burp Suite", "command": "burpsuite", "path": burp,
            "status": "ready" if burp else "vendor_arm64_installer_and_edition_required",
            "note": "PortSwigger publishes a native Linux ARM64 installer. Its proprietary installer/edition is not redistributed in this APK; supply the official installer and Community/Professional entitlement.",
        },
        {
            "name": "Arachni", "command": "arachni", "path": None,
            "status": "obsolete_upstream_archived",
            "note": "Upstream is archived and explicitly marks Arachni obsolete. It is not installed as a supported production scanner; Skipfish Modernized is separately packaged.",
        },
        {
            "name": "Nessus", "command": "nessuscli", "path": nessus,
            "status": "ready" if nessus else "vendor_license_and_supported_host_required",
            "note": "Requires a Tenable download and activation. Tenable's published Nessus 10.12 AArch64 Ubuntu support list ends at Ubuntu 24.04, not this Ubuntu 26.04 image.",
        },
        {
            "name": "Qualys VMDR", "command": "qualys-cloud-agent.sh", "path": qualys,
            "status": "agent_installed_activation_required" if qualys else "tenant_agent_and_activation_required",
            "note": "VMDR is a hosted service. The ARM Cloud Agent must be downloaded from the customer's Qualys tenant and activated with that tenant's ActivationId, CustomerId and POD URL.",
        },
        {
            "name": "Rapid7 InsightVM", "command": "nexposeconsole", "path": shutil.which("nexposeconsole"),
            "status": "external_x86_64_platform_required",
            "note": "InsightVM Security Console and Containerized Scan Engine are documented as x86_64-only. Use an external supported host/API, not this ARM64 PRoot guest.",
        },
        {
            "name": "Acunetix", "command": "acunetix", "path": acunetix,
            "status": "ready" if acunetix else "vendor_license_installer_and_arm64_confirmation_required",
            "note": "Requires vendor installer and activation. Public Linux requirements do not explicitly certify this Ubuntu ARM64 guest; obtain vendor confirmation before installing.",
        },
        {
            "name": "Invicti", "command": "invicti", "path": invicti,
            "status": "ready" if invicti else "vendor_license_installer_and_arm64_confirmation_required",
            "note": "Requires vendor installer/licensing and confirmation of supported ARM64 deployment. Use the vendor-supported external service if ARM64 is not offered.",
        },
    ])
    return items

def main() -> int:
    parser = argparse.ArgumentParser(
        description="Inventory installed security-tool CLIs and vendor integration requirements."
    )
    parser.add_argument("action", choices=("inventory", "doctor"), nargs="?", default="inventory")
    parser.add_argument("--json", action="store_true")
    args = parser.parse_args()
    items = inventory()
    missing = [item for item in items if item["status"] == "missing_required_cli"]
    if args.json:
        print(json.dumps({
            "architecture": "arm64", "ubuntu": "26.04",
            "tools": items, "missing_required_cli": len(missing),
        }, indent=2))
    else:
        for item in items:
            print(
                f'{item["status"].upper():58} {item["name"]}: '
                f'{item["path"] or item["note"]}'
            )
        print(f"Missing packaged local CLIs: {len(missing)}")
    return 1 if args.action == "doctor" and missing else 0

if __name__ == "__main__":
    sys.exit(main())
