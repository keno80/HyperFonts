#!/usr/bin/env python3
"""Development-machine FontTools helper for offline font and HyperOS XML checks.

This tool only reads local files on the development machine; it never touches a
device system partition. Keep all real system/user fonts out of the repository.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import re
import sys
from pathlib import Path
from typing import Any

try:
    from fontTools.ttLib import TTFont
    from fontTools.varLib.instancer import instantiateVariableFont
except ImportError as exc:  # pragma: no cover - dependency error path
    raise SystemExit(
        "缺少 fontTools 依赖，请先安装：python -m pip install fontTools\n"
        f"原始错误：{exc}"
    ) from exc

SAMPLE_TEXT = "今天 09:41，电量 85% · HyperFonts 你好，世界！￥128.00 𠮷 😊"

# HyperOS default hyper_fonts.xml / hyper_font_fallback.xml MiSansVF wght mapping.
HYPEROS_DEFAULT_WGHT_MIN = 150.0
HYPEROS_DEFAULT_WGHT_MAX = 700.0
TARGET_FONT_FILES = frozenset({"MiSansVF_Overlay.ttf", "MiSansVF.ttf"})

_DOCTYPE_RE = re.compile(rb"<!DOCTYPE\b", re.IGNORECASE)


class ToolError(Exception):
    """User-facing validation error."""


def _sha256_and_size(path: Path) -> tuple[str, int]:
    data = path.read_bytes()
    return hashlib.sha256(data).hexdigest(), len(data)


def _container_type(path: Path) -> str:
    with path.open("rb") as handle:
        tag = handle.read(4)
    return {
        b"ttcf": "TTC",
        b"OTTO": "OTF",
        b"\x00\x01\x00\x00": "TTF",
        b"true": "TTF",
        b"typ1": "TTF",
    }.get(tag, "UNKNOWN")


def _open_font(path: Path, face: int) -> TTFont:
    if not path.is_file():
        raise ToolError(f"字体文件不存在：{path}")
    try:
        return TTFont(str(path), fontNumber=face, lazy=False)
    except Exception as exc:
        raise ToolError(f"无法解析字体 {path}（face={face}）：{exc}") from exc


def _name_value(table: Any, name_id: int) -> str | None:
    value = table.getDebugName(name_id)
    return value.strip() if value else None


def _fvar_info(font: TTFont) -> dict[str, Any]:
    if "fvar" not in font:
        return {"axes": [], "instances": []}
    fvar = font["fvar"]
    names = font["name"]
    axes: list[dict[str, Any]] = []
    for axis in fvar.axes:
        axes.append({
            "tag": axis.axisTag,
            "min": float(axis.minValue),
            "default": float(axis.defaultValue),
            "max": float(axis.maxValue),
        })
    instances: list[dict[str, Any]] = []
    for instance in fvar.instances:
        name = _name_value(names, instance.subfamilyNameID) or _name_value(
            names, getattr(instance, "postScriptNameID", None) or -1
        )
        instances.append({
            "name": name,
            "coordinates": {tag: float(value) for tag, value in instance.coordinates.items()},
        })
    return {"axes": axes, "instances": instances}


def _sample_coverage(font: TTFont) -> dict[str, Any]:
    cmap = font.getBestCmap() or {}
    unique = sorted({ord(ch) for ch in SAMPLE_TEXT})
    covered = [cp for cp in unique if cp in cmap]
    missing = [cp for cp in unique if cp not in cmap]
    return {
        "sample": SAMPLE_TEXT,
        "unique_count": len(unique),
        "covered_count": len(covered),
        "missing_count": len(missing),
        "missing_codepoints": [f"U+{cp:04X}" for cp in missing],
        "missing_chars": [chr(cp) for cp in missing],
    }


def _hyperos_compatibility(fvar: dict[str, Any]) -> dict[str, Any]:
    wght = next((axis for axis in fvar["axes"] if axis["tag"] == "wght"), None)
    default_range = [HYPEROS_DEFAULT_WGHT_MIN, HYPEROS_DEFAULT_WGHT_MAX]
    if wght is None:
        return {
            "compatible": False,
            "default_wght_range": default_range,
            "font_wght_range": None,
            "reason": "字体不含 wght 可变轴，无法响应 HyperOS 默认字重映射",
            "hint": "需挂载 XML 配置副本（hyper_fonts.xml / hyper_font_fallback.xml）或改用可变字体",
        }
    font_range = [wght["min"], wght["max"]]
    compatible = (
        wght["min"] <= HYPEROS_DEFAULT_WGHT_MIN
        and wght["max"] >= HYPEROS_DEFAULT_WGHT_MAX
    )
    reason = (
        "wght 轴覆盖 HyperOS 默认 [150, 700] 映射区间"
        if compatible
        else f"wght 轴范围 {font_range} 未覆盖 HyperOS 默认 [150, 700] 映射区间"
    )
    hint = "" if compatible else "需挂载 XML 配置副本（hyper_fonts.xml / hyper_font_fallback.xml）调整映射"
    return {
        "compatible": compatible,
        "default_wght_range": default_range,
        "font_wght_range": font_range,
        "reason": reason,
        "hint": hint,
    }


def inspect_font(path: Path, face: int = 0) -> dict[str, Any]:
    sha256, size = _sha256_and_size(path)
    font = _open_font(path, face)
    try:
        names = font["name"]
        fvar = _fvar_info(font)
        os2 = font["OS/2"] if "OS/2" in font else None
        result: dict[str, Any] = {
            "path": str(path),
            "face": face,
            "container": _container_type(path),
            "file_size": size,
            "sha256": sha256,
            "family_name": _name_value(names, 16) or _name_value(names, 1),
            "subfamily_name": _name_value(names, 17) or _name_value(names, 2),
            "postscript_name": _name_value(names, 6),
            "us_weight_class": int(os2.usWeightClass) if os2 is not None else None,
            "fvar": fvar,
            "sample_coverage": _sample_coverage(font),
            "hyperos_compatibility": _hyperos_compatibility(fvar),
        }
        return result
    finally:
        font.close()


def _print_inspect_text(result: dict[str, Any]) -> None:
    compat = result["hyperos_compatibility"]
    coverage = result["sample_coverage"]
    print(f"文件: {result['path']} (face={result['face']})")
    print(f"容器: {result['container']}  大小: {result['file_size']} bytes")
    print(f"SHA-256: {result['sha256']}")
    print(
        f"名称: {result['family_name']} / {result['subfamily_name']} "
        f"PostScript: {result['postscript_name']}"
    )
    print(f"OS/2.usWeightClass: {result['us_weight_class']}")
    axes = result["fvar"]["axes"]
    if axes:
        print("fvar 轴:")
        for axis in axes:
            print(
                f"  {axis['tag']}: min={axis['min']} default={axis['default']} max={axis['max']}"
            )
        instances = result["fvar"]["instances"]
        print(f"命名实例 ({len(instances)}):")
        for instance in instances:
            coords = ", ".join(f"{k}={v}" for k, v in instance["coordinates"].items())
            print(f"  {instance['name']}: {coords}")
    else:
        print("fvar: 无（静态字体）")
    print(
        f"混排样张覆盖: {coverage['covered_count']}/{coverage['unique_count']} 去重码点"
        f"（缺失 {coverage['missing_count']}）"
    )
    if coverage["missing_codepoints"]:
        print(f"缺失码点: {', '.join(coverage['missing_codepoints'])}")
    print(
        f"HyperOS 默认 MiSansVF [150, 700] 兼容: "
        f"{'是' if compat['compatible'] else '否'} — {compat['reason']}"
    )
    if compat["hint"]:
        print(f"提示: {compat['hint']}")


def cmd_inspect(args: argparse.Namespace) -> int:
    result = inspect_font(Path(args.font_path), args.face)
    if args.json:
        print(json.dumps(result, ensure_ascii=False, indent=2))
    else:
        _print_inspect_text(result)
    return 0


def _parse_axis_arg(spec: str) -> tuple[str, float]:
    if "=" not in spec:
        raise ToolError(f"轴参数格式错误（应为 tag=value）：{spec}")
    tag, raw_value = spec.split("=", 1)
    tag = tag.strip()
    if len(tag) != 4:
        raise ToolError(f"轴标签长度必须为 4（应为 tag=value）：{spec}")
    try:
        value = float(raw_value)
    except ValueError as exc:
        raise ToolError(f"轴取值不是数字：{spec}") from exc
    return tag, value


def cmd_instantiate(args: argparse.Namespace) -> int:
    source = Path(args.font_path)
    output = Path(args.output)
    if source.resolve() == output.resolve():
        raise ToolError("输出路径不能覆盖源字体文件")

    requested: dict[str, float] = {}
    if args.wght is not None:
        requested["wght"] = args.wght
    for spec in args.axis or []:
        tag, value = _parse_axis_arg(spec)
        requested[tag] = value
    if not requested:
        raise ToolError("请至少指定 --wght 或 --axis <tag>=<value>")

    font = _open_font(source, args.face)
    try:
        if "fvar" not in font:
            raise ToolError(f"源字体不含 fvar 可变轴，无法实例化：{source}")
        axes = {axis.axisTag: axis for axis in font["fvar"].axes}
        for tag, value in requested.items():
            if tag not in axes:
                raise ToolError(
                    f"源字体不存在轴 {tag}；可用轴：{', '.join(sorted(axes))}"
                )
            axis = axes[tag]
            if not (float(axis.minValue) <= value <= float(axis.maxValue)):
                raise ToolError(
                    f"轴 {tag} 取值 {value} 超出范围 [{axis.minValue}, {axis.maxValue}]"
                )
        src_sha256, src_size = _sha256_and_size(source)
        instance = instantiateVariableFont(font, requested, inplace=False)
        try:
            output.parent.mkdir(parents=True, exist_ok=True)
            instance.save(str(output))
        finally:
            instance.close()
    finally:
        font.close()

    if not output.is_file() or output.stat().st_size == 0:
        raise ToolError(f"实例化输出为空或未生成：{output}")
    try:
        check = TTFont(str(output), lazy=False)
    except Exception as exc:
        raise ToolError(f"实例化输出无法被 TTFont 解析：{output}（{exc}）") from exc
    try:
        out_sha256, out_size = _sha256_and_size(output)
        os2 = check["OS/2"] if "OS/2" in check else None
        remaining_axes = (
            [axis.axisTag for axis in check["fvar"].axes] if "fvar" in check else []
        )
        result = {
            "source": str(source),
            "source_sha256": src_sha256,
            "source_size": src_size,
            "output": str(output),
            "output_sha256": out_sha256,
            "output_size": out_size,
            "requested_axes": requested,
            "us_weight_class": int(os2.usWeightClass) if os2 is not None else None,
            "remaining_fvar_axes": remaining_axes,
        }
    finally:
        check.close()

    print(f"源字体: {result['source']}  {src_size} bytes  SHA-256: {src_sha256}")
    print(f"目标字体: {result['output']}  {out_size} bytes  SHA-256: {out_sha256}")
    print(f"实例化轴: {requested}")
    print(f"OS/2.usWeightClass: {result['us_weight_class']}")
    print(f"剩余 fvar 轴: {remaining_axes if remaining_axes else '无（静态实例）'}")
    return 0


def _parse_xml(xml_path: Path) -> Any:
    import xml.etree.ElementTree as ET

    raw = xml_path.read_bytes()
    if _DOCTYPE_RE.search(raw):
        raise ToolError(f"拒绝解析含 <!DOCTYPE> 的 XML（潜在实体攻击风险）：{xml_path}")
    try:
        return ET.fromstring(raw)
    except ET.ParseError as exc:
        raise ToolError(f"XML 解析失败：{xml_path}（{exc}）") from exc


def _float_attr(element: Any, attr: str, context: str) -> float:
    raw = element.attrib.get(attr)
    if raw is None:
        raise ToolError(f"{context} 缺少属性 {attr}")
    try:
        return float(raw)
    except ValueError as exc:
        raise ToolError(f"{context} 属性 {attr} 不是数字：{raw}") from exc


def cmd_check_xml(args: argparse.Namespace) -> int:
    from xml.etree.ElementTree import Element

    xml_path = Path(args.xml_path)
    root = _parse_xml(xml_path)
    if root.tag != "familyset":
        raise ToolError(f"XML 根节点必须为 familyset，实际为 {root.tag}")

    groups: list[dict[str, Any]] = []
    all_stylevalues: list[float] = []
    for family_index, family in enumerate(root.findall("family")):
        family_name = family.attrib.get("name", f"<family #{family_index}>")
        entries: list[dict[str, Any]] = []
        for font_elem in family.findall("font"):
            filename = (font_elem.text or "").strip()
            if Path(filename.replace("\\", "/")).name not in TARGET_FONT_FILES:
                continue
            context = f"{xml_path} family={family_name} font={filename}"
            weight = _float_attr(font_elem, "weight", context)
            wght_values = [
                _float_attr(axis, "stylevalue", f"{context} axis[wght]")
                for axis in font_elem.findall("axis")
                if axis.attrib.get("tag") == "wght"
            ]
            if len(wght_values) != 1:
                raise ToolError(f"{context} 需要且仅需要 1 个 <axis tag=\"wght\" stylevalue=\"...\"/>")
            wght = wght_values[0]
            entries.append({"weight": weight, "wght": wght, "file": filename})
            all_stylevalues.append(wght)
        if entries:
            groups.append({"family": family_name, "entries": entries})

    errors: list[str] = []
    for group in groups:
        ordered = sorted(group["entries"], key=lambda item: item["weight"])
        for prev, curr in zip(ordered, ordered[1:]):
            if curr["wght"] < prev["wght"]:
                errors.append(
                    f"family={group['family']}: weight {prev['weight']}→{curr['weight']} "
                    f"时 wght stylevalue {prev['wght']}→{curr['wght']} 递减"
                )

    font_range: list[float] | None = None
    if args.font is not None:
        font_path = Path(args.font)
        font = _open_font(font_path, args.face)
        try:
            fvar = _fvar_info(font)
        finally:
            font.close()
        wght_axis = next((axis for axis in fvar["axes"] if axis["tag"] == "wght"), None)
        if wght_axis is None:
            errors.append(f"字体缺少 wght 轴：{font_path}")
        else:
            font_range = [wght_axis["min"], wght_axis["max"]]
            for value in all_stylevalues:
                if not (wght_axis["min"] <= value <= wght_axis["max"]):
                    errors.append(
                        f"stylevalue {value} 超出字体 {font_path} 的 wght 轴范围 "
                        f"[{wght_axis['min']}, {wght_axis['max']}]"
                    )

    if errors:
        for error in errors:
            print(f"错误: {error}", file=sys.stderr)
        return 1

    entry_count = sum(len(group["entries"]) for group in groups)
    print(f"XML 校验通过: {xml_path}")
    print(f"  家族组: {len(groups)}  目标字体条目: {entry_count}  wght 单调不减")
    if font_range is not None:
        print(f"  字体 wght 轴范围: [{font_range[0]}, {font_range[1]}]  全部 stylevalue 在范围内")
    return 0


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        description="开发机离线字体检查、可变字体实例化与 HyperOS XML 校验工具"
    )
    sub = parser.add_subparsers(dest="command", required=True)

    p_inspect = sub.add_parser("inspect", help="检查字体元数据、fvar 轴与混排样张覆盖")
    p_inspect.add_argument("font_path", help="字体路径（.ttf/.otf/.ttc）")
    p_inspect.add_argument("--face", type=int, default=0, help="TTC 字体索引（默认 0）")
    p_inspect.add_argument("--json", action="store_true", help="输出 JSON")
    p_inspect.set_defaults(func=cmd_inspect)

    p_inst = sub.add_parser("instantiate", help="生成可变字体静态/部分实例")
    p_inst.add_argument("font_path", help="源可变字体路径")
    p_inst.add_argument("--output", required=True, help="输出字体路径（不得覆盖源文件）")
    p_inst.add_argument("--wght", type=float, help="固定 wght 轴取值")
    p_inst.add_argument(
        "--axis", action="append", metavar="TAG=VALUE", help="固定任意轴（可重复）"
    )
    p_inst.add_argument("--face", type=int, default=0, help="TTC 字体索引（默认 0）")
    p_inst.set_defaults(func=cmd_instantiate)

    p_xml = sub.add_parser("check-xml", help="校验 HyperOS XML 中 MiSansVF 的 wght 映射")
    p_xml.add_argument("xml_path", help="hyper_fonts.xml / hyper_font_fallback.xml 路径")
    p_xml.add_argument("--font", help="可选：用于核对 wght 轴范围的字体路径")
    p_xml.add_argument("--face", type=int, default=0, help="TTC 字体索引（默认 0）")
    p_xml.set_defaults(func=cmd_check_xml)
    return parser


def main(argv: list[str] | None = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)
    try:
        return args.func(args)
    except ToolError as exc:
        print(f"错误: {exc}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
