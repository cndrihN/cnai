#!/usr/bin/env python3
"""Regression tests for optional versus required security-tool inventory status."""
from __future__ import annotations

import importlib.util
import pathlib
import unittest
from unittest import mock

ROOT = pathlib.Path(__file__).resolve().parents[1]
SOURCE = ROOT / ".github" / "ubuntu" / "cn-security-tools.py"
VALIDATOR_SOURCE = ROOT / "scripts" / "validate-ubuntu-rootfs.py"
VALIDATOR_SPEC = importlib.util.spec_from_file_location("validate_ubuntu_rootfs", VALIDATOR_SOURCE)
assert VALIDATOR_SPEC is not None and VALIDATOR_SPEC.loader is not None
validate_ubuntu_rootfs = importlib.util.module_from_spec(VALIDATOR_SPEC)
VALIDATOR_SPEC.loader.exec_module(validate_ubuntu_rootfs)

SPEC = importlib.util.spec_from_file_location("cn_security_tools", SOURCE)
assert SPEC is not None and SPEC.loader is not None
cn_security_tools = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(cn_security_tools)


class UbuntuRootfsValidatorPathTests(unittest.TestCase):
    def test_lynis_in_usr_sbin_is_accepted(self) -> None:
        missing = validate_ubuntu_rootfs.missing_required_tool_paths({"usr/sbin/lynis"})
        self.assertNotIn("usr/sbin/lynis or usr/bin/lynis", missing)

    def test_lynis_usr_bin_compatibility_path_is_accepted(self) -> None:
        missing = validate_ubuntu_rootfs.missing_required_tool_paths({"usr/bin/lynis"})
        self.assertNotIn("usr/sbin/lynis or usr/bin/lynis", missing)

    def test_missing_lynis_reports_both_supported_paths(self) -> None:
        missing = validate_ubuntu_rootfs.missing_required_tool_paths(set())
        self.assertIn("usr/sbin/lynis or usr/bin/lynis", missing)


class SecurityToolInventoryTests(unittest.TestCase):
    def test_metasploit_smoke_test_validates_help_output_not_wrapper_exit_code(self) -> None:
        smoke = (ROOT / ".github" / "ubuntu" / "cnai-tool-smoke-test").read_text()
        self.assertIn("msfconsole -h", smoke)
        self.assertIn("msfvenom -h", smoke)
        self.assertNotIn("msfconsole --help", smoke)
        self.assertNotIn("msfvenom --help", smoke)
        self.assertIn("MSFCONSOLE_HELP_OK", smoke)
        self.assertIn("MSFVENOM_HELP_OK", smoke)
        self.assertIn("|| MSFVENOM_HELP_EXIT=$?", smoke)
        self.assertIn("Usage: .*msfvenom", smoke)
        self.assertIn("-p, --payload", smoke)

    def test_smoke_test_uses_gobuster_version_flag(self) -> None:
        smoke = (ROOT / ".github" / "ubuntu" / "cnai-tool-smoke-test").read_text()
        self.assertIn("gobuster --version", smoke)
        self.assertNotIn("gobuster version", smoke)

    def test_optional_skipfish_missing_does_not_count_as_required_failure(self) -> None:
        self.assertEqual(
            "optional_upstream_unavailable",
            cn_security_tools.tool_status("skipfish-modernized", None),
        )

    def test_installed_skipfish_is_reported_ready(self) -> None:
        self.assertEqual(
            "ready",
            cn_security_tools.tool_status("skipfish-modernized", "/usr/local/bin/skipfish-modernized"),
        )

    def test_missing_required_cli_still_fails_doctor(self) -> None:
        self.assertEqual("missing_required_cli", cn_security_tools.tool_status("nmap", None))

    def test_inventory_keeps_skipfish_as_an_explicit_optional_entry(self) -> None:
        with mock.patch.object(cn_security_tools, "locate", return_value=None):
            items = cn_security_tools.inventory()
        skipfish = next(item for item in items if item["command"] == "skipfish-modernized")
        self.assertEqual("optional_upstream_unavailable", skipfish["status"])
        self.assertIn("Optional community source", skipfish["note"])


if __name__ == "__main__":
    unittest.main()
