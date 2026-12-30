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
}
