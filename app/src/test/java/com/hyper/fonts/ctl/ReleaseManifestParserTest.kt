package com.hyper.fonts.ctl

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReleaseManifestParserTest {
    private fun sha(seed: String): String = buildString {
        seed.forEach { append(it.code.toString(16).padStart(2, '0')) }
    }.padEnd(64, '0').take(64)

    @Test
    fun releaseManifestPathChecksReleaseId() {
        assertEquals(
            "/data/adb/hyperfonts/releases/scheme-20260101T000000Z-abcdef12/manifest.tsv",
            HyperFontsCtlContract.releaseManifestPath("scheme-20260101T000000Z-abcdef12"),
        )
        assertEquals(
            "/data/adb/hyperfonts/releases/a_b.c/manifest.tsv",
            HyperFontsCtlContract.releaseManifestPath("a_b.c"),
        )
        for (invalid in listOf("", ".", "..", "-a", "a/b", "a b", "a;b", "a'b", "a\nb", "../etc")) {
            assertNull("expected rejection for $invalid", HyperFontsCtlContract.releaseManifestPath(invalid))
        }
    }

    @Test
    fun prefersPrimaryMisansVfTarget() {
        val first = sha("first")
        val primary = sha("primary")
        val xml = sha("xml")
        val manifest = listOf(
            "system/product/fonts/MiSansLatinVF.ttf\t$first\t1024\tfont",
            "system/system_ext/etc/hyper_fonts.xml\t$xml\t256\txml",
            "${HyperFontsCtlContract.TARGET_MISANS_VF}\t$primary\t2048\tfont",
            "system/product/fonts/MiSansTCVF.ttf\t${sha("tc")}\t3000\tfont",
        ).joinToString("\n")
        assertEquals(primary, ReleaseManifestParser.extractPrimaryFontSha256(manifest))
    }

    @Test
    fun fallsBackToFirstValidFontEntry() {
        val ttf = sha("ttf")
        val manifest = listOf(
            "system/system_ext/etc/hyper_font_fallback.xml\t${sha("xml")}\t128\txml",
            "system/product/fonts/Custom.OTF\t$ttf\t4096\tfont",
            "system/product/fonts/Other.ttc\t${sha("other")}\t8192\tfont",
        ).joinToString("\n")
        assertEquals(ttf, ReleaseManifestParser.extractPrimaryFontSha256(manifest))
    }

    @Test
    fun ignoresMalformedLinesAndInvalidSha256() {
        val valid = sha("valid")
        val manifest = listOf(
            "",
            "no-tabs-at-all",
            "system/product/fonts/Bad.ttf\tnot-a-sha\t100\tfont",
            "system/product/fonts/Short.ttf\t${valid.drop(1)}\t100\tfont",
            "system/system_ext/etc/hyper_fonts.xml\t${sha("xml")}\t100\txml",
            "system/product/fonts/Good.TTC\t${valid.uppercase()}\t100\tfont",
        ).joinToString("\r\n")
        assertEquals(valid, ReleaseManifestParser.extractPrimaryFontSha256(manifest))
    }

    @Test
    fun returnsNullWhenNoValidFontEntry() {
        assertNull(ReleaseManifestParser.extractPrimaryFontSha256(""))
        assertNull(
            ReleaseManifestParser.extractPrimaryFontSha256(
                "system/system_ext/etc/hyper_fonts.xml\t${sha("xml")}\t64\txml\ninvalid row",
            ),
        )
    }
}
