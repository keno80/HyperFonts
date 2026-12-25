#!/usr/bin/env python3
"""HyperFonts M0 read-only device probe driver and offline report generator.

Only Python standard library is used. All device interaction is read-only:
  - adb devices / adb shell id / adb shell "su -c sh" (script from stdin)
  - adb exec-out "su -c 'base64 <font>'" for binary-safe font retrieval

Reports are written to local/ (gitignored):
  - report_full.json / report_full.md  full local version
  - report_sanitized.md               sanitized version for public docs
"""

from __future__ import annotations

import argparse
import base64
import datetime
import hashlib
import json
import os
import re
import shlex
import subprocess
import sys
from pathlib import Path
from typing import Any
import xml.etree.ElementTree as ET

try:
    import sfnt_inspector
except ImportError:  # pragma: no cover - supports `python -m probe.run_probe`
    sys.path.insert(0, str(Path(__file__).resolve().parent))
    import sfnt_inspector

ROOT = Path(__file__).resolve().parent.parent
DEFAULT_OUTPUT_ROOT = ROOT / "local" / "probe"

SECTION_NAMES = (
    "device_meta",
    "root_and_metamodule",
    "mounts",
    "theme_and_data_fonts",
    "xml_configs",
    "font_dirs",
    "runtime_state",
)
SECTION_START_RE = re.compile(r"^===HYPERFONTS_SECTION_START:([A-Za-z0-9_]+)===")
SECTION_END_RE = re.compile(r"^===HYPERFONTS_SECTION_END:([A-Za-z0-9_]+)===")
PROBE_COMPLETE_MARKER = "===HYPERFONTS_PROBE_COMPLETE==="

CANDIDATE_XML_PATHS = (
    "/system/etc/*font*.xml",
    "/system_ext/etc/*font*.xml",
    "/product/etc/*font*.xml",
    "/vendor/etc/*font*.xml",
    "/mi_ext/etc/*font*.xml",
    "/mi_ext/product/etc/*font*.xml",
)

FONT_DIRS = (
    "/system/fonts",
    "/product/fonts",
    "/system_ext/fonts",
    "/vendor/fonts",
    "/mi_ext/fonts",
    "/mi_ext/product/fonts",
    "/data/fonts/files",
    "/data/system/theme/fonts",
)

CANDIDATE_CHECK_PATHS = (
    "/system/etc/fonts.xml",
    "/system/etc/font_fallback.xml",
    "/system_ext/etc/hyper_fonts.xml",
    "/system_ext/etc/hyper_font_fallback.xml",
    "/system_ext/etc/miui_fonts.xml",
    "/system_ext/etc/miui_font_fallback.xml",
    "/product/etc/fonts_customization.xml",
    "/product/etc/mi_fonts_customization.xml",
    "/product/etc/misans_variable_fonts.xml",
    "/system/fonts",
    "/product/fonts",
    "/system_ext/fonts",
    "/vendor/fonts",
    "/mi_ext/fonts",
    "/mi_ext/product/fonts",
    "/data/fonts",
    "/data/fonts/files",
    "/data/system/theme/fonts",
    "/data/system/fonts",
    "/data/system/fonts/theme_webview",
    "/data/system/fonts/theme_webview/fonts.xml",
    "/data/system/fonts/theme_webview/font_fallback.xml",
)

STATE_PRESENT = "存在"
STATE_UNREADABLE = "存在但无权限（需 root）"
STATE_ABSENT = "未发现"
XML_ACCESS_UNREADABLE = "<unreadable>"

CHECKLIST_ITEMS = (
    ("C1", "记录系统构建版本、SukiSU Ultra 版本和元模块名称、版本、启用状态"),
    ("C2", "检查当前主题字体、其他字体模块及挂载记录，区分原始文件与当前可见文件"),
    ("C3", "按存在性检查候选路径，记录实际配置来源和引用关系"),
    ("C4", "识别中文、西文、数字、等宽、符号与 Emoji 的候选字体，核实是否实际使用 MiSans"),
    ("C5", "读取字体字重、可变轴范围和字符覆盖，确认系统粗细设置与字体轴的关系"),
    ("C6", "输出本地报告，区分文件存在、配置引用与运行时验证三种证据。未知项保留为未知"),
)

UNKNOWN = "未知"
SAFE_DEVICE_PATH_RE = re.compile(r"^/[A-Za-z0-9_.+-]+(?:/[A-Za-z0-9_.+-]+)*$")


# ---------------------------------------------------------------------------
# Raw section parsing
# ---------------------------------------------------------------------------

def parse_sections(raw_text: str) -> dict[str, str]:
    """Losslessly split section bodies using HyperFonts start/end markers."""
    normalized = raw_text.replace("\r\n", "\n").replace("\r", "\n")
    sections: dict[str, str] = {}
    current: str | None = None
    buffer: list[str] = []
    for line in normalized.split("\n"):
        start = SECTION_START_RE.match(line)
        if start:
            current = start.group(1)
            buffer = []
            continue
        end = SECTION_END_RE.match(line)
        if end:
            if current == end.group(1):
                sections[current] = "\n".join(buffer)
            current = None
            buffer = []
            continue
        if current is not None:
            buffer.append(line)
    return sections


def _parse_kv_lines(text: str) -> dict[str, str]:
    result: dict[str, str] = {}
    for line in text.splitlines():
        if "=" in line:
            key, value = line.split("=", 1)
            result[key.strip()] = value.strip()
    return result


def parse_device_meta(section: str) -> dict[str, Any]:
    values = _parse_kv_lines(section)
    id_line = values.get("id", "")
    return {
        "display_id": values.get("ro.build.display.id", ""),
        "fingerprint": values.get("ro.build.fingerprint", ""),
        "release": values.get("ro.build.version.release", ""),
        "sdk": values.get("ro.build.version.sdk", ""),
        "mi_os_name": values.get("ro.mi.os.version.name", ""),
        "mi_os_incremental": values.get("ro.mi.os.version.incremental", ""),
        "model": values.get("ro.product.model", ""),
        "device": values.get("ro.product.device", ""),
        "serial": values.get("ro.serialno", ""),
        "uname": values.get("uname", ""),
        "id": id_line,
        "is_root": bool(re.search(r"uid=0\(root\)", id_line)),
    }


META_MODULE_SCRIPTS = frozenset({"metainstall.sh", "metamount.sh", "metauninstall.sh"})


def parse_root_and_metamodule(section: str) -> dict[str, Any]:
    result: dict[str, Any] = {
        "current_id": "",
        "su_v": "",
        "su_v_upper": "",
        "ksud_path": "",
        "ksud_version": "",
        "metamodule_symlink": "",
        "module_bases": [],
        "metamodules": [],
        "font_override_modules": [],
        "module_count": 0,
        "non_font_module_count": 0,
    }
    for line in section.splitlines():
        if line.startswith("METAMODULE_SYMLINK="):
            result["metamodule_symlink"] = line.split("=", 1)[1].strip()
    meta_symlink = result["metamodule_symlink"].rstrip("/")

    current_base: dict[str, Any] | None = None
    current_mod: dict[str, Any] | None = None
    prop_lines: list[str] = []
    in_prop = False

    def close_module() -> None:
        nonlocal current_mod, prop_lines
        if current_mod is None:
            return
        current_mod["prop"] = _parse_kv_lines("\n".join(prop_lines))
        current_mod["enabled"] = not (
            "disable" in current_mod["flags"] or "remove" in current_mod["flags"]
        )
        prop_flags = {
            key.strip().lower(): value.strip().lower()
            for key, value in current_mod["prop"].items()
        }
        has_meta_prop = prop_flags.get("metamodule", "") in ("1", "true")
        has_meta_script = bool(META_MODULE_SCRIPTS.intersection(current_mod["scripts"]))
        is_symlink_target = bool(meta_symlink and meta_symlink == current_mod["dir"].rstrip("/"))
        current_mod["is_metamodule_symlink_target"] = is_symlink_target
        current_mod["is_metamodule"] = has_meta_prop or has_meta_script or is_symlink_target
        result["module_count"] += 1
        if current_mod["font_overrides"] or current_mod["meta_font_refs"]:
            result["font_override_modules"].append(current_mod)
        else:
            result["non_font_module_count"] += 1
        if current_base is not None:
            current_base["modules"].append(current_mod)
        if current_mod["is_metamodule"]:
            result["metamodules"].append(current_mod)
        current_mod = None
        prop_lines = []

    for line in section.splitlines():
        if line.startswith("CURRENT_ID="):
            result["current_id"] = line.split("=", 1)[1]
        elif line.startswith("SU_V="):
            result["su_v"] = line.split("=", 1)[1]
        elif line.startswith("SU_V_UPPER="):
            result["su_v_upper"] = line.split("=", 1)[1]
        elif line.startswith("KSUD_PATH="):
            result["ksud_path"] = line.split("=", 1)[1]
        elif line.startswith("KSUD_VERSION="):
            result["ksud_version"] = line.split("=", 1)[1]
        elif line.startswith("MODULE_BASE="):
            close_module()
            current_base = {"path": line.split("=", 1)[1], "state": "present", "modules": []}
            result["module_bases"].append(current_base)
        elif line.startswith("MODULE_BASE_STATE="):
            if current_base is not None:
                current_base["state"] = line.split("=", 1)[1]
        elif line.startswith("MODULE_DIR="):
            close_module()
            current_mod = {
                "dir": line.split("=", 1)[1],
                "prop": {},
                "flags": [],
                "scripts": [],
                "font_overrides": [],
                "meta_font_refs": [],
            }
        elif line == "MODULE_PROP_BEGIN":
            prop_lines = []
            in_prop = True
        elif line == "MODULE_PROP_END" or line.startswith("MODULE_PROP="):
            in_prop = False
        elif in_prop:
            prop_lines.append(line)
        elif current_mod is not None:
            if line.startswith("MODULE_FLAG="):
                current_mod["flags"].append(line.split("=", 1)[1])
            elif line.startswith("MODULE_SCRIPT="):
                current_mod["scripts"].append(line.split("=", 1)[1])
            elif line.startswith("META_FONT_REF="):
                ref = line.split("=", 1)[1]
                if ref not in current_mod["meta_font_refs"]:
                    current_mod["meta_font_refs"].append(ref)
            elif line.startswith("MODULE_FONT_OVERRIDE="):
                current_mod["font_overrides"].append(line.split("=", 1)[1])
    close_module()
    return result


def _extract_block(section: str, begin: str, end: str) -> list[str]:
    lines: list[str] = []
    active = False
    for line in section.splitlines():
        if line == begin:
            active = True
            continue
        if line == end:
            active = False
            continue
        if active:
            lines.append(line)
    return lines


def parse_mounts(section: str) -> dict[str, Any]:
    mounts = _extract_block(section, "PROC_MOUNTS_BEGIN", "PROC_MOUNTS_END")
    mountinfo = _extract_block(section, "PROC_MOUNTINFO_BEGIN", "PROC_MOUNTINFO_END")
    return {
        "filter": "font|overlay|adb|module|theme|miui|mi_ext|system/etc",
        "proc_mounts": mounts,
        "proc_mountinfo": mountinfo,
        "total_lines": len(mounts) + len(mountinfo),
        "font_related_lines": [
            line for line in mounts + mountinfo
            if re.search(r"font|theme|mi_ext", line, re.IGNORECASE)
        ],
    }


LS_SYMLINK_RE = re.compile(r"^l\S+\s+.*?\s(\S+)\s+->\s+(\S+)\s*$")


def _ls_symlinks(lines: list[str], base: str) -> list[dict[str, str]]:
    """Extract `name -> target` entries from `ls -la` output under base."""
    result: list[dict[str, str]] = []
    seen: set[str] = set()
    for line in lines:
        match = LS_SYMLINK_RE.match(line)
        if not match:
            continue
        name, target = match.group(1), match.group(2)
        path = f"{base.rstrip('/')}/{name}"
        if path in seen:
            continue
        seen.add(path)
        result.append({"path": path, "name": name, "target": target})
    return result


def parse_theme_and_data_fonts(section: str) -> dict[str, Any]:
    paths: list[dict[str, Any]] = []
    current: dict[str, Any] | None = None
    list_lines: list[str] = []
    in_list = False
    for line in section.splitlines():
        if line.startswith("THEME_PATH="):
            current = {
                "path": line.split("=", 1)[1], "link": "", "realpath": "",
                "state": "present", "symlinks": [],
            }
            paths.append(current)
            list_lines = []
            in_list = False
        elif line == "THEME_LIST_BEGIN" and current is not None:
            list_lines = []
            in_list = True
        elif line == "THEME_LIST_END" and current is not None:
            in_list = False
            current["symlinks"] = _ls_symlinks(list_lines, current["path"])
        elif in_list and current is not None:
            list_lines.append(line)
        elif line.startswith("THEME_LINK=") and current is not None:
            current["link"] = line.split("=", 1)[1]
        elif line.startswith("THEME_REALPATH=") and current is not None:
            current["realpath"] = line.split("=", 1)[1]
        elif line == "THEME_STATE=<missing-or-unreadable>" and current is not None:
            current["state"] = "missing-or-unreadable"
    all_symlinks = [link for path in paths for link in path["symlinks"]]
    bridge_links = [
        link for link in all_symlinks
        if link["path"].startswith("/data/system/fonts/theme_webview/")
    ]
    theme_font_items = _extract_block(
        section, "THEME_FONT_ITEMS_BEGIN", "THEME_FONT_ITEMS_END"
    )
    return {
        "paths": paths,
        "theme_font_items": theme_font_items,
        "data_fonts_tree": _extract_block(section, "DATA_FONTS_TREE_BEGIN", "DATA_FONTS_TREE_END"),
        "theme_font_detected": bool(theme_font_items),
        "symlinks": all_symlinks,
        "bridge_links": bridge_links,
    }


def parse_font_dirs(section: str) -> dict[str, Any]:
    dirs: dict[str, dict[str, Any]] = {}
    entries: list[dict[str, Any]] = []
    sha_by_path: dict[str, str] = {}
    in_sha = False
    for line in section.splitlines():
        if line == "FONT_SHA256_BEGIN":
            in_sha = True
            continue
        if line == "FONT_SHA256_END":
            in_sha = False
            continue
        if in_sha:
            match = re.match(r"^([0-9a-fA-F]{64})\s+(.+)$", line.strip())
            if match:
                sha_by_path[match.group(2).strip()] = match.group(1).lower()
            continue
        if line.startswith("FONT_DIR="):
            path = line.split("=", 1)[1]
            dirs[path] = {"state": "present", "entries": []}
        elif line == "FONT_DIR_STATE=<missing-or-unreadable>":
            if dirs:
                last = next(reversed(dirs))
                dirs[last]["state"] = "missing-or-unreadable"
        elif line.startswith("FONT_ENTRY="):
            payload = line.split("=", 1)[1]
            fields: dict[str, str] = {}
            for part in payload.split("|"):
                if "=" in part:
                    k, v = part.split("=", 1)
                    fields[k] = v
            path = payload.split("|", 1)[0]
            entry = {
                "path": path,
                "name": os.path.basename(path),
                "size": int(fields["size"]) if fields.get("size", "").isdigit() else None,
                "link": fields.get("link", ""),
                "real": fields.get("real", ""),
                "sha256": sha_by_path.get(path),
                "is_symlink": bool(fields.get("link")),
            }
            entries.append(entry)
            for dir_path in reversed(list(dirs)):
                if path.startswith(dir_path + "/"):
                    dirs[dir_path]["entries"].append(entry)
                    break
    if entries:
        for entry in entries:
            entry["sha256"] = sha_by_path.get(entry["path"], entry["sha256"])
    return {
        "dirs": dirs,
        "entries": entries,
        "sha256_by_path": sha_by_path,
        "total_files": len(entries),
    }


SETTINGS_EXCLUDED_KEYS = frozenset({"bitmap_scale_opt_pkg_list"})
SETTINGS_FONT_KEY_RE = re.compile(r"font|weight|miui.*font", re.IGNORECASE)


def _compact_setting_value(value: str, limit: int = 120) -> str:
    if len(value) <= limit:
        return value
    return value[:limit] + "…(已截断)"


def parse_runtime_state(section: str) -> dict[str, Any]:
    system = _parse_kv_lines("\n".join(_extract_block(
        section, "RUNTIME_SETTINGS_SYSTEM_BEGIN", "RUNTIME_SETTINGS_SYSTEM_END"
    )))
    secure = _parse_kv_lines("\n".join(_extract_block(
        section, "RUNTIME_SETTINGS_SECURE_BEGIN", "RUNTIME_SETTINGS_SECURE_END"
    )))
    dumpsys = _extract_block(section, "RUNTIME_DUMPSYS_FONT_BEGIN", "RUNTIME_DUMPSYS_FONT_END")
    getprop = _extract_block(section, "RUNTIME_GETPROP_BEGIN", "RUNTIME_GETPROP_END")
    weight_keys = {
        k: _compact_setting_value(v)
        for k, v in {**system, **secure}.items()
        if k not in SETTINGS_EXCLUDED_KEYS and SETTINGS_FONT_KEY_RE.search(k)
    }
    return {
        "dumpsys_font": dumpsys,
        "settings_system": system,
        "settings_secure": secure,
        "font_weight_settings": weight_keys,
        "getprop": getprop,
        "runtime_facts": [
            {"source": "dumpsys font", "summary": f"输出 {len(dumpsys)} 行" if dumpsys else UNKNOWN},
            {"source": "settings list system/secure",
             "summary": weight_keys if weight_keys else "未发现 font/weight/miui.*font 相关键（或不可读）"},
            {"source": "getprop", "summary": f"匹配 {len(getprop)} 条 font/misans/theme 属性"},
        ],
    }


# ---------------------------------------------------------------------------
# XML family / alias / category parsing
# ---------------------------------------------------------------------------

def classify_font_ref(ref: dict[str, Any]) -> list[str]:
    haystack = " ".join(str(ref.get(k) or "") for k in (
        "family", "file", "post_script_name", "axis", "fallback_for", "lang"
    )).lower()
    categories: list[str] = []
    if "zh-hans" in haystack:
        categories.append("zh_hans")
    if "zh-hant" in haystack:
        categories.append("zh_hant")
    family = str(ref.get("family") or "").strip().lower()
    file_name = str(ref.get("file") or "").strip().lower()
    if (
        (re.match(r"^(?:sans-serif|serif|roboto)", family)
         or re.match(r"^(?:sans-serif|serif|roboto)", file_name))
        and "zh-" not in haystack
    ):
        categories.append("western")
    if "digit" in haystack or re.search(r"\b(tnum|lnum|zero)\b", haystack):
        categories.append("digits")
    if "monospace" in haystack:
        categories.append("monospace")
    if "symbol" in haystack:
        categories.append("symbols")
    if "emoji" in haystack:
        categories.append("emoji")
    if "misans" in haystack:
        categories.append("misans")
    return categories


def _build_font_ref(
    font: ET.Element, family_name: str, family_lang: str, source: str
) -> dict[str, Any] | None:
    text = (font.text or "").strip()
    axes: list[dict[str, str]] = []
    axis_map: dict[str, str] = {}
    axis_attr = (font.get("axis") or font.get("fontVariationSettings") or "").strip()
    if axis_attr:
        for part in axis_attr.split(","):
            part = part.strip()
            if "=" in part:
                key, value = part.split("=", 1)
                axis_map[key.strip()] = value.strip()
            elif part:
                axis_map[part] = ""
    for axis_el in font.findall("axis"):
        tag = (axis_el.get("tag") or "").strip()
        stylevalue = (axis_el.get("stylevalue") or "").strip()
        if tag or stylevalue:
            axes.append({"tag": tag, "stylevalue": stylevalue})
            if tag:
                axis_map[tag] = stylevalue
    axis_value = ", ".join(
        f"{key}={value}" if value else key for key, value in axis_map.items()
    )
    ref = {
        "family": family_name,
        "family_lang": family_lang,
        "file": font.get("file") or font.get("path") or text,
        "weight": font.get("weight"),
        "style": font.get("style"),
        "index": font.get("index"),
        "axis": axis_value,
        "axes": axes,
        "fallback_for": font.get("fallbackFor", ""),
        "lang": font.get("lang", ""),
        "post_script_name": font.get("postScriptName", ""),
        "source": source,
        "resolved_path": None,
        "resolved_sha256": None,
    }
    if not ref["file"]:
        return None
    ref["categories"] = classify_font_ref(ref)
    return ref


def parse_fonts_xml(content: str, source: str) -> dict[str, Any]:
    """Parse Android fonts.xml / vendor *font*.xml, tolerating non-standard layouts."""
    result: dict[str, Any] = {
        "source": source,
        "root_tag": "",
        "root_attrs": {},
        "structure": "",
        "summary": "",
        "content": content,
        "families": {},
        "aliases": [],
        "font_refs": [],
        "categories": {
            key: [] for key in (
                "zh_hans", "zh_hant", "western", "digits",
                "monospace", "symbols", "emoji", "misans",
            )
        },
        "misans_refs": [],
        "family_count": 0,
        "font_count": 0,
        "parse_error": None,
    }
    collapsed = " ".join(content.split())
    result["summary"] = collapsed[:240] + ("…" if len(collapsed) > 240 else "")
    try:
        root = ET.fromstring(content.lstrip("\ufeff"))
    except ET.ParseError as exc:
        result["parse_error"] = str(exc)
        result["structure"] = "XML 解析失败（保留原始内容）"
        return result

    result["root_tag"] = root.tag
    result["root_attrs"] = dict(root.attrib)
    families = root.findall(".//family")
    result["structure"] = (
        "标准 familyset" if families else f"非标准字体配置（根标签=<{root.tag}>）"
    )

    def add_ref(ref: dict[str, Any], refs: list[dict[str, Any]] | None = None) -> None:
        if refs is not None:
            refs.append(ref)
        result["font_refs"].append(ref)
        result["font_count"] += 1
        for category in ref["categories"]:
            result["categories"][category].append(ref)
        if "misans" in ref["categories"]:
            result["misans_refs"].append(ref)

    for family in families:
        family_name = family.get("name") or family.get("lang") or ""
        refs = result["families"].setdefault(family_name, [])
        for font in family.findall("font"):
            ref = _build_font_ref(font, family_name, family.get("lang", ""), source)
            if ref is not None:
                add_ref(ref, refs)

    # Non-standard vendor XML (e.g. misans_variable_fonts.xml) may place <font>
    # elements directly under a custom root; keep whatever references it exposes.
    if not families:
        for font in root.findall(".//font"):
            ref = _build_font_ref(font, root.tag, "", source)
            if ref is not None:
                add_ref(ref)

    result["family_count"] = len(result["families"])
    for alias in root.findall(".//alias"):
        result["aliases"].append({
            "name": alias.get("name"),
            "to": alias.get("to") or alias.get("family"),
            "weight": alias.get("weight"),
            "style": alias.get("style"),
            "source": source,
        })
    return result


def parse_xml_configs(section: str) -> list[dict[str, Any]]:
    configs: list[dict[str, Any]] = []
    current: dict[str, Any] | None = None
    content_lines: list[str] = []
    in_content = False
    for line in section.splitlines():
        if line.startswith("XML_FILE="):
            current = {
                "path": line.split("=", 1)[1],
                "link": "", "realpath": "", "access": "readable",
                "size": None, "sha256": "", "content": "",
                "parsed": None,
            }
            configs.append(current)
            content_lines = []
            in_content = False
        elif current is None:
            continue
        elif line.startswith("XML_LINK="):
            current["link"] = line.split("=", 1)[1]
        elif line.startswith("XML_REALPATH="):
            current["realpath"] = line.split("=", 1)[1]
        elif line.startswith("XML_ACCESS="):
            current["access"] = line.split("=", 1)[1]
        elif line.startswith("XML_SIZE="):
            raw_size = line.split("=", 1)[1]
            current["size"] = int(raw_size) if raw_size.isdigit() else None
        elif line.startswith("XML_SHA256="):
            current["sha256"] = line.split("=", 1)[1]
        elif line == "XML_CONTENT_BEGIN":
            in_content = True
            content_lines = []
        elif line == "XML_CONTENT_END":
            in_content = False
            current["content"] = "\n".join(content_lines)
            current["parsed"] = parse_fonts_xml(current["content"], current["path"])
        elif in_content:
            content_lines.append(line)
    return configs


def resolve_font_refs(
    configs: list[dict[str, Any]], font_entries: list[dict[str, Any]]
) -> dict[str, dict[str, Any]]:
    by_basename: dict[str, list[dict[str, Any]]] = {}
    by_path = {entry["path"]: entry for entry in font_entries}
    for entry in font_entries:
        by_basename.setdefault(entry["name"], []).append(entry)
    for config in configs:
        parsed = config.get("parsed")
        if not parsed:
            continue
        for ref in parsed["font_refs"]:
            filename = os.path.basename(ref["file"])
            candidates = by_basename.get(filename, [])
            if candidates:
                chosen = candidates[0]
                ref["resolved_path"] = chosen["path"]
                ref["resolved_sha256"] = chosen.get("sha256")
            elif ref["file"].startswith("/") and ref["file"] in by_path:
                ref["resolved_path"] = ref["file"]
                ref["resolved_sha256"] = by_path[ref["file"]].get("sha256")
    return by_basename


# ---------------------------------------------------------------------------
# Evidence classification and checklist
# ---------------------------------------------------------------------------

def _is_present(value: Any) -> bool:
    if value in (None, "", UNKNOWN, [], {}):
        return False
    return True


def build_evidence(
    sections: dict[str, str],
    meta: dict[str, Any],
    rootmod: dict[str, Any],
    mounts: dict[str, Any],
    theme: dict[str, Any],
    xml_configs: list[dict[str, Any]],
    font_dirs: dict[str, Any],
    runtime: dict[str, Any],
    font_analysis: list[dict[str, Any]],
    limitations: list[str],
) -> dict[str, Any]:
    has_root = meta.get("is_root", False)
    xml_paths = [cfg["path"] for cfg in xml_configs]
    files_present = list(xml_paths)
    files_present.extend(entry["path"] for entry in font_dirs.get("entries", []))
    override_paths = [
        f"{mod['dir']}/{rel}"
        for mod in rootmod.get("font_override_modules", [])
        for rel in mod.get("font_overrides", [])
    ]

    config_refs: list[dict[str, Any]] = []
    categories: dict[str, list[dict[str, Any]]] = {
        key: [] for key in (
            "zh_hans", "zh_hant", "western", "digits",
            "monospace", "symbols", "emoji", "misans",
        )
    }
    aliases: list[dict[str, Any]] = []
    for cfg in xml_configs:
        parsed = cfg.get("parsed")
        if not parsed:
            continue
        config_refs.extend(parsed["font_refs"])
        aliases.extend(parsed["aliases"])
        for key, refs in parsed["categories"].items():
            categories[key].extend(refs)

    runtime_evidence: list[dict[str, Any]] = []
    if runtime.get("dumpsys_font"):
        runtime_evidence.append({
            "source": "dumpsys font",
            "detail": f"输出 {len(runtime['dumpsys_font'])} 行（详见本地报告）",
        })
    if runtime.get("font_weight_settings"):
        runtime_evidence.append({
            "source": "settings list system/secure",
            "detail": runtime["font_weight_settings"],
        })
    if runtime.get("getprop"):
        runtime_evidence.append({
            "source": "getprop",
            "detail": f"匹配 {len(runtime['getprop'])} 条 font/misans/theme 属性",
        })

    path_presence: dict[str, str] = {}
    present_set = (
        set(files_present)
        | {p for p, d in font_dirs.get("dirs", {}).items() if d.get("state") == "present"}
        | {entry["path"] for entry in font_dirs.get("entries", [])}
        | {p["path"] for p in theme.get("paths", []) if p.get("state") == "present"}
    )
    unreadable_set: set[str] = set()
    for cfg in xml_configs:
        for key in ("path", "link", "realpath"):
            value = str(cfg.get(key) or "")
            if value and value != "<missing>":
                if cfg.get("access") == XML_ACCESS_UNREADABLE:
                    unreadable_set.add(value)
                else:
                    present_set.add(value)
        parsed = cfg.get("parsed") or {}
        if parsed.get("content"):
            for ref in parsed.get("font_refs", []):
                if ref.get("resolved_path"):
                    present_set.add(ref["resolved_path"])
    for link in theme.get("symlinks", []):
        present_set.add(link["path"])
        present_set.add(link["target"])
    for path in CANDIDATE_CHECK_PATHS:
        if path in unreadable_set:
            path_presence[path] = STATE_UNREADABLE
        elif path in present_set:
            path_presence[path] = STATE_PRESENT
        elif not has_root and not path.startswith("/data/"):
            path_presence[path] = UNKNOWN
        elif not any(name in sections for name in ("font_dirs", "theme_and_data_fonts", "xml_configs")):
            path_presence[path] = UNKNOWN
        else:
            path_presence[path] = STATE_ABSENT

    xml_summaries = [
        {
            "path": cfg["path"],
            "link": cfg.get("link", ""),
            "realpath": cfg.get("realpath", ""),
            "access": cfg.get("access", "readable"),
            "chain": " -> ".join(dict.fromkeys(
                part for part in (cfg["path"], cfg.get("link", ""), cfg.get("realpath", ""))
                if part
            )),
            "root_tag": (cfg.get("parsed") or {}).get("root_tag", ""),
            "structure": (cfg.get("parsed") or {}).get("structure") or (
                STATE_UNREADABLE if cfg.get("access") == XML_ACCESS_UNREADABLE else ""
            ),
            "summary": (cfg.get("parsed") or {}).get("summary", ""),
            "family_count": (cfg.get("parsed") or {}).get("family_count", 0),
            "font_count": (cfg.get("parsed") or {}).get("font_count", 0),
            "parse_error": (cfg.get("parsed") or {}).get("parse_error"),
        }
        for cfg in xml_configs
    ]
    overlay_font_links = [
        {
            "path": entry["path"],
            "link": entry.get("link", ""),
            "real": entry.get("real", ""),
            "chain": " -> ".join(dict.fromkeys(
                part for part in (entry["path"], entry.get("link", ""), entry.get("real", ""))
                if part
            )),
        }
        for entry in font_dirs.get("entries", [])
        if entry.get("link") and (
            "theme_webview" in entry["link"]
            or "theme_webview" in entry["path"]
            or "/data/system/theme/fonts" in entry["link"]
        )
    ]

    # Per-category candidate fonts: prefer resolved paths.
    category_candidates: dict[str, list[dict[str, Any]]] = {}
    for key, refs in categories.items():
        seen: set[str] = set()
        items: list[dict[str, Any]] = []
        for ref in refs:
            path = ref.get("resolved_path") or ref["file"]
            if path in seen:
                continue
            seen.add(path)
            items.append({
                "file": ref["file"],
                "resolved_path": ref.get("resolved_path"),
                "family": ref["family"],
                "weight": ref["weight"],
                "index": ref["index"],
                "axis": ref["axis"],
            })
        category_candidates[key] = items

    # Runtime relationship between weight setting and fvar wght axis.
    variable_axes_observed: list[dict[str, Any]] = []
    for item in font_analysis:
        item_path = item.get("device_path") or item.get("source")
        for face in item.get("fonts", []):
            axes = (face.get("fvar") or {}).get("axes") or []
            if axes:
                variable_axes_observed.append({
                    "file": item_path,
                    "index": face.get("index"),
                    "axes": axes,
                })
    axis_relationship = {
        "system_weight_setting": runtime.get("font_weight_settings", {}) or UNKNOWN,
        "variable_axes_observed": variable_axes_observed or UNKNOWN,
        "verification": (
            "配置与轴范围已记录；系统粗细滑块的实际渲染关系需要真机显示验收，当前为" + UNKNOWN
        ),
    }

    checklist = [
        {
            "id": "C1",
            "item": CHECKLIST_ITEMS[0][1],
            "file_exists": "模块目录/脚本存在性见本地报告" if has_root else UNKNOWN,
            "config_reference": "不适用",
            "runtime_verification": (
                f"Android {meta.get('release', UNKNOWN)} / API {meta.get('sdk', UNKNOWN)} / "
                f"{meta.get('mi_os_name', UNKNOWN)}；"
                f"su -v={rootmod.get('su_v') or UNKNOWN}，"
                f"ksud={rootmod.get('ksud_version') or UNKNOWN}；"
                f"元模块={[m['prop'].get('name') or m['dir'] for m in rootmod.get('metamodules', [])] or UNKNOWN}"
            ),
            "status": (
                "已确认" if (meta.get("release") and has_root)
                else ("部分确认" if meta.get("release") else UNKNOWN)
            ),
        },
        {
            "id": "C2",
            "item": CHECKLIST_ITEMS[1][1],
            "file_exists": {
                "theme_font_paths": [p["path"] for p in theme.get("paths", []) if p["state"] == "present"] or UNKNOWN,
                "theme_font_items_detected": theme.get("theme_font_detected", False),
                "other_font_modules": [
                    {"dir": mod["dir"], "font_overrides": mod["font_overrides"]}
                    for mod in rootmod.get("font_override_modules", [])
                ] or UNKNOWN,
                "module_font_override_paths": override_paths or UNKNOWN,
            },
            "config_reference": (
                "当前可见配置；未见覆盖证据时也不能直接认定为出厂基线" if has_root else UNKNOWN
            ),
            "runtime_verification": (
                f"过滤挂载行 {mounts.get('total_lines', 0)} 条，字体/主题相关 {len(mounts.get('font_related_lines', []))} 条"
                if has_root else UNKNOWN
            ),
            "status": "已确认" if has_root else UNKNOWN,
        },
        {
            "id": "C3",
            "item": CHECKLIST_ITEMS[2][1],
            "file_exists": path_presence,
            "config_reference": {
                "xml_configs": [cfg["path"] for cfg in xml_configs] or UNKNOWN,
                "xml_summaries": xml_summaries or UNKNOWN,
                "family_count": sum((cfg.get("parsed") or {}).get("family_count", 0) for cfg in xml_configs),
                "font_ref_count": len(config_refs),
                "alias_count": len(aliases),
                "aliases": aliases or UNKNOWN,
            },
            "runtime_verification": runtime_evidence or UNKNOWN,
            "status": (
                "已确认" if config_refs and any(
                    v in (STATE_PRESENT, STATE_UNREADABLE) for v in path_presence.values()
                )
                else ("部分确认" if any(
                    v in (STATE_PRESENT, STATE_UNREADABLE) for v in path_presence.values()
                ) or config_refs else UNKNOWN)
            ),
        },
        {
            "id": "C4",
            "item": CHECKLIST_ITEMS[3][1],
            "file_exists": {
                path: "存在" for path in sorted(
                    {str(item.get("resolved_path")) for refs in category_candidates.values() for item in refs
                     if item.get("resolved_path")}
                )
            } or UNKNOWN,
            "config_reference": {
                "categories": category_candidates,
                "misans_in_use": bool(category_candidates.get("misans")),
            },
            "runtime_verification": runtime_evidence or UNKNOWN,
            "status": "已确认" if config_refs else UNKNOWN,
        },
        {
            "id": "C5",
            "item": CHECKLIST_ITEMS[4][1],
            "file_exists": (
                [{"file": item.get("device_path") or item.get("source"),
                  "sha256": item["sha256"], "verified": item["sha256_verified"]}
                 for item in font_analysis] or UNKNOWN
            ),
            "config_reference": [
                {"file": ref["file"], "weight": ref["weight"], "index": ref["index"], "axis": ref["axis"]}
                for ref in config_refs if ref.get("weight") or ref.get("axis") or ref.get("index")
            ] or UNKNOWN,
            "runtime_verification": axis_relationship,
            "status": "部分确认" if (font_analysis or config_refs) else UNKNOWN,
        },
        {
            "id": "C6",
            "item": CHECKLIST_ITEMS[5][1],
            "file_exists": "已按「文件存在」单独归类",
            "config_reference": "已按「配置引用」单独归类",
            "runtime_verification": "已按「运行时验证」单独归类；无法确认项标注为「未知」",
            "status": "已确认",
        },
    ]

    return {
        "limitations": limitations,
        "evidence_categories": ["文件存在", "配置引用", "运行时验证"],
        "file_exists": {
            "xml_configs": xml_paths or UNKNOWN,
            "font_files_count": font_dirs.get("total_files", 0),
            "candidate_path_presence": path_presence,
            "module_font_overrides": override_paths or UNKNOWN,
            "theme_font_paths": [p["path"] for p in theme.get("paths", []) if p["state"] == "present"] or UNKNOWN,
            "theme_bridge_links": theme.get("bridge_links", []) or UNKNOWN,
            "overlay_font_links": overlay_font_links or UNKNOWN,
        },
        "config_reference": {
            "xml_summaries": xml_summaries or UNKNOWN,
            "families": sorted({
                ref["family"] for cfg in xml_configs
                for ref in (cfg.get("parsed") or {}).get("font_refs", []) if ref["family"]
            }) or UNKNOWN,
            "aliases": aliases or UNKNOWN,
            "font_refs_count": len(config_refs),
            "categories": category_candidates,
            "misans_in_use": bool(category_candidates.get("misans")),
        },
        "runtime_verification": runtime_evidence or UNKNOWN,
        "checklist": checklist,
    }


# ---------------------------------------------------------------------------
# Sanitization
# ---------------------------------------------------------------------------

def sanitize_text(
    text: str, meta: dict[str, Any] | None = None, adb_serial: str | None = None
) -> str:
    """Redact device identifiers and full build fingerprint from public text."""
    result = text.replace("\r\n", "\n")
    meta = meta or {}
    targets = [
        (str(meta.get(key) or "").strip(), replacement)
        for key, replacement in (
            ("serial", "<已脱敏：序列号>"),
            ("adb_serial", "<已脱敏：序列号>"),
            ("fingerprint", "<已脱敏：构建指纹>"),
            ("display_id", "<已脱敏：构建显示版本>"),
            ("mi_os_incremental", "<已脱敏：系统增量版本>"),
        )
    ]
    if adb_serial:
        targets.append((str(adb_serial).strip(), "<已脱敏：序列号>"))
    for value, replacement in sorted(targets, key=lambda pair: len(pair[0]), reverse=True):
        if len(value) >= 4 and value not in (UNKNOWN, "<missing>"):
            result = result.replace(value, replacement)
    result = re.sub(
        r"^ro\.serialno=.*$", "ro.serialno=<已脱敏：序列号>", result, flags=re.MULTILINE
    )
    result = re.sub(
        r"^ro\.build\.fingerprint=.*$", "ro.build.fingerprint=<已脱敏：构建指纹>",
        result, flags=re.MULTILINE
    )
    result = re.sub(
        r"^ro\.build\.display\.id=.*$", "ro.build.display.id=<已脱敏：构建显示版本>",
        result, flags=re.MULTILINE
    )
    result = re.sub(
        r"[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+:[A-Za-z0-9_.-]+/release-keys",
        "<已脱敏：构建指纹>", result,
    )
    return result


# ---------------------------------------------------------------------------
# Candidate font selection and binary-safe pulling
# ---------------------------------------------------------------------------

def select_candidate_fonts(
    xml_configs: list[dict[str, Any]],
    font_entries: list[dict[str, Any]],
    max_fonts: int,
) -> list[dict[str, Any]]:
    """Rank XML-referenced fonts by priority, deduplicating by resolved path."""
    priority_keys = ("misans", "western", "zh_hans", "zh_hant", "monospace", "emoji", "symbols", "digits")
    by_basename: dict[str, dict[str, Any]] = {}
    for entry in font_entries:
        by_basename.setdefault(entry["name"], entry)

    seen: set[str] = set()
    ranked: list[tuple[tuple[int, ...], str, dict[str, Any]]] = []
    for config in xml_configs:
        parsed = config.get("parsed") or {}
        for ref in parsed.get("font_refs", []):
            path = ref.get("resolved_path") or (
                by_basename.get(os.path.basename(ref["file"]), {}).get("path")
            )
            if not path or path in seen:
                continue
            seen.add(path)
            cats = set(ref.get("categories", []))
            best = next((rank for rank, key in enumerate(priority_keys) if key in cats), len(priority_keys))
            is_regular = 0 if (
                ref.get("weight") == "400" and ref.get("style") in (None, "normal", "")
            ) else 1
            score = (
                0 if "misans" in cats else 1,
                0 if cats & {"western", "zh_hans", "zh_hant"} else 1,
                is_regular,
                best,
            )
            ranked.append((score, path, {
                "path": path,
                "file": ref["file"],
                "family": ref["family"],
                "categories": sorted(cats),
                "weight": ref["weight"],
                "index": ref["index"],
                "axis": ref["axis"],
            }))
    ranked.sort(key=lambda item: (item[0], item[1]))
    return [item[2] for item in ranked[:max_fonts]]


def _valid_device_path(path: str) -> bool:
    return bool(SAFE_DEVICE_PATH_RE.match(path)) and ".." not in path.split("/")


def pull_font_binary(
    adb_base: list[str], path: str, has_root: bool, expected_sha256: str | None
) -> tuple[bytes | None, dict[str, Any]]:
    """Fetch a font via `adb exec-out` + base64 to avoid PTY newline corruption."""
    info: dict[str, Any] = {
        "path": path,
        "expected_sha256": expected_sha256,
        "sha256": None,
        "sha256_verified": False,
        "error": None,
    }
    if not _valid_device_path(path):
        info["error"] = "unsafe device path"
        return None, info
    remote_cmd = f"base64 {shlex.quote(path)}"
    if has_root:
        remote_cmd = f"su -c {shlex.quote(remote_cmd)}"
    proc = subprocess.run(
        adb_base + ["exec-out", remote_cmd],
        stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=120, check=False,
    )
    if proc.returncode != 0:
        info["error"] = f"adb exec-out exit={proc.returncode}: {proc.stderr.decode('utf-8', 'replace').strip()[:200]}"
        return None, info
    compact = b"".join(proc.stdout.split())
    try:
        data = base64.b64decode(compact, validate=True)
    except (ValueError, base64.binascii.Error) as exc:
        info["error"] = f"base64 decode failed: {exc}"
        return None, info
    digest = hashlib.sha256(data).hexdigest()
    info["sha256"] = digest
    if expected_sha256:
        info["sha256_verified"] = digest.lower() == expected_sha256.lower()
        if not info["sha256_verified"]:
            info["error"] = "sha256 mismatch with /proc sha256sum"
            return None, info
    else:
        info["sha256_verified"] = False
    return data, info


def analyse_cached_fonts(
    cache_dir: Path, candidates: list[dict[str, Any]], sha_by_path: dict[str, str]
) -> tuple[list[dict[str, Any]], list[dict[str, Any]]]:
    """Inspect already cached font binaries (used by --from-raw and live runs)."""
    inspections: list[dict[str, Any]] = []
    pull_records: list[dict[str, Any]] = []
    safe_names = {Path(item["path"]).name: item for item in candidates}
    for cached in sorted(cache_dir.glob("*")):
        if not cached.is_file():
            continue
        candidate = safe_names.get(cached.name)
        if candidate is None:
            continue
        data = cached.read_bytes()
        expected = sha_by_path.get(candidate["path"], candidate.get("expected_sha256"))
        digest = hashlib.sha256(data).hexdigest()
        verified = bool(expected) and digest.lower() == expected.lower()
        info = {
            "path": candidate["path"],
            "expected_sha256": expected,
            "sha256": digest,
            "sha256_verified": verified,
            "error": None if verified or not expected else "sha256 mismatch",
        }
        pull_records.append(info)
        if info["error"]:
            continue
        inspection = sfnt_inspector.inspect_font_bytes(data, source=cached.name)
        record = inspection.to_dict()
        record["device_path"] = candidate["path"]
        record["family"] = candidate.get("family")
        record["categories"] = candidate.get("categories", [])
        record["sha256_verified"] = verified
        inspections.append(record)
    return inspections, pull_records


# ---------------------------------------------------------------------------
# ADB device helpers
# ---------------------------------------------------------------------------

def detect_adb(serial: str | None) -> tuple[list[str], str, bool]:
    base = ["adb"]
    if serial:
        base.extend(["-s", serial])
    probe = subprocess.run(
        base + ["devices"], stdout=subprocess.PIPE, stderr=subprocess.PIPE,
        timeout=30, check=False,
    )
    if probe.returncode != 0:
        raise RuntimeError(f"adb devices failed: {probe.stderr.decode('utf-8', 'replace').strip()}")
    online: list[str] = []
    for line in probe.stdout.decode("utf-8", "replace").splitlines()[1:]:
        parts = line.split()
        if len(parts) >= 2 and parts[1] == "device":
            online.append(parts[0])
    if serial:
        if serial not in online:
            raise RuntimeError(f"specified device is not online: {serial}")
        active_serial = serial
    else:
        if not online:
            raise RuntimeError("no online adb device found (use --serial if needed)")
        if len(online) > 1:
            raise RuntimeError(f"multiple online devices {online}; specify --serial")
        active_serial = online[0]
    base = ["adb", "-s", active_serial]
    root_check = subprocess.run(
        base + ["shell", "su -c id"], stdout=subprocess.PIPE, stderr=subprocess.PIPE,
        timeout=30, check=False,
    )
    has_root = bool(re.search(rb"uid=0\(root\)", root_check.stdout))
    return base, active_serial, has_root


def run_device_probe(
    adb_base: list[str], script_path: Path, has_root: bool, output_dir: Path
) -> tuple[str, str]:
    script_bytes = script_path.read_bytes().replace(b"\r\n", b"\n").replace(b"\r", b"\n")
    remote_shell = "su -c sh" if has_root else "sh"
    proc = subprocess.run(
        adb_base + ["shell", remote_shell],
        input=script_bytes,
        stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=180, check=False,
    )
    raw_stdout = proc.stdout.decode("utf-8", errors="replace")
    raw_stderr = proc.stderr.decode("utf-8", errors="replace")
    (output_dir / "raw_probe.txt").write_text(raw_stdout, encoding="utf-8", newline="\n")
    (output_dir / "raw_stderr.txt").write_text(raw_stderr, encoding="utf-8", newline="\n")
    return raw_stdout, raw_stderr


# ---------------------------------------------------------------------------
# Markdown report writers
# ---------------------------------------------------------------------------

def _md_value(value: Any) -> str:
    if value is None:
        return UNKNOWN
    if isinstance(value, (dict, list)):
        return json.dumps(value, ensure_ascii=False)
    return str(value)


def _compact_md_value(value: Any, max_len: int = 240) -> str:
    """Short, table-safe rendering of nested evidence without long package lists."""
    if isinstance(value, dict):
        text = "; ".join(f"{key}={_compact_md_value(item, 60)}" for key, item in value.items())
    elif isinstance(value, list):
        if all(isinstance(item, dict) and "source" in item for item in value):
            text = "; ".join(
                f"{item['source']}: {_compact_md_value(item.get('detail'), 80)}" for item in value
            )
        elif all(isinstance(item, str) for item in value):
            text = json.dumps(value, ensure_ascii=False)
        else:
            text = ", ".join(_compact_md_value(item, 60) for item in value)
    else:
        text = _md_value(value)
    text = text.replace("\n", " ").replace("|", "\\|")
    if len(text) > max_len:
        text = text[:max_len] + "…"
    return text or UNKNOWN


def _render_checklist_md(items: list[dict[str, Any]], sanitized: bool) -> list[str]:
    lines = [
        "| 编号 | 核对项 | 文件存在 | 配置引用 | 运行时验证 | 状态 |",
        "| --- | --- | --- | --- | --- | --- |",
    ]
    limit = 140 if sanitized else 600
    for item in items:
        def cell(key: str) -> str:
            if sanitized:
                val = _compact_md_value(item.get(key), limit)
                return sanitize_text(val, SANITIZE_META)
            val = _md_value(item.get(key)).replace("\n", " ").replace("|", "\\|")
            return val[:limit]
        lines.append(
            f"| {item['id']} | {cell('item')} | {cell('file_exists')} | "
            f"{cell('config_reference')} | {cell('runtime_verification')} | {cell('status')} |"
        )
    return lines


SANITIZE_META: dict[str, Any] = {}


def render_full_md(report: dict[str, Any]) -> str:
    meta = report["device"]
    sections = report["sections"]
    lines = [
        "# HyperFonts M0 真机只读探测报告（本地完整版）",
        "",
        f"- 生成时间：{report['generated_at']}",
        f"- 模式：{report['mode']}",
        f"- 设备序列号：`{meta.get('serial') or UNKNOWN}`",
        f"- 构建指纹：`{meta.get('fingerprint') or UNKNOWN}`",
        f"- 系统：Android {meta.get('release') or UNKNOWN} / API {meta.get('sdk') or UNKNOWN} / "
        f"{meta.get('mi_os_name') or UNKNOWN} ({meta.get('mi_os_incremental') or UNKNOWN})",
        f"- Root 执行：{meta.get('is_root')}",
        "",
        "## 第一阶段核对摘要",
        "",
    ]
    lines.extend(_render_checklist_md(report["evidence"]["checklist"], sanitized=False))
    lines.extend([
        "",
        "## 三类证据",
        "",
        "### 文件存在",
        "",
        "```json",
        json.dumps(report["evidence"]["file_exists"], ensure_ascii=False, indent=2),
        "```",
        "",
        "### 配置引用",
        "",
        "```json",
        json.dumps(report["evidence"]["config_reference"], ensure_ascii=False, indent=2),
        "```",
        "",
        "### 运行时验证",
        "",
        "```json",
        json.dumps(report["evidence"]["runtime_verification"], ensure_ascii=False, indent=2),
        "```",
        "",
        "## 元模块与字体覆盖",
        "",
    ])
    rootmod = report["root_and_metamodule"]
    lines.append(f"- su -v: `{rootmod.get('su_v') or UNKNOWN}`，ksud: `{rootmod.get('ksud_version') or UNKNOWN}`")
    lines.append(f"- 模块总数：{rootmod.get('module_count', 0)}，含字体覆盖路径的模块：{len(rootmod.get('font_override_modules', []))}")
    for mod in rootmod.get("metamodules", []):
        lines.append(
            f"- 元模块 `{mod['prop'].get('id') or mod['dir']}` "
            f"name={mod['prop'].get('name') or UNKNOWN} version={mod['prop'].get('version') or UNKNOWN} "
            f"enabled={mod['enabled']} scripts={','.join(mod['scripts'])}"
        )
    lines.extend(["", "## XML 家族与引用", ""])
    for cfg in report["xml_configs"]:
        parsed = cfg.get("parsed") or {}
        lines.append(
            f"### {cfg['path']} (link: {cfg.get('link') or '无'}, "
            f"realpath: {cfg.get('realpath') or UNKNOWN}, "
            f"access: {cfg.get('access', 'readable')}, sha256: {cfg['sha256'] or UNKNOWN})"
        )
        lines.append("")
        lines.append(
            f"- 结构：{parsed.get('structure') or UNKNOWN}，"
            f"根标签：{parsed.get('root_tag') or UNKNOWN}，"
            f"家族数：{parsed.get('family_count', 0)}，"
            f"字体引用数：{parsed.get('font_count', 0)}，"
            f"别名数：{len(parsed.get('aliases', []))}"
        )
        if parsed.get("summary"):
            lines.append(f"- 摘要：{parsed['summary']}")
        if parsed.get("parse_error"):
            lines.append(f"- XML 解析失败：`{parsed['parse_error']}`")
        lines.append("")
        lines.append("| 家族 | 文件 | 字重 | 风格 | index | axis | fallbackFor | 类别 |")
        lines.append("| --- | --- | --- | --- | --- | --- | --- | --- |")
        for ref in parsed.get("font_refs", []):
            lines.append(
                f"| {ref['family']} | {ref['file']} | {ref['weight'] or ''} | {ref['style'] or ''} | "
                f"{ref['index'] or ''} | {ref['axis'] or ''} | {ref['fallback_for'] or ''} | "
                f"{','.join(ref.get('categories', []))} |"
            )
        lines.append("")
    lines.extend(["", "## 离线字体解析", ""])
    if report["font_analysis"]:
        for item in report["font_analysis"]:
            lines.append(f"### {item['device_path']} ({item['format']}, sha256={item['sha256']})")
            for face in item["fonts"]:
                sample = face["sampleCoverage"]
                lines.append(
                    f"- [{face['index']}] {face['familyName']} / {face['subfamilyName']} "
                    f"(中文名: {face['familyNameZh'] or UNKNOWN}) "
                    f"usWeightClass={face['usWeightClass']} fsSelection={face['fsSelection']} "
                    f"cmap={face['cmap']['formats']}"
                )
                axes = ", ".join(
                    f"{a['tag']}={a['minValue']}..{a['defaultValue']}..{a['maxValue']}"
                    for a in face["fvar"]["axes"]
                )
                lines.append(f"  - fvar: {axes or '无可变轴'}")
                lines.append(
                    f"  - 混排样例覆盖：{sample['covered_count']}/{sample['character_count']}，"
                    f"缺失字符：{''.join(sample['unique_missing']) or '无'}"
                )
        lines.append("")
    else:
        lines.append("未拉取或未解析字体二进制。")
        lines.append("")
    lines.extend(["", "## 采集限制与告警", ""])
    for note in report["limitations"] + report["warnings"]:
        lines.append(f"- {note}")
    lines.extend(["", "## 原始分段内容", ""])
    for name in SECTION_NAMES:
        lines.append(f"### {name}")
        lines.append("")
        lines.append("```text")
        lines.append(sections.get(name, "<缺失>"))
        lines.append("```")
        lines.append("")
    return "\n".join(lines)


def render_sanitized_md(report: dict[str, Any]) -> str:
    global SANITIZE_META
    meta = report["device"]
    SANITIZE_META = meta
    evidence = report["evidence"]
    lines = [
        "# HyperFonts M0 只读探测脱敏结论",
        "",
        f"- 生成时间：{report['generated_at']}",
        "- 说明：本文件不含设备序列号、完整构建指纹、完整挂载日志、无关模块清单及原始字体二进制；"
        "原始资料仅保存在本地 `local/` 目录。",
        "",
        "## 设备与 Root 环境（脱敏）",
        "",
        f"- 机型：{sanitize_text(meta.get('model') or UNKNOWN, meta)} / "
        f"{sanitize_text(meta.get('device') or UNKNOWN, meta)}",
        f"- 系统：Android {meta.get('release') or UNKNOWN} / API {meta.get('sdk') or UNKNOWN} / "
        f"{sanitize_text(meta.get('mi_os_name') or UNKNOWN, meta)}",
        f"- 构建显示版本：{sanitize_text(meta.get('display_id') or UNKNOWN, meta)}",
        f"- 构建指纹：{sanitize_text(meta.get('fingerprint') or UNKNOWN, meta)}",
        f"- Root 执行：{meta.get('is_root')}",
        f"- su -v：{report['root_and_metamodule'].get('su_v') or UNKNOWN}，"
        f"ksud：{report['root_and_metamodule'].get('ksud_version') or UNKNOWN}",
        "",
        "已识别元模块（仅列出真实元模块，不含无关普通模块）：",
        "",
    ]
    metamodules = report["root_and_metamodule"].get("metamodules", [])
    if metamodules:
        for mod in metamodules:
            scripts = ", ".join(mod.get("scripts", [])) or UNKNOWN
            symlink_match = "是" if mod.get("is_metamodule_symlink_target") else "否"
            lines.append(
                f"- `{mod['prop'].get('id') or UNKNOWN}` / "
                f"{sanitize_text(mod['prop'].get('name') or UNKNOWN, meta)} / "
                f"version={sanitize_text(mod['prop'].get('version') or UNKNOWN, meta)} / "
                f"enabled={mod['enabled']} / scripts={sanitize_text(scripts, meta)} / "
                f"匹配/data/adb/metamodule={symlink_match} / "
                f"meta_font_refs={mod.get('meta_font_refs', [])}"
            )
    else:
        lines.append(f"- {UNKNOWN}（未确认元模块对字体路径的支持）")
    lines.extend([
        "",
        "## 第一阶段核对摘要（对应 docs/device-validation.md）",
        "",
    ])
    lines.extend(_render_checklist_md(evidence["checklist"], sanitized=True))
    lines.extend([
        "",
        "## 三类证据",
        "",
        "### 1. 文件存在",
        "",
    ])
    files = evidence["file_exists"]
    lines.append("候选路径存在性：")
    lines.append("")
    lines.append("| 路径 | 结果 |")
    lines.append("| --- | --- |")
    for path, state in files["candidate_path_presence"].items():
        lines.append(f"| `{path}` | {state} |")
    lines.append("")
    lines.append(f"- 已发现字体文件数：{files['font_files_count']}")
    lines.append(f"- 模块字体覆盖路径：{_compact_md_value(files['module_font_overrides'], 120)}")
    lines.append(f"- 主题字体路径：{_compact_md_value(files['theme_font_paths'], 160)}")

    bridge_links = files.get("theme_bridge_links")
    if isinstance(bridge_links, list) and bridge_links:
        lines.extend(["", "主题/桥接符号链接（`/data/system/fonts/theme_webview`）：", ""])
        lines.append("| 路径 | 指向目标 |")
        lines.append("| --- | --- |")
        for link in bridge_links:
            lines.append(
                f"| `{sanitize_text(link['path'], meta)}` | "
                f"`{sanitize_text(link['target'], meta)}` |"
            )
    overlay_links = files.get("overlay_font_links")
    if isinstance(overlay_links, list) and overlay_links:
        lines.extend(["", "主题覆盖字体实际指向：", ""])
        for link in overlay_links:
            lines.append(f"- `{sanitize_text(link['chain'], meta)}`")
    theme_paths = report["theme_and_data_fonts"].get("paths", [])
    if theme_paths:
        lines.extend(["", "主题与数据字体目录（含链接）：", ""])
        lines.append("| 路径 | 一级链接 | 最终真实路径 | 状态 |")
        lines.append("| --- | --- | --- | --- |")
        for path in theme_paths:
            lines.append(
                f"| `{sanitize_text(path['path'], meta)}` | "
                f"`{sanitize_text(path.get('link') or '无', meta)}` | "
                f"`{sanitize_text(path.get('realpath') or UNKNOWN, meta)}` | "
                f"{path.get('state', 'present')} |"
            )

    lines.extend([
        "",
        "### 2. 配置引用",
        "",
        f"- 配置文件：{_compact_md_value(files['xml_configs'], 240)}",
        f"- 家族数：{len(evidence['config_reference']['families']) if isinstance(evidence['config_reference']['families'], list) else UNKNOWN}",
        f"- 字体引用数：{evidence['config_reference']['font_refs_count']}",
        f"- 是否引用 MiSans：{'是' if evidence['config_reference']['misans_in_use'] else '否 / ' + UNKNOWN}",
        "",
        "已采集 XML 配置（path / link / realpath / 访问状态）：",
        "",
        "| path | link | realpath | 访问状态 | 结构 | 家族/字体引用 |",
        "| --- | --- | --- | --- | --- | --- |",
    ])
    for cfg in report["xml_configs"]:
        parsed = cfg.get("parsed") or {}
        access_label = (
            STATE_UNREADABLE if cfg.get("access") == XML_ACCESS_UNREADABLE else STATE_PRESENT
        )
        structure = parsed.get("structure") or (
            STATE_UNREADABLE if cfg.get("access") == XML_ACCESS_UNREADABLE else UNKNOWN
        )
        if parsed.get("parse_error"):
            structure += f"（解析失败：{parsed['parse_error']}）"
        lines.append(
            f"| `{sanitize_text(cfg['path'], meta)}` | "
            f"`{sanitize_text(cfg.get('link') or '无', meta)}` | "
            f"`{sanitize_text(cfg.get('realpath') or UNKNOWN, meta)}` | "
            f"{access_label} | {sanitize_text(structure, meta)} | "
            f"{parsed.get('family_count', 0)} / {parsed.get('font_count', 0)} |"
        )
    xml_summaries = evidence["config_reference"].get("xml_summaries") or []
    chains = [
        summary["chain"] for summary in xml_summaries
        if isinstance(summary, dict) and " -> " in summary.get("chain", "")
    ]
    if chains:
        lines.extend(["", "符号链接桥接链：", ""])
        for chain in chains:
            lines.append(f"- `{sanitize_text(chain, meta)}`")
    non_standard = [
        summary for summary in xml_summaries
        if isinstance(summary, dict) and "非标准" in summary.get("structure", "")
    ]
    if non_standard:
        lines.extend(["", "非标准字体配置摘要：", ""])
        for summary in non_standard:
            lines.append(
                f"- `{sanitize_text(summary['path'], meta)}` "
                f"根标签 `<{sanitize_text(summary.get('root_tag') or UNKNOWN, meta)}>`："
                f"{sanitize_text(summary.get('summary') or UNKNOWN, meta)[:240]}"
            )
    lines.extend([
        "",
        "按用途分类的候选字体引用：",
        "",
        "| 类别 | 候选字体（文件 / 家族 / 字重 / index / axis） |",
        "| --- | --- |",
    ])
    category_labels = {
        "zh_hans": "中文简体 (zh-Hans)",
        "zh_hant": "中文繁体 (zh-Hant)",
        "western": "西文 (sans-serif/serif)",
        "digits": "数字",
        "monospace": "等宽 (monospace)",
        "symbols": "符号",
        "emoji": "Emoji",
        "misans": "MiSans 相关",
    }
    for key, label in category_labels.items():
        items = evidence["config_reference"]["categories"].get(key, [])
        summary = "; ".join(
            f"{item['file']} ({item['family']}, w={item['weight'] or UNKNOWN}, "
            f"index={item['index'] or '0'}, axis={item['axis'] or '无'})"
            for item in items[:6]
        ) or UNKNOWN
        if len(items) > 6:
            summary += f"；其余 {len(items) - 6} 项见本地报告"
        lines.append(f"| {label} | {sanitize_text(summary, meta)[:260]} |")
    aliases = evidence["config_reference"]["aliases"]
    if isinstance(aliases, list) and aliases:
        lines.extend(["", f"别名（共 {len(aliases)} 项，仅列前 12 项）：", ""])
        for alias in aliases[:12]:
            lines.append(
                f"- {alias['name']} -> {alias['to']} (weight={alias['weight'] or UNKNOWN}, "
                f"source={alias['source']})"
            )
    lines.extend([
        "",
        "### 3. 运行时验证",
        "",
    ])
    rt = evidence["runtime_verification"]
    if isinstance(rt, list) and rt:
        for item in rt:
            lines.append(f"- {item['source']}：{_compact_md_value(item['detail'], 240)}")
    else:
        lines.append(f"- {UNKNOWN}")
    lines.extend([
        "",
        "### 字体离线解析摘要（本地校验，不等同于系统渲染验证）",
        "",
    ])
    if report["font_analysis"]:
        lines.append("| 字体文件 | 格式 | 字重 | 可变轴 | 混排样例覆盖 | sha256 校验 |")
        lines.append("| --- | --- | --- | --- | --- | --- |")
        for item in report["font_analysis"]:
            for face in item["fonts"]:
                axes = ", ".join(
                    f"{a['tag']}:{a['minValue']}~{a['maxValue']}(默认{a['defaultValue']})"
                    for a in face["fvar"]["axes"]
                ) or "无"
                sample = face["sampleCoverage"]
                lines.append(
                    f"| {face['index']}:{item['device_path']} | {item['format']} / {face['familyName'] or UNKNOWN} | "
                    f"{face['usWeightClass'] if face['usWeightClass'] is not None else UNKNOWN} | {axes} | "
                    f"{sample['covered_count']}/{sample['character_count']} | "
                    f"{'一致' if item['sha256_verified'] else UNKNOWN} |"
                )
    else:
        lines.append(f"- {UNKNOWN}（未拉取字体二进制或离线解析未完成）")
    lines.extend([
        "",
        "## 采集限制与待确认项",
        "",
    ])
    for note in evidence["limitations"]:
        lines.append(f"- {sanitize_text(note, meta)}")
    if not evidence["limitations"]:
        lines.append(f"- {UNKNOWN}（无已知限制）")
    lines.extend([
        "",
        "> 说明：文件存在与配置引用不等同于系统实际渲染。系统粗细设置与可变轴的显示关系、"
        "主题管理器覆盖与元模块路径支持仍需在后续阶段真机验证，未验证项一律保持「未知」。",
        "",
    ])
    return sanitize_text("\n".join(lines), meta)


# ---------------------------------------------------------------------------
# Main pipeline
# ---------------------------------------------------------------------------

def build_report(
    raw_text: str,
    mode: str,
    font_analysis: list[dict[str, Any]],
    pull_records: list[dict[str, Any]],
    limitations: list[str],
    warnings: list[str],
    adb_serial: str | None = None,
) -> dict[str, Any]:
    sections = parse_sections(raw_text)
    limitations = list(limitations)
    for name in SECTION_NAMES:
        if name not in sections:
            limitations.append(f"原始探测缺少分段 {name}，相关项标记为「未知」")
    if PROBE_COMPLETE_MARKER not in raw_text:
        warnings.append("未找到探测完成标记，原始输出可能被截断")

    meta = parse_device_meta(sections.get("device_meta", ""))
    meta["adb_serial"] = adb_serial or ""
    has_root = meta["is_root"]
    if not has_root:
        limitations.append("未获得 root 权限：系统字体目录、XML 配置、模块与挂载详情不可读，相关项标记为「未知」")
    rootmod = parse_root_and_metamodule(sections.get("root_and_metamodule", ""))
    mounts = parse_mounts(sections.get("mounts", ""))
    theme = parse_theme_and_data_fonts(sections.get("theme_and_data_fonts", ""))
    font_dirs = parse_font_dirs(sections.get("font_dirs", ""))
    runtime = parse_runtime_state(sections.get("runtime_state", ""))
    xml_configs = parse_xml_configs(sections.get("xml_configs", ""))
    resolve_font_refs(xml_configs, font_dirs["entries"])
    evidence = build_evidence(
        sections, meta, rootmod, mounts, theme, xml_configs, font_dirs,
        runtime, font_analysis, limitations,
    )
    return {
        "generated_at": datetime.datetime.now().strftime("%Y-%m-%d %H:%M:%S"),
        "mode": mode,
        "sample_text": sfnt_inspector.SAMPLE_TEXT,
        "device": meta,
        "sections": sections,
        "root_and_metamodule": rootmod,
        "mounts": mounts,
        "theme_and_data_fonts": theme,
        "font_dirs": font_dirs,
        "runtime_state": runtime,
        "xml_configs": xml_configs,
        "font_pull_records": pull_records,
        "font_analysis": font_analysis,
        "evidence": evidence,
        "limitations": limitations,
        "warnings": warnings,
    }


def write_reports(report: dict[str, Any], output_dir: Path) -> None:
    output_dir.mkdir(parents=True, exist_ok=True)
    (output_dir / "report_full.json").write_text(
        json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8", newline="\n"
    )
    (output_dir / "report_full.md").write_text(render_full_md(report), encoding="utf-8", newline="\n")
    (output_dir / "report_sanitized.md").write_text(render_sanitized_md(report), encoding="utf-8", newline="\n")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="HyperFonts M0 read-only device probe")
    parser.add_argument("--serial", help="adb device serial (auto-select unique online device)")
    parser.add_argument("--output-dir", help="output directory (default: local/probe/<YYYYMMDD_HHMMSS>)")
    parser.add_argument("--no-pull-fonts", action="store_true", help="skip pulling font binaries")
    parser.add_argument("--max-pull-fonts", type=int, default=25, help="maximum number of fonts to pull (default: 25)")
    parser.add_argument("--from-raw", help="parse an existing raw_probe.txt offline (no device access)")
    args = parser.parse_args(argv)

    if args.from_raw:
        raw_path = Path(args.from_raw).resolve()
        if not raw_path.is_file():
            print(f"raw probe file not found: {raw_path}", file=sys.stderr)
            return 2
        output_dir = Path(args.output_dir).resolve() if args.output_dir else (
            DEFAULT_OUTPUT_ROOT / datetime.datetime.now().strftime("%Y%m%d_%H%M%S")
        )
        raw_text = raw_path.read_text(encoding="utf-8", errors="replace")
        limitations = [f"离线模式：从 {raw_path.name} 重新解析，未连接真机"]
        warnings: list[str] = []
        font_analysis: list[dict[str, Any]] = []
        pull_records: list[dict[str, Any]] = []
        cache_dir = raw_path.parent / "fonts_cache"
        if not args.no_pull_fonts and cache_dir.is_dir():
            preliminary = build_report(raw_text, "offline-from-raw", [], [], [], [])
            sha_by_path = preliminary["font_dirs"]["sha256_by_path"]
            candidates = select_candidate_fonts(
                preliminary["xml_configs"], preliminary["font_dirs"]["entries"], args.max_pull_fonts
            )
            font_analysis, pull_records = analyse_cached_fonts(cache_dir, candidates, sha_by_path)
        report = build_report(
            raw_text, "offline-from-raw", font_analysis, pull_records, limitations, warnings,
            adb_serial=args.serial,
        )
        write_reports(report, output_dir)
        print(f"offline reports written to {output_dir}")
        return 0

    try:
        adb_base, serial, has_root = detect_adb(args.serial)
    except (RuntimeError, subprocess.SubprocessError) as exc:
        print(f"device check failed: {exc}", file=sys.stderr)
        return 1

    output_dir = Path(args.output_dir).resolve() if args.output_dir else (
        DEFAULT_OUTPUT_ROOT / datetime.datetime.now().strftime("%Y%m%d_%H%M%S")
    )
    output_dir.mkdir(parents=True, exist_ok=True)
    print(f"device={serial} root={has_root} output={output_dir}")
    raw_text, raw_stderr = run_device_probe(adb_base, Path(__file__).with_name("device_probe.sh"), has_root, output_dir)
    limitations: list[str] = []
    warnings: list[str] = []
    if raw_stderr.strip():
        warnings.append(f"adb stderr 非空（{len(raw_stderr.strip().splitlines())} 行），已保存至 raw_stderr.txt")

    preliminary = build_report(raw_text, "live-readonly", [], [], [], [], adb_serial=serial)
    sha_by_path = preliminary["font_dirs"]["sha256_by_path"]
    font_analysis: list[dict[str, Any]] = []
    pull_records: list[dict[str, Any]] = []

    if not args.no_pull_fonts:
        candidates = select_candidate_fonts(
            preliminary["xml_configs"], preliminary["font_dirs"]["entries"], max(0, args.max_pull_fonts)
        )
        if candidates:
            cache_dir = output_dir / "fonts_cache"
            cache_dir.mkdir(parents=True, exist_ok=True)
            for candidate in candidates:
                path = candidate["path"]
                expected = sha_by_path.get(path)
                data, info = pull_font_binary(adb_base, path, has_root, expected)
                if data is None:
                    pull_records.append(info)
                    continue
                local_name = os.path.basename(path)
                local_path = cache_dir / local_name
                local_path.write_bytes(data)
                inspection = sfnt_inspector.inspect_font_bytes(data, source=local_name)
                record = inspection.to_dict()
                record["device_path"] = path
                record["family"] = candidate.get("family")
                record["categories"] = candidate.get("categories", [])
                record["sha256_verified"] = info["sha256_verified"]
                font_analysis.append(record)
                pull_records.append(info)
            failed = [r for r in pull_records if r.get("error")]
            if failed:
                warnings.append(f"{len(failed)} 个候选字体拉取或校验失败，详见 report_full.json")
        else:
            limitations.append("未从 XML 配置解析到可拉取的候选字体路径")

    report = build_report(
        raw_text, "live-readonly", font_analysis, pull_records, limitations, warnings,
        adb_serial=serial,
    )
    write_reports(report, output_dir)
    print(f"reports written to {output_dir}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
