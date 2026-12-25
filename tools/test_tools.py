#!/usr/bin/env python3
"""Unit tests for tools/font_inspector.py using dynamically synthesized fonts.

No real system or user fonts are read; all fixtures live inside a TemporaryDirectory.
"""

from __future__ import annotations

import contextlib
import io
import json
import os
import sys
import tempfile
import unittest
from pathlib import Path

from fontTools.fontBuilder import FontBuilder
from fontTools.pens.ttGlyphPen import TTGlyphPen
from fontTools.ttLib import TTFont

import font_inspector

VALID_XML = """<?xml version="1.0" encoding="utf-8"?>
<familyset version="23">
  <family name="sans-serif">
    <font weight="100" style="normal">Roboto-Regular.ttf</font>
    <font weight="100" style="normal">MiSansVF_Overlay.ttf<axis tag="wght" stylevalue="150"/></font>
    <font weight="200" style="normal">MiSansVF_Overlay.ttf<axis tag="wght" stylevalue="200"/></font>
    <font weight="300" style="normal">MiSansVF_Overlay.ttf<axis tag="wght" stylevalue="250"/></font>
    <font weight="400" style="normal">MiSansVF_Overlay.ttf<axis tag="wght" stylevalue="330"/></font>
    <font weight="700" style="normal">MiSansVF_Overlay.ttf<axis tag="wght" stylevalue="450"/></font>
    <font weight="950" style="normal">MiSansVF_Overlay.ttf<axis tag="wght" stylevalue="700"/></font>
  </family>
  <family name="sans-serif">
    <font weight="400" style="normal" fallbackFor="zh-Hans">MiSansVF.ttf<axis tag="wght" stylevalue="330"/></font>
  </family>
</familyset>
"""


def make_variable_font(
    path: Path,
    *,
    wght_min: float = 100.0,
    wght_max: float = 900.0,
) -> Path:
    """Create a minimal legal variable TTF (wght axis only) in memory and save it."""
    chars = sorted({"A", "B", "1", " ", "今"})
    names = [".notdef"] + [f"uni{ord(ch):04X}" for ch in chars]
    fb = FontBuilder(1000, isTTF=True)
    fb.setupGlyphOrder(names)
    fb.setupCharacterMap({ord(ch): f"uni{ord(ch):04X}" for ch in chars})
    fb.setupGlyf({name: TTGlyphPen(None).glyph() for name in names})
    fb.setupHorizontalMetrics({name: (500, 0) for name in names})
    fb.setupHorizontalHeader(ascent=800, descent=-200)
    fb.setupNameTable({"familyName": "HFTest VF", "styleName": "Regular"})
    fb.setupOS2(
        sTypoAscender=800,
        sTypoDescender=-200,
        usWinAscent=800,
        usWinDescent=200,
    )
    fb.setupPost()
    fb.setupFvar(
        [("wght", wght_min, 400.0, wght_max, "Weight")],
        [{"location": {"wght": 400.0}, "stylename": "Regular"}],
    )
    fb.save(str(path))
    return path


class ToolsTestCase(unittest.TestCase):
    def setUp(self) -> None:
        self._tmp = tempfile.TemporaryDirectory()
        self.tmp = Path(self._tmp.name)
        self.font = make_variable_font(self.tmp / "hf_test_vf.ttf")

    def tearDown(self) -> None:
        self._tmp.cleanup()

    def run_cli(self, argv: list[str]) -> tuple[int, str, str]:
        out, err = io.StringIO(), io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            code = font_inspector.main(argv)
        return code, out.getvalue(), err.getvalue()

    def test_inspect_json(self) -> None:
        code, out, _ = self.run_cli(["inspect", str(self.font), "--json"])
        self.assertEqual(code, 0)
        data = json.loads(out)
        self.assertEqual(data["container"], "TTF")
        self.assertEqual(data["file_size"], self.font.stat().st_size)
        self.assertEqual(len(data["sha256"]), 64)
        self.assertEqual(data["family_name"], "HFTest VF")
        self.assertEqual(data["us_weight_class"], 400)
        self.assertEqual(
            data["fvar"]["axes"],
            [{"tag": "wght", "min": 100.0, "default": 400.0, "max": 900.0}],
        )
        self.assertEqual(data["fvar"]["instances"][0]["coordinates"], {"wght": 400.0})
        coverage = data["sample_coverage"]
        self.assertEqual(coverage["sample"], font_inspector.SAMPLE_TEXT)
        self.assertEqual(
            coverage["covered_count"] + coverage["missing_count"],
            coverage["unique_count"],
        )
        self.assertIn("U+1F60A", coverage["missing_codepoints"])
        self.assertNotIn("U+4ECA", coverage["missing_codepoints"])
        self.assertTrue(data["hyperos_compatibility"]["compatible"])

        limited = make_variable_font(self.tmp / "limited.ttf", wght_min=200, wght_max=600)
        code, out, _ = self.run_cli(["inspect", str(limited), "--json"])
        self.assertEqual(code, 0)
        compat = json.loads(out)["hyperos_compatibility"]
        self.assertFalse(compat["compatible"])
        self.assertIn("XML 配置副本", compat["hint"])

    def test_inspect_text(self) -> None:
        code, out, _ = self.run_cli(["inspect", str(self.font)])
        self.assertEqual(code, 0)
        self.assertIn("fvar 轴:", out)
        self.assertIn("wght: min=100.0 default=400.0 max=900.0", out)
        self.assertIn("混排样张覆盖:", out)
        self.assertIn("U+1F60A", out)
        self.assertIn("HyperOS 默认 MiSansVF [150, 700] 兼容: 是", out)

    def test_instantiate_wght_450(self) -> None:
        output = self.tmp / "local" / "out" / "hf_test_450.ttf"
        code, out, err = self.run_cli(
            ["instantiate", str(self.font), "--output", str(output), "--wght", "450"]
        )
        self.assertEqual((code, err), (0, ""))
        self.assertTrue(output.is_file())
        self.assertIn("SHA-256:", out)
        self.assertIn("OS/2.usWeightClass: 450", out)
        self.assertIn("无（静态实例）", out)
        check = TTFont(str(output))
        try:
            self.assertNotIn("fvar", check)
            self.assertEqual(check["OS/2"].usWeightClass, 450)
        finally:
            check.close()

    def test_instantiate_out_of_range(self) -> None:
        output = self.tmp / "out_of_range.ttf"
        code, _, err = self.run_cli(
            ["instantiate", str(self.font), "--output", str(output), "--wght", "1200"]
        )
        self.assertEqual(code, 1)
        self.assertIn("超出范围", err)
        self.assertFalse(output.exists())

    def test_check_xml_valid_with_font(self) -> None:
        xml = self.tmp / "hyper_fonts.xml"
        xml.write_text(VALID_XML, encoding="utf-8")
        code, out, err = self.run_cli(["check-xml", str(xml), "--font", str(self.font)])
        self.assertEqual((code, err), (0, ""))
        self.assertIn("XML 校验通过", out)
        self.assertIn("家族组: 2", out)
        self.assertIn("目标字体条目: 7", out)
        self.assertIn("全部 stylevalue 在范围内", out)

    def test_check_xml_non_monotonic(self) -> None:
        xml = self.tmp / "hyper_fonts.xml"
        xml.write_text(
            VALID_XML.replace('stylevalue="330"', 'stylevalue="120"', 1),
            encoding="utf-8",
        )
        code, _, err = self.run_cli(["check-xml", str(xml)])
        self.assertEqual(code, 1)
        self.assertIn("递减", err)

    def test_check_xml_stylevalue_out_of_font_range(self) -> None:
        xml = self.tmp / "hyper_font_fallback.xml"
        xml.write_text(VALID_XML, encoding="utf-8")
        limited = make_variable_font(self.tmp / "limited.ttf", wght_min=200, wght_max=600)
        code, _, err = self.run_cli(["check-xml", str(xml), "--font", str(limited)])
        self.assertEqual(code, 1)
        self.assertIn("超出字体", err)
        self.assertIn("wght 轴范围", err)

    def test_check_xml_rejects_doctype(self) -> None:
        xml = self.tmp / "evil.xml"
        xml.write_text(
            '<!DOCTYPE familyset [<!ENTITY xxe SYSTEM "file:///etc/passwd">]>'
            + VALID_XML.split("\n", 1)[1],
            encoding="utf-8",
        )
        code, _, err = self.run_cli(["check-xml", str(xml)])
        self.assertEqual(code, 1)
        self.assertIn("DOCTYPE", err)


if __name__ == "__main__":
    unittest.main()
