from __future__ import annotations

import hashlib
import importlib.util
import tempfile
import unittest
from pathlib import Path

from package_release_assets import package_release_assets

ASSEMBLER_PATH = Path(__file__).with_name("assemble_cnai_release.py")
SPEC = importlib.util.spec_from_file_location("assemble_cnai_release", ASSEMBLER_PATH)
ASSEMBLER = importlib.util.module_from_spec(SPEC)
assert SPEC and SPEC.loader
SPEC.loader.exec_module(ASSEMBLER)


class ReleaseAssetPackagingTests(unittest.TestCase):
    def setUp(self) -> None:
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        self.source = self.root / "source"
        self.output = self.root / "upload"
        self.source.mkdir()

    def tearDown(self) -> None:
        self.temp.cleanup()

    def _write_asset(self, name: str, content: bytes) -> Path:
        path = self.source / name
        path.write_bytes(content)
        checksum = hashlib.sha256(content).hexdigest()
        (self.source / f"{name}.sha256").write_text(f"{checksum}  {name}\n", encoding="utf-8")
        return path

    def test_small_assets_are_copied_without_chunking(self) -> None:
        source = self._write_asset("small.apk", b"small app bytes")
        oversized = package_release_assets(self.source, self.output, max_asset_bytes=100, chunk_bytes=40)
        self.assertEqual([], oversized)
        self.assertEqual(source.read_bytes(), (self.output / source.name).read_bytes())
        self.assertTrue((self.output / "small.apk.sha256").is_file())
        self.assertFalse((self.output / "small.apk.parts.json").exists())

    def test_oversized_asset_is_split_and_round_trips_with_checksum(self) -> None:
        payload = bytes(range(251)) * 9
        source = self._write_asset("large.xapk", payload)
        oversized = package_release_assets(self.source, self.output, max_asset_bytes=700, chunk_bytes=600)
        self.assertEqual(["large.xapk"], oversized)
        self.assertFalse((self.output / "large.xapk").exists())
        manifest = self.output / "large.xapk.parts.json"
        data = __import__("json").loads(manifest.read_text(encoding="utf-8"))
        self.assertGreater(len(data["parts"]), 1)
        for part in data["parts"]:
            self.assertLessEqual(part["size_bytes"], 700)
        self.assertTrue((self.output / "large.xapk.sha256").is_file())
        self.assertTrue((self.output / "assemble_cnai_release.py").is_file())
        self.assertTrue((self.output / "package_release_assets.py").is_file())
        self.assertTrue((self.output / "README-ASSEMBLE-LARGE-ASSETS.txt").is_file())
        assembled = ASSEMBLER.assemble_release_assets(self.output)
        self.assertEqual([self.output / "large.xapk"], assembled)
        self.assertEqual(payload, (self.output / "large.xapk").read_bytes())
        self.assertEqual(source.stat().st_size, (self.output / "large.xapk").stat().st_size)

    def test_missing_part_is_reported(self) -> None:
        self._write_asset("large.apk", b"0123456789abcdef")
        package_release_assets(self.source, self.output, max_asset_bytes=8, chunk_bytes=6)
        manifest = self.output / "large.apk.parts.json"
        import json
        data = json.loads(manifest.read_text(encoding="utf-8"))
        (self.output / data["parts"][-1]["name"]).unlink()
        with self.assertRaisesRegex(ValueError, "Missing release part"):
            ASSEMBLER.assemble_release_assets(self.output)

    def test_corrupted_parts_fail_sha256_verification(self) -> None:
        self._write_asset("large.apk", b"0123456789abcdef")
        package_release_assets(self.source, self.output, max_asset_bytes=8, chunk_bytes=6)
        manifest = self.output / "large.apk.parts.json"
        import json
        data = json.loads(manifest.read_text(encoding="utf-8"))
        (self.output / data["parts"][0]["name"]).write_bytes(b"corrupt")
        with self.assertRaisesRegex(ValueError, "SHA-256 mismatch"):
            ASSEMBLER.assemble_release_assets(self.output)


if __name__ == "__main__":
    unittest.main()
