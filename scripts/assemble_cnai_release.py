#!/usr/bin/env python3
"""Reassemble and SHA-256 verify split CNAI APK/XAPK release assets."""
from __future__ import annotations
import hashlib
import os
from pathlib import Path


def _sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def assemble_release_assets(directory: Path) -> list[Path]:
    directory = directory.resolve()
    if not directory.is_dir():
        raise FileNotFoundError(f"Release parts directory does not exist: {directory}")
    assembled: list[Path] = []
    for manifest in sorted(directory.glob("*.parts")):
        output = directory / manifest.name[:-len(".parts")]
        temporary = output.with_name(output.name + ".assembling")
        part_names = [line.strip() for line in manifest.read_text(encoding="utf-8").splitlines()
                      if line.strip()]
        if not part_names:
            raise ValueError(f"Empty release parts manifest: {manifest.name}")
        try:
            with temporary.open("wb") as target:
                for part_name in part_names:
                    if Path(part_name).name != part_name or "/" in part_name or "\\" in part_name:
                        raise ValueError(f"Invalid part path in {manifest.name}: {part_name}")
                    part = directory / part_name
                    if not part.is_file():
                        raise FileNotFoundError(f"Missing release part: {part_name}")
                    with part.open("rb") as source:
                        for block in iter(lambda: source.read(1024 * 1024), b""):
                            target.write(block)
            checksum_file = directory / f"{output.name}.sha256"
            if checksum_file.is_file():
                expected = checksum_file.read_text(encoding="utf-8").split()[0].lower()
                actual = _sha256(temporary)
                if actual != expected:
                    raise ValueError(
                        f"SHA-256 mismatch for {output.name}: expected {expected}, got {actual}")
            os.replace(temporary, output)
            assembled.append(output)
            print(f"Reassembled and verified {output.name} ({output.stat().st_size} bytes)")
        finally:
            temporary.unlink(missing_ok=True)
    if not assembled:
        print("No .parts manifests found; nothing to reassemble.")
    return assembled


def main() -> int:
    assemble_release_assets(Path.cwd())
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
