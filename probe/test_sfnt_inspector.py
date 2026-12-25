#!/usr/bin/env python3
"""Offline unit tests for the HyperFonts M0 probe tool suite."""

from __future__ import annotations

import hashlib
import json
import os
import re
import shutil
import struct
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

PROBE_DIR = Path(__file__).resolve().parent
sys.path.insert(0, str(PROBE_DIR))

import run_probe  # noqa: E402
import sfnt_inspector  # noqa: E402


# ---------------------------------------------------------------------------
# Minimal valid SFNT / TTC binary builders
# ---------------------------------------------------------------------------

def u16(value: int) -> bytes:
    return struct.pack(">H", value)


def s16(value: int) -> bytes:
    return struct.pack(">h", value)


def u32(value: int) -> bytes:
    return struct.pack(">I", value)


def fixed(value: float) -> bytes:
    return struct.pack(">i", int(round(value * 65536)))


def checksum(data: bytes) -> int:
    padded = data + b"\x00" * ((4 - len(data) % 4) % 4)
    return sum(struct.unpack(f">{len(padded) // 4}I", padded)) & 0xFFFFFFFF


def build_head() -> bytes:
    return (
        u32(0x00010000) + u32(0x00010000) + u32(0) + u32(0x5F0F3CF5)
        + u16(3) + u16(1000)
        + b"\x00" * 16  # created / modified
        + s16(0) + s16(0) + s16(1000) + s16(1000)
        + u16(0) + u16(8) + s16(2) + s16(0) + s16(0)
    )


def build_maxp(num_glyphs: int = 100) -> bytes:
    return u32(0x00010000) + u16(num_glyphs) + b"\x00" * 26


def build_name_table(records: list[tuple[int, int, int, int, str]]) -> bytes:
    encoded: list[tuple[int, int, int, int, bytes]] = []
    for platform_id, encoding_id, language_id, name_id, text in records:
        if platform_id in (0, 3):
            raw = text.encode("utf-16-be")
        elif platform_id == 1:
            raw = text.encode("mac_roman", errors="replace")
        else:
            raw = text.encode("latin-1", errors="replace")
        encoded.append((platform_id, encoding_id, language_id, name_id, raw))
    string_offset = 6 + 12 * len(encoded)
    storage = bytearray()
    name_records = bytearray()
    for platform_id, encoding_id, language_id, name_id, raw in encoded:
        name_records += (
            u16(platform_id) + u16(encoding_id) + u16(language_id)
            + u16(name_id) + u16(len(raw)) + u16(len(storage))
        )
        storage += raw
    return u16(0) + u16(len(encoded)) + u16(string_offset) + bytes(name_records) + bytes(storage)


def build_os2(weight: int = 400, fs_selection: int = 0x0040) -> bytes:
    buf = bytearray(96)
    buf[0:2] = u16(4)
    buf[4:6] = u16(weight)
    buf[6:8] = u16(5)
    buf[62:64] = u16(fs_selection)
    return bytes(buf)


def build_fvar(
    axes: list[tuple[str, float, float, float, int]],
    instances: list[tuple[int, dict[str, float], int]],
) -> bytes:
    axis_count = len(axes)
    instance_count = len(instances)
    axis_size = 20
    instance_size = 4 + 4 * axis_count + 2
    axes_offset = 16
    header = (
        u16(1) + u16(0) + u16(axes_offset) + u16(0)
        + u16(axis_count) + u16(axis_size)
        + u16(instance_count) + u16(instance_size)
    )
    axis_bytes = bytearray()
    for tag, low, default, high, name_id in axes:
        axis_bytes += (
            tag.encode("ascii") + fixed(low) + fixed(default) + fixed(high)
            + u16(0) + u16(name_id)
        )
    instance_bytes = bytearray()
    for subfamily_name_id, coords, ps_name_id in instances:
        instance_bytes += u16(subfamily_name_id) + u16(0)
        for tag, _, _, _, _ in axes:
            instance_bytes += fixed(coords[tag])
        instance_bytes += u16(ps_name_id)
    return header + bytes(axis_bytes) + bytes(instance_bytes)


def build_cmap_format4(segments: list[tuple[int, int]]) -> bytes:
    segs = list(segments) + [(0xFFFF, 0xFFFF)]
    seg_count = len(segs)
    end_codes = b"".join(u16(end) for _, end in segs)
    start_codes = b"".join(u16(start) for start, _ in segs)
    deltas = b"".join(s16(1) for _ in segs)
    range_offsets = b"".join(u16(0) for _ in segs)
    body = u16(4) + u16(16 + 8 * seg_count) + u16(0) + u16(seg_count * 2)
    body += u16(0) + u16(0) + u16(0)
    body += end_codes + u16(0) + start_codes + deltas + range_offsets
    return body


def build_cmap_format12(groups: list[tuple[int, int, int]]) -> bytes:
    body = u16(12) + u16(0) + u32(16 + 12 * len(groups)) + u32(0) + u32(len(groups))
    for start, end, start_glyph in groups:
        body += u32(start) + u32(end) + u32(start_glyph)
    return body


def build_cmap_table() -> bytes:
    fmt4 = build_cmap_format4([
        (0x0020, 0x0024), (0x0026, 0x007E),  # '%' U+0025 intentionally absent
        (0x00A5, 0x00A5), (0x00B7, 0x00B7),
        (0x3000, 0x303F), (0x4E00, 0x9FFF), (0xFF00, 0xFFEF),
    ])
    fmt12 = build_cmap_format12([
        (0x0020, 0x0024, 1), (0x0026, 0x007E, 6),
        (0x4E00, 0x9FFF, 100), (0xFF00, 0xFFEF, 22000),
        (0x1F300, 0x1FAFF, 50000),
        (0x20000, 0x2A6DF, 60000),
    ])
    offset = 4 + 8 * 2
    header = u16(0) + u16(2) + u16(3) + u16(1) + u32(offset)
    header += u16(3) + u16(10) + u32(offset + len(fmt4))
    return header + fmt4 + fmt12


def build_sfnt(tables: dict[str, bytes], sfnt_tag: bytes = b"\x00\x01\x00\x00") -> bytes:
    tags = sorted(tables.keys())
    num_tables = len(tags)
    entry_selector = 0
    while (1 << (entry_selector + 1)) <= num_tables:
        entry_selector += 1
    search_range = (1 << entry_selector) * 16
    range_shift = num_tables * 16 - search_range
    header = sfnt_tag + u16(num_tables) + u16(search_range) + u16(entry_selector) + u16(range_shift)
    table_dir_size = 16 * num_tables
    offset = 12 + table_dir_size
    records = bytearray()
    body = bytearray()
    for tag in tags:
        data = tables[tag]
        records += tag.encode("ascii") + u32(checksum(data)) + u32(offset) + u32(len(data))
        body += data
        pad = (4 - len(data) % 4) % 4
        body += b"\x00" * pad
        offset += len(data) + pad
    return header + bytes(records) + bytes(body)


def build_ttc(fonts: list[bytes]) -> bytes:
    header = b"ttcf" + u16(1) + u16(0) + u32(len(fonts))
    offset = 12 + 4 * len(fonts)
    offsets = bytearray()
    body = bytearray()
    for font in fonts:
        offsets += u32(offset)
        # In TTC files, SFNT table directory offsets are relative to the TTC start.
        num_tables = struct.unpack(">H", font[4:6])[0]
        adjusted = bytearray(font)
        for i in range(num_tables):
            pos = 12 + 16 * i + 8
            old_offset = struct.unpack(">I", font[pos:pos + 4])[0]
            adjusted[pos:pos + 4] = u32(old_offset + offset)
        body += adjusted
        pad = (4 - len(adjusted) % 4) % 4
        body += b"\x00" * pad
        offset += len(adjusted) + pad
    return header + bytes(offsets) + bytes(body)


def build_sample_ttf(
    family_en: str = "Test MiSans",
    family_zh: str = "测试小米兰亭",
    weight: int = 400,
    postscript: str = "TestMiSans-Regular",
    sfnt_tag: bytes = b"\x00\x01\x00\x00",
) -> bytes:
    name_records = [
        (3, 1, 0x0409, 1, family_en),
        (3, 1, 0x0409, 2, "Regular"),
        (3, 1, 0x0409, 4, f"{family_en} Regular"),
        (3, 1, 0x0409, 6, postscript),
        (3, 1, 0x0409, 16, family_en),
        (3, 1, 0x0409, 17, "Regular"),
        (3, 1, 0x0804, 1, family_zh),
        (3, 1, 0x0804, 16, family_zh),
        (3, 1, 0x0804, 2, "常规"),
        (3, 1, 0x0804, 4, f"{family_zh} 常规"),
        (0, 3, 0, 1, "Unicode Test Family"),
        (1, 0, 0, 1, "MacTestFamily"),
    ]
    fvar = build_fvar(
        axes=[("wght", 100.0, 400.0, 900.0, 256), ("wdth", 75.0, 100.0, 125.0, 257)],
        instances=[
            (258, {"wght": 400.0, "wdth": 100.0}, 259),
            (260, {"wght": 700.0, "wdth": 100.0}, 261),
        ],
    )
    return build_sfnt({
        "head": build_head(),
        "maxp": build_maxp(),
        "name": build_name_table(name_records),
        "OS/2": build_os2(weight=weight, fs_selection=0x0040 if weight == 400 else 0x0020),
        "fvar": fvar,
        "cmap": build_cmap_table(),
    }, sfnt_tag=sfnt_tag)


# ---------------------------------------------------------------------------
# Mock raw probe output
# ---------------------------------------------------------------------------

TEST_SERIAL = "ZA3ABCDEFGH123456"
TEST_FINGERPRINT = "xiaomi/popsicle/2509FPN0BC:17/OS4.0.1.0.ABC:user/release-keys"
TEST_DISPLAY_ID = "OS4.0.1.0.ABC.XMOCNXM"


def section(name: str, body: str) -> str:
    return (
        f"===HYPERFONTS_SECTION_START:{name}===\n"
        f"{body.strip()}\n"
        f"===HYPERFONTS_SECTION_END:{name}===\n"
    )


MOCK_XML = """<?xml version="1.0" encoding="utf-8"?>
<familyset version="23">
  <family name="sans-serif">
    <font weight="400" style="normal" index="0">Roboto-Regular.ttf</font>
    <font weight="700" style="normal">Roboto-Bold.ttf</font>
  </family>
  <family name="sans-serif">
    <font weight="400" style="normal" fallbackFor="zh-Hans" index="0">MiSans-Regular.ttf</font>
    <font weight="700" style="normal" fallbackFor="zh-Hans">MiSans-Bold.ttf</font>
  </family>
  <family name="sans-serif">
    <font weight="400" style="normal" fallbackFor="zh-Hant">MiSans-TC-Regular.ttf</font>
  </family>
  <family name="monospace">
    <font weight="400" style="normal">DroidSansMono.ttf</font>
  </family>
  <family name="emoji">
    <font weight="400" style="normal">NotoColorEmoji.ttf</font>
  </family>
  <family name="symbols">
    <font weight="400" style="normal">NotoSymbols.ttf</font>
  </family>
  <family name="digits">
    <font weight="400" style="normal" axis="tnum=1">MiSans-Digits.ttf</font>
  </family>
  <alias name="sans-serif-light" to="sans-serif" weight="300" />
</familyset>
"""

MOCK_MISANS_VF_XML = """<?xml version="1.0" encoding="utf-8"?>
<misans-variable-fonts version="1">
  <variable-font name="MiSansVF" file="MiSansVF.ttf" axis="wght=100..950" />
  <font name="MiSansVF_Overlay" file="MiSansVF_Overlay.ttf" weight="400" />
</misans-variable-fonts>
"""

MOCK_FONT_SHA = hashlib.sha256(build_sample_ttf()).hexdigest()


def build_mock_raw(root: bool = True) -> str:
    device_meta = "\n".join([
        f"ro.build.display.id={TEST_DISPLAY_ID}",
        f"ro.build.fingerprint={TEST_FINGERPRINT}",
        "ro.build.version.release=17",
        "ro.build.version.sdk=37",
        "ro.mi.os.version.name=HyperOS 4.0",
        "ro.mi.os.version.incremental=OS4.0.1.0.ABC",
        "ro.product.model=2509FPN0BC",
        "ro.product.device=popsicle",
        f"ro.serialno={TEST_SERIAL}",
        "uname=Linux localhost 6.12.0 #1 SMP PREEMPT aarch64",
        "id=uid=0(root) gid=0(root) groups=0(root)" if root else "id=uid=2000(shell) gid=2000(shell)",
    ])
    rootmod = "\n".join([
        "CURRENT_ID=uid=0(root) gid=0(root)" if root else "CURRENT_ID=uid=2000(shell)",
        "SU_V=v1.0.0",
        "SU_V_UPPER=37000",
        "KSUD_VERSION=1.2.3",
        "MODULE_BASE=/data/adb/modules",
        "MODULE_DIR=/data/adb/modules/ksu_module_sukisu",
        "MODULE_PROP_BEGIN",
        "id=ksu_module_sukisu",
        "name=SukiSU Ultra",
        "version=v1.2.3",
        "MODULE_PROP_END",
        "MODULE_SCRIPT=metainstall.sh",
        "MODULE_SCRIPT=metamount.sh",
        "META_FONT_REF=system/fonts",
        "META_FONT_REF=system/etc/fonts.xml",
        "MODULE_DIR=/data/adb/modules/hyperfonts",
        "MODULE_PROP_BEGIN",
        "id=hyperfonts",
        "name=HyperFonts",
        "version=0.1",
        "MODULE_PROP_END",
        "MODULE_FONT_OVERRIDE=system/fonts",
        "MODULE_DIR=/data/adb/modules/unrelated_module",
        "MODULE_PROP_BEGIN",
        "id=unrelated_module",
        "name=Unrelated Secret Module",
        "version=9.9",
        "MODULE_PROP_END",
    ]) if root else ""
    mounts = "\n".join([
        "MOUNT_FILTER=font|overlay|adb|module|theme|miui|mi_ext|system/etc",
        "PROC_MOUNTS_BEGIN",
        "/dev/block/dm-0 /system ext4 ro,seclabel 0 0",
        "/data/adb/modules/hyperfonts/system/fonts /system/fonts overlay ro,lowerdir=/system/fonts 0 0",
        "PROC_MOUNTS_END",
        "PROC_MOUNTINFO_BEGIN",
        "123 45 0:66 / /system/fonts ro,noatime shared:12 - overlay overlay lowerdir=/system/fonts",
        "PROC_MOUNTINFO_END",
    ]) if root else ""
    theme = "\n".join([
        "THEME_PATH=/data/system/theme/fonts",
        "THEME_REALPATH=/data/system/theme/fonts",
        "THEME_LIST_BEGIN",
        "total 0",
        "THEME_LIST_END",
        "THEME_PATH=/data/system/theme",
        "THEME_REALPATH=/data/system/theme",
        "THEME_LIST_BEGIN",
        "drwxr-xr-x 2 root root 4096 2026-01-01 .",
        "THEME_LIST_END",
        "THEME_FONT_ITEMS_BEGIN",
        "THEME_FONT_ITEMS_END",
        "THEME_PATH=/data/fonts",
        "THEME_REALPATH=/data/fonts",
        "THEME_LIST_BEGIN",
        "drwxr-xr-x 2 root root 4096 2026-01-01 .",
        "THEME_LIST_END",
        "DATA_FONTS_TREE_BEGIN",
        "total 0",
        "DATA_FONTS_TREE_END",
    ]) if root else ""
    xml_body = "\n".join([
        "XML_FILE=/system/etc/fonts.xml",
        "XML_REALPATH=/system/etc/fonts.xml",
        f"XML_SIZE={len(MOCK_XML.encode('utf-8'))}",
        f"XML_SHA256={hashlib.sha256(MOCK_XML.encode('utf-8')).hexdigest()}",
        "XML_CONTENT_BEGIN",
        MOCK_XML.strip(),
        "XML_CONTENT_END",
    ]) if root else ""
    font_names = [
        "MiSans-Regular.ttf", "MiSans-Bold.ttf", "MiSans-TC-Regular.ttf",
        "Roboto-Regular.ttf", "Roboto-Bold.ttf", "DroidSansMono.ttf",
        "NotoColorEmoji.ttf", "NotoSymbols.ttf", "MiSans-Digits.ttf",
    ]
    font_entries = "\n".join(
        f"FONT_ENTRY=/system/fonts/{name}|size=1024|link=|real=/system/fonts/{name}"
        for name in font_names
    )
    sha_lines = "\n".join(
        f"{MOCK_FONT_SHA if name == 'MiSans-Regular.ttf' else '0' * 64}  /system/fonts/{name}"
        for name in font_names
    )
    font_dirs = "\n".join([
        "FONT_DIR=/system/fonts",
        font_entries,
        "FONT_DIR=/product/fonts",
        "FONT_DIR_STATE=<missing-or-unreadable>",
        "FONT_SHA256_BEGIN",
        sha_lines,
        "FONT_SHA256_END",
    ]) if root else ""
    runtime = "\n".join([
        "RUNTIME_DUMPSYS_FONT_BEGIN",
        "FontManager: default family sans-serif",
        "RUNTIME_DUMPSYS_FONT_END",
        "RUNTIME_SETTINGS_SYSTEM_BEGIN",
        "font_weight_adjustment=0.5",
        "RUNTIME_SETTINGS_SYSTEM_END",
        "RUNTIME_SETTINGS_SECURE_BEGIN",
        "RUNTIME_SETTINGS_SECURE_END",
        "RUNTIME_GETPROP_BEGIN",
        "[ro.system.font.config]: [/system/etc/fonts.xml]",
        "RUNTIME_GETPROP_END",
    ]) if root else ""

    return (
        section("device_meta", device_meta)
        + section("root_and_metamodule", rootmod)
        + section("mounts", mounts)
        + section("theme_and_data_fonts", theme)
        + section("xml_configs", xml_body)
        + section("font_dirs", font_dirs)
        + section("runtime_state", runtime)
        + "===HYPERFONTS_PROBE_COMPLETE===\n"
    )


def build_hyperos4_raw() -> str:
    """Mock raw output reflecting the first HyperOS 4 device probe findings."""
    sections = run_probe.parse_sections(build_mock_raw())

    def xml_block(path: str, body: str, link: str = "") -> str:
        payload = body.encode("utf-8")
        lines = [
            f"XML_FILE={path}",
            f"XML_LINK={link}",
            f"XML_REALPATH={path}",
            "XML_ACCESS=readable",
            f"XML_SIZE={len(payload)}",
            f"XML_SHA256={hashlib.sha256(payload).hexdigest()}",
            "XML_CONTENT_BEGIN",
            body.strip(),
            "XML_CONTENT_END",
        ]
        return "\n".join(lines)

    theme = "\n".join([
        "THEME_PATH=/data/system/theme/fonts",
        "THEME_LINK=",
        "THEME_REALPATH=/data/system/theme/fonts",
        "THEME_LIST_BEGIN",
        "lrwxrwxrwx 1 system_theme system_theme 43 2026-12-12 19:43 Roboto-Regular.ttf -> /data/system/theme/fonts/Roboto-Regular.ttf",
        "THEME_LIST_END",
        "THEME_PATH=/data/system/fonts",
        "THEME_LINK=",
        "THEME_REALPATH=/data/system/fonts",
        "THEME_LIST_BEGIN",
        "drwxrwxr-x 2 system_theme system_theme 3452 2026-12-12 19:43 theme_webview",
        "THEME_LIST_END",
        "THEME_PATH=/data/system/fonts/theme_webview",
        "THEME_LINK=",
        "THEME_REALPATH=/data/system/fonts/theme_webview",
        "THEME_LIST_BEGIN",
        "lrwxrwxrwx 1 system_theme system_theme 43 2026-12-12 19:43 Roboto-Regular.ttf -> /data/system/theme/fonts/Roboto-Regular.ttf",
        "lrwxrwxrwx 1 system_theme system_theme 31 2026-12-12 19:43 fonts.xml -> /system_ext/etc/hyper_fonts.xml",
        "lrwxrwxrwx 1 system_theme system_theme 40 2026-12-12 19:43 font_fallback.xml -> /system_ext/etc/hyper_font_fallback.xml",
        "THEME_LIST_END",
        "THEME_FONT_ITEMS_BEGIN",
        "THEME_FONT_ITEMS_END",
        "DATA_FONTS_TREE_BEGIN",
        "DATA_FONTS_TREE_END",
    ])
    xml_body = "\n".join([
        "\n".join([
            "XML_FILE=/system/etc/fonts.xml",
            "XML_LINK=/data/system/fonts/theme_webview/fonts.xml",
            "XML_REALPATH=/system_ext/etc/hyper_fonts.xml",
            "XML_ACCESS=readable",
            f"XML_SIZE={len(MOCK_XML.encode('utf-8'))}",
            f"XML_SHA256={hashlib.sha256(MOCK_XML.encode('utf-8')).hexdigest()}",
            "XML_CONTENT_BEGIN",
            MOCK_XML.strip(),
            "XML_CONTENT_END",
        ]),
        "\n".join([
            "XML_FILE=/system/etc/font_fallback.xml",
            "XML_LINK=/data/system/fonts/theme_webview/font_fallback.xml",
            "XML_REALPATH=/system_ext/etc/hyper_font_fallback.xml",
            "XML_ACCESS=<unreadable>",
            "XML_SIZE=",
            "XML_SHA256=",
        ]),
        xml_block("/system_ext/etc/miui_fonts.xml", MOCK_XML),
        xml_block("/product/etc/mi_fonts_customization.xml", MOCK_XML),
        xml_block("/product/etc/misans_variable_fonts.xml", MOCK_MISANS_VF_XML),
    ])
    font_dirs = sections["font_dirs"].replace(
        "FONT_SHA256_BEGIN",
        "FONT_ENTRY=/system/fonts/MiSansVF_Overlay.ttf|size=17508256|link=/data/system/fonts/theme_webview/Roboto-Regular.ttf|real=/data/system/theme/fonts/Roboto-Regular.ttf\n"
        "FONT_SHA256_BEGIN",
    )
    runtime = sections["runtime_state"].replace(
        "font_weight_adjustment=0.5",
        "font_weight_adjustment=0.5\n"
        "bitmap_scale_opt_pkg_list=com.zhihu.android,com.autonavi.minimap,com.tencent.mtt,com.netease.cloudmusic\n"
        "key_miui_font_weight_scale=50\n"
        "font_scale=1.0\n"
        "ui_mode_scale=1",
    )
    replacements = {
        "theme_and_data_fonts": theme,
        "xml_configs": xml_body,
        "font_dirs": font_dirs,
        "runtime_state": runtime,
    }
    return "".join(
        section(name, replacements.get(name, sections[name]))
        for name in run_probe.SECTION_NAMES
    ) + "===HYPERFONTS_PROBE_COMPLETE===\n"


# ---------------------------------------------------------------------------
# sfnt_inspector tests
# ---------------------------------------------------------------------------

class SfntInspectorTests(unittest.TestCase):
    def test_ttf_format_metadata_and_fvar(self) -> None:
        data = build_sample_ttf()
        result = sfnt_inspector.inspect_font_bytes(data, source="MiSans-Regular.ttf")
        self.assertEqual(result.format, "TTF")
        self.assertEqual(result.file_size, len(data))
        self.assertEqual(result.sha256, hashlib.sha256(data).hexdigest())
        self.assertEqual(len(result.fonts), 1)
        face = result.fonts[0]
        self.assertEqual(face.index, 0)
        self.assertEqual(face.family_name, "Test MiSans")
        self.assertEqual(face.family_name_zh, "测试小米兰亭")
        self.assertEqual(face.subfamily_name, "Regular")
        self.assertEqual(face.full_name, "Test MiSans Regular")
        self.assertEqual(face.post_script_name, "TestMiSans-Regular")
        self.assertEqual(face.us_weight_class, 400)
        self.assertEqual(face.fs_selection, 0x0040)
        self.assertTrue(face.to_dict()["familyNameZh"] == "测试小米兰亭")
        axes = face.fvar["axes"]
        self.assertEqual([a["tag"] for a in axes], ["wght", "wdth"])
        self.assertEqual((axes[0]["minValue"], axes[0]["defaultValue"], axes[0]["maxValue"]), (100.0, 400.0, 900.0))
        self.assertEqual(len(face.fvar["instances"]), 2)
        self.assertEqual(face.fvar["instances"][1]["coordinates"], {"wght": 700.0, "wdth": 100.0})
        self.assertEqual(face.parse_errors, [])

    def test_cmap_format4_and_format12_coverage(self) -> None:
        face = sfnt_inspector.inspect_font_bytes(build_sample_ttf()).fonts[0]
        self.assertEqual(face.cmap.primary_format, 12)
        self.assertEqual(set(face.cmap.formats), {4, 12})
        # BMP via format 4
        self.assertTrue(face.cmap.supports(ord("今")))
        self.assertTrue(face.cmap.supports(ord("￥")))
        # Supplementary planes via format 12
        self.assertTrue(face.cmap.supports(0x20BB7))  # 𠮷
        self.assertTrue(face.cmap.supports(0x1F60A))  # 😊
        self.assertFalse(face.cmap.supports(ord("%")))  # deliberately missing

        sample = face.sample_coverage
        self.assertEqual(sample["sample"], sfnt_inspector.SAMPLE_TEXT)
        self.assertIn("%", sample["unique_missing"])
        self.assertNotIn("𠮷", sample["unique_missing"])
        self.assertNotIn("😊", sample["unique_missing"])
        self.assertEqual(sample["covered_count"] + sample["missing_count"], len(sfnt_inspector.SAMPLE_TEXT))

        blocks = {b["block"]: b for b in face.block_coverage}
        self.assertGreater(blocks["cjk_unified_ideographs_bmp"]["covered"], 0)
        self.assertGreater(blocks["cjk_extension_b"]["covered"], 0)
        self.assertGreater(blocks["emoji"]["covered"], 0)
        self.assertEqual(blocks["digits"]["covered"], blocks["digits"]["total"])

    def test_format4_only_cmap_has_no_supplementary_planes(self) -> None:
        tables = {
            "head": build_head(),
            "maxp": build_maxp(),
            "name": build_name_table([(3, 1, 0x0409, 1, "BMP Only")]),
            "OS/2": build_os2(400),
            "cmap": (
                u16(0) + u16(1) + u16(3) + u16(1) + u32(12)
                + build_cmap_format4([(0x0020, 0x007E), (0x4E00, 0x9FFF)])
            ),
        }
        face = sfnt_inspector.inspect_font_bytes(build_sfnt(tables)).fonts[0]
        self.assertTrue(face.cmap.supports(ord("A")))
        self.assertFalse(face.cmap.supports(0x1F60A))

    def test_otf_format(self) -> None:
        data = build_sample_ttf(sfnt_tag=b"OTTO")
        result = sfnt_inspector.inspect_font_bytes(data)
        self.assertEqual(result.format, "OTF")
        self.assertEqual(result.fonts[0].family_name, "Test MiSans")

    def test_ttc_two_faces(self) -> None:
        face0 = build_sample_ttf(family_en="MiSans Light", family_zh="小米兰亭细体", weight=300,
                                 postscript="MiSans-Light")
        face1 = build_sample_ttf(family_en="MiSans Bold", family_zh="小米兰亭粗体", weight=700,
                                 postscript="MiSans-Bold")
        ttc = build_ttc([face0, face1])
        result = sfnt_inspector.inspect_font_bytes(ttc, source="MiSans.ttc")
        self.assertEqual(result.format, "TTC")
        self.assertEqual(result.ttc_num_fonts, 2)
        self.assertEqual(len(result.fonts), 2)
        self.assertEqual([f.index for f in result.fonts], [0, 1])
        self.assertEqual(result.fonts[0].family_name, "MiSans Light")
        self.assertEqual(result.fonts[0].post_script_name, "MiSans-Light")
        self.assertEqual(result.fonts[0].us_weight_class, 300)
        self.assertEqual(result.fonts[1].family_name, "MiSans Bold")
        self.assertEqual(result.fonts[1].family_name_zh, "小米兰亭粗体")
        self.assertEqual(result.fonts[1].us_weight_class, 700)
        self.assertTrue(result.fonts[1].cmap.supports(0x20BB7))
        self.assertTrue(result.fonts[1].cmap.supports(0x1F60A))

    def test_name_platforms_mac_and_unicode(self) -> None:
        data = build_sample_ttf()
        face = sfnt_inspector.inspect_font_bytes(data).fonts[0]
        self.assertEqual(face.names["1"], "Test MiSans")
        record_texts = [r["text"] for r in face.name_records]
        self.assertIn("Unicode Test Family", record_texts)
        self.assertIn("MacTestFamily", record_texts)
        records = sfnt_inspector.parse_name_table(
            build_name_table([(3, 1, 0x0409, 1, "Windows 名称"), (1, 0, 0, 1, "Mac Name")])
        )
        self.assertEqual(records[0].text, "Windows 名称")
        self.assertEqual(records[1].text, "Mac Name")

    def test_malformed_input_is_graceful(self) -> None:
        for blob in (b"", b"not a font", b"ttcf\x00\x01\x00\x00\x00\x00\x00\x02"):
            result = sfnt_inspector.inspect_font_bytes(blob)
            self.assertIn(result.format, ("UNKNOWN", "TTC"))
            self.assertIsInstance(result.to_dict(), dict)

    def test_inspect_font_file(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "sample.ttf"
            path.write_bytes(build_sample_ttf())
            result = sfnt_inspector.inspect_font_file(str(path))
            self.assertEqual(result.source, "sample.ttf")
            self.assertEqual(result.format, "TTF")


# ---------------------------------------------------------------------------
# run_probe parsing / sanitization / offline pipeline tests
# ---------------------------------------------------------------------------

class RunProbeTests(unittest.TestCase):
    def test_parse_sections_crlf_and_markers(self) -> None:
        raw = build_mock_raw().replace("\n", "\r\n")
        sections = run_probe.parse_sections(raw)
        self.assertEqual(set(sections.keys()), set(run_probe.SECTION_NAMES))
        self.assertIn("ro.build.version.sdk=37", sections["device_meta"])
        self.assertIn("XML_CONTENT_BEGIN", sections["xml_configs"])

    def test_xml_families_aliases_and_misans_categories(self) -> None:
        sections = run_probe.parse_sections(build_mock_raw())
        configs = run_probe.parse_xml_configs(sections["xml_configs"])
        self.assertEqual(len(configs), 1)
        parsed = configs[0]["parsed"]
        self.assertIsNone(parsed["parse_error"])
        self.assertIn("sans-serif", parsed["families"])
        self.assertEqual(len(parsed["aliases"]), 1)
        self.assertEqual(parsed["aliases"][0]["name"], "sans-serif-light")
        categories = parsed["categories"]
        for key in ("zh_hans", "zh_hant", "western", "monospace", "emoji", "symbols", "digits", "misans"):
            self.assertTrue(categories[key], f"category {key} should have references")
        self.assertTrue(any("MiSans-Regular.ttf" in ref["file"] for ref in parsed["misans_refs"]))
        digits_ref = categories["digits"][0]
        self.assertEqual(digits_ref["axis"], "tnum=1")

    def test_evidence_three_categories_and_sanitization(self) -> None:
        raw = build_mock_raw()
        sections = run_probe.parse_sections(raw)
        report = run_probe.build_report(raw, "offline-test", [], [], [], [])
        evidence = report["evidence"]
        self.assertEqual(evidence["evidence_categories"], ["文件存在", "配置引用", "运行时验证"])
        self.assertEqual(evidence["file_exists"]["candidate_path_presence"]["/system/fonts"], "存在")
        self.assertEqual(evidence["file_exists"]["candidate_path_presence"]["/product/fonts"], "未发现")
        self.assertTrue(evidence["config_reference"]["misans_in_use"])
        self.assertEqual(len(evidence["checklist"]), len(run_probe.CHECKLIST_ITEMS))
        self.assertTrue(all(item["status"] != run_probe.UNKNOWN for item in evidence["checklist"]))
        # Runtime verification must remain conservative about rendered weight/axis relation.
        c5 = next(item for item in evidence["checklist"] if item["id"] == "C5")
        self.assertIn(run_probe.UNKNOWN, c5["runtime_verification"]["verification"])
        # Raw mount lines must not be included in sanitized output.
        sanitized = run_probe.render_sanitized_md(report)
        self.assertNotIn(TEST_SERIAL, sanitized)
        self.assertNotIn(TEST_FINGERPRINT, sanitized)
        self.assertNotIn(TEST_DISPLAY_ID, sanitized)
        self.assertNotIn("Unrelated Secret Module", sanitized)
        self.assertNotIn("lowerdir=/system/fonts", sanitized)
        self.assertIn("文件存在", sanitized)
        self.assertIn("配置引用", sanitized)
        self.assertIn("运行时验证", sanitized)
        for code, _ in run_probe.CHECKLIST_ITEMS:
            self.assertIn(code, sanitized)
        self.assertIn(run_probe.UNKNOWN, sanitized)
        self.assertIn(sections["device_meta"], report["sections"]["device_meta"])

    def test_sanitize_text_redacts_patterns(self) -> None:
        text = f"serial={TEST_SERIAL}\nro.build.fingerprint={TEST_FINGERPRINT}\nro.serialno=0123456789ABCDEF"
        sanitized = run_probe.sanitize_text(text, {"serial": TEST_SERIAL, "fingerprint": TEST_FINGERPRINT})
        self.assertNotIn(TEST_SERIAL, sanitized)
        self.assertNotIn(TEST_FINGERPRINT, sanitized)
        self.assertNotIn("0123456789ABCDEF", sanitized)
        self.assertIn("<已脱敏：序列号>", sanitized)
        self.assertIn("<已脱敏：构建指纹>", sanitized)

    def test_no_root_degradation_marks_unknown(self) -> None:
        raw = build_mock_raw(root=False)
        report = run_probe.build_report(raw, "offline-no-root", [], [], [], [])
        self.assertFalse(report["device"]["is_root"])
        self.assertTrue(any("root" in note.lower() for note in report["limitations"]))
        self.assertEqual(report["evidence"]["file_exists"]["candidate_path_presence"]["/system/fonts"], "未知")
        c1 = next(item for item in report["evidence"]["checklist"] if item["id"] == "C1")
        self.assertEqual(c1["status"], "部分确认")
        c2 = next(item for item in report["evidence"]["checklist"] if item["id"] == "C2")
        self.assertEqual(c2["status"], "未知")

    def test_from_raw_full_pipeline_with_cached_font(self) -> None:
        font_bytes = build_sample_ttf()
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            raw_path = tmp_path / "raw_probe.txt"
            raw_path.write_text(build_mock_raw(), encoding="utf-8")
            cache_dir = tmp_path / "fonts_cache"
            cache_dir.mkdir()
            (cache_dir / "MiSans-Regular.ttf").write_bytes(font_bytes)
            output_dir = tmp_path / "out"
            code = run_probe.main([
                "--from-raw", str(raw_path),
                "--output-dir", str(output_dir),
                "--max-pull-fonts", "10",
            ])
            self.assertEqual(code, 0)
            full_json = json.loads((output_dir / "report_full.json").read_text(encoding="utf-8"))
            full_md = (output_dir / "report_full.md").read_text(encoding="utf-8")
            sanitized_md = (output_dir / "report_sanitized.md").read_text(encoding="utf-8")
            self.assertEqual(full_json["mode"], "offline-from-raw")
            self.assertEqual(len(full_json["font_analysis"]), 1)
            analysis = full_json["font_analysis"][0]
            self.assertEqual(analysis["device_path"], "/system/fonts/MiSans-Regular.ttf")
            self.assertTrue(analysis["sha256_verified"])
            self.assertEqual(analysis["fonts"][0]["familyName"], "Test MiSans")
            self.assertIn(12, analysis["fonts"][0]["cmap"]["formats"])
            self.assertIn("MiSans-Regular.ttf", full_md)
            self.assertIn("MiSans", sanitized_md)
            self.assertNotIn(TEST_SERIAL, sanitized_md)
            self.assertNotIn(TEST_FINGERPRINT, sanitized_md)
            self.assertEqual(len(full_json["font_pull_records"]), 1)
            self.assertIsNone(full_json["font_pull_records"][0]["error"])

    def test_select_candidate_fonts_prioritises_misans_and_respects_limit(self) -> None:
        report = run_probe.build_report(build_mock_raw(), "offline-test", [], [], [], [])
        candidates = run_probe.select_candidate_fonts(
            report["xml_configs"], report["font_dirs"]["entries"], 4
        )
        self.assertEqual(len(candidates), 4)
        self.assertTrue(candidates[0]["path"].endswith("MiSans-Regular.ttf"))
        self.assertTrue(all("misans" in c["categories"] for c in candidates))
        paths = [c["path"] for c in candidates]
        self.assertEqual(len(paths), len(set(paths)))

    def test_metamodule_identification_prop_scripts_and_symlink(self) -> None:
        body = "\n".join([
            "CURRENT_ID=uid=0(root) gid=0(root)",
            "METAMODULE_SYMLINK=/data/adb/modules/meta_link",
            "MODULE_BASE=/data/adb/modules",
            "MODULE_DIR=/data/adb/modules/meta_prop",
            "MODULE_PROP_BEGIN",
            "id=meta_prop",
            "name=Meta Prop",
            "version=1.0",
            "metamodule=1",
            "MODULE_PROP_END",
            "MODULE_DIR=/data/adb/modules/meta_true",
            "MODULE_PROP_BEGIN",
            "id=meta_true",
            "name=Meta True",
            "metamodule=TRUE",
            "MODULE_PROP_END",
            "MODULE_DIR=/data/adb/modules/meta_script",
            "MODULE_PROP_BEGIN",
            "id=meta_script",
            "name=Meta Script",
            "MODULE_PROP_END",
            "MODULE_SCRIPT=metauninstall.sh",
            "MODULE_DIR=/data/adb/modules/meta_link",
            "MODULE_PROP_BEGIN",
            "id=meta_link",
            "name=Meta Link",
            "MODULE_PROP_END",
            "MODULE_DIR=/data/adb/modules/plain_service",
            "MODULE_PROP_BEGIN",
            "id=plain_service",
            "name=Plain Service Module",
            "MODULE_PROP_END",
            "MODULE_SCRIPT=post-fs-data.sh",
            "MODULE_SCRIPT=service.sh",
        ])
        result = run_probe.parse_root_and_metamodule(body)
        self.assertEqual(result["metamodule_symlink"], "/data/adb/modules/meta_link")
        self.assertEqual(result["module_count"], 5)
        by_id = {mod["prop"].get("id"): mod for mod in result["metamodules"]}
        self.assertEqual(set(by_id), {"meta_prop", "meta_true", "meta_script", "meta_link"})
        self.assertTrue(by_id["meta_link"]["is_metamodule_symlink_target"])
        for key in ("meta_prop", "meta_true", "meta_script"):
            self.assertFalse(by_id[key]["is_metamodule_symlink_target"])

    def test_sanitized_report_lists_generic_metamodule_only(self) -> None:
        body = "\n".join([
            "METAMODULE_SYMLINK=/data/adb/modules/meta-overlayfs",
            "MODULE_BASE=/data/adb/modules",
            "MODULE_DIR=/data/adb/modules/meta-overlayfs",
            "MODULE_PROP_BEGIN",
            "id=meta-overlayfs",
            "name=Generic Meta OverlayFS",
            "version=2.1",
            "metamodule=1",
            "MODULE_PROP_END",
            "MODULE_SCRIPT=metamount.sh",
            "MODULE_DIR=/data/adb/modules/plain_service",
            "MODULE_PROP_BEGIN",
            "id=plain_service",
            "name=Plain Secret Service",
            "version=9.9",
            "MODULE_PROP_END",
            "MODULE_SCRIPT=post-fs-data.sh",
            "MODULE_SCRIPT=service.sh",
        ])
        sections = run_probe.parse_sections(build_mock_raw())
        raw = "".join(
            section("root_and_metamodule", body) if name == "root_and_metamodule"
            else section(name, sections[name])
            for name in run_probe.SECTION_NAMES
        ) + "===HYPERFONTS_PROBE_COMPLETE===\n"
        report = run_probe.build_report(raw, "offline-test", [], [], [], [])
        sanitized = run_probe.render_sanitized_md(report)
        self.assertIn("meta-overlayfs", sanitized)
        self.assertIn("Generic Meta OverlayFS", sanitized)
        self.assertIn("version=2.1", sanitized)
        self.assertIn("enabled=True", sanitized)
        self.assertIn("scripts=metamount.sh", sanitized)
        self.assertIn("匹配/data/adb/metamodule=是", sanitized)
        self.assertIn("meta_font_refs=[]", sanitized)
        self.assertNotIn("Plain Secret Service", sanitized)
        self.assertNotIn("plain_service", sanitized)

    def test_parse_fonts_xml_axis_subelements(self) -> None:
        xml = """<?xml version="1.0" encoding="utf-8"?>
<familyset>
  <family name="sans-serif">
    <font weight="400" style="normal">MiSansVF.ttf<axis tag="wght" stylevalue="340"/><axis tag="opsz" stylevalue="14"/></font>
  </family>
  <family name="sans-serif">
    <font weight="400" style="normal" axis="tnum=1">MiSans-Digits.ttf<axis tag="wght" stylevalue="400"/></font>
  </family>
</familyset>
"""
        parsed = run_probe.parse_fonts_xml(xml, "/system/etc/fonts.xml")
        self.assertIsNone(parsed["parse_error"])
        self.assertEqual(parsed["font_count"], 2)
        refs = parsed["font_refs"]
        self.assertEqual(refs[0]["file"], "MiSansVF.ttf")
        self.assertEqual(refs[0]["axis"], "wght=340, opsz=14")
        self.assertEqual(refs[0]["axes"], [
            {"tag": "wght", "stylevalue": "340"},
            {"tag": "opsz", "stylevalue": "14"},
        ])
        self.assertEqual(refs[1]["axis"], "tnum=1, wght=400")
        self.assertEqual(refs[1]["axes"], [{"tag": "wght", "stylevalue": "400"}])

        western = run_probe.classify_font_ref({"family": " sans-serif ", "file": " MiSansVF.ttf "})
        self.assertIn("western", western)
        self.assertIn("misans", western)
        self.assertIn("western", run_probe.classify_font_ref({"family": "", "file": " Roboto-Regular.ttf "}))

    def test_variable_axes_observed_from_font_analysis_faces(self) -> None:
        inspection = sfnt_inspector.inspect_font_bytes(build_sample_ttf())
        face = inspection.to_dict()["fonts"][0]
        font_analysis = [
            {
                "device_path": "/system/fonts/MiSansVF.ttc",
                "source": "MiSansVF.ttc",
                "format": "TTC",
                "sha256": inspection.sha256,
                "sha256_verified": True,
                "fonts": [dict(face, index=0), dict(face, index=1)],
            }
        ]
        report = run_probe.build_report(build_mock_raw(), "offline-test", font_analysis, [], [], [])
        c5 = next(item for item in report["evidence"]["checklist"] if item["id"] == "C5")
        observed = c5["runtime_verification"]["variable_axes_observed"]
        self.assertIsInstance(observed, list)
        self.assertEqual(len(observed), 2)
        self.assertEqual([entry["index"] for entry in observed], [0, 1])
        self.assertEqual(observed[0]["file"], "/system/fonts/MiSansVF.ttc")
        self.assertEqual([a["tag"] for a in observed[0]["axes"]], ["wght", "wdth"])
        self.assertEqual(observed[0]["axes"][0]["minValue"], 100.0)
        self.assertEqual(observed[0]["axes"][0]["maxValue"], 900.0)

    def test_file_exists_xml_configs_contains_only_xml_paths(self) -> None:
        report = run_probe.build_report(build_mock_raw(), "offline-test", [], [], [], [])
        xml_configs = report["evidence"]["file_exists"]["xml_configs"]
        self.assertEqual(xml_configs, ["/system/etc/fonts.xml"])
        self.assertFalse(any(".ttf" in path for path in xml_configs))
        self.assertGreater(report["evidence"]["file_exists"]["font_files_count"], 0)
        sanitized = run_probe.render_sanitized_md(report)
        self.assertIn('配置文件：["/system/etc/fonts.xml"]', sanitized)
        self.assertNotIn('配置文件：["/system/etc/fonts.xml", "/system/fonts/', sanitized)

    def test_adb_serial_redacted_in_sanitized_report(self) -> None:
        adb_serial = "ADB_SERIAL_987654321"
        self.assertNotIn(adb_serial, run_probe.sanitize_text(f"device={adb_serial}", adb_serial=adb_serial))
        report = run_probe.build_report(
            build_mock_raw(), "offline-test", [], [], [], [], adb_serial=adb_serial
        )
        self.assertEqual(report["device"]["adb_serial"], adb_serial)
        sanitized = run_probe.render_sanitized_md(report)
        self.assertNotIn(adb_serial, sanitized)
        self.assertIn(
            "<已脱敏：序列号>",
            run_probe.sanitize_text(f"device={adb_serial}", meta=report["device"]),
        )
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            raw_path = tmp_path / "raw_probe.txt"
            raw_path.write_text(build_mock_raw(), encoding="utf-8")
            output_dir = tmp_path / "out"
            code = run_probe.main([
                "--from-raw", str(raw_path), "--serial", adb_serial,
                "--output-dir", str(output_dir), "--no-pull-fonts",
            ])
            self.assertEqual(code, 0)
            self.assertNotIn(adb_serial, (output_dir / "report_sanitized.md").read_text(encoding="utf-8"))


class HyperOS4ProbeTests(unittest.TestCase):
    def test_xml_configs_record_link_realpath_access_and_nonstandard(self) -> None:
        sections = run_probe.parse_sections(build_hyperos4_raw())
        configs = run_probe.parse_xml_configs(sections["xml_configs"])
        self.assertEqual(len(configs), 5)
        by_path = {cfg["path"]: cfg for cfg in configs}
        fonts_xml = by_path["/system/etc/fonts.xml"]
        self.assertEqual(fonts_xml["link"], "/data/system/fonts/theme_webview/fonts.xml")
        self.assertEqual(fonts_xml["realpath"], "/system_ext/etc/hyper_fonts.xml")
        self.assertEqual(fonts_xml["access"], "readable")
        fallback = by_path["/system/etc/font_fallback.xml"]
        self.assertEqual(fallback["link"], "/data/system/fonts/theme_webview/font_fallback.xml")
        self.assertEqual(fallback["realpath"], "/system_ext/etc/hyper_font_fallback.xml")
        self.assertEqual(fallback["access"], "<unreadable>")
        self.assertEqual(fallback["content"], "")
        self.assertIsNotNone(by_path["/system_ext/etc/miui_fonts.xml"]["parsed"])
        self.assertIn(
            "/product/etc/mi_fonts_customization.xml",
            run_probe.CANDIDATE_CHECK_PATHS,
        )
        nonstandard = by_path["/product/etc/misans_variable_fonts.xml"]["parsed"]
        self.assertIsNone(nonstandard["parse_error"])
        self.assertEqual(nonstandard["root_tag"], "misans-variable-fonts")
        self.assertIn("非标准", nonstandard["structure"])
        self.assertIn("misans-variable-fonts", nonstandard["summary"])
        self.assertIn("MiSansVF.ttf", nonstandard["content"])
        self.assertTrue(any(
            ref["file"] == "MiSansVF_Overlay.ttf" for ref in nonstandard["font_refs"]
        ))

    def test_theme_webview_and_overlay_font_symlink_chains(self) -> None:
        raw = build_hyperos4_raw()
        report = run_probe.build_report(raw, "offline-hyperos4", [], [], [], [])
        theme = report["theme_and_data_fonts"]
        paths = {item["path"]: item for item in theme["paths"]}
        self.assertIn("/data/system/fonts", paths)
        self.assertIn("/data/system/fonts/theme_webview", paths)
        self.assertTrue(any(
            link["path"] == "/data/system/fonts/theme_webview/Roboto-Regular.ttf"
            and link["target"] == "/data/system/theme/fonts/Roboto-Regular.ttf"
            for link in theme["bridge_links"]
        ))
        overlay = next(
            entry for entry in report["font_dirs"]["entries"]
            if entry["path"] == "/system/fonts/MiSansVF_Overlay.ttf"
        )
        self.assertEqual(overlay["link"], "/data/system/fonts/theme_webview/Roboto-Regular.ttf")
        self.assertEqual(overlay["real"], "/data/system/theme/fonts/Roboto-Regular.ttf")
        self.assertTrue(any(
            link["path"] == "/system/fonts/MiSansVF_Overlay.ttf"
            and "/data/system/fonts/theme_webview/Roboto-Regular.ttf" in link["chain"]
            and "/data/system/theme/fonts/Roboto-Regular.ttf" in link["chain"]
            for link in report["evidence"]["file_exists"]["overlay_font_links"]
        ))

    def test_candidate_presence_and_settings_filter(self) -> None:
        report = run_probe.build_report(build_hyperos4_raw(), "offline-hyperos4", [], [], [], [])
        presence = report["evidence"]["file_exists"]["candidate_path_presence"]
        self.assertEqual(presence["/system/etc/font_fallback.xml"], "存在但无权限（需 root）")
        self.assertEqual(presence["/system_ext/etc/hyper_font_fallback.xml"], "存在但无权限（需 root）")
        for path in (
            "/system_ext/etc/hyper_fonts.xml",
            "/product/etc/misans_variable_fonts.xml",
            "/data/system/fonts",
            "/data/system/fonts/theme_webview",
            "/data/system/fonts/theme_webview/fonts.xml",
        ):
            self.assertEqual(presence[path], "存在", path)
        settings = report["runtime_state"]["font_weight_settings"]
        self.assertNotIn("bitmap_scale_opt_pkg_list", settings)
        self.assertNotIn("ui_mode_scale", settings)
        self.assertEqual(settings["key_miui_font_weight_scale"], "50")
        self.assertEqual(settings["font_scale"], "1.0")
        runtime_verification = report["evidence"]["runtime_verification"]
        self.assertFalse(any(
            "bitmap_scale_opt_pkg_list" in str(item.get("detail"))
            for item in runtime_verification
        ))

    def test_sanitized_md_xml_bridge_and_compact_checklist(self) -> None:
        report = run_probe.build_report(build_hyperos4_raw(), "offline-hyperos4", [], [], [], [])
        sanitized = run_probe.render_sanitized_md(report)
        self.assertIn(
            "/system/etc/fonts.xml -> /data/system/fonts/theme_webview/fonts.xml -> /system_ext/etc/hyper_fonts.xml",
            sanitized,
        )
        self.assertIn("存在但无权限（需 root）", sanitized)
        self.assertIn("/data/system/fonts/theme_webview", sanitized)
        self.assertIn("MiSansVF_Overlay.ttf", sanitized)
        self.assertIn("/data/system/theme/fonts/Roboto-Regular.ttf", sanitized)
        self.assertIn("/product/etc/misans_variable_fonts.xml", sanitized)
        self.assertIn("根标签 `<misans-variable-fonts>`", sanitized)
        self.assertNotIn("bitmap_scale_opt_pkg_list", sanitized)
        self.assertNotIn("com.zhihu.android", sanitized)
        checklist_rows = [
            line for line in sanitized.splitlines()
            if re.match(r"^\| C[1-6] \|", line)
        ]
        self.assertEqual(len(checklist_rows), 6)
        self.assertTrue(
            all(len(row) <= 560 for row in checklist_rows),
            "checklist table rows should stay compact",
        )


class DeviceProbeStaticTests(unittest.TestCase):
    def test_no_write_or_dangerous_commands(self) -> None:
        script = (PROBE_DIR / "device_probe.sh").read_text(encoding="utf-8")
        self.assertNotIn("\r", script)
        dangerous_commands = re.compile(
            r"(?:^|[;&|]\s*)(mount|umount|chmod|chown|rm|mv|cp|reboot|tee|dd|mkfs|truncate|setprop)\b"
        )
        forbidden_fragments = (
            "settings put", "settings delete", "su -c '",
        )
        # Ignore whole-line comments; redirection to /dev/null or duplicating stderr is not a file write.
        cleaned = "\n".join(
            line for line in script.splitlines() if not line.lstrip().startswith("#")
        )
        cleaned = re.sub(r"\d*>/dev/null|\d*>&1", "", cleaned)
        self.assertIsNone(dangerous_commands.search(cleaned))
        self.assertIsNone(
            re.search(r"(?:^|[\s;|&])\d*>", cleaned), "output redirection found"
        )
        for token in forbidden_fragments:
            self.assertNotIn(token, cleaned, f"forbidden token found: {token}")
        for name in run_probe.SECTION_NAMES:
            self.assertIn(f"section_start {name}", script)
            self.assertIn(f"section_end {name}", script)
        self.assertIn("===HYPERFONTS_PROBE_COMPLETE===", script)

    def test_hyperos4_xml_and_theme_coverage(self) -> None:
        script = (PROBE_DIR / "device_probe.sh").read_text(encoding="utf-8")
        for token in (
            "/system/etc/*font*.xml",
            "/system_ext/etc/*font*.xml",
            "/product/etc/*font*.xml",
            "/vendor/etc/*font*.xml",
            "/mi_ext/etc/*font*.xml",
            "/mi_ext/product/etc/*font*.xml",
            "XML_LINK=",
            "XML_REALPATH=",
            "XML_ACCESS=<unreadable>",
            "THEME_LINK=",
            "/data/system/fonts/theme_webview",
            "grep -iE 'font|weight|miui.*font'",
            "command -v ksud",
        ):
            self.assertIn(token, script, f"missing HyperOS 4 coverage: {token}")
        self.assertNotIn("grep -iE 'font|weight|scale|miui'", script)

    def test_posix_shell_syntax(self) -> None:
        sh_bin = shutil.which("sh")
        if not sh_bin and sys.platform == "win32":
            candidates: list[Path] = []
            git_bin = shutil.which("git")
            if git_bin:
                git_root = Path(git_bin).resolve().parent.parent
                candidates.extend([
                    git_root / "bin" / "sh.exe",
                    git_root / "usr" / "bin" / "sh.exe",
                ])
            candidates.append(Path(r"C:\Program Files\Git\bin\sh.exe"))
            for candidate in candidates:
                if candidate.is_file():
                    sh_bin = str(candidate)
                    break
        if not sh_bin:
            self.skipTest("sh executable not found in PATH")
        proc = subprocess.run(
            [sh_bin, "-n", str(PROBE_DIR / "device_probe.sh")],
            stdout=subprocess.PIPE, stderr=subprocess.PIPE, check=False,
        )
        self.assertEqual(proc.returncode, 0, proc.stderr.decode("utf-8", "replace"))


if __name__ == "__main__":
    unittest.main()
