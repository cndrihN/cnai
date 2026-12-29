#!/usr/bin/env python3
"""Tests for CNAI release asset splitting and verified reassembly."""

import json
import tempfile
import unittest
from pathlib import Path

from package_release_assets import assemble_asset, split_asset


class ReleaseAssetPackagingTests(unittest.TestCase):
    def test_split_and_reassemble_multiple_parts(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            source_dir = root / "source"
            parts_dir = root / "parts"
            output_dir = root / "assembled"
            source_dir.mkdir()
            source = source_dir / "CNAI-debug.apk"
            original = (b"CNAI-release-asset-" * 9) + bytes(range(64))
            source.write_bytes(original)

            manifest = split_asset(source, parts_dir, chunk_bytes=37)
            manifest_path = parts_dir / "CNAI-debug.apk.parts.json"

            self.assertGreater(len(manifest["parts"]), 1)
            self.assertEqual(sum(part["size_bytes"] for part in manifest["parts"]), len(original))
            self.assertTrue(all(part["size_bytes"] <= 37 for part in manifest["parts"]))

            assembled = assemble_asset(manifest_path, output_dir)
            self.assertEqual(assembled.read_bytes(), original)

    def test_rejects_tampered_part(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            source = root / "CNAI-release.apk"
            parts_dir = root / "parts"
            source.write_bytes(b"verified content that spans chunks")
            split_asset(source, parts_dir, chunk_bytes=8)

            part = parts_dir / "CNAI-release.apk.part-000"
            part.write_bytes(b"tampered")
            with self.assertRaisesRegex(ValueError, "SHA-256 mismatch"):
                assemble_asset(parts_dir / "CNAI-release.apk.parts.json")

    def test_rejects_unsafe_manifest_paths(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            manifest = {
                "format": "cnai-release-parts-v1",
                "asset_name": "../outside.apk",
                "size_bytes": 1,
                "sha256": "0" * 64,
                "parts": [{"name": "part-000", "size_bytes": 1, "sha256": "0" * 64}],
            }
            manifest_path = root / "unsafe.parts.json"
            manifest_path.write_text(json.dumps(manifest), encoding="utf-8")

            with self.assertRaisesRegex(ValueError, "unsafe asset filename"):
                assemble_asset(manifest_path)

    def test_rejects_missing_part(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            source = root / "CNAI-release.apk"
            parts_dir = root / "parts"
            source.write_bytes(b"small test APK")
            split_asset(source, parts_dir, chunk_bytes=5)

            (parts_dir / "CNAI-release.apk.part-000").unlink()
            with self.assertRaisesRegex(ValueError, "Missing release part"):
                assemble_asset(parts_dir / "CNAI-release.apk.parts.json")


if __name__ == "__main__":
    unittest.main()
