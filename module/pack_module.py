#!/usr/bin/env python3
"""Package module/template/ into a KernelSU-compatible module zip.

Standard library only. Normalizes line endings to LF, writes Unix permission
bits into ZipInfo.external_attr, and verifies the resulting archive.
"""

from __future__ import annotations

import argparse
import stat
import sys
import zipfile
from pathlib import Path

MODULE_DIR = Path(__file__).resolve().parent
TEMPLATE_DIR = MODULE_DIR / "template"
DEFAULT_OUTPUT = MODULE_DIR.parent / "local" / "dist" / "hyperfonts-v0.1.0.zip"

FIXED_DATE_TIME = (1980, 1, 1, 0, 0, 0)
REQUIRED_FILES = frozenset(
    {
        "module.prop",
        "customize.sh",
        "post-fs-data.sh",
        "service.sh",
        "uninstall.sh",
        "bin/hyperfonts-ctl",
    }
)


def normalize_lf(data: bytes) -> bytes:
    """Convert CRLF and lone CR to LF."""
    return data.replace(b"\r\n", b"\n").replace(b"\r", b"\n")


def expected_mode(rel_posix: str) -> int:
    rel = rel_posix.rstrip("/")
    name = rel.rsplit("/", 1)[-1]
    if rel == "bin" or rel.startswith("bin/") or name.endswith(".sh"):
        return 0o755
    return 0o644


def make_zipinfo(rel_posix: str, mode: int, is_dir: bool) -> zipfile.ZipInfo:
    info = zipfile.ZipInfo(filename=rel_posix, date_time=FIXED_DATE_TIME)
    info.create_system = 3  # Unix
    file_type = stat.S_IFDIR if is_dir else stat.S_IFREG
    info.external_attr = ((file_type | mode) & 0xFFFF) << 16
    info.compress_type = zipfile.ZIP_DEFLATED
    return info


def collect_entries(template_dir: Path) -> list[tuple[str, Path | None, int, bool]]:
    entries: list[tuple[str, Path | None, int, bool]] = []
    for path in sorted(template_dir.rglob("*")):
        rel_posix = path.relative_to(template_dir).as_posix()
        if path.is_dir():
            entries.append((rel_posix + "/", None, 0o755, True))
        elif path.is_file():
            entries.append((rel_posix, path, expected_mode(rel_posix), False))
        else:
            raise ValueError(f"unsupported entry type: {path}")
    return entries


def pack(template_dir: Path = TEMPLATE_DIR, output: Path = DEFAULT_OUTPUT) -> Path:
    if not template_dir.is_dir():
        raise FileNotFoundError(f"template directory not found: {template_dir}")
    entries = collect_entries(template_dir)
    names = {name for name, _, _, is_dir in entries if not is_dir}
    missing = REQUIRED_FILES - names
    if missing:
        raise ValueError(f"template missing required files: {sorted(missing)}")

    output.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(output, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        for rel_posix, src, mode, is_dir in entries:
            info = make_zipinfo(rel_posix, mode, is_dir)
            if is_dir:
                zf.writestr(info, b"")
            else:
                assert src is not None
                zf.writestr(info, normalize_lf(src.read_bytes()))

    verify_zip(output)
    return output


def verify_zip(output: Path) -> None:
    with zipfile.ZipFile(output, "r") as zf:
        bad = zf.testzip()
        if bad is not None:
            raise ValueError(f"corrupt zip entry: {bad}")
        names = {info.filename for info in zf.infolist() if not info.is_dir()}
        missing = REQUIRED_FILES - names
        if missing:
            raise ValueError(f"zip missing required files: {sorted(missing)}")
        for info in zf.infolist():
            mode = (info.external_attr >> 16) & 0o777
            if mode != expected_mode(info.filename.rstrip("/")):
                raise ValueError(
                    f"unexpected Unix mode for {info.filename}: {oct(mode)}"
                )
            if info.create_system != 3:
                raise ValueError(f"non-Unix create_system for {info.filename}")
            if not info.is_dir():
                data = zf.read(info.filename)
                if b"\r" in data:
                    raise ValueError(f"non-LF line ending in {info.filename}")
                if info.filename.endswith(".sh") or info.filename.startswith("bin/"):
                    if b"\n" not in data or not data.startswith(b"#!"):
                        raise ValueError(f"missing shebang in {info.filename}")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Pack HyperFonts KernelSU module zip")
    parser.add_argument(
        "-o",
        "--output",
        type=Path,
        default=DEFAULT_OUTPUT,
        help=f"output zip path (default: {DEFAULT_OUTPUT})",
    )
    args = parser.parse_args(argv)
    result = pack(output=args.output)
    print(f"PACKED {result} ({result.stat().st_size} bytes)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
