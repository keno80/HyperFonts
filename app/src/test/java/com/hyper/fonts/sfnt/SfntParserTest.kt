package com.hyper.fonts.sfnt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SfntParserTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun parsesTtfNamesOs2CoverageAndSample() {
        val bytes = SyntheticFontBuilder.buildSingle(
            names = SyntheticFontBuilder.defaultNames() + listOf(
                NameEntry(3, 1, 0x0409, 16, "Preferred English Family"),
                NameEntry(3, 1, 0x0804, 16, "首选中文 family"),
            ),
            weightClass = 700,
            fsSelection = 0x21, // italic + bold
            cmapSubtables = listOf(
                3 to SyntheticFontBuilder.cmapFormat4(listOf(0x0021 to 0x007E, 0x4E00 to 0x9FFF)),
            ),
        )
        val parsed = SfntParser.parseBytes(bytes)
        assertEquals(FontContainerType.TTF, parsed.containerType)
        assertEquals(bytes.size.toLong(), parsed.fileSizeBytes)
        assertEquals(1, parsed.faces.size)
        val face = parsed.faces[0]
        assertEquals("Preferred English Family", face.familyName)
        assertEquals("首选中文 family", face.chineseFamilyName)
        assertEquals("Regular", face.subfamilyName)
        assertEquals("Synthetic Sans Regular", face.fullName)
        assertEquals("SyntheticSans-Regular", face.postScriptName)
        assertEquals("Version 1.000", face.versionString)
        assertEquals(700, face.weightClass)
        assertTrue(face.isBold)
        assertTrue(face.isItalic)
        assertFalse(face.isVariable)
        assertTrue(face.tableTags.containsAll(listOf("name", "OS/2", "cmap")))
        assertEquals(8, face.blockCoverages.size)
        assertEquals(94L, face.blockCoverages.first { it.key == "basic_latin" }.supported)
        assertEquals(0x9FFF - 0x4E00 + 1L, face.blockCoverages.first { it.key == "cjk_unified_ideographs_bmp" }.supported)
        assertEquals(0L, face.blockCoverages.first { it.key == "emoji" }.supported)
        assertTrue(face.cmap.supports(0x4E00))
        assertFalse(face.cmap.supports(0x20BB7))
        assertEquals(SfntCoverageSpec.SAMPLE_TEXT, face.sampleCoverage.sampleText)
        assertTrue(face.sampleCoverage.totalUnique > 0)
        assertTrue(face.sampleCoverage.missingCodePoints.contains(0x20BB7))
        assertEquals(DeployabilityStatus.READY, parsed.deployability.status)
        assertTrue(parsed.deployability.previewable)
        assertTrue(parsed.deployability.deployable)
        assertTrue(parsed.deployability.reasons.isEmpty())
    }

    @Test
    fun cmapFormat4And12MergeRangesAndCoverSupplementaryPlanes() {
        val fmt4 = SyntheticFontBuilder.cmapFormat4(listOf(0x0021 to 0x007E, 0x4E00 to 0x4E10))
        val fmt12 = SyntheticFontBuilder.cmapFormat12(
            listOf(
                Triple(0x4E05, 0x4E20, 1),
                Triple(0x20BB7, 0x20BB7, 2),
                Triple(0x1F000, 0x1FAFF, 3),
            ),
        )
        val parsed = SfntParser.parseBytes(
            SyntheticFontBuilder.buildSingle(cmapSubtables = listOf(4 to fmt4, 12 to fmt12)),
        )
        val cmap = parsed.faces[0].cmap
        assertEquals(listOf(4, 12), cmap.formats)
        assertEquals(12, cmap.primaryFormat)
        assertTrue(cmap.supports(0x4E20))
        assertTrue(cmap.supports(0x20BB7))
        assertTrue(cmap.supports(0x1F60A))
        assertFalse(cmap.supports(0x20000))
        assertEquals(33L, cmap.countIn(0x4E00, 0x4E20))
        assertEquals(0x1FAFF - 0x1F000 + 1L, cmap.countIn(0x1F000, 0x1FAFF))
        assertTrue(cmap.ranges.zipWithNext().all { (a, b) -> a.end < b.start })
        assertEquals(cmap.ranges.sumOf { (it.end.toLong() - it.start.toLong()) + 1L }, cmap.codepointCount)
        val sample = parsed.faces[0].sampleCoverage
        assertTrue(sample.missingCodePoints.contains(0xFF0C))
        assertFalse(sample.missingCodePoints.contains(0x20BB7))
        assertFalse(sample.missingCodePoints.contains(0x1F60A))
    }

    @Test
    fun sampleCoverageCoversAllUniqueSampleCodePointsWhenCmapIsComplete() {
        val unique = SfntCoverageSpec.SAMPLE_TEXT.codePoints().toArray().sorted().distinct()
        val groups = unique.map { Triple(it, it, 1) }
        val parsed = SfntParser.parseBytes(
            SyntheticFontBuilder.buildSingle(
                cmapSubtables = listOf(12 to SyntheticFontBuilder.cmapFormat12(groups)),
            ),
        )
        val sample = parsed.faces[0].sampleCoverage
        assertEquals(unique.size, sample.totalUnique)
        assertEquals(unique.size, sample.supportedCount)
        assertTrue(sample.missingCodePoints.isEmpty())
        assertEquals(1.0, sample.coverageRatio, 0.0001)
    }

    @Test
    fun parsesVariableAxesAndNamedInstancesFromFvar() {
        val names = SyntheticFontBuilder.defaultNames() + listOf(
            NameEntry(3, 1, 0x0409, 256, "Weight"),
            NameEntry(3, 1, 0x0409, 257, "Width"),
            NameEntry(3, 1, 0x0409, 258, "Bold Condensed"),
        )
        val axes = listOf(
            AxisEntry("wght", 100f, 400f, 900f, 0, 256),
            AxisEntry("wdth", 75f, 100f, 125f, 0, 257),
        )
        val instances = listOf(
            InstanceEntry(258, mapOf("wght" to 700f, "wdth" to 85f), 259),
            InstanceEntry(2, mapOf("wght" to 400f, "wdth" to 100f)),
        )
        val parsed = SfntParser.parseBytes(
            SyntheticFontBuilder.buildSingle(names = names, axes = axes, instances = instances),
        )
        val face = parsed.faces[0]
        assertTrue(face.isVariable)
        assertEquals(2, face.axes.size)
        assertEquals("wght", face.axes[0].tag)
        assertEquals(100f, face.axes[0].minValue, 0.001f)
        assertEquals(400f, face.axes[0].defaultValue, 0.001f)
        assertEquals(900f, face.axes[0].maxValue, 0.001f)
        assertEquals("Weight", face.axes[0].displayName)
        assertEquals("Width", face.axes[1].displayName)
        assertEquals(2, face.namedInstances.size)
        assertEquals("Bold Condensed", face.namedInstances[0].displayName)
        assertEquals(700f, face.namedInstances[0].coordinates["wght"]!!, 0.001f)
        assertEquals(85f, face.namedInstances[0].coordinates["wdth"]!!, 0.001f)
        assertEquals(DeployabilityStatus.READY, parsed.deployability.status)
    }

    @Test
    fun otfIsPreviewOnlyWithCffReason() {
        val parsed = SfntParser.parseBytes(
            SyntheticFontBuilder.buildSingle(sfntVersionHex = "4f54544f"),
        )
        assertEquals(FontContainerType.OTF, parsed.containerType)
        assertEquals(DeployabilityStatus.PREVIEW_ONLY, parsed.deployability.status)
        assertTrue(parsed.deployability.previewable)
        assertFalse(parsed.deployability.deployable)
        assertTrue(parsed.deployability.reasons.any { it.contains("OTF/CFF") && it.contains("配置副本") })
    }

    @Test
    fun ttcParsesTwoFacesIndependentlyAndIsPreviewOnly() {
        val face0 = SyntheticFontBuilder.buildSingle(
            names = listOf(NameEntry(3, 1, 0x0409, 1, "TTC Face Zero"), NameEntry(3, 1, 0x0409, 2, "Regular")),
            cmapSubtables = listOf(4 to SyntheticFontBuilder.cmapFormat4(listOf(0x0021 to 0x007E, 0x4E00 to 0x9FFF))),
        )
        val face1 = SyntheticFontBuilder.buildSingle(
            names = listOf(NameEntry(3, 1, 0x0409, 1, "TTC Face One"), NameEntry(3, 1, 0x0409, 2, "Bold")),
            weightClass = 700,
            cmapSubtables = listOf(12 to SyntheticFontBuilder.cmapFormat12(listOf(Triple(0x4E00, 0x4E10, 1)))),
        )
        val ttc = SyntheticFontBuilder.buildTtc(face0, face1)
        val parsed = SfntParser.parseBytes(ttc)
        assertEquals(FontContainerType.TTC, parsed.containerType)
        assertEquals(2, parsed.faces.size)
        assertEquals(0, parsed.faces[0].index)
        assertEquals("TTC Face Zero", parsed.faces[0].familyName)
        assertEquals(listOf(4), parsed.faces[0].cmap.formats)
        assertEquals(1, parsed.faces[1].index)
        assertEquals("TTC Face One", parsed.faces[1].familyName)
        assertEquals(700, parsed.faces[1].weightClass)
        assertEquals(listOf(12), parsed.faces[1].cmap.formats)
        assertEquals(DeployabilityStatus.PREVIEW_ONLY, parsed.deployability.status)
        assertTrue(parsed.deployability.previewable)
        assertFalse(parsed.deployability.deployable)
        assertTrue(parsed.deployability.reasons.any { it.contains("TTC") && it.contains("MiSansVF.ttf") })

        val file = tempFolder.newFile("collection.ttc").apply { writeBytes(ttc) }
        val parsedFile = SfntParser.parseFile(file)
        assertEquals(SfntParser.computeSha256(file), parsedFile.sha256)
        assertEquals(2, parsedFile.faces.size)
    }

    @Test
    fun lowCjkBmpCoverageAddsRiskReasonButKeepsDeployable() {
        val parsed = SfntParser.parseBytes(
            SyntheticFontBuilder.buildSingle(
                cmapSubtables = listOf(4 to SyntheticFontBuilder.cmapFormat4(listOf(0x0021 to 0x007E))),
            ),
        )
        assertEquals(DeployabilityStatus.READY, parsed.deployability.status)
        assertTrue(parsed.deployability.deployable)
        assertTrue(parsed.deployability.reasons.any { it.contains("CJK") && it.contains("1000") })
    }

    @Test
    fun missingCmapIsInvalidAndNotPreviewable() {
        val parsed = SfntParser.parseBytes(SyntheticFontBuilder.buildSingle(omitCmap = true))
        assertEquals(DeployabilityStatus.INVALID, parsed.deployability.status)
        assertFalse(parsed.deployability.previewable)
        assertFalse(parsed.deployability.deployable)
        assertTrue(parsed.deployability.reasons.isNotEmpty())
    }

    @Test
    fun namePriorityPrefersWindowsEnglishAndChineseAndMacFallback() {
        val parsed = SfntParser.parseBytes(
            SyntheticFontBuilder.buildSingle(
                names = listOf(
                    NameEntry(3, 1, 0x0409, 1, "Win English"),
                    NameEntry(3, 1, 0x0804, 1, "Win 中文"),
                    NameEntry(0, 3, 0, 1, "Unicode Name"),
                    NameEntry(1, 0, 0, 1, "Mac English"),
                    NameEntry(1, 0, 33, 1, "Mac 中文"),
                ),
            ),
        )
        assertEquals("Win English", parsed.faces[0].familyName)
        assertEquals("Win 中文", parsed.faces[0].chineseFamilyName)

        val macOnly = SfntParser.parseBytes(
            SyntheticFontBuilder.buildSingle(
                names = listOf(NameEntry(1, 0, 0, 1, "Mac Only Family"), NameEntry(1, 0, 0, 2, "Regular")),
            ),
        )
        assertEquals("Mac Only Family", macOnly.faces[0].familyName)
        assertEquals("Regular", macOnly.faces[0].subfamilyName)
    }

    @Test
    fun rejectsInvalidMagicTruncationAndOutOfBoundsOffsets() {
        assertTrue(SfntParser.hasValidSfntMagic("00010000".hexBytes()))
        assertTrue(SfntParser.hasValidSfntMagic("4f54544f".hexBytes()))
        assertTrue(SfntParser.hasValidSfntMagic("74727565".hexBytes()))
        assertTrue(SfntParser.hasValidSfntMagic("74746366".hexBytes()))
        assertFalse(SfntParser.hasValidSfntMagic("deadbeef".hexBytes()))
        assertFalse(SfntParser.hasValidSfntMagic(byteArrayOf(0, 1)))

        assertParseError("garbage".toByteArray())
        assertParseError("00010000".hexBytes())
        assertParseError("00010000".hexBytes() + ByteArray(8))

        val valid = SyntheticFontBuilder.buildSingle()
        assertParseError(valid.copyOfRange(0, valid.size - 5))

        val outOfBounds = valid.copyOf()
        // First table directory entry's offset sits at byte 20..23; push it past EOF.
        val dirPos = 12 + 8
        outOfBounds[dirPos] = 0x7F.toByte()
        outOfBounds[dirPos + 1] = 0xFF.toByte()
        outOfBounds[dirPos + 2] = 0xFF.toByte()
        outOfBounds[dirPos + 3] = 0xFF.toByte()
        assertParseError(outOfBounds)

        val tooManyTables = "000100000000000000000000".hexBytes()
        tooManyTables[4] = 0x02.toByte()
        tooManyTables[5] = 0x01.toByte() // 513 > MAX_TABLES
        assertParseError(tooManyTables)

        val tooManyFaces = "747463660000000000000000".hexBytes()
        tooManyFaces[8] = 0x00.toByte()
        tooManyFaces[9] = 0x00.toByte()
        tooManyFaces[10] = 0x01.toByte()
        tooManyFaces[11] = 0x00.toByte() // 256 > MAX_TTC_FACES
        assertParseError(tooManyFaces)
    }

    @Test
    fun randomAccessSourceReadsOnlyRequestedRanges() {
        val bytes = SyntheticFontBuilder.buildSingle()
        val file = tempFolder.newFile("random.ttf").apply { writeBytes(bytes) }
        RandomAccessFileSource(file).use { source ->
            assertEquals(bytes.size.toLong(), source.size)
            assertNotNull(source.readBytes(0L, 4))
            assertEquals("00010000", source.readBytes(0L, 4).toHex())
            try {
                source.readBytes(source.size - 2, 8)
                fail("expected SfntParseException")
            } catch (_: SfntParseException) {
                // expected
            }
        }
    }

    private fun assertParseError(bytes: ByteArray) {
        try {
            SfntParser.parseBytes(bytes)
            fail("expected SfntParseException")
        } catch (_: SfntParseException) {
            // expected
        }
    }

    private fun String.hexBytes(): ByteArray {
        val out = ByteArray(length / 2)
        for (i in out.indices) {
            out[i] = substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        return out
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
