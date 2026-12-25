#!/usr/bin/env python3
"""Read-only OpenType / SFNT / TTC inspector (Python standard library only).

Supports TTF, OTF and TTC containers:
  - name (Windows UTF-16BE, Unicode, Macintosh encodings)
  - OS/2 (usWeightClass, fsSelection)
  - fvar (variable axes and named instances)
  - cmap (format 4 and format 12, BMP + supplementary planes)
  - character coverage for the recommended mixed-script sample and Unicode blocks
"""

from __future__ import annotations

import argparse
import bisect
import hashlib
import json
import os
import struct
from dataclasses import dataclass, field
from typing import Any, Iterable

SAMPLE_TEXT = "今天 09:41，电量 85% · HyperFonts 你好，世界！￥128.00 𠮷 😊"

# (key, label, first_codepoint, last_codepoint)
COVERAGE_BLOCKS: tuple[tuple[str, str, int, int], ...] = (
    ("basic_latin", "基础拉丁 (U+0021-007E)", 0x0021, 0x007E),
    ("digits", "数字 (U+0030-0039)", 0x0030, 0x0039),
    ("common_cjk_punctuation", "常用中文标点 (U+3000-303F, U+FF00-FFEF)", 0x3000, 0x303F),
    ("fullwidth_forms", "全角字符 (U+FF00-FFEF)", 0xFF00, 0xFFEF),
    ("cjk_unified_ideographs_bmp", "CJK 统一表意文字 BMP (U+4E00-9FFF)", 0x4E00, 0x9FFF),
    ("cjk_extension_b", "CJK 扩展 B (U+20000-2A6DF)", 0x20000, 0x2A6DF),
    ("symbols", "符号 (U+2000-206F, U+20A0-27BF)", 0x2000, 0x27BF),
    ("emoji", "Emoji 及补充平面图形 (U+1F000-1FAFF)", 0x1F000, 0x1FAFF),
)

_MAC_CODECS = {
    0: "mac_roman",
    1: "shift_jis",
    2: "big5",
    3: "euc_kr",
    25: "gb2312",
}

# Preferred language order for name selection.
_WIN_LANG_SCORE = {
    0x0409: 0,  # en-US
    0x0809: 1,  # en-GB
    0x0804: 2,  # zh-CN
    0x0404: 3,  # zh-TW
    0x0C04: 4,  # zh-HK
    0x1004: 5,  # zh-SG
}
_MAC_LANG_SCORE = {
    0: 0,   # English
    33: 2,  # zh-Hans
    19: 3,  # zh-Hant
}


class ParseError(Exception):
    """Raised for malformed or truncated binary font structures."""


class _Reader:
    def __init__(self, data: bytes) -> None:
        self.data = data

    def _slice(self, offset: int, length: int) -> bytes:
        if offset < 0 or length < 0 or offset + length > len(self.data):
            raise ParseError(f"out of bounds: offset={offset}, length={length}, size={len(self.data)}")
        return self.data[offset:offset + length]

    def u8(self, offset: int) -> int:
        return self._slice(offset, 1)[0]

    def u16(self, offset: int) -> int:
        return struct.unpack(">H", self._slice(offset, 2))[0]

    def s16(self, offset: int) -> int:
        return struct.unpack(">h", self._slice(offset, 2))[0]

    def u32(self, offset: int) -> int:
        return struct.unpack(">I", self._slice(offset, 4))[0]

    def s32(self, offset: int) -> int:
        return struct.unpack(">i", self._slice(offset, 4))[0]

    def fixed(self, offset: int) -> float:
        return self.s32(offset) / 65536.0

    def tag(self, offset: int) -> str:
        return self._slice(offset, 4).decode("latin-1")

    def raw(self, offset: int, length: int) -> bytes:
        return self._slice(offset, length)


def merge_ranges(ranges: Iterable[tuple[int, int]]) -> list[tuple[int, int]]:
    """Merge overlapping or adjacent inclusive codepoint intervals."""
    ordered = sorted((lo, hi) for lo, hi in ranges if lo <= hi)
    merged: list[tuple[int, int]] = []
    for lo, hi in ordered:
        if merged and lo <= merged[-1][1] + 1:
            merged[-1] = (merged[-1][0], max(merged[-1][1], hi))
        else:
            merged.append((lo, hi))
    return merged


@dataclass
class CmapCoverage:
    """Sorted inclusive codepoint intervals backed by one or more cmap subtables."""

    formats: list[int] = field(default_factory=list)
    ranges: list[tuple[int, int]] = field(default_factory=list)

    def supports(self, codepoint: int) -> bool:
        starts = [lo for lo, _ in self.ranges]
        idx = bisect.bisect_right(starts, codepoint) - 1
        if idx < 0:
            return False
        return codepoint <= self.ranges[idx][1]

    def count_in(self, low: int, high: int) -> int:
        total = 0
        for lo, hi in self.ranges:
            if hi < low:
                continue
            if lo > high:
                break
            total += min(hi, high) - max(lo, low) + 1
        return total

    @property
    def primary_format(self) -> int | None:
        return max(self.formats) if self.formats else None

    @property
    def codepoint_count(self) -> int:
        return sum(hi - lo + 1 for lo, hi in self.ranges)

    def to_dict(self) -> dict[str, Any]:
        return {
            "formats": sorted(set(self.formats)),
            "primary_format": self.primary_format,
            "range_count": len(self.ranges),
            "codepoint_count": self.codepoint_count,
            "ranges": [[lo, hi] for lo, hi in self.ranges[:256]],
            "ranges_truncated": len(self.ranges) > 256,
        }


def decode_name_string(platform_id: int, encoding_id: int, raw: bytes) -> str:
    """Decode an OpenType name record using platform/encoding rules."""
    if platform_id == 3 or platform_id == 0:
        # Windows (0, 1, 10) and Unicode platform use UTF-16BE in practice.
        return raw.decode("utf-16-be", errors="replace")
    if platform_id == 1:
        codec = _MAC_CODECS.get(encoding_id)
        if codec:
            try:
                return raw.decode(codec, errors="replace")
            except LookupError:
                pass
        return raw.decode("mac_roman", errors="replace")
    if len(raw) % 2 == 0:
        try:
            return raw.decode("utf-16-be", errors="replace")
        except UnicodeError:
            pass
    return raw.decode("latin-1", errors="replace")


def _name_language_score(platform_id: int, language_id: int) -> int:
    if platform_id == 3:
        return _WIN_LANG_SCORE.get(language_id, 100)
    if platform_id == 1:
        return _MAC_LANG_SCORE.get(language_id, 100)
    return 100


def _name_platform_score(platform_id: int) -> int:
    return {3: 0, 0: 1, 1: 2}.get(platform_id, 3)


def _is_chinese_language(platform_id: int, language_id: int) -> bool:
    if platform_id == 3:
        return (language_id & 0x03FF) == 0x0004 or language_id == 0x0804
    if platform_id == 1:
        return language_id in (19, 33)
    return False


@dataclass
class NameRecord:
    platform_id: int
    encoding_id: int
    language_id: int
    name_id: int
    text: str


def parse_name_table(table: bytes) -> list[NameRecord]:
    reader = _Reader(table)
    fmt = reader.u16(0)
    count = reader.u16(2)
    string_offset = reader.u16(4)
    if fmt not in (0, 1):
        raise ParseError(f"unsupported name table format: {fmt}")
    records: list[NameRecord] = []
    for i in range(count):
        pos = 6 + 12 * i
        platform_id = reader.u16(pos)
        encoding_id = reader.u16(pos + 2)
        language_id = reader.u16(pos + 4)
        name_id = reader.u16(pos + 6)
        length = reader.u16(pos + 8)
        offset = reader.u16(pos + 10)
        start = string_offset + offset
        raw = reader.raw(start, length)
        records.append(
            NameRecord(
                platform_id, encoding_id, language_id, name_id,
                decode_name_string(platform_id, encoding_id, raw),
            )
        )
    return records


def select_names(records: list[NameRecord]) -> tuple[dict[str, str], dict[str, str]]:
    """Return (preferred names by name_id, best Chinese names by name_id)."""
    preferred: dict[str, str] = {}
    chinese: dict[str, str] = {}
    for rec in records:
        key = str(rec.name_id)
        rank = (
            _name_language_score(rec.platform_id, rec.language_id),
            _name_platform_score(rec.platform_id),
            rec.encoding_id,
        )
        if key not in preferred or rank < preferred[key][0]:
            preferred[key] = (rank, rec.text)
        if _is_chinese_language(rec.platform_id, rec.language_id):
            if key not in chinese or rank < chinese[key][0]:
                chinese[key] = (rank, rec.text)
    return (
        {k: v[1] for k, v in preferred.items()},
        {k: v[1] for k, v in chinese.items()},
    )


def parse_cmap_format4(reader: _Reader, offset: int) -> list[tuple[int, int]]:
    fmt = reader.u16(offset)
    if fmt != 4:
        raise ParseError(f"expected cmap format 4, got {fmt}")
    seg_count = reader.u16(offset + 6) // 2
    end_codes_pos = offset + 14
    start_codes_pos = end_codes_pos + 2 * seg_count + 2
    id_deltas_pos = start_codes_pos + 2 * seg_count
    id_range_offsets_pos = id_deltas_pos + 2 * seg_count
    ranges: list[tuple[int, int]] = []
    for i in range(seg_count):
        try:
            start = reader.u16(start_codes_pos + 2 * i)
            end = reader.u16(end_codes_pos + 2 * i)
            if start == 0xFFFF and end == 0xFFFF:
                continue
            delta = reader.s16(id_deltas_pos + 2 * i)
            ro_pos = id_range_offsets_pos + 2 * i
            ro = reader.u16(ro_pos)
            covered: list[int] = []
            for cp in range(start, end + 1):
                if ro == 0:
                    gid = (cp + delta) & 0xFFFF
                else:
                    glyph_pos = ro_pos + ro + 2 * (cp - start)
                    gid = reader.u16(glyph_pos)
                if gid != 0:
                    covered.append(cp)
            for lo, hi in _runs(covered):
                ranges.append((lo, hi))
        except ParseError:
            continue
    return ranges


def _runs(values: Iterable[int]) -> Iterable[tuple[int, int]]:
    lo: int | None = None
    prev: int | None = None
    for value in values:
        if lo is None:
            lo = prev = value
        elif value == prev + 1:
            prev = value
        else:
            yield lo, prev
            lo = prev = value
    if lo is not None and prev is not None:
        yield lo, prev


def parse_cmap_format12(reader: _Reader, offset: int) -> list[tuple[int, int]]:
    fmt = reader.u16(offset)
    if fmt != 12:
        raise ParseError(f"expected cmap format 12, got {fmt}")
    num_groups = reader.u32(offset + 12)
    ranges: list[tuple[int, int]] = []
    for i in range(num_groups):
        pos = offset + 16 + 12 * i
        start = reader.u32(pos)
        end = reader.u32(pos + 4)
        start_glyph = reader.u32(pos + 8)
        if start <= end and start_glyph != 0:
            ranges.append((start, end))
    return ranges


def parse_cmap_table(table: bytes) -> CmapCoverage:
    reader = _Reader(table)
    num_tables = reader.u16(2)
    ranges: list[tuple[int, int]] = []
    formats: list[int] = []
    for i in range(num_tables):
        pos = 4 + 8 * i
        platform_id = reader.u16(pos)
        encoding_id = reader.u16(pos + 2)
        sub_offset = reader.u32(pos + 4)
        if sub_offset + 2 > len(table):
            continue
        fmt = reader.u16(sub_offset)
        try:
            if fmt == 4:
                ranges.extend(parse_cmap_format4(reader, sub_offset))
                formats.append(4)
            elif fmt == 12:
                ranges.extend(parse_cmap_format12(reader, sub_offset))
                formats.append(12)
        except ParseError:
            # Ignore a single broken subtable; other encodings may still be valid.
            continue
        _ = (platform_id, encoding_id)
    return CmapCoverage(formats=formats, ranges=merge_ranges(ranges))


def parse_os2_table(table: bytes) -> dict[str, Any]:
    reader = _Reader(table)
    version = reader.u16(0)
    result: dict[str, Any] = {"version": version}
    if len(table) >= 8:
        result["usWeightClass"] = reader.u16(4)
        result["usWidthClass"] = reader.u16(6)
    if len(table) >= 64:
        fs_selection = reader.u16(62)
        result["fsSelection"] = fs_selection
        result["bold"] = bool(fs_selection & (1 << 5))
        result["italic"] = bool(fs_selection & 1)
        result["regular"] = bool(fs_selection & (1 << 6))
    return result


def parse_fvar_table(table: bytes, names: dict[str, str]) -> dict[str, Any]:
    reader = _Reader(table)
    axes_offset = reader.u16(4)
    axis_count = reader.u16(8)
    axis_size = reader.u16(10)
    instance_count = reader.u16(12)
    instance_size = reader.u16(14)
    axes: list[dict[str, Any]] = []
    for i in range(axis_count):
        pos = axes_offset + i * axis_size
        tag = reader.tag(pos)
        name_id = reader.u16(pos + 16)
        axes.append({
            "tag": tag,
            "minValue": reader.fixed(pos + 4),
            "defaultValue": reader.fixed(pos + 8),
            "maxValue": reader.fixed(pos + 12),
            "nameID": name_id,
            "name": names.get(str(name_id)),
        })
    instances: list[dict[str, Any]] = []
    for i in range(instance_count):
        pos = axes_offset + axis_count * axis_size + i * instance_size
        subfamily_name_id = reader.u16(pos)
        coordinates: dict[str, float] = {}
        for axis_index, axis in enumerate(axes):
            coordinates[axis["tag"]] = reader.fixed(pos + 4 + 4 * axis_index)
        post_script_id = None
        if instance_size >= 4 + 4 * axis_count + 2:
            post_script_id = reader.u16(pos + 4 + 4 * axis_count)
        instances.append({
            "name": names.get(str(subfamily_name_id)) or names.get(str(post_script_id)),
            "subfamilyNameID": subfamily_name_id,
            "postScriptNameID": post_script_id,
            "coordinates": coordinates,
        })
    return {"axes": axes, "instances": instances}


def analyse_sample(coverage: CmapCoverage, sample: str = SAMPLE_TEXT) -> dict[str, Any]:
    chars: list[dict[str, Any]] = []
    covered_unique: set[str] = set()
    missing_unique: set[str] = set()
    for index, char in enumerate(sample):
        cp = ord(char)
        covered = coverage.supports(cp)
        chars.append({
            "index": index,
            "char": char,
            "codepoint": f"U+{cp:04X}",
            "covered": covered,
        })
        (covered_unique if covered else missing_unique).add(char)
    total = len(sample)
    return {
        "sample": sample,
        "character_count": total,
        "covered_count": sum(1 for item in chars if item["covered"]),
        "missing_count": sum(1 for item in chars if not item["covered"]),
        "coverage_ratio": round(sum(1 for item in chars if item["covered"]) / total, 4) if total else 1.0,
        "unique_covered": sorted(covered_unique),
        "unique_missing": sorted(missing_unique),
        "characters": chars,
    }


def analyse_blocks(coverage: CmapCoverage) -> list[dict[str, Any]]:
    result: list[dict[str, Any]] = []
    for key, label, low, high in COVERAGE_BLOCKS:
        total = high - low + 1
        covered = coverage.count_in(low, high)
        result.append({
            "block": key,
            "label": label,
            "range": [f"U+{low:04X}", f"U+{high:04X}"],
            "total": total,
            "covered": covered,
            "ratio": round(covered / total, 4) if total else 0.0,
        })
    return result


@dataclass
class FontFace:
    index: int
    family_name: str | None = None
    subfamily_name: str | None = None
    full_name: str | None = None
    post_script_name: str | None = None
    family_name_zh: str | None = None
    us_weight_class: int | None = None
    fs_selection: int | None = None
    fvar: dict[str, Any] = field(default_factory=lambda: {"axes": [], "instances": []})
    cmap: CmapCoverage = field(default_factory=CmapCoverage)
    names: dict[str, str] = field(default_factory=dict)
    chinese_names: dict[str, str] = field(default_factory=dict)
    name_records: list[dict[str, Any]] = field(default_factory=list)
    parse_errors: list[str] = field(default_factory=list)

    @property
    def sample_coverage(self) -> dict[str, Any]:
        return analyse_sample(self.cmap)

    @property
    def block_coverage(self) -> list[dict[str, Any]]:
        return analyse_blocks(self.cmap)

    def to_dict(self) -> dict[str, Any]:
        return {
            "index": self.index,
            "familyName": self.family_name,
            "subfamilyName": self.subfamily_name,
            "fullName": self.full_name,
            "postScriptName": self.post_script_name,
            "familyNameZh": self.family_name_zh,
            "usWeightClass": self.us_weight_class,
            "fsSelection": self.fs_selection,
            "fvar": self.fvar,
            "cmap": self.cmap.to_dict(),
            "names": self.names,
            "chineseNames": self.chinese_names,
            "nameRecords": self.name_records,
            "sampleCoverage": self.sample_coverage,
            "blockCoverage": self.block_coverage,
            "parseErrors": self.parse_errors,
        }


@dataclass
class FontInspection:
    source: str
    file_size: int
    sha256: str
    format: str
    ttc_num_fonts: int | None = None
    fonts: list[FontFace] = field(default_factory=list)
    parse_errors: list[str] = field(default_factory=list)

    def to_dict(self) -> dict[str, Any]:
        return {
            "source": self.source,
            "fileSize": self.file_size,
            "sha256": self.sha256,
            "format": self.format,
            "ttcNumFonts": self.ttc_num_fonts,
            "fonts": [face.to_dict() for face in self.fonts],
            "parseErrors": self.parse_errors,
        }


def _sfnt_format(tag: bytes) -> str:
    if tag in (b"\x00\x01\x00\x00", b"true", b"typ1"):
        return "TTF"
    if tag == b"OTTO":
        return "OTF"
    return "UNKNOWN"


def parse_sfnt_face(data: bytes, sfnt_offset: int, index: int) -> FontFace:
    reader = _Reader(data)
    face = FontFace(index=index)
    try:
        sfnt_tag = reader.raw(sfnt_offset, 4)
        num_tables = reader.u16(sfnt_offset + 4)
        tables: dict[str, tuple[int, int]] = {}
        for i in range(num_tables):
            pos = sfnt_offset + 12 + 16 * i
            tag = reader.tag(pos)
            table_offset = reader.u32(pos + 8)
            table_length = reader.u32(pos + 12)
            tables[tag] = (table_offset, table_length)

        if "name" in tables:
            off, length = tables["name"]
            records = parse_name_table(reader.raw(off, length))
            face.name_records = [
                {
                    "platformID": r.platform_id,
                    "encodingID": r.encoding_id,
                    "languageID": r.language_id,
                    "nameID": r.name_id,
                    "text": r.text,
                }
                for r in records
            ]
            face.names, face.chinese_names = select_names(records)
            face.family_name = face.names.get("16") or face.names.get("1")
            face.subfamily_name = face.names.get("17") or face.names.get("2")
            face.full_name = face.names.get("4")
            face.post_script_name = face.names.get("6")
            face.family_name_zh = face.chinese_names.get("16") or face.chinese_names.get("1")

        if "OS/2" in tables:
            off, length = tables["OS/2"]
            os2 = parse_os2_table(reader.raw(off, length))
            face.us_weight_class = os2.get("usWeightClass")
            face.fs_selection = os2.get("fsSelection")

        if "fvar" in tables:
            off, length = tables["fvar"]
            face.fvar = parse_fvar_table(reader.raw(off, length), face.names)

        if "cmap" in tables:
            off, length = tables["cmap"]
            face.cmap = parse_cmap_table(reader.raw(off, length))
    except ParseError as exc:
        face.parse_errors.append(str(exc))
    return face


def inspect_font_bytes(data: bytes, source: str = "<memory>") -> FontInspection:
    """Inspect a TTF, OTF or TTC font from raw bytes without modifying anything."""
    fmt = "UNKNOWN"
    faces: list[FontFace] = []
    ttc_num_fonts: int | None = None
    errors: list[str] = []
    try:
        reader = _Reader(data)
        tag = reader.raw(0, 4)
        if tag == b"ttcf":
            fmt = "TTC"
            ttc_num_fonts = reader.u32(8)
            for index in range(ttc_num_fonts):
                sfnt_offset = reader.u32(12 + 4 * index)
                faces.append(parse_sfnt_face(data, sfnt_offset, index))
        else:
            fmt = _sfnt_format(tag)
            faces.append(parse_sfnt_face(data, 0, 0))
    except ParseError as exc:
        errors.append(str(exc))
    return FontInspection(
        source=source,
        file_size=len(data),
        sha256=hashlib.sha256(data).hexdigest(),
        format=fmt,
        ttc_num_fonts=ttc_num_fonts,
        fonts=faces,
        parse_errors=errors,
    )


def inspect_font_file(path: str) -> FontInspection:
    with open(path, "rb") as handle:
        data = handle.read()
    return inspect_font_bytes(data, source=os.path.basename(path))


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Read-only SFNT/TTF/OTF/TTC inspector")
    parser.add_argument("fonts", nargs="+", help="font files to inspect")
    parser.add_argument("--json", action="store_true", help="output JSON")
    args = parser.parse_args(argv)
    results = [inspect_font_file(path).to_dict() for path in args.fonts]
    if args.json:
        print(json.dumps(results, ensure_ascii=False, indent=2))
    else:
        for result in results:
            print(f"{result['source']}: {result['format']} {result['fileSize']} bytes")
            for face in result["fonts"]:
                print(
                    f"  [{face['index']}] {face['familyName']} / {face['subfamilyName']} "
                    f"weight={face['usWeightClass']} cmap={face['cmap']['formats']} "
                    f"axes={[a['tag'] for a in face['fvar']['axes']]}"
                )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
