package com.hyper.fonts.sfnt

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

internal fun metricsTtf(
    unitsPerEm: Int = 1000,
    hheaAscender: Int = 800,
    hheaDescender: Int = -200,
    hheaLineGap: Int = 40,
    typoAscender: Int = 760,
    typoDescender: Int = -240,
    typoLineGap: Int = 30,
    winAscent: Int = 900,
    winDescent: Int = 300,
    fsSelection: Int = 0x80,
    os2TruncateTo: Int = 96,
    sfntVersionHex: String = "00010000",
    axes: List<AxisEntry> = emptyList(),
    cmapSubtables: List<Pair<Int, ByteArray>> = listOf(
        3 to SyntheticFontBuilder.cmapFormat4(listOf(0x0021 to 0x007E, 0x4E00 to 0x9FFF)),
    ),
    extraTables: Map<String, ByteArray> = emptyMap(),
): ByteArray {
    val tables = LinkedHashMap<String, ByteArray>(extraTables)
    tables.putIfAbsent("head", SyntheticFontBuilder.headTable(unitsPerEm))
    tables.putIfAbsent("hhea", SyntheticFontBuilder.hheaTable(hheaAscender, hheaDescender, hheaLineGap))
    tables.putIfAbsent(
        "OS/2",
        SyntheticFontBuilder.os2Table(
            weightClass = 400,
            fsSelection = fsSelection,
            typoAscender = typoAscender,
            typoDescender = typoDescender,
            typoLineGap = typoLineGap,
            winAscent = winAscent,
            winDescent = winDescent,
            truncateTo = os2TruncateTo,
        ),
    )
    return SyntheticFontBuilder.buildSingle(
        sfntVersionHex = sfntVersionHex,
        axes = axes,
        cmapSubtables = cmapSubtables,
        extraTables = tables,
    )
}

internal fun tableBytes(data: ByteArray, tag: String): ByteArray {
    val numTables = ((data[4].toInt() and 0xFF) shl 8) or (data[5].toInt() and 0xFF)
    for (i in 0 until numTables) {
        val pos = 12 + 16 * i
        val name = String(data, pos, 4, Charsets.ISO_8859_1)
        if (name == tag) {
            val offset = ((data[pos + 8].toLong() and 0xFF) shl 24) or
                ((data[pos + 9].toLong() and 0xFF) shl 16) or
                ((data[pos + 10].toLong() and 0xFF) shl 8) or
                (data[pos + 11].toLong() and 0xFF)
            val length = ((data[pos + 12].toLong() and 0xFF) shl 24) or
                ((data[pos + 13].toLong() and 0xFF) shl 16) or
                ((data[pos + 14].toLong() and 0xFF) shl 8) or
                (data[pos + 15].toLong() and 0xFF)
            return data.copyOfRange(offset.toInt(), offset.toInt() + length.toInt())
        }
    }
    throw AssertionError("table not found: $tag")
}

private fun tableChecksumFromDirectory(data: ByteArray, tag: String): Long {
    val numTables = ((data[4].toInt() and 0xFF) shl 8) or (data[5].toInt() and 0xFF)
    for (i in 0 until numTables) {
        val pos = 12 + 16 * i
        if (String(data, pos, 4, Charsets.ISO_8859_1) == tag) {
            return ((data[pos + 4].toLong() and 0xFF) shl 24) or
                ((data[pos + 5].toLong() and 0xFF) shl 16) or
                ((data[pos + 6].toLong() and 0xFF) shl 8) or
                (data[pos + 7].toLong() and 0xFF)
        }
    }
    throw AssertionError("table not found: $tag")
}

internal inline fun <reified T : Throwable> assertThrows(block: () -> Unit) {
    try {
        block()
    } catch (e: Throwable) {
        if (e is T) return
        throw AssertionError("expected ${T::class.java.simpleName}, got ${e.javaClass.simpleName}: ${e.message}", e)
    }
    throw AssertionError("expected ${T::class.java.simpleName}")
}

class VerticalMetricsRewriterTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun rewritesStaticTtfWithLineHeightInvarianceAndStrictChecksums() {
        val sourceBytes = metricsTtf(extraTables = mapOf("glyf" to byteArrayOf(1, 2, 3, 4, 5, 6)))
        val source = tempFolder.newFile("source.ttf").apply { writeBytes(sourceBytes) }
        val target = File(tempFolder.root, "calibrated.ttf")

        val rewrite = VerticalMetricsRewriter.rewrite(source, target, 4.3f)

        assertArrayEquals(sourceBytes, source.readBytes())
        assertEquals(43, rewrite.deltaUpm)
        assertEquals(800, rewrite.before.hheaAscender)
        assertEquals(0.3f, rewrite.before.lineBoxCenterRatio!!, 0.0001f)
        assertEquals(757, rewrite.after.hheaAscender)
        assertEquals(-243, rewrite.after.hheaDescender)
        assertEquals(1000, rewrite.after.hheaLineHeight)
        assertEquals(0.257f, rewrite.after.lineBoxCenterRatio!!, 0.0001f)
        assertEquals(717, rewrite.after.os2TypoAscender)
        assertEquals(-283, rewrite.after.os2TypoDescender)
        assertEquals(30, rewrite.after.os2TypoLineGap)
        assertEquals(857, rewrite.after.os2WinAscent)
        assertEquals(343, rewrite.after.os2WinDescent)
        assertEquals(0x80, rewrite.after.os2FsSelection)
        assertTrue(rewrite.after.useTypoMetrics)

        val out = target.readBytes()
        assertEquals(sourceBytes.size, out.size)
        assertTrue(VerticalMetricsRewriter.verifyChecksums(out))
        assertTrue(VerticalMetricsRewriter.verifyChecksums(target))
        val parsed = SfntParser.parseFile(target)
        assertEquals(rewrite.after, parsed.faces.single().verticalMetrics)
        assertEquals(0xB1B0AFBAu.toLong(), SyntheticFontBuilder.tableChecksum(out, 0, out.size))

        // Directory checksums match the modified table contents (head with checkSumAdjustment zeroed).
        val headOffset = findOffset(out, "head")
        assertEquals(
            SyntheticFontBuilder.tableChecksum(out, headOffset, tableBytes(out, "head").size, headOffset + 8),
            tableChecksumFromDirectory(out, "head"),
        )
        for (tag in listOf("hhea", "OS/2", "cmap", "name", "glyf")) {
            val bytes = tableBytes(out, tag)
            assertEquals(
                SyntheticFontBuilder.tableChecksum(out, findOffset(out, tag), bytes.size),
                tableChecksumFromDirectory(out, tag),
            )
            if (tag !in setOf("hhea", "OS/2")) {
                assertArrayEquals(tableBytes(sourceBytes, tag), bytes)
            }
        }
        val headAdj = readU32(out, headOffset + 8)
        assertNotEquals(0L, headAdj)
    }

    @Test
    fun verifyPatchedChecksumsIgnoresUnrelatedTablesAndDetectsPatchedTableCorruption() {
        val sourceBytes = metricsTtf(extraTables = mapOf("DSIG" to byteArrayOf(1, 2, 3, 4)))
        val brokenUnrelated = sourceBytes.copyOf()
        writeU32(brokenUnrelated, findDirectoryPos(brokenUnrelated, "name") + 4, 0xDEADBEEFL)
        assertFalse(VerticalMetricsRewriter.verifyChecksums(brokenUnrelated))
        assertFalse(VerticalMetricsRewriter.verifyPatchedChecksums(brokenUnrelated))

        val result = VerticalMetricsRewriter.rewriteBytes(brokenUnrelated, 4.3f)
        assertFalse(VerticalMetricsRewriter.verifyChecksums(result.bytes))
        assertTrue(VerticalMetricsRewriter.verifyPatchedChecksums(result.bytes))
        // The unrelated table's directory checksum is preserved untouched.
        assertEquals(0xDEADBEEFL, tableChecksumFromDirectory(result.bytes, "name"))

        for (tag in listOf("head", "hhea", "OS/2")) {
            val corrupted = result.bytes.copyOf()
            writeU32(corrupted, findDirectoryPos(corrupted, tag) + 4, 0x12345678L)
            assertFalse("corrupted $tag", VerticalMetricsRewriter.verifyPatchedChecksums(corrupted))
            assertFalse("corrupted $tag", VerticalMetricsRewriter.verifyChecksums(corrupted))
        }
        val badFileAdjustment = result.bytes.copyOf()
        writeU32(badFileAdjustment, findOffset(badFileAdjustment, "head") + 8, 0L)
        assertFalse(VerticalMetricsRewriter.verifyPatchedChecksums(badFileAdjustment))
    }

    @Test
    fun preservesVariableTablesAndHintingBytesForVariableTtf() {
        val axes = listOf(AxisEntry("wght", 100f, 400f, 900f, nameId = 256))
        val variableTables = mapOf(
            "gvar" to byteArrayOf(9, 8, 7, 6, 5, 4, 3, 2),
            "glyf" to byteArrayOf(17, 34, 51, 68),
            "fpgm" to byteArrayOf(0xB0.toByte(), 1, 0),
            "prep" to byteArrayOf(0xB0.toByte(), 2),
            "cvt " to byteArrayOf(0x00, 0x01, 0x00, 0x02),
        )
        val sourceBytes = metricsTtf(axes = axes, extraTables = variableTables)
        val source = tempFolder.newFile("variable.ttf").apply { writeBytes(sourceBytes) }
        val target = File(tempFolder.root, "calibrated-variable.ttf")

        val rewrite = VerticalMetricsRewriter.rewrite(source, target, -2.0f)

        assertEquals(-20, rewrite.deltaUpm)
        assertEquals(820, rewrite.after.hheaAscender)
        assertEquals(-180, rewrite.after.hheaDescender)
        assertEquals(780, rewrite.after.os2TypoAscender)
        assertEquals(-220, rewrite.after.os2TypoDescender)
        assertEquals(920, rewrite.after.os2WinAscent)
        assertEquals(280, rewrite.after.os2WinDescent)
        val out = target.readBytes()
        assertTrue(VerticalMetricsRewriter.verifyChecksums(out))
        for (tag in listOf("fvar", "gvar", "glyf", "fpgm", "prep", "cvt ", "cmap", "name")) {
            assertArrayEquals("table $tag changed", tableBytes(sourceBytes, tag), tableBytes(out, tag))
        }
        val parsed = SfntParser.parseFile(target)
        assertTrue(parsed.faces.single().isVariable)
        assertEquals(SfntParser.parseBytes(sourceBytes).faces.single().axes, parsed.faces.single().axes)
    }

    @Test
    fun saturatesWinMetricsIntoUint16Range() {
        val low = metricsTtf(winAscent = 10, winDescent = 10)
        val lowResult = VerticalMetricsRewriter.rewriteBytes(low, 4.3f)
        assertEquals(0, lowResult.after.os2WinAscent)
        assertEquals(53, lowResult.after.os2WinDescent)
        assertTrue(VerticalMetricsRewriter.verifyChecksums(lowResult.bytes))

        val high = metricsTtf(winAscent = 65530, winDescent = 10)
        val highResult = VerticalMetricsRewriter.rewriteBytes(high, -4.3f)
        assertEquals(65535, highResult.after.os2WinAscent)
        assertEquals(0, highResult.after.os2WinDescent)
        assertTrue(VerticalMetricsRewriter.verifyChecksums(highResult.bytes))
    }

    @Test
    fun acceptsAppleTrueTypeMagicAndShortOs2Versions() {
        val apple = metricsTtf(sfntVersionHex = "74727565")
        val result = VerticalMetricsRewriter.rewriteBytes(apple, 1.0f)
        assertEquals(10, result.deltaUpm)
        assertEquals(790, result.after.hheaAscender)
        assertTrue(VerticalMetricsRewriter.verifyChecksums(result.bytes))

        val short74 = metricsTtf(os2TruncateTo = 74)
        val shortResult = VerticalMetricsRewriter.rewriteBytes(short74, 1.0f)
        assertEquals(750, shortResult.after.os2TypoAscender)
        assertEquals(null, shortResult.after.os2WinAscent)
        assertTrue(VerticalMetricsRewriter.verifyChecksums(shortResult.bytes))

        val short64 = metricsTtf(os2TruncateTo = 64)
        val short64Result = VerticalMetricsRewriter.rewriteBytes(short64, 1.0f)
        assertEquals(null, short64Result.after.os2TypoAscender)
        assertTrue(VerticalMetricsRewriter.verifyChecksums(short64Result.bytes))
    }

    @Test
    fun rejectsOtfTtcZeroOffsetsAndMissingRequiredTables() {
        val target = File(tempFolder.root, "out.ttf")
        val valid = metricsTtf()

        val otf = tempFolder.newFile("font.otf").apply { writeBytes(metricsTtf(sfntVersionHex = "4f54544f")) }
        assertThrows<VerticalMetricsRewriteException> {
            VerticalMetricsRewriter.rewrite(otf, target, 4.3f)
        }

        val ttc = tempFolder.newFile("font.ttc").apply {
            writeBytes(SyntheticFontBuilder.buildTtc(valid, valid))
        }
        assertThrows<VerticalMetricsRewriteException> {
            VerticalMetricsRewriter.rewrite(ttc, target, 4.3f)
        }

        val zeroOffset = valid.copyOf()
        val hheaDirPos = findDirectoryPos(zeroOffset, "hhea")
        writeU32(zeroOffset, hheaDirPos + 8, 0L)
        assertThrows<VerticalMetricsRewriteException> {
            VerticalMetricsRewriter.rewriteBytes(zeroOffset, 4.3f)
        }

        val noHead = SyntheticFontBuilder.buildSingle(
            weightClass = null,
            fsSelection = null,
            extraTables = mapOf("hhea" to SyntheticFontBuilder.hheaTable(800, -200)),
        )
        assertThrows<VerticalMetricsRewriteException> {
            VerticalMetricsRewriter.rewriteBytes(noHead, 4.3f)
        }

        val noHhea = SyntheticFontBuilder.buildSingle(
            weightClass = null,
            fsSelection = null,
            extraTables = mapOf("head" to SyntheticFontBuilder.headTable(1000)),
        )
        assertThrows<VerticalMetricsRewriteException> {
            VerticalMetricsRewriter.rewriteBytes(noHhea, 4.3f)
        }
        assertFalse(target.exists())
    }

    @Test
    fun rejectsInvalidShiftZeroDeltaInt16OverflowAndInvertedLineBox() {
        val valid = metricsTtf()
        for (shift in listOf(0f, 15.1f, -15.1f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertThrows<IllegalArgumentException> {
                VerticalMetricsRewriter.rewriteBytes(valid, shift)
            }
        }
        assertThrows<VerticalMetricsRewriteException> {
            VerticalMetricsRewriter.rewriteBytes(metricsTtf(unitsPerEm = 1000), 0.001f)
        }
        assertThrows<VerticalMetricsRewriteException> {
            VerticalMetricsRewriter.rewriteBytes(metricsTtf(hheaAscender = 32760), -15f)
        }
        assertThrows<VerticalMetricsRewriteException> {
            VerticalMetricsRewriter.rewriteBytes(metricsTtf(hheaDescender = -32700), 15f)
        }
        assertThrows<VerticalMetricsRewriteException> {
            VerticalMetricsRewriter.rewriteBytes(metricsTtf(typoAscender = 32760), -15f)
        }
        assertThrows<VerticalMetricsRewriteException> {
            VerticalMetricsRewriter.rewriteBytes(metricsTtf(hheaAscender = -500, hheaDescender = -400), 15f)
        }

        val source = tempFolder.newFile("same.ttf").apply { writeBytes(valid) }
        assertThrows<IllegalArgumentException> {
            VerticalMetricsRewriter.rewrite(source, source, 4.3f)
        }
    }

    private fun findOffset(data: ByteArray, tag: String): Int {
        val pos = findDirectoryPos(data, tag)
        return (((data[pos + 8].toLong() and 0xFF) shl 24) or
            ((data[pos + 9].toLong() and 0xFF) shl 16) or
            ((data[pos + 10].toLong() and 0xFF) shl 8) or
            (data[pos + 11].toLong() and 0xFF)).toInt()
    }

    private fun findDirectoryPos(data: ByteArray, tag: String): Int {
        val numTables = ((data[4].toInt() and 0xFF) shl 8) or (data[5].toInt() and 0xFF)
        for (i in 0 until numTables) {
            val pos = 12 + 16 * i
            if (String(data, pos, 4, Charsets.ISO_8859_1) == tag) return pos
        }
        throw AssertionError("table not found: $tag")
    }

    private fun readU32(data: ByteArray, pos: Int): Long =
        ((data[pos].toLong() and 0xFF) shl 24) or ((data[pos + 1].toLong() and 0xFF) shl 16) or
            ((data[pos + 2].toLong() and 0xFF) shl 8) or (data[pos + 3].toLong() and 0xFF)

    private fun writeU32(data: ByteArray, pos: Int, value: Long) {
        data[pos] = ((value ushr 24) and 0xFF).toByte()
        data[pos + 1] = ((value ushr 16) and 0xFF).toByte()
        data[pos + 2] = ((value ushr 8) and 0xFF).toByte()
        data[pos + 3] = (value and 0xFF).toByte()
    }
}
