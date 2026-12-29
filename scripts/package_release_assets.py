#!/usr/bin/env python3
"""Prepare GitHub Release assets while respecting the per-asset upload limit."""
from __future__ import annotations
import argparse
import shutil
from pathlib import Path

DEFAULT_MAX_ASSET_BYTES = 1_800_000_000
DEFAULT_CHUNK_BYTES = 1_500_000_000


def package_release_assets(source_dir: Path, output_dir: Path, *,
                           max_asset_bytes: int = DEFAULT_MAX_ASSET_BYTES,
                           chunk_bytes: int = DEFAULT_CHUNK_BYTES) -> list[str]:
    source_dir = source_dir.resolve()
    output_dir = output_dir.resolve()
    if not source_dir.is_dir():
        raise FileNotFoundError(f"Release source directory does not exist: {source_dir}")
    if source_dir == output_dir or source_dir in output_dir.parents or output_dir in source_dir.parents:
        raise ValueError("Release input and output directories must not overlap")
    if max_asset_bytes <= 0 or chunk_bytes <= 0 or chunk_bytes > max_asset_bytes:
        raise ValueError("Chunk size must be positive and no larger than the per-asset limit")
    assets = sorted(path for path in source_dir.iterdir() if path.is_file())
    if not assets:
        raise ValueError(f"No release assets found in {source_dir}")
    if output_dir.exists():
        shutil.rmtree(output_dir)
    output_dir.mkdir(parents=True)

    oversized: list[str] = []
    for asset in assets:
        if asset.stat().st_size <= max_asset_bytes:
            shutil.copy2(asset, output_dir / asset.name)
            print(f"Copied unchanged: {asset.name} ({asset.stat().st_size} bytes)")
            continue

        manifest = output_dir / f"{asset.name}.parts"
        part_names: list[str] = []
        with asset.open("rb") as source:
            index = 0
            while True:
                block = source.read(chunk_bytes)
                if not block:
                    break
                part_name = f"{asset.name}.part{index:03d}"
                part_path = output_dir / part_name
                with part_path.open("xb") as target:
                    target.write(block)
                if part_path.stat().st_size > max_asset_bytes:
                    raise RuntimeError(f"Generated release part exceeds upload limit: {part_name}")
                part_names.append(part_name)
                index += 1
        if len(part_names) < 2:
            raise RuntimeError(f"Oversized asset was not split into multiple parts: {asset.name}")
        manifest.write_text("\n".join(part_names) + "\n", encoding="utf-8")
        oversized.append(asset.name)
        print(f"Split {asset.name} ({asset.stat().st_size} bytes) into {len(part_names)} parts")

    if oversized:
        shutil.copy2(Path(__file__).with_name("assemble_cnai_release.py"),
                     output_dir / "assemble_cnai_release.py")
        readme = [
            "CNAI large release assets",
            "",
            "GitHub Release limits an individual uploaded file to less than 2 GiB.",
            "Large APK/XAPK files are supplied as ordered .partNNN files.",
            "Each matching .parts manifest lists required parts in order.",
            "",
            "Run with Python 3 in this directory to reconstruct and verify all large files:",
            "  python3 assemble_cnai_release.py",
            "",
            "The original SHA-256 sidecar for each reconstructed file is checked.",
            "",
            "Split assets:",
            *[f"  {name}" for name in oversized],
        ]
        (output_dir / "README-ASSEMBLE-LARGE-ASSETS.txt").write_text(
            "\n".join(readme) + "\n", encoding="utf-8")
    return oversized


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--max-asset-bytes", type=int, default=DEFAULT_MAX_ASSET_BYTES)
    parser.add_argument("--chunk-bytes", type=int, default=DEFAULT_CHUNK_BYTES)
    args = parser.parse_args()
    oversized = package_release_assets(
        args.source, args.output,
        max_asset_bytes=args.max_asset_bytes,
        chunk_bytes=args.chunk_bytes)
    count = sum(1 for p in args.output.iterdir() if p.is_file())
    print(f"Prepared {count} release upload files; {len(oversized)} original asset(s) split.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
