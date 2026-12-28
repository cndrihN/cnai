#!/usr/bin/env python3
"""Validate the embedded Ubuntu rootfs TAR without extracting its payload."""
from __future__ import annotations

import collections
import pathlib
import posixpath
import sys
import tarfile

MAX_ENTRIES = 200_000
MAX_EXPANDED_BYTES = 8 * 1024 * 1024 * 1024


def missing_required_tool_paths(available_paths: set[str]) -> list[str]:
    """Return missing required archive paths, allowing known package path aliases."""
    missing = [
        path for path in REQUIRED_TOOL_PATHS
        if path not in available_paths
    ]
    for aliases in REQUIRED_TOOL_PATH_ALIASES:
        if not any(path in available_paths for path in aliases):
            missing.append(" or ".join(aliases))
    return missing


# The embedded Ubuntu rootfs must carry the pinned ARM64 development toolchain,
# document, database and multimedia processing dependencies.
OPTIONAL_TOOL_PATHS = (
    "usr/local/bin/skipfish-modernized",
)

# Debian/Ubuntu packages place Lynis in /usr/sbin. Some distributions expose
# a compatibility path in /usr/bin, so accept either real archive entry.
REQUIRED_TOOL_PATH_ALIASES = (
    ("usr/sbin/lynis", "usr/bin/lynis"),
)

REQUIRED_TOOL_PATHS = (
    "usr/local/bin/cn-security-tools",
    "usr/local/lib/cnai/cn-security-tools.py",
    "usr/share/doc/cnai/SECURITY_TOOLS.md",
    "usr/local/bin/zap.sh",
    "opt/ZAP_2.17.1/zap.sh",
    "usr/local/bin/trivy",
    "usr/local/bin/grype",
    "usr/local/bin/syft",
    "usr/local/bin/osv-scanner",
    "usr/local/bin/wpscan",
    "usr/bin/gobuster",
    "usr/bin/ffuf",
    "usr/bin/msfconsole",
    "usr/bin/msfvenom",
    "usr/bin/oscap",
    "usr/bin/tuxcare-radar",
    "usr/local/bin/cn-pdf-export",
    "usr/local/lib/cnai/cn-pdf-export.py",
    "usr/local/bin/nuclei",
    "usr/bin/gimp",
    "usr/bin/inkscape",
    "usr/bin/krita",
    "usr/bin/audacity",
    "usr/bin/sqlmap",
    "usr/bin/nikto",
    "usr/bin/wapiti",
    "usr/sbin/openvas",
    "usr/bin/r2",
    "usr/bin/rabin2",
    "usr/bin/yara",
    "usr/bin/ruby",
    "usr/bin/gem",
    "usr/bin/soffice",
    "usr/bin/pdfinfo",
    "usr/lib/python3/dist-packages/fpdf",
    "usr/lib/python3/dist-packages/docx",
    "usr/lib/python3/dist-packages/pefile.py",
    "usr/bin/apt-file",
    "usr/bin/soffice",
    "usr/bin/mdb-tables",
    "usr/bin/mdb-schema",
    "usr/bin/mdb-export",
    "usr/bin/mdb-json",
    "usr/bin/mdb-sql",
    "usr/bin/mdb-import",
    "usr/bin/php8.3",
    "usr/bin/php8.4",
    "usr/bin/php",
    "usr/sbin/php-fpm8.3",
    "usr/sbin/php-fpm8.4",
    "usr/bin/composer",
    "usr/bin/node",
    "usr/bin/npm",
    "usr/bin/yarn",
    "usr/sbin/apache2",
    "usr/sbin/apache2ctl",
    "usr/sbin/mysqld",
    "usr/bin/mysql",
    "usr/bin/mysqladmin",
    "usr/bin/cmake",
    "usr/local/bin/jadx",
    "usr/local/bin/jadx-gui",
    "opt/jadx-1.5.7/bin/jadx",
    "opt/jadx-1.5.7/bin/jadx-gui",
    "usr/bin/ffmpeg",
    "usr/bin/ffprobe",
    "usr/bin/mediainfo",
    "usr/bin/sox",
    "usr/bin/flac",
    "usr/bin/metaflac",
    "usr/bin/oggenc",
    "usr/bin/oggdec",
    "usr/bin/opusenc",
    "usr/bin/opusdec",
    "usr/bin/lame",
    "usr/lib/python3/dist-packages/docx",
    "usr/lib/python3/dist-packages/openpyxl",
    "usr/lib/python3/dist-packages/xlrd",
    "usr/lib/python3/dist-packages/xlwt",
    "usr/lib/python3/dist-packages/odf",
    "usr/lib/python3/dist-packages/pandas",
    "usr/bin/java",
    "usr/bin/javac",
    "usr/lib/jvm/java-21-openjdk-arm64/bin/java",
    "usr/lib/jvm/java-21-openjdk-arm64/bin/javac",
    "usr/local/bin/gradle",
    "opt/gradle-9.9.4/bin/gradle",
    "usr/local/bin/kotlinc",
    "usr/local/bin/kotlin",
    "usr/local/bin/kapt",
    "opt/kotlin-compiler-2.4.21/kotlinc/bin/kotlinc",
    "opt/kotlin-compiler-2.4.21/kotlinc/lib/kotlin-compiler.jar",
    "usr/bin/7z",
    "usr/bin/pdfinfo",
    "usr/bin/pdftotext",
    "usr/bin/pdftoppm",
    "usr/bin/qpdf",
    "usr/bin/gs",
    "usr/bin/yq",
    "usr/bin/xmlstarlet",
    "usr/bin/dos2unix",
    "usr/bin/lz4",
    "usr/bin/brotli",
    "usr/bin/pigz",
    "usr/bin/cpio",
    "usr/bin/sponge",
    "usr/bin/xxd",
    "usr/bin/qemu-x86_64",
    "usr/x86_64-linux-gnu/lib/ld-linux-x86-64.so.2",
    "usr/local/bin/aapt2",
    "usr/local/bin/zipalign",
    "usr/local/bin/aidl",
    "usr/local/bin/apksigner",
    "usr/local/bin/d8",
    "usr/local/bin/sdkmanager",
    "opt/android-sdk/build-tools/37.0.0/aapt2",
    "opt/android-sdk/build-tools/37.0.0/source.properties",
    "opt/android-sdk/platforms/android-37.2/android.jar",
    "opt/android-sdk/platforms/android-37.2/source.properties",
    "opt/android-sdk/cmdline-tools/latest/bin/sdkmanager",
)


def normalize_root_path(raw: str, *, base: str = "", absolute_is_root: bool = False) -> str:
    if "\x00" in raw:
        raise ValueError("path contains NUL")
    if raw.startswith("/") and not absolute_is_root:
        raise ValueError("absolute archive path")
    parts = [] if raw.startswith("/") else [part for part in base.split("/") if part]
    for part in raw.split("/"):
        if part in ("", "."):
            continue
        if part == "..":
            if not parts:
                raise ValueError("path escapes rootfs")
            parts.pop()
        else:
            parts.append(part)
    return "/".join(parts) if parts else "."


def classify(member: tarfile.TarInfo) -> str:
    if member.isdir():
        return "directory"
    if member.issym():
        return "symlink"
    if member.islnk():
        return "hardlink"
    if member.isfile():
        return "file"
    if member.ischr():
        return "character-device"
    if member.isblk():
        return "block-device"
    if member.isfifo():
        return "fifo"
    return f"unsupported(type={member.type!r})"


def main() -> int:
    if len(sys.argv) != 2:
        print("usage: validate-ubuntu-rootfs.py ARCHIVE", file=sys.stderr)
        return 2
    archive = pathlib.Path(sys.argv[1])
    if not archive.is_file() or archive.stat().st_size == 0:
        print(f"Ubuntu rootfs archive is missing or empty: {archive}", file=sys.stderr)
        return 2

    records: dict[str, list[tuple[str, str, int]]] = collections.defaultdict(list)
    symlinks: list[tuple[str, str]] = []
    hardlinks: list[tuple[str, str]] = []
    counts: collections.Counter[str] = collections.Counter()
    expanded_bytes = 0
    entries = 0

    try:
        with tarfile.open(archive, mode="r|gz") as tar:
            for member in tar:
                entries += 1
                if entries > MAX_ENTRIES:
                    raise ValueError(f"archive exceeds CNAI's {MAX_ENTRIES:,} entry limit")
                path = normalize_root_path(member.name.rstrip("/"))
                if path == ".":
                    continue
                kind = classify(member)
                if kind.startswith("unsupported"):
                    raise ValueError(f"unsupported TAR entry: {path} ({kind})")
                counts[kind] += 1
                records[path].append((kind, member.linkname, member.size))
                if member.isfile():
                    expanded_bytes += member.size
                    if expanded_bytes > MAX_EXPANDED_BYTES:
                        raise ValueError(
                            f"expanded regular files exceed CNAI's {MAX_EXPANDED_BYTES // (1024**3)} GiB limit"
                        )
                if member.issym():
                    target = normalize_root_path(
                        member.linkname,
                        base=posixpath.dirname(path),
                        absolute_is_root=True,
                    )
                    symlinks.append((path, target))
                elif member.islnk():
                    target = normalize_root_path(member.linkname)
                    hardlinks.append((path, target))

        for path, items in records.items():
            kinds = {item[0] for item in items}
            if len(items) <= 1 or kinds == {"directory"}:
                continue
            if kinds == {"directory", "symlink"}:
                if any(other.startswith(path + "/") for other in records):
                    raise ValueError(
                        f"directory/symlink collision at '{path}' has child entries; "
                        "the directory placeholder is not empty"
                    )
                targets = {link for kind, link, _ in items if kind == "symlink"}
                if len(targets) != 1:
                    raise ValueError(f"conflicting symlink targets at '{path}'")
                continue
            raise ValueError(
                f"conflicting duplicate archive path '{path}': {', '.join(sorted(kinds))}"
            )

        available_paths = set(records)
        missing_build_paths = missing_required_tool_paths(available_paths)
        if missing_build_paths:
            raise ValueError(
                "missing required toolchain or Office/database/media dependencies in Ubuntu rootfs: " + ", ".join(missing_build_paths)
            )
        missing_optional_paths = [path for path in OPTIONAL_TOOL_PATHS if path not in available_paths]
        if missing_optional_paths:
            print("Optional upstream tools not present: " + ", ".join(missing_optional_paths))
        for path, target in hardlinks:
            if target not in available_paths:
                raise ValueError(f"hardlink '{path}' references missing archive path '{target}'")
            target_kinds = {item[0] for item in records[target]}
            if not ({"file", "hardlink"} & target_kinds):
                raise ValueError(f"hardlink '{path}' targets non-file entry '{target}'")

        print(f"Ubuntu rootfs archive: {archive}")
        print(f"Compressed bytes: {archive.stat().st_size:,}")
        print(f"TAR entries: {entries:,}")
        print(f"Expanded regular-file bytes: {expanded_bytes:,}")
        print("Entry types: " + ", ".join(f"{key}={value:,}" for key, value in sorted(counts.items())))
        x11 = records.get("usr/bin/X11", [])
        if x11:
            print("usr/bin/X11 entries: " + "; ".join(
                kind + (f" -> {link}" if kind in ("symlink", "hardlink") else "")
                for kind, link, _ in x11
            ))
        print(f"Symlink targets checked: {len(symlinks):,}")
        print(f"Hardlink targets checked: {len(hardlinks):,}")
        print("Ubuntu rootfs TAR structure is valid for CNAI's extraction limits.")
        return 0
    except (OSError, EOFError, tarfile.TarError, ValueError) as failure:
        print(
            f"Ubuntu rootfs TAR validation failed: {failure.__class__.__name__}: {failure}",
            file=sys.stderr,
        )
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
