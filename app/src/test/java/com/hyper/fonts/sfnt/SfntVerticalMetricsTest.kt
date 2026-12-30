package com.hyper.fonts.sfnt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SfntVerticalMetricsTest {
    private fun fontWithMetrics(
        unitsPerEm: Int = 1000,
        hheaAscender: Int = 800,
        hheaDescender: Int = -200,
        hheaLineGap: Int = 40,
        os2TruncateTo: Int = 96,
        fsSelection: Int = 0x80,
    ): ByteArray = SyntheticFontBuilder.buildSingle(
        extraTables = mapOf(
            "head" to SyntheticFontBuilder.headTable(unitsPerEm),
            "hhea" to SyntheticFontBuilder.hheaTable(hheaAscender, hheaDescender, hheaLineGap),
            "OS/2" to SyntheticFontBuilder.os2Table(
                weightClass = 400,
                fsSelection = fsSelection,
                typoAscender = 760,
                typoDescender = -240,
                typoLineGap = 30,
                winAscent = 900,
                winDescent = 300,
                truncateTo = os2TruncateTo,
            ),
        ),
    )

    @Test
    fun parsesHeadHheaAndOs2VerticalMetrics() {
        val face = SfntParser.parseBytes(fontWithMetrics()).faces.single()
        val m = face.verticalMetrics
        assertNotNull(m)
        m!!
        assertEquals(1000, m.unitsPerEm)
        assertEquals(800, m.hheaAscender)
        assertEquals(-200, m.hheaDescender)
        assertEquals(40, m.hheaLineGap)
        assertEquals(760, m.os2TypoAscender)
        assertEquals(-240, m.os2TypoDescender)
        assertEquals(30, m.os2TypoLineGap)
        assertEquals(900, m.os2WinAscent)
        assertEquals(300, m.os2WinDescent)
        assertEquals(0x80, m.os2FsSelection)
        assertTrue(m.useTypoMetrics)
        assertEquals(1000, m.hheaLineHeight)
        assertEquals(0.3f, m.lineBoxCenterRatio!!, 0.0001f)
        assertEquals(0.26f, m.typoLineBoxCenterRatio!!, 0.0001f)

        val nonTypo = SfntParser.parseBytes(fontWithMetrics(fsSelection = 0x40)).faces.single().verticalMetrics!!
        assertFalse(nonTypo.useTypoMetrics)
    }

    @Test
    fun os2FieldsFollowMinimumTableLengthRequirements() {
        val short64 = SfntParser.parseBytes(fontWithMetrics(os2TruncateTo = 64)).faces.single().verticalMetrics!!
        assertEquals(0x80, short64.os2FsSelection)
        assertTrue(short64.useTypoMetrics)
        assertNull(short64.os2TypoAscender)
        assertNull(short64.os2WinAscent)

        val short73 = SfntParser.parseBytes(fontWithMetrics(os2TruncateTo = 73)).faces.single().verticalMetrics!!
        assertNull(short73.os2TypoAscender)

        val short74 = SfntParser.parseBytes(fontWithMetrics(os2TruncateTo = 74)).faces.single().verticalMetrics!!
        assertEquals(760, short74.os2TypoAscender)
        assertEquals(-240, short74.os2TypoDescender)
        assertEquals(30, short74.os2TypoLineGap)
        assertNull(short74.os2WinAscent)
        assertNull(short74.os2WinDescent)

        val short77 = SfntParser.parseBytes(fontWithMetrics(os2TruncateTo = 77)).faces.single().verticalMetrics!!
        assertNull(short77.os2WinAscent)

        val full = SfntParser.parseBytes(fontWithMetrics(os2TruncateTo = 78)).faces.single().verticalMetrics!!
        assertEquals(900, full.os2WinAscent)
        assertEquals(300, full.os2WinDescent)
    }

    @Test
    fun negativeMetricsAndMissingOrTruncatedTablesProduceWarningsInsteadOfCrashing() {
        val negative = SfntParser.parseBytes(fontWithMetrics(hheaAscender = -100, hheaDescender = -900))
            .faces.single().verticalMetrics!!
        assertEquals(-100, negative.hheaAscender)
        assertEquals(-900, negative.hheaDescender)
        assertEquals(800, negative.hheaLineHeight)
        assertEquals(-0.5f, negative.lineBoxCenterRatio!!, 0.0001f)

        val truncatedHeadAndHhea = SyntheticFontBuilder.buildSingle(
            extraTables = mapOf(
                "head" to ByteArray(10),
                "hhea" to ByteArray(4),
            ),
        )
        val face = SfntParser.parseBytes(truncatedHeadAndHhea).faces.single()
        assertNull(face.verticalMetrics)
        assertTrue(face.warnings.any { it.contains("head 表长度不足") })
        assertTrue(face.warnings.any { it.contains("hhea 表长度不足") })
        assertEquals(DeployabilityStatus.READY, SfntParser.parseBytes(truncatedHeadAndHhea).deployability.status)
    }

    @Test
    fun missingHeadLeavesVerticalMetricsNullAndKeepsParserUsable() {
        val parsed = SfntParser.parseBytes(SyntheticFontBuilder.buildSingle())
        assertEquals(DeployabilityStatus.READY, parsed.deployability.status)
        assertNull(parsed.faces.single().verticalMetrics)
        assertTrue(parsed.faces.single().warnings.any { it.contains("head 表缺失") })
    }

    private fun fontWithGlyphCenters(
        cjkCenterUpm: Int,
        digitCenterUpm: Int,
        indexToLocFormat: Int = 0,
        sfntVersionHex: String = "00010000",
        format4: Boolean = false,
    ): ByteArray {
        val cjkCodePoints = CJK_SAMPLE.codePoints().toArray().distinct().sorted()
        val digitCodePoints = DIGIT_SAMPLE.codePoints().toArray().distinct().sorted()
        val glyphIds = LinkedHashMap<Int, Int>()
        val bboxes = MutableList<Triple<Int, Int, Int>?>(1 + digitCodePoints.size + cjkCodePoints.size) { null }
        digitCodePoints.forEachIndexed { index, cp ->
            val gid = 1 + index
            glyphIds[cp] = gid
            bboxes[gid] = Triple(1, digitCenterUpm - 400, digitCenterUpm + 400)
        }
        cjkCodePoints.forEachIndexed { index, cp ->
            val gid = 1 + digitCodePoints.size + index
            glyphIds[cp] = gid
            bboxes[gid] = Triple(1, cjkCenterUpm - 400, cjkCenterUpm + 400)
        }
        val (loca, glyf) = SyntheticFontBuilder.locaAndGlyfTables(
            bboxes,
            longFormat = indexToLocFormat == 1,
        )
        val sortedCodePoints = glyphIds.keys.sorted()
        val cmapSubtable = if (format4) {
            4 to SyntheticFontBuilder.cmapFormat4(
                segments = sortedCodePoints.map { it to it },
                idDeltas = sortedCodePoints.map { (glyphIds[it] ?: 0) - it },
            )
        } else {
            12 to SyntheticFontBuilder.cmapFormat12(
                sortedCodePoints.map { cp -> Triple(cp, cp, glyphIds[cp] ?: 0) },
            )
        }
        return SyntheticFontBuilder.buildSingle(
            sfntVersionHex = sfntVersionHex,
            cmapSubtables = listOf(cmapSubtable),
            extraTables = mapOf(
                "head" to SyntheticFontBuilder.headTable(1000, indexToLocFormat = indexToLocFormat),
                "hhea" to SyntheticFontBuilder.hheaTable(800, -200),
                "loca" to loca,
                "glyf" to glyf,
            ),
        )
    }

    private companion object {
        const val CJK_SAMPLE = "正在使用立即应用默认字体中英混排"
        const val DIGIT_SAMPLE = "0123456789"
    }

    @Test
    fun samplesGlyfCentersAndRecommendsCalibrationForCenteredSinkingAndHighFonts() {
        // hheaCenter = (800 - 200) / 2 = 300 upm.
        val centered = SfntParser.parseBytes(fontWithGlyphCenters(300, 290)).faces.single().verticalMetrics!!
        assertEquals(300f, centered.cjkGlyphCenterUpm!!, 0.001f)
        assertEquals(290f, centered.digitGlyphCenterUpm!!, 0.001f)
        assertEquals(0f, centered.cjkOffsetPercent!!, 0.001f)
        assertEquals(1f, centered.digitOffsetPercent!!, 0.001f)
        assertEquals(0f, centered.recommendedShiftEmPercent!!, 0.001f)
        assertTrue(centered.isNearlyCentered)

        // Outline sits below hhea center (MiSansVF stock baseline): positive upward shift.
        val sinking = SfntParser.parseBytes(fontWithGlyphCenters(257, 257)).faces.single().verticalMetrics!!
        assertEquals(4.3f, sinking.cjkOffsetPercent!!, 0.01f)
        assertEquals(4.3f, sinking.digitOffsetPercent!!, 0.01f)
        assertEquals(3.8f, sinking.recommendedShiftEmPercent!!, 0.01f)
        assertFalse(sinking.isNearlyCentered)

        // Outline sits above hhea center (e.g. 蕾拉m): negative downward shift.
        val high = SfntParser.parseBytes(fontWithGlyphCenters(311, 319)).faces.single().verticalMetrics!!
        assertEquals(-1.1f, high.cjkOffsetPercent!!, 0.01f)
        assertEquals(-1.9f, high.digitOffsetPercent!!, 0.01f)
        assertEquals(-2.0f, high.recommendedShiftEmPercent!!, 0.01f)
        assertFalse(high.isNearlyCentered)
    }

    @Test
    fun samplesGlyphCentersWithLongLocaAndFormat4Cmap() {
        val longLoca = SfntParser.parseBytes(fontWithGlyphCenters(257, 257, indexToLocFormat = 1))
            .faces.single().verticalMetrics!!
        assertEquals(3.8f, longLoca.recommendedShiftEmPercent!!, 0.01f)

        val format4 = SfntParser.parseBytes(fontWithGlyphCenters(311, 319, format4 = true))
            .faces.single().verticalMetrics!!
        assertEquals(311f, format4.cjkGlyphCenterUpm!!, 0.001f)
        assertEquals(319f, format4.digitGlyphCenterUpm!!, 0.001f)
        assertEquals(-2.0f, format4.recommendedShiftEmPercent!!, 0.01f)
    }

    @Test
    fun missingOrUnsupportedGlyfDataReturnsNullCentersSafely() {
        val noGlyf = SfntParser.parseBytes(fontWithMetrics()).faces.single().verticalMetrics!!
        assertNull(noGlyf.cjkGlyphCenterUpm)
        assertNull(noGlyf.digitGlyphCenterUpm)
        assertNull(noGlyf.cjkOffsetPercent)
        assertNull(noGlyf.digitOffsetPercent)
        assertNull(noGlyf.recommendedShiftEmPercent)
        assertFalse(noGlyf.isNearlyCentered)

        val otf = SfntParser.parseBytes(fontWithGlyphCenters(257, 257, sfntVersionHex = "4F54544F"))
            .faces.single().verticalMetrics!!
        assertNull(otf.cjkGlyphCenterUpm)
        assertNull(otf.recommendedShiftEmPercent)

        val shortHead = SyntheticFontBuilder.buildSingle(
            extraTables = mapOf(
                "head" to ByteArray(50),
                "hhea" to SyntheticFontBuilder.hheaTable(800, -200),
                "loca" to ByteArray(4),
                "glyf" to ByteArray(10),
            ),
        )
        val truncated = SfntParser.parseBytes(shortHead).faces.single().verticalMetrics
        assertNull(truncated)
    }
}
