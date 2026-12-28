#!/usr/bin/env python3
"""Office-to-PDF export with a /proc-independent DOCX/text fallback."""
from __future__ import annotations
import argparse
import os
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

def is_pdf(path: Path) -> bool:
    try:
        with path.open("rb") as stream:
            return stream.read(5) == b"%PDF-"
    except OSError:
        return False

def libreoffice_export(source: Path, destination: Path) -> tuple[bool, str]:
    soffice = shutil.which("soffice")
    if not soffice:
        return False, "LibreOffice (soffice) is not installed"
    if not Path("/proc/self").exists():
        return False, "/proc is unavailable; using the pure-Python fallback"
    destination.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="cnai-lo-") as temp:
        temp_path = Path(temp)
        env = os.environ.copy()
        env.update({
            "HOME": str(temp_path / "home"),
            "TMPDIR": str(temp_path),
            "XDG_CONFIG_HOME": str(temp_path / "config"),
            "XDG_CACHE_HOME": str(temp_path / "cache"),
            "XDG_RUNTIME_DIR": str(temp_path / "runtime"),
        })
        for key in ("HOME", "XDG_CONFIG_HOME", "XDG_CACHE_HOME", "XDG_RUNTIME_DIR"):
            Path(env[key]).mkdir(parents=True, exist_ok=True)
        Path(env["XDG_RUNTIME_DIR"]).chmod(0o700)
        profile = (temp_path / "profile").as_uri()
        produced = destination.parent / (source.stem + ".pdf")
        try:
            if produced.exists():
                produced.unlink()
            result = subprocess.run(
                [soffice, "--headless", "--nologo", "--nodefault", "--nolockcheck",
                 "--norestore", f"-env:UserInstallation={profile}", "--convert-to",
                 "pdf", "--outdir", str(destination.parent), str(source)],
                check=False, capture_output=True, text=True, timeout=120, env=env,
            )
        except (OSError, subprocess.TimeoutExpired) as failure:
            return False, f"LibreOffice could not run: {failure}"
        if result.returncode != 0:
            detail = (result.stderr or result.stdout or "no diagnostic output").strip()
            return False, f"LibreOffice exited {result.returncode}: {detail[-1200:]}"
        if not is_pdf(produced):
            detail = (result.stderr or result.stdout or "output PDF was not created").strip()
            return False, f"LibreOffice produced no valid PDF: {detail[-1200:]}"
        if produced != destination:
            if destination.exists():
                destination.unlink()
            produced.replace(destination)
        return True, (result.stdout or "LibreOffice export succeeded").strip()

def fallback_export(source: Path, destination: Path) -> None:
    try:
        from fpdf import FPDF
    except ImportError as failure:
        raise RuntimeError("python3-fpdf (fpdf2) is required for the fallback PDF exporter") from failure

    paragraphs: list[tuple[str, bool]] = []
    if source.suffix.lower() == ".docx":
        try:
            from docx import Document
        except ImportError as failure:
            raise RuntimeError("python3-docx is required to convert DOCX without LibreOffice") from failure
        document = Document(str(source))
        for paragraph in document.paragraphs:
            text = paragraph.text.strip()
            if text:
                style = (paragraph.style.name or "").lower()
                paragraphs.append((text, style.startswith("heading") or style == "title"))
        for table in document.tables:
            for row in table.rows:
                cells = [cell.text.replace("\n", " / ").strip() for cell in row.cells]
                text = "   |   ".join(cell for cell in cells if cell)
                if text:
                    paragraphs.append((text, False))
    elif source.suffix.lower() in {".txt", ".md", ".markdown", ".csv"}:
        text = source.read_text(encoding="utf-8", errors="replace")
        paragraphs.extend((line.rstrip(), False) for line in text.splitlines() if line.strip())
    else:
        raise RuntimeError(
            f"LibreOffice is unavailable and the content fallback does not support {source.suffix or 'this file type'}; "
            "use DOCX/TXT or an Ubuntu environment with /proc and LibreOffice."
        )

    regular = Path("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf")
    bold = Path("/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf")
    pdf = FPDF(format="A4", unit="mm")
    pdf.set_margins(18, 16, 18)
    pdf.set_auto_page_break(auto=True, margin=18)
    pdf.add_page()
    if regular.is_file():
        pdf.add_font("CnUnicode", fname=str(regular))
        if bold.is_file():
            pdf.add_font("CnUnicode", style="B", fname=str(bold))
        family = "CnUnicode"
    else:
        family = "Helvetica"
    for text, heading in paragraphs:
        pdf.set_font(family, style="B" if heading else "", size=12 if heading else 9)
        pdf.multi_cell(w=0, h=6.5 if heading else 5.4, text=text)
        pdf.ln(1.3)
    if not paragraphs:
        pdf.set_font(family, size=10)
        pdf.multi_cell(w=0, h=6, text=f"No extractable text was found in {source.name}.")
    destination.parent.mkdir(parents=True, exist_ok=True)
    pdf.output(str(destination))
    if not is_pdf(destination):
        raise RuntimeError("fpdf2 did not produce a valid PDF file")

def main() -> int:
    parser = argparse.ArgumentParser(
        description="Convert Office documents to PDF; DOCX/TXT retain a fallback when /proc is unavailable."
    )
    parser.add_argument("--force-fallback", action="store_true", help=argparse.SUPPRESS)
    parser.add_argument("input", type=Path)
    parser.add_argument("output", nargs="?", type=Path)
    args = parser.parse_args()
    source = args.input.expanduser().resolve()
    if not source.is_file():
        parser.error(f"input file does not exist: {source}")
    destination = (args.output or source.with_suffix(".pdf")).expanduser().resolve()
    if source == destination:
        parser.error("input and output paths must be different")
    destination.parent.mkdir(parents=True, exist_ok=True)
    if not args.force_fallback:
        converted, message = libreoffice_export(source, destination)
        if converted:
            if not is_pdf(destination):
                raise RuntimeError("PDF verification failed after LibreOffice conversion")
            print(f"PDF created with LibreOffice: {destination}")
            return 0
        print(f"cn-pdf-export: {message}", file=sys.stderr)
    try:
        fallback_export(source, destination)
    except Exception as failure:
        print(f"PDF export failed: {failure}", file=sys.stderr)
        return 1
    print(f"PDF created with fpdf2 fallback: {destination}")
    return 0

if __name__ == "__main__":
    raise SystemExit(main())
