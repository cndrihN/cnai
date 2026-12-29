#!/usr/bin/env python3
"""Reassemble and verify split CNAI APK/XAPK release assets."""
from __future__ import annotations

import argparse
import sys
from pathlib import Path

from package_release_assets import assemble_asset


def assemble_release_assets(directory: Path) -> list[Path]:
    directory = Path(directory).resolve()
    if not directory.is_dir():
        raise FileNotFoundError(f"Release parts directory does not exist: {directory}")
    manifests = sorted(directory.glob("*.parts.json"))
    assembled = [assemble_asset(manifest, directory) for manifest in manifests]
    if not assembled:
        print("No .parts.json manifests found; nothing to reassemble.")
    for output in assembled:
        print(f"Reassembled and verified {output.name} ({output.stat().st_size} bytes)")
    return assembled


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--directory", type=Path, default=Path.cwd())
    args = parser.parse_args()
    assemble_release_assets(args.directory)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
