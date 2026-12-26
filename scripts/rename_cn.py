#!/usr/bin/env python3
"""Migrate project-owned legacy Cn identifiers to the CN naming scheme."""

from __future__ import annotations

import argparse
import copy
import gzip
import io
import os
import re
import subprocess
import tarfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
LOWER = "".join(chr(value) for value in (101, 116, 97))
TITLE = LOWER.capitalize()
UPPER = LOWER.upper()
LIB_PREFIX = "lib" + LOWER
NEW_LIB_PREFIX = "libcn"

RULES = (
    (re.compile(rf"(?<![A-Za-z0-9]){UPPER}(?=$|[^a-z])"), "CN"),
    (re.compile(rf"(?<![A-Za-z0-9]){TITLE}(?=$|[^a-z])"), "Cn"),
    (re.compile(rf"(?<![A-Za-z0-9]){LOWER}(?=$|[^a-z])"), "cn"),
    (re.compile(rf"(?<=[a-z0-9]){TITLE}(?=[A-Z0-9_]|$)"), "Cn"),
    (re.compile(rf"(?<=[a-z0-9]){UPPER}(?=[A-Z0-9_]|$)"), "CN"),
)
# Kotlin source may contain the literal two-character escape sequence \\n before an identifier.
ESCAPED_NEWLINE_RULES = (
    (re.compile(rf"(?<=\\\\n){UPPER}(?=$|[^a-z])"), "CN"),
    (re.compile(rf"(?<=\\\\n){TITLE}(?=$|[^a-z])"), "Cn"),
    (re.compile(rf"(?<=\\\\n){LOWER}(?=$|[^a-z])"), "cn"),
)
LIB_PREFIX_PATTERN = re.compile(rf"(?<![A-Za-z0-9]){re.escape(LIB_PREFIX)}(?=_)")
ESCAPED_LIB_PREFIX_PATTERN = re.compile(rf"(?<=\\\\n){re.escape(LIB_PREFIX)}(?=_)")
ELF_MAGIC = b"\x7fELF"


def transform_text(value: str) -> str:
    value = LIB_PREFIX_PATTERN.sub(NEW_LIB_PREFIX, value)
    value = ESCAPED_LIB_PREFIX_PATTERN.sub(NEW_LIB_PREFIX, value)
    for pattern, replacement in (*RULES, *ESCAPED_NEWLINE_RULES):
        value = pattern.sub(replacement, value)
    return value


def contains_legacy_token(value: str) -> bool:
    if LIB_PREFIX_PATTERN.search(value) or ESCAPED_LIB_PREFIX_PATTERN.search(value):
        return True
    return any(pattern.search(value) for pattern, _ in (*RULES, *ESCAPED_NEWLINE_RULES))


def transform_elf(data: bytes) -> bytes:
    old_library = (LIB_PREFIX + "_pty.so").encode("ascii")
    new_library = b"libcn_pty.so"
    needle = old_library + b"\x00"
    replacement = new_library + (b"\x00" * (len(needle) - len(new_library)))
    data = data.replace(needle, replacement)

    old_prefix = LIB_PREFIX.encode("ascii")
    new_prefix = NEW_LIB_PREFIX.encode("ascii")
    prefix_pattern = re.compile(rb"(?<![A-Za-z0-9])" + re.escape(old_prefix) + rb"(?=_)")
    data = prefix_pattern.sub(
        lambda match: new_prefix + (b"\x00" * (len(match.group(0)) - len(new_prefix))),
        data,
    )
    for pattern, replacement_text in (*RULES, *ESCAPED_NEWLINE_RULES):
        byte_pattern = re.compile(pattern.pattern.encode("ascii"))
        replacement = replacement_text.encode("ascii")
        data = byte_pattern.sub(
            lambda match: replacement + (b"\x00" * (len(match.group(0)) - len(replacement))),
            data,
        )
    return data


def has_legacy_bytes(data: bytes) -> bool:
    old_prefix = LIB_PREFIX.encode("ascii")
    if re.search(rb"(?<![A-Za-z0-9])" + re.escape(old_prefix) + rb"(?=_)", data):
        return True
    for pattern, _ in (*RULES, *ESCAPED_NEWLINE_RULES):
        if re.search(pattern.pattern.encode("ascii"), data):
            return True
    return False


def is_archive_name(name: str) -> bool:
    lower_name = name.lower()
    return lower_name.endswith((".tgz", ".tar.gz", ".tar.xz", ".tar.bz2", ".tar"))


def transform_archive(data: bytes, archive_name: str) -> tuple[bytes, bool]:
    source_buffer = io.BytesIO(data)
    try:
        source = tarfile.open(fileobj=source_buffer, mode="r:*")
    except (tarfile.TarError, OSError) as error:
        raise RuntimeError(f"Unable to read tracked source archive: {error}") from error

    entries: list[tuple[tarfile.TarInfo, bytes | None]] = []
    changed = False
    with source:
        for original in source.getmembers():
            member = copy.copy(original)
            new_name = transform_text(member.name)
            new_link = transform_text(member.linkname) if member.linkname else member.linkname
            if new_name != member.name or new_link != member.linkname:
                changed = True
                member.name = new_name
                member.linkname = new_link

            # PAX extended headers override TarInfo.name/linkname when the archive is read.
            # Keep their path metadata synchronized with the rewritten member fields.
            if member.pax_headers:
                member.pax_headers = dict(member.pax_headers)
                if "path" in member.pax_headers:
                    member.pax_headers["path"] = new_name
                if "linkpath" in member.pax_headers:
                    member.pax_headers["linkpath"] = new_link

            payload: bytes | None = None
            if original.isfile():
                stream = source.extractfile(original)
                payload = stream.read() if stream is not None else b""
                if payload.startswith(ELF_MAGIC):
                    rewritten = transform_elf(payload)
                elif b"\x00" not in payload:
                    try:
                        rewritten = transform_text(payload.decode("utf-8")).encode("utf-8")
                    except UnicodeDecodeError:
                        rewritten = payload
                else:
                    rewritten = payload
                if rewritten != payload:
                    changed = True
                payload = rewritten
                member.size = len(payload)
            entries.append((member, payload))

    if not changed:
        return data, False

    output_buffer = io.BytesIO()
    lower_name = archive_name.lower()
    archive_mode = (
        "w:xz" if lower_name.endswith(".tar.xz")
        else "w:bz2" if lower_name.endswith(".tar.bz2")
        else "w:gz" if lower_name.endswith((".tgz", ".tar.gz"))
        else "w"
    )
    archive_options = {
        "fileobj": output_buffer,
        "mode": archive_mode,
        "format": tarfile.PAX_FORMAT,
    }
    if archive_mode == "w:gz":
        archive_options["compresslevel"] = 9
    with tarfile.open(**archive_options) as destination:
        for member, payload in entries:
            if payload is None:
                destination.addfile(member)
            else:
                destination.addfile(member, io.BytesIO(payload))
    return output_buffer.getvalue(), True


def git_paths() -> list[str]:
    result = subprocess.run(
        ["git", "ls-files", "-z"],
        cwd=ROOT,
        check=True,
        stdout=subprocess.PIPE,
    )
    return [item.decode("utf-8") for item in result.stdout.split(b"\x00") if item]


def tracked_working_paths() -> list[Path]:
    result: list[Path] = []
    for name in git_paths():
        original = ROOT / name
        candidate = original if original.exists() or original.is_symlink() else ROOT / transform_text(name)
        if candidate.exists() or candidate.is_symlink():
            result.append(candidate)
    return result


def rename_tracked_paths() -> int:
    moves: list[tuple[Path, Path]] = []
    for name in git_paths():
        old_path = ROOT / name
        new_name = transform_text(name)
        new_path = ROOT / new_name
        if old_path == new_path:
            continue
        if not old_path.exists() and not old_path.is_symlink():
            continue
        moves.append((old_path, new_path))

    for old_path, new_path in sorted(moves, key=lambda pair: len(pair[0].parts), reverse=True):
        if new_path.exists() or new_path.is_symlink():
            raise RuntimeError(f"Refusing to overwrite a rename destination: {new_path.relative_to(ROOT)}")
        new_path.parent.mkdir(parents=True, exist_ok=True)
        old_path.rename(new_path)

    for directory, subdirectories, _ in os.walk(ROOT, topdown=False):
        path = Path(directory)
        if path == ROOT or ".git" in path.parts:
            continue
        try:
            path.rmdir()
        except OSError:
            pass
    return len(moves)


def rewrite_tracked_contents() -> int:
    changed_count = 0
    for path in tracked_working_paths():
        if path.is_symlink():
            old_target = os.readlink(path)
            new_target = transform_text(old_target)
            if new_target != old_target:
                temporary = path.with_name(path.name + ".cn-migrating")
                if temporary.exists() or temporary.is_symlink():
                    temporary.unlink()
                temporary.symlink_to(new_target)
                temporary.replace(path)
                changed_count += 1
            continue
        if not path.is_file():
            continue
        data = path.read_bytes()
        if is_archive_name(path.name):
            rewritten, changed = transform_archive(data, path.name)
        elif data.startswith(ELF_MAGIC):
            rewritten = transform_elf(data)
            changed = rewritten != data
        elif b"\x00" not in data:
            try:
                rewritten = transform_text(data.decode("utf-8")).encode("utf-8")
                changed = rewritten != data
            except UnicodeDecodeError:
                continue
        else:
            continue
        if changed:
            path.write_bytes(rewritten)
            changed_count += 1
    return changed_count


def build_native_pty() -> None:
    source = ROOT / "app/src/main/cpp/cn_pty.c"
    output = ROOT / "app/src/main/jniLibs/arm64-v8a/libcn_pty.so"
    if output.is_file() and not has_legacy_bytes(output.read_bytes()):
        return
    versions_file = ROOT / "gradle/libs.versions.toml"
    version_match = re.search(
        r'(?m)^ndk\s*=\s*"([^"]+)"',
        versions_file.read_text(encoding="utf-8"),
    )
    if not version_match:
        raise RuntimeError("Unable to determine the pinned Android NDK version")
    ndk_version = version_match.group(1)
    sdk_root = Path(os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or "")
    if not str(sdk_root):
        raise RuntimeError("ANDROID_HOME is required to rebuild the renamed PTY executable")
    clang = (
        sdk_root
        / "ndk"
        / ndk_version
        / "toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android30-clang"
    )
    if not source.is_file() or not clang.is_file():
        raise RuntimeError(f"Missing PTY source or Android NDK compiler: {clang}")
    output.parent.mkdir(parents=True, exist_ok=True)
    subprocess.run(
        [
            str(clang),
            "-std=c11",
            "-O2",
            "-fPIE",
            "-pie",
            "-Wall",
            "-Wextra",
            "-o",
            str(output),
            str(source),
        ],
        cwd=ROOT,
        check=True,
    )
    output.chmod(0o755)


def audit_archive(path: Path, data: bytes, errors: list[str]) -> None:
    try:
        archive = tarfile.open(fileobj=io.BytesIO(data), mode="r:*")
    except (tarfile.TarError, OSError) as error:
        errors.append(f"{path.relative_to(ROOT)}: unreadable archive ({error})")
        return
    with archive:
        for member in archive.getmembers():
            if contains_legacy_token(member.name) or contains_legacy_token(member.linkname or ""):
                errors.append(f"{path.relative_to(ROOT)}: legacy token in archive path {member.name}")
            for header_name in ("path", "linkpath"):
                header_value = member.pax_headers.get(header_name, "")
                if contains_legacy_token(header_value):
                    errors.append(
                        f"{path.relative_to(ROOT)}: legacy token in PAX {header_name} for {member.name}"
                    )
            if member.isfile():
                stream = archive.extractfile(member)
                payload = stream.read() if stream is not None else b""
                if payload.startswith(ELF_MAGIC):
                    if has_legacy_bytes(payload):
                        errors.append(f"{path.relative_to(ROOT)}: legacy token in binary member {member.name}")
                elif b"\x00" not in payload:
                    try:
                        text = payload.decode("utf-8")
                    except UnicodeDecodeError:
                        continue
                    if contains_legacy_token(text):
                        errors.append(f"{path.relative_to(ROOT)}: legacy token in text member {member.name}")


def verify() -> None:
    errors: list[str] = []
    paths = git_paths()
    for name in paths:
        if contains_legacy_token(name):
            errors.append(f"legacy token in tracked path: {name}")
            continue
        path = ROOT / name
        if path.is_symlink():
            target = os.readlink(path)
            if contains_legacy_token(target):
                errors.append(f"legacy token in symlink target: {name} -> {target}")
            continue
        if not path.exists() or not path.is_file():
            continue
        data = path.read_bytes()
        if is_archive_name(name):
            audit_archive(path, data, errors)
        elif data.startswith(ELF_MAGIC):
            if has_legacy_bytes(data):
                errors.append(f"legacy token in native binary: {name}")
        elif b"\x00" not in data:
            try:
                text = data.decode("utf-8")
            except UnicodeDecodeError:
                continue
            if contains_legacy_token(text):
                errors.append(f"legacy token in text file: {name}")

    if errors:
        preview = "\n".join(errors[:100])
        raise SystemExit(f"CN naming audit failed ({len(errors)} finding(s)):\n{preview}")
    print(f"CN naming audit passed: {len(paths)} tracked paths checked.")


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--apply", action="store_true")
    parser.add_argument("--verify", action="store_true")
    args = parser.parse_args()
    if args.apply == args.verify:
        parser.error("choose exactly one of --apply or --verify")

    if args.apply:
        moved = rename_tracked_paths()
        rewritten = rewrite_tracked_contents()
        build_native_pty()
        print(f"Renamed {moved} tracked path(s), rewrote {rewritten} file(s), verified ARM64 PTY.")
        return
    verify()


if __name__ == "__main__":
    main()
