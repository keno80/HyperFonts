package com.hyper.fonts.sfnt

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

internal data class NameEntry(
    val platformId: Int,
    val encodingId: Int,
    val languageId: Int,
    val nameId: Int,
    val text: String,
)

internal data class AxisEntry(
    val tag: String,
    val minValue: Float,
    val defaultValue: Float,
    val maxValue: Float,
    val flags: Int = 0,
    val nameId: Int,
)

internal data class InstanceEntry(
    val subfamilyNameId: Int,
    val coordinates: Map<String, Float>,
    val postScriptNameId: Int = 0xFFFF,
)

/** Builds minimal but spec-conformant SFNT/TTF/OTF/TTC binaries for pure-JVM parser tests. */
internal object SyntheticFontBuilder {
    fun defaultNames(): List<NameEntry> = listOf(
        NameEntry(3, 1, 0x0409, 1, "Synthetic Sans"),
        NameEntry(3, 1, 0x0409, 2, "Regular"),
        NameEntry(3, 1, 0x0409, 4, "Synthetic Sans Regular"),
        NameEntry(3, 1, 0x0409, 5, "Version 1.000"),
        NameEntry(3, 1, 0x0409, 6, "SyntheticSans-Regular"),
        NameEntry(3, 1, 0x0804, 1, "合成黑体"),
        NameEntry(3, 1, 0x0804, 2, "常规"),
    )

    fun buildSingle(
        sfntVersionHex: String = "00010000",
        names: List<NameEntry> = defaultNames(),
        weightClass: Int? = 400,
        fsSelection: Int? = 0x40,
        axes: List<AxisEntry> = emptyList(),
        instances: List<InstanceEntry> = emptyList(),
        cmapSubtables: List<Pair<Int, ByteArray>> = listOf(3 to cmapFormat4(listOf(0x0021 to 0x007E, 0x4E00 to 0x9FFF))),
        omitCmap: Boolean = false,
        extraTables: Map<String, ByteArray> = emptyMap(),
    ): ByteArray {
        val tables = LinkedHashMap<String, ByteArray>()
        if (names.isNotEmpty()) tables["name"] = nameTable(names)
        if (weightClass != null || fsSelection != null) {
            tables["OS/2"] = os2Table(weightClass ?: 400, fsSelection ?: 0x40)
        }
        if (axes.isNotEmpty()) tables["fvar"] = fvarTable(axes, instances)
        if (!omitCmap) tables["cmap"] = cmapTable(cmapSubtables)
        tables.putAll(extraTables)
        return assembleSfnt(sfntVersionHex, tables)
    }

    fun buildTtc(vararg faces: ByteArray): ByteArray {
        require(faces.isNotEmpty())
        val headerSize = 12 + 4 * faces.size
        val out = ByteArrayOutputStream()
        out.write("ttcf".toByteArray(Charsets.ISO_8859_1))
        out.writeU16(1)
        out.writeU16(0)
        out.writeU32(faces.size.toLong())
        val offsets = IntArray(faces.size)
        var cursor = headerSize
        val faceBlobs = mutableListOf<ByteArray>()
        for (i in faces.indices) {
            offsets[i] = cursor
            val patched = patchTableOffsets(faces[i], cursor.toLong())
            faceBlobs.add(patched)
            cursor += patched.size
            while (cursor % 4 != 0) {
                out.write(0)
                cursor++
            }
        }
        for (offset in offsets) out.writeU32(offset.toLong())
        for (blob in faceBlobs) out.write(blob)
        return out.toByteArray()
    }

    fun nameTable(records: List<NameEntry>): ByteArray = bytes {
        writeU16(0)
        writeU16(records.size)
        writeU16(6 + 12 * records.size)
        val strings = ByteArrayOutputStream()
        for (record in records) {
            val encoded = when {
                record.platformId == 3 || record.platformId == 0 -> record.text.toByteArray(Charsets.UTF_16BE)
                else -> record.text.toByteArray(Charsets.ISO_8859_1)
            }
            writeU16(record.platformId)
            writeU16(record.encodingId)
            writeU16(record.languageId)
            writeU16(record.nameId)
            writeU16(encoded.size)
            writeU16(strings.size())
            strings.write(encoded)
        }
        write(strings.toByteArray())
    }

    /** OS/2 version 4 layout: usWeightClass at 4, fsSelection at 62, typo at 68, win at 74. */
    fun os2Table(
        weightClass: Int,
        fsSelection: Int,
        widthClass: Int = 5,
        typoAscender: Int = 0,
        typoDescender: Int = 0,
        typoLineGap: Int = 0,
        winAscent: Int = 0,
        winDescent: Int = 0,
        truncateTo: Int = 96,
    ): ByteArray = bytes {
        writeU16(4)
        writeU16(0) // xAvgCharWidth; usWeightClass is at offset 4
        writeU16(weightClass)
        writeU16(widthClass)
        repeat(54) { write(0) } // positions 8..61
        writeU16(fsSelection)
        writeU16(0) // usFirstCharIndex at 64
        writeU16(0) // usLastCharIndex at 66
        writeU16(typoAscender and 0xFFFF) // sTypoAscender at 68
        writeU16(typoDescender and 0xFFFF) // sTypoDescender at 70
        writeU16(typoLineGap and 0xFFFF) // sTypoLineGap at 72
        writeU16(winAscent) // usWinAscent at 74
        writeU16(winDescent) // usWinDescent at 76
        repeat(18) { write(0) } // positions 78..95
    }.copyOfRange(0, truncateTo.coerceIn(0, 96))

    /** head table with valid unitsPerEm at offset 18 and checkSumAdjustment at offset 8. */
    fun headTable(
        unitsPerEm: Int,
        checkSumAdjustment: Long = 0,
        indexToLocFormat: Int = 0,
    ): ByteArray = bytes {
        writeU32(0x00010000L) // version
        writeU32(0x00010000L) // fontRevision
        writeU32(checkSumAdjustment)
        writeU32(0x5F0F3CF5L) // magicNumber
        writeU16(0) // flags
        writeU16(unitsPerEm)
        repeat(8 + 8) { write(0) } // created, modified
        repeat(8) { write(0) } // xMin, yMin, xMax, yMax
        writeU16(0) // macStyle
        writeU16(8) // lowestRecPPEM
        writeU16(2) // fontDirectionHint
        writeU16(indexToLocFormat)
        writeU16(0) // glyphDataFormat
    }

    /** Builds matching `loca` and `glyf` tables; each glyph is (numberOfContours, yMin, yMax) or null for empty. */
    fun locaAndGlyfTables(
        glyphs: List<Triple<Int, Int, Int>?>,
        longFormat: Boolean = false,
    ): Pair<ByteArray, ByteArray> {
        val glyfOut = ByteArrayOutputStream()
        val offsets = mutableListOf<Int>()
        for (glyph in glyphs) {
            offsets.add(glyfOut.size())
            if (glyph != null) {
                glyfOut.writeU16(glyph.first and 0xFFFF)
                glyfOut.writeU16(0) // xMin
                glyfOut.writeU16(glyph.second and 0xFFFF) // yMin
                glyfOut.writeU16(0) // xMax
                glyfOut.writeU16(glyph.third and 0xFFFF) // yMax
            }
        }
        offsets.add(glyfOut.size())
        val locaOut = ByteArrayOutputStream()
        for (offset in offsets) {
            if (longFormat) locaOut.writeU32(offset.toLong()) else locaOut.writeU16(offset / 2)
        }
        return locaOut.toByteArray() to glyfOut.toByteArray()
    }

    /** hhea table with ascender/descender/lineGap int16 fields at offsets 4/6/8. */
    fun hheaTable(ascender: Int, descender: Int, lineGap: Int = 0): ByteArray = bytes {
        writeU32(0x00010000L) // version
        writeU16(ascender and 0xFFFF)
        writeU16(descender and 0xFFFF)
        writeU16(lineGap and 0xFFFF)
        writeU16(0) // advanceWidthMax
        writeU16(0) // minLeftSideBearing
        writeU16(0) // minRightSideBearing
        writeU16(0) // xMaxExtent
        writeU16(1) // caretSlopeRise
        writeU16(0) // caretSlopeRun
        writeU16(0) // caretOffset
        repeat(8) { write(0) } // reserved
        writeU16(0) // metricDataFormat
        writeU16(0) // numberOfHMetrics
    }

    fun fvarTable(axes: List<AxisEntry>, instances: List<InstanceEntry>): ByteArray = bytes {
        val axesOffset = 16
        val axisSize = 20
        val instanceSize = 4 + 4 * axes.size + 2
        writeU16(1)
        writeU16(0)
        writeU16(axesOffset)
        writeU16(0)
        writeU16(axes.size)
        writeU16(axisSize)
        writeU16(instances.size)
        writeU16(instanceSize)
        for (axis in axes) {
            write(axis.tag.take(4).padEnd(4, ' ').toByteArray(Charsets.ISO_8859_1))
            writeFixed(axis.minValue)
            writeFixed(axis.defaultValue)
            writeFixed(axis.maxValue)
            writeU16(axis.flags)
            writeU16(axis.nameId)
        }
        for (instance in instances) {
            writeU16(instance.subfamilyNameId)
            writeU16(0) // instance flags; coordinates begin at +4 per OpenType fvar spec
            for (axis in axes) {
                writeFixed(instance.coordinates[axis.tag] ?: axis.defaultValue)
            }
            writeU16(instance.postScriptNameId)
        }
    }

    fun cmapFormat4(
        segments: List<Pair<Int, Int>>,
        idDeltas: List<Int>? = null,
    ): ByteArray = bytes {
        val all = segments + (0xFFFF to 0xFFFF)
        val segCount = all.size
        writeU16(4)
        writeU16(16 + 8 * segCount)
        writeU16(0)
        writeU16(2 * segCount)
        writeU16(0)
        writeU16(0)
        writeU16(0)
        for ((_, end) in all) writeU16(end)
        writeU16(0)
        for ((start, _) in all) writeU16(start)
        for (i in all.indices) {
            val delta = idDeltas?.getOrNull(i) ?: (1 - all[i].first)
            writeU16(delta and 0xFFFF)
        }
        repeat(segCount) { writeU16(0) }
    }

    fun cmapFormat12(groups: List<Triple<Int, Int, Int>>): ByteArray = bytes {
        writeU16(12)
        writeU16(0)
        writeU32(16L + 12L * groups.size)
        writeU32(0)
        writeU32(groups.size.toLong())
        for ((start, end, glyph) in groups) {
            writeU32(start.toLong())
            writeU32(end.toLong())
            writeU32(glyph.toLong())
        }
    }

    fun cmapTable(subtables: List<Pair<Int, ByteArray>>): ByteArray = bytes {
        writeU16(0)
        writeU16(subtables.size)
        var offset = 4 + 8 * subtables.size
        for ((format, data) in subtables) {
            val platformId = if (format == 12) 3 else 3
            val encodingId = if (format == 12) 10 else 1
            writeU16(platformId)
            writeU16(encodingId)
            writeU32(offset.toLong())
            offset += data.size
            while (offset % 4 != 0) offset++
        }
        for ((_, data) in subtables) {
            write(data)
            while (size() % 4 != 0) write(0)
        }
    }

    private fun assembleSfnt(sfntVersionHex: String, tables: Map<String, ByteArray>): ByteArray {
        val result = bytes {
            require(sfntVersionHex.length == 8)
            for (i in 0 until 4) {
                write(((sfntVersionHex.substring(i * 2, i * 2 + 2).toInt(16)) and 0xFF))
            }
            val sorted = tables.toSortedMap()
            writeU16(sorted.size)
            writeU16(0)
            writeU16(0)
            writeU16(0)
            var offset = 12 + 16 * sorted.size
            for ((tag, data) in sorted) {
                write(tag.take(4).padEnd(4, ' ').toByteArray(Charsets.ISO_8859_1))
                writeU32(0)
                writeU32(offset.toLong())
                writeU32(data.size.toLong())
                offset += data.size
                while (offset % 4 != 0) offset++
            }
            for ((_, data) in sorted) {
                write(data)
                while (size() % 4 != 0) write(0)
            }
        }
        val numTables = readU16(result, 4)
        var headAdjOffset = -1
        for (i in 0 until numTables) {
            val pos = 12 + 16 * i
            val tag = String(result, pos, 4, Charsets.ISO_8859_1)
            if (tag == "head") headAdjOffset = readU32(result, pos + 8).toInt() + 8
        }
        if (headAdjOffset >= 12) writeU32At(result, headAdjOffset, 0L)
        for (i in 0 until numTables) {
            val pos = 12 + 16 * i
            val tag = String(result, pos, 4, Charsets.ISO_8859_1)
            val tableOffset = readU32(result, pos + 8).toInt()
            val length = readU32(result, pos + 12).toInt()
            val zeroOffset = if (tag == "head") headAdjOffset else -1
            writeU32At(result, pos + 4, tableChecksum(result, tableOffset, length, zeroOffset))
        }
        if (headAdjOffset >= 12) {
            val adjustment = (0xB1B0AFBAu.toLong() - tableChecksum(result, 0, result.size)) and 0xFFFFFFFFL
            writeU32At(result, headAdjOffset, adjustment)
        }
        return result
    }

    internal fun tableChecksum(data: ByteArray, offset: Int, length: Int, zeroOffset: Int = -1): Long {
        var sum = 0L
        val end = offset + length
        var pos = offset
        while (pos < end) {
            for (i in pos until pos + 4) {
                val value = if (i >= end || (zeroOffset >= 0 && i in zeroOffset until zeroOffset + 4)) {
                    0
                } else {
                    data[i].toInt() and 0xFF
                }
                sum = (sum + (value.toLong() shl (24 - 8 * (i - pos)))) and 0xFFFFFFFFL
            }
            pos += 4
        }
        return sum
    }

    private fun readU16(data: ByteArray, pos: Int): Int =
        ((data[pos].toInt() and 0xFF) shl 8) or (data[pos + 1].toInt() and 0xFF)

    private fun patchTableOffsets(singleFace: ByteArray, delta: Long): ByteArray {
        val result = singleFace.copyOf()
        val numTables = ((result[4].toInt() and 0xFF) shl 8) or (result[5].toInt() and 0xFF)
        for (i in 0 until numTables) {
            val pos = 12 + 16 * i + 8
            val old = readU32(result, pos)
            writeU32At(result, pos, old + delta)
        }
        return result
    }

    private fun readU32(data: ByteArray, pos: Int): Long =
        ((data[pos].toLong() and 0xFF) shl 24) or ((data[pos + 1].toLong() and 0xFF) shl 16) or
            ((data[pos + 2].toLong() and 0xFF) shl 8) or (data[pos + 3].toLong() and 0xFF)

    private fun writeU32At(data: ByteArray, pos: Int, value: Long) {
        data[pos] = ((value ushr 24) and 0xFF).toByte()
        data[pos + 1] = ((value ushr 16) and 0xFF).toByte()
        data[pos + 2] = ((value ushr 8) and 0xFF).toByte()
        data[pos + 3] = (value and 0xFF).toByte()
    }

    private fun ByteArrayOutputStream.writeU16(value: Int) {
        write((value ushr 8) and 0xFF)
        write(value and 0xFF)
    }

    private fun ByteArrayOutputStream.writeU32(value: Long) {
        write(((value ushr 24) and 0xFF).toInt())
        write(((value ushr 16) and 0xFF).toInt())
        write(((value ushr 8) and 0xFF).toInt())
        write((value and 0xFF).toInt())
    }

    private fun ByteArrayOutputStream.writeFixed(value: Float) {
        writeU32((value * 65536.0f).toLong() and 0xFFFFFFFFL)
    }

    private inline fun bytes(block: ByteArrayOutputStream.() -> Unit): ByteArray =
        ByteArrayOutputStream().apply(block).toByteArray()
}
