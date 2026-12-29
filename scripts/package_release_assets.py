#!/usr/bin/env python3
"""Split large APK/XAPK files into GitHub-release-safe chunks and verify reassembly."""

from __future__ import annotations

import argparse
import hashlib
import json
import shutil
import sys
from pathlib import Path
from typing import Any

GITHUB_RELEASE_ASSET_LIMIT = 2 * 1024**3
DEFAULT_CHUNK_BYTES = 1800 * 1024**2
IO_BUFFER_BYTES = 8 * 1024**2


def _sha256_file(path: Path) -> tuple[str, int]:
    digest = hashlib.sha256()
    size = 0
    with path.open("rb") as stream:
        while True:
            block = stream.read(IO_BUFFER_BYTES)
            if not block:
                break
            digest.update(block)
            size += len(block)
    return digest.hexdigest(), size


def split_asset(source: Path, output_dir: Path, chunk_bytes: int = DEFAULT_CHUNK_BYTES) -> dict[str, Any]:
    """Write ordered parts and a JSON manifest without loading the asset into memory."""
    source = source.resolve()
    output_dir.mkdir(parents=True, exist_ok=True)

    if not source.is_file():
        raise ValueError(f"Input asset does not exist: {source}")
    if source.stat().st_size == 0:
        raise ValueError(f"Refusing to split an empty asset: {source}")
    if chunk_bytes <= 0 or chunk_bytes >= GITHUB_RELEASE_ASSET_LIMIT:
        raise ValueError(
            f"Chunk size must be positive and below GitHub's "
            f"{GITHUB_RELEASE_ASSET_LIMIT}-byte per-asset limit"
        )

    for stale in output_dir.glob(source.name + ".part-*"):
        stale.unlink()
    for stale in (output_dir / f"{source.name}.parts.json", output_dir / f"{source.name}.sha256"):
        stale.unlink(missing_ok=True)

    full_digest = hashlib.sha256()
    total_size = 0
    parts: list[dict[str, Any]] = []
    part_index = 0

    with source.open("rb") as input_stream:
        while True:
            first_block = input_stream.read(min(IO_BUFFER_BYTES, chunk_bytes))
            if not first_block:
                break

            part_name = f"{source.name}.part-{part_index:03d}"
            part_path = output_dir / part_name
            part_digest = hashlib.sha256()
            part_size = 0

            with part_path.open("wb") as output_stream:
                block = first_block
                while block:
                    output_stream.write(block)
                    full_digest.update(block)
                    part_digest.update(block)
                    part_size += len(block)
                    total_size += len(block)

                    remaining = chunk_bytes - part_size
                    if remaining <= 0:
                        break
                    block = input_stream.read(min(IO_BUFFER_BYTES, remaining))

            if part_size >= GITHUB_RELEASE_ASSET_LIMIT:
                raise ValueError(f"Generated part exceeds the GitHub release limit: {part_name}")

            parts.append({
                "name": part_name,
                "size_bytes": part_size,
                "sha256": part_digest.hexdigest(),
            })
            part_index += 1

            if part_size < chunk_bytes:
                break

    manifest = {
        "format": "cnai-release-parts-v1",
        "asset_name": source.name,
        "size_bytes": total_size,
        "sha256": full_digest.hexdigest(),
        "chunk_size_bytes": chunk_bytes,
        "parts": parts,
    }

    manifest_path = output_dir / f"{source.name}.parts.json"
    manifest_path.write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    (output_dir / f"{source.name}.sha256").write_text(
        f"{manifest['sha256']}  {source.name}\n", encoding="utf-8"
    )
    return manifest


def assemble_asset(manifest_path: Path, output_dir: Path | None = None) -> Path:
    """Reassemble an asset after validating every part and the complete SHA-256."""
    manifest_path = manifest_path.resolve()
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))

    if manifest.get("format") != "cnai-release-parts-v1":
        raise ValueError("Unsupported or invalid release-parts manifest")

    asset_name = manifest.get("asset_name")
    if not isinstance(asset_name, str) or not asset_name or Path(asset_name).name != asset_name:
        raise ValueError("Manifest contains an unsafe asset filename")

    parts = manifest.get("parts")
    if not isinstance(parts, list) or not parts:
        raise ValueError("Manifest contains no asset parts")

    destination_dir = (output_dir or manifest_path.parent).resolve()
    destination_dir.mkdir(parents=True, exist_ok=True)
    destination = destination_dir / asset_name
    temporary = destination.with_name(destination.name + ".assembling")

    complete_digest = hashlib.sha256()
    complete_size = 0

    try:
        with temporary.open("wb") as output_stream:
            for part in parts:
                name = part.get("name")
                expected_digest = part.get("sha256")
                expected_size = part.get("size_bytes")
                if not isinstance(name, str) or not name or Path(name).name != name:
                    raise ValueError("Manifest contains an unsafe part filename")

                part_path = manifest_path.parent / name
                if not part_path.is_file():
                    raise ValueError(f"Missing release part: {name}")

                part_digest = hashlib.sha256()
                part_size = 0
                with part_path.open("rb") as input_stream:
                    while True:
                        block = input_stream.read(IO_BUFFER_BYTES)
                        if not block:
                            break
                        output_stream.write(block)
                        part_digest.update(block)
                        complete_digest.update(block)
                        part_size += len(block)
                        complete_size += len(block)

                if part_size != expected_size:
                    raise ValueError(f"Size mismatch for release part: {name}")
                if part_digest.hexdigest() != expected_digest:
                    raise ValueError(f"SHA-256 mismatch for release part: {name}")

        if complete_size != manifest.get("size_bytes"):
            raise ValueError("Reassembled asset size does not match the manifest")
        if complete_digest.hexdigest() != manifest.get("sha256"):
            raise ValueError("Reassembled asset SHA-256 does not match the manifest")

        temporary.replace(destination)
        return destination
    except Exception:
        temporary.unlink(missing_ok=True)
        raise


def split_directory(input_dir: Path, output_dir: Path, chunk_bytes: int) -> list[dict[str, Any]]:
    input_dir = input_dir.resolve()
    output_dir = output_dir.resolve()
    assets = sorted(
        path for path in input_dir.iterdir()
        if path.is_file() and path.suffix.lower() in {".apk", ".xapk"}
    )
    if not assets:
        raise ValueError(f"No APK or XAPK assets found in {input_dir}")

    output_dir.mkdir(parents=True, exist_ok=True)
    manifests = [split_asset(asset, output_dir, chunk_bytes) for asset in assets]
    shutil.copy2(Path(__file__).resolve(), output_dir / "assemble_release_asset.py")
    readme = (
        "CNAI large APK/XAPK release assets\n"
        "==================================\n\n"
        "Each original APK/XAPK is split into ordered .part-NNN files because GitHub Releases\n"
        "limits each individual asset to less than 2 GiB. Download every part for the asset\n"
        "and its matching .parts.json manifest into the same directory, together with\n"
        "assemble_release_asset.py. Then run:\n\n"
        "  python3 assemble_release_asset.py assemble --manifest '<asset-name>.parts.json'\n\n"
        "The assembler checks each part's SHA-256 and size, then verifies the complete file.\n"
        "Do not install an individual .part file; assemble the original APK/XAPK first.\n"
    )
    (output_dir / "README-release-assets.txt").write_text(readme, encoding="utf-8")
    return manifests


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    subparsers = parser.add_subparsers(dest="command", required=True)

    split_parser = subparsers.add_parser("split", help="split APK/XAPK files into release-safe parts")
    split_parser.add_argument("--input-dir", type=Path, required=True)
    split_parser.add_argument("--output-dir", type=Path, required=True)
    split_parser.add_argument("--chunk-bytes", type=int, default=DEFAULT_CHUNK_BYTES)

    assemble_parser = subparsers.add_parser("assemble", help="reassemble and verify a split asset")
    assemble_parser.add_argument("--manifest", type=Path, required=True)
    assemble_parser.add_argument("--output-dir", type=Path, default=None)

    args = parser.parse_args()
    try:
        if args.command == "split":
            manifests = split_directory(args.input_dir, args.output_dir, args.chunk_bytes)
            for manifest in manifests:
                print(
                    f"Prepared {manifest['asset_name']}: {len(manifest['parts'])} parts, "
                    f"{manifest['size_bytes']} bytes, SHA-256 {manifest['sha256']}"
                )
                for part in manifest["parts"]:
                    print(f"  {part['name']}: {part['size_bytes']} bytes")
        else:
            output = assemble_asset(args.manifest, args.output_dir)
            print(f"Reassembled and verified: {output}")
        return 0
    except (OSError, ValueError, json.JSONDecodeError) as exc:
        print(f"release asset packaging failed: {exc}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
