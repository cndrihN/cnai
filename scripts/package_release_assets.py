#!/usr/bin/env python3
"""Prepare size-limited, integrity-checked assets for CNAI GitHub Releases."""
from __future__ import annotations

import argparse
import hashlib
import json
import shutil
from pathlib import Path

DEFAULT_MAX_ASSET_BYTES = 1_800_000_000
DEFAULT_CHUNK_BYTES = 1_500_000_000
MANIFEST_FORMAT = "cnai-release-parts-v1"


def _sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def _safe_filename(name: object, description: str) -> str:
    if (not isinstance(name, str) or not name or name in {".", ".."}
            or Path(name).name != name or "/" in name or "\\" in name):
        raise ValueError(f"unsafe {description} filename: {name!r}")
    return name


def split_asset(source: Path, parts_dir: Path, *, chunk_bytes: int = DEFAULT_CHUNK_BYTES) -> dict:
    source = Path(source).resolve()
    if not source.is_file():
        raise FileNotFoundError(f"Release asset does not exist: {source}")
    _safe_filename(source.name, "asset")
    if chunk_bytes <= 0:
        raise ValueError("chunk_bytes must be greater than zero")
    parts_dir = Path(parts_dir).resolve()
    parts_dir.mkdir(parents=True, exist_ok=True)

    parts: list[dict] = []
    with source.open("rb") as stream:
        index = 0
        while True:
            block = stream.read(chunk_bytes)
            if not block:
                break
            part_name = f"{source.name}.part-{index:03d}"
            part_path = parts_dir / part_name
            digest = hashlib.sha256(block).hexdigest()
            with part_path.open("xb") as part_stream:
                part_stream.write(block)
            parts.append({
                "name": part_name,
                "size_bytes": len(block),
                "sha256": digest,
            })
            index += 1

    if not parts:
        part_name = f"{source.name}.part-000"
        part_path = parts_dir / part_name
        part_path.write_bytes(b"")
        parts.append({
            "name": part_name,
            "size_bytes": 0,
            "sha256": hashlib.sha256(b"").hexdigest(),
        })

    manifest = {
        "format": MANIFEST_FORMAT,
        "asset_name": source.name,
        "size_bytes": source.stat().st_size,
        "sha256": _sha256_file(source),
        "parts": parts,
    }
    manifest_path = parts_dir / f"{source.name}.parts.json"
    manifest_path.write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    return manifest


def assemble_asset(manifest_path: Path, output_dir: Path | None = None) -> Path:
    manifest_path = Path(manifest_path).resolve()
    if not manifest_path.is_file():
        raise FileNotFoundError(f"Release parts manifest does not exist: {manifest_path}")
    try:
        manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        raise ValueError(f"Invalid release parts manifest: {manifest_path.name}") from exc
    if not isinstance(manifest, dict) or manifest.get("format") != MANIFEST_FORMAT:
        raise ValueError("Unsupported release parts manifest format")

    asset_name = _safe_filename(manifest.get("asset_name"), "asset")
    expected_size = manifest.get("size_bytes")
    expected_hash = manifest.get("sha256")
    parts = manifest.get("parts")
    if not isinstance(expected_size, int) or expected_size < 0:
        raise ValueError("Invalid asset size in release manifest")
    if not isinstance(expected_hash, str) or len(expected_hash) != 64:
        raise ValueError("Invalid asset SHA-256 in release manifest")
    if not isinstance(parts, list) or not parts:
        raise ValueError("Release manifest contains no parts")

    destination_dir = Path(output_dir).resolve() if output_dir is not None else manifest_path.parent
    destination_dir.mkdir(parents=True, exist_ok=True)
    output = destination_dir / asset_name
    temporary = output.with_name(output.name + ".assembling")
    digest = hashlib.sha256()
    total_size = 0
    seen: set[str] = set()
    try:
        with temporary.open("wb") as target:
            for record in parts:
                if not isinstance(record, dict):
                    raise ValueError("Invalid part record in release manifest")
                part_name = _safe_filename(record.get("name"), "part")
                if part_name in seen:
                    raise ValueError(f"Duplicate release part: {part_name}")
                seen.add(part_name)
                part_path = manifest_path.parent / part_name
                if not part_path.is_file():
                    raise ValueError(f"Missing release part: {part_name}")
                part_size = record.get("size_bytes")
                part_hash = record.get("sha256")
                if not isinstance(part_size, int) or part_size < 0:
                    raise ValueError(f"Invalid size for release part: {part_name}")
                if not isinstance(part_hash, str) or len(part_hash) != 64:
                    raise ValueError(f"Invalid SHA-256 for release part: {part_name}")

                part_digest = hashlib.sha256()
                actual_part_size = 0
                with part_path.open("rb") as source:
                    for block in iter(lambda: source.read(1024 * 1024), b""):
                        target.write(block)
                        digest.update(block)
                        part_digest.update(block)
                        actual_part_size += len(block)
                if actual_part_size != part_size:
                    raise ValueError(
                        f"Size mismatch for release part {part_name}: expected {part_size}, got {actual_part_size}"
                    )
                if part_digest.hexdigest() != part_hash:
                    raise ValueError(f"SHA-256 mismatch for release part: {part_name}")
                total_size += actual_part_size

        if total_size != expected_size:
            raise ValueError(f"Asset size mismatch: expected {expected_size}, got {total_size}")
        if digest.hexdigest() != expected_hash:
            raise ValueError("SHA-256 mismatch for reassembled release asset")
        temporary.replace(output)
        return output
    finally:
        temporary.unlink(missing_ok=True)


def package_release_assets(
    source_dir: Path,
    output_dir: Path,
    *,
    max_asset_bytes: int = DEFAULT_MAX_ASSET_BYTES,
    chunk_bytes: int = DEFAULT_CHUNK_BYTES,
) -> list[str]:
    source_dir = Path(source_dir).resolve()
    output_dir = Path(output_dir).resolve()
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
        manifest = split_asset(asset, output_dir, chunk_bytes=chunk_bytes)
        oversized.append(asset.name)
        part_total = sum(part["size_bytes"] for part in manifest["parts"])
        if part_total != manifest["size_bytes"]:
            raise RuntimeError(f"Release part sizes do not match original asset: {asset.name}")
        if any(part["size_bytes"] > max_asset_bytes for part in manifest["parts"]):
            raise RuntimeError(f"Generated release part exceeds upload limit: {asset.name}")
        print(f"Split {asset.name} ({asset.stat().st_size} bytes) into {len(manifest['parts'])} verified parts")

    if oversized:
        shutil.copy2(Path(__file__).with_name("assemble_cnai_release.py"),
                     output_dir / "assemble_cnai_release.py")
        shutil.copy2(Path(__file__), output_dir / "package_release_assets.py")
        readme = [
            "CNAI large release assets",
            "",
            "GitHub Release limits an individual uploaded file to less than 2 GiB.",
            "Large APK/XAPK files are supplied as .part-NNN files.",
            "Each matching .parts.json manifest contains ordered part names, lengths and SHA-256 hashes.",
            "",
            "Run with Python 3 in this directory to reconstruct and verify all large files:",
            "  python3 assemble_cnai_release.py",
            "",
            "The per-part and complete-file SHA-256 hashes are checked before an output is accepted.",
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
    count = sum(1 for path in args.output.iterdir() if path.is_file())
    print(f"Prepared {count} release upload files; {len(oversized)} original asset(s) split.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
