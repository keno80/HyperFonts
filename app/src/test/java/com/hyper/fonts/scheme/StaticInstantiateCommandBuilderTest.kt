package com.hyper.fonts.scheme

import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class StaticInstantiateCommandBuilderTest {

    @Test
    fun sanitizeFileNameKeepsPlainBasenameAndFallsBackOnInvalidValues() {
        assertEquals("MiSansVF.ttf", StaticInstantiateCommandBuilder.sanitizeFileName("MiSansVF.ttf"))
        assertEquals("font.ttf", StaticInstantiateCommandBuilder.sanitizeFileName(null))
        assertEquals("font.ttf", StaticInstantiateCommandBuilder.sanitizeFileName(""))
        assertEquals("font.ttf", StaticInstantiateCommandBuilder.sanitizeFileName("   \t\n  "))
        assertEquals("font.ttf", StaticInstantiateCommandBuilder.sanitizeFileName("."))
        assertEquals("font.ttf", StaticInstantiateCommandBuilder.sanitizeFileName(".."))
        assertEquals("font.ttf", StaticInstantiateCommandBuilder.sanitizeFileName("  ..  "))
    }

    @Test
    fun sanitizeFileNameStripsBothSlashPathSegmentsAndDangerousCharacters() {
        assertEquals("MiSansVF.ttf", StaticInstantiateCommandBuilder.sanitizeFileName("/sdcard/fonts/MiSansVF.ttf"))
        assertEquals("MiSansVF.ttf", StaticInstantiateCommandBuilder.sanitizeFileName("C:\\Users\\admin\\MiSansVF.ttf"))
        assertEquals("MiSansVF.ttf", StaticInstantiateCommandBuilder.sanitizeFileName("../../MiSansVF.ttf"))
        assertEquals("My Font.ttf", StaticInstantiateCommandBuilder.sanitizeFileName("  \"My Font.ttf\"  "))
        assertEquals(
            "MiSansVF.ttf",
            StaticInstantiateCommandBuilder.sanitizeFileName("'\"`;\u0001|&<>\rMiSansVF.ttf\n\u007f "),
        )
        assertEquals("font.ttf", StaticInstantiateCommandBuilder.sanitizeFileName("/tmp/../.."))
    }

    @Test
    fun suggestOutputFileNameUsesStemAndFormattedWght() {
        assertEquals(
            "MiSansVF-wght600.ttf",
            StaticInstantiateCommandBuilder.suggestOutputFileName("MiSansVF.ttf", 600f),
        )
        assertEquals(
            "My Font-wght450.5.ttf",
            StaticInstantiateCommandBuilder.suggestOutputFileName("My Font.ttf", 450.5f),
        )
        assertEquals(
            "MiSansVF-wght450.3.ttf",
            StaticInstantiateCommandBuilder.suggestOutputFileName("/sdcard/MiSansVF.TTF", 450.25f),
        )
        assertEquals(
            "MiSansVF-wght330.ttf",
            StaticInstantiateCommandBuilder.suggestOutputFileName("MiSansVF.otf", 330f),
        )
        assertEquals(
            "MiSansVF-wght330.ttf",
            StaticInstantiateCommandBuilder.suggestOutputFileName("MiSansVF.TTC", 330f),
        )
        assertEquals("font-wght400.ttf", StaticInstantiateCommandBuilder.suggestOutputFileName(".ttf", 400f))
        assertEquals("font-wght400.ttf", StaticInstantiateCommandBuilder.suggestOutputFileName(null, 400f))
    }

    @Test
    fun buildCommandQuotesSanitizedInputAndOutputAndFormatsWght() {
        assertEquals(
            "python tools/font_inspector.py instantiate \"MiSansVF.ttf\" --wght 600 -o \"MiSansVF-wght600.ttf\"",
            StaticInstantiateCommandBuilder.buildCommand("MiSansVF.ttf", 600f),
        )
        assertEquals(
            "python tools/font_inspector.py instantiate \"My Font.ttf\" --wght 450.5 -o \"My Font-wght450.5.ttf\"",
            StaticInstantiateCommandBuilder.buildCommand("\"My Font.ttf\"'", 450.5f),
        )
        assertEquals(
            "python tools/font_inspector.py instantiate \"font.ttf\" --wght 400 -o \"font-wght400.ttf\"",
            StaticInstantiateCommandBuilder.buildCommand("../..", 400f),
        )
    }

    @Test
    fun rejectsNonFiniteWght() {
        for (invalid in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            try {
                StaticInstantiateCommandBuilder.suggestOutputFileName("MiSansVF.ttf", invalid)
                fail("expected IllegalArgumentException for suggestOutputFileName($invalid)")
            } catch (_: IllegalArgumentException) {
                // expected
            }
            try {
                StaticInstantiateCommandBuilder.buildCommand("MiSansVF.ttf", invalid)
                fail("expected IllegalArgumentException for buildCommand($invalid)")
            } catch (_: IllegalArgumentException) {
                // expected
            }
        }
    }
}
