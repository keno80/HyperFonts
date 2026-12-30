package com.hyper.fonts.sfnt

import java.io.File
import java.nio.charset.Charset
import java.security.MessageDigest
import kotlin.math.max

/**
 * Pure-Kotlin read-only SFNT / TTF / OTF / TTC metadata, variable-axis and cmap parser.
 * No Android Framework classes are used; large files are read table-by-table via [FontBinarySource].
 */
object SfntParser {
    private const val CHUNK_SIZE = 64 * 1024
    private const val MAX_TABLES = 512
    private const val MAX_TTC_FACES = 128
    private const val MAX_NAME_RECORDS = 16_384
    private const val MAX_CMAP_SUBTABLES = 256
    private const val MAX_CMAP_SEGMENTS = 16_384
    private const val MAX_CMAP_GROUPS = 262_144
    private const val MAX_FVAR_AXES = 64
    private const val MAX_FVAR_INSTANCES = 4_096
    private const val MAX_TABLE_BYTES = 64L * 1024L * 1024L

    private const val CJK_CENTER_SAMPLE = "正在使用立即应用默认字体中英混排"
    private const val DIGIT_CENTER_SAMPLE = "0123456789"
    private const val GLYF_HEADER_BYTES = 10

    private val WIN_LANG_SCORE = mapOf(
        0x0409 to 0, 0x0809 to 1, 0x0804 to 2,
        0x0404 to 3, 0x0C04 to 4, 0x1004 to 5,
    )
    private val MAC_LANG_SCORE = mapOf(0 to 0, 33 to 2, 19 to 3)
    private val MAC_CODECS = mapOf(
        0 to "x-MacRoman", 1 to "Shift_JIS", 2 to "Big5",
        3 to "EUC-KR", 25 to "GB2312",
    )

    private data class TableEntry(val tag: String, val offset: Long, val length: Int)
    private data class NameRecord(
        val platformId: Int,
        val encodingId: Int,
        val languageId: Int,
        val nameId: Int,
        val text: String,
    )

    fun hasValidSfntMagic(header4: ByteArray): Boolean {
        if (header4.size < 4) return false
        val hex = header4.copyOfRange(0, 4).toHex()
        return hex == "00010000" || hex == "4f54544f" || hex == "74727565" || hex == "74746366"
    }

    fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(CHUNK_SIZE)
        file.inputStream().use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().toHex()
    }

    fun parseFile(file: File): ParsedFontFile {
        require(file.isFile) { "font file does not exist: ${file.path}" }
        val sha256 = computeSha256(file)
        return RandomAccessFileSource(file).use { parse(it, sha256) }
    }

    fun parseBytes(bytes: ByteArray): ParsedFontFile {
        val sha256 = MessageDigest.getInstance("SHA-256").digest(bytes).toHex()
        return parse(ByteArraySource(bytes), sha256)
    }

    fun parse(source: FontBinarySource, sha256: String): ParsedFontFile {
        if (source.size < 12L) throw SfntParseException("truncated SFNT header: size=${source.size}")
        val header = source.readBytes(0L, 4)
        val magic = header.toHex()
        val isTtc = magic == "74746366"
        val containerType = when {
            isTtc -> FontContainerType.TTC
            magic == "00010000" || magic == "74727565" -> FontContainerType.TTF
            magic == "4f54544f" -> FontContainerType.OTF
            else -> throw SfntParseException("unsupported SFNT magic: $magic")
        }

        val faces = mutableListOf<FontFaceInfo>()
        if (isTtc) {
            val ttcHeader = TableReader(source.readBytes(0L, 12))
            val numFonts = ttcHeader.u32(8)
            if (numFonts > MAX_TTC_FACES) {
                throw SfntParseException("TTC face count exceeds limit: $numFonts")
            }
            val offsetsEnd = 12L + 4L * numFonts
            if (offsetsEnd > source.size) {
                throw SfntParseException("truncated TTC offset table: need=$offsetsEnd, size=${source.size}")
            }
            val offsetTable = TableReader(source.readBytes(12L, (4L * numFonts).toInt()))
            for (index in 0 until numFonts.toInt()) {
                val faceOffset = offsetTable.u32(4 * index)
                if (faceOffset < 0L || faceOffset + 12L > source.size) {
                    throw SfntParseException("TTC face $index offset out of bounds: $faceOffset")
                }
                faces.add(parseFace(source, faceOffset, index))
            }
        } else {
            faces.add(parseFace(source, 0L, 0))
        }

        return ParsedFontFile(
            containerType = containerType,
            fileSizeBytes = source.size,
            sha256 = sha256,
            faces = faces,
            deployability = assess(containerType, faces),
        )
    }

    private fun parseFace(source: FontBinarySource, faceOffset: Long, index: Int): FontFaceInfo {
        val sfntHeader = TableReader(source.readBytes(faceOffset, 12))
        val sfntVersion = sfntHeader.raw(0, 4).toHex()
        val numTables = sfntHeader.u16(4)
        if (numTables == 0) throw SfntParseException("truncated SFNT: no table directory at face $index")
        if (numTables > MAX_TABLES) throw SfntParseException("table count exceeds limit: $numTables")
        val dirEnd = faceOffset + 12L + 16L * numTables
        if (dirEnd > source.size) {
            throw SfntParseException("truncated table directory at face $index: need=$dirEnd, size=${source.size}")
        }
        val directory = TableReader(source.readBytes(faceOffset + 12L, 16 * numTables))
        val tables = LinkedHashMap<String, TableEntry>(numTables)
        for (i in 0 until numTables) {
            val pos = 16 * i
            val tag = directory.raw(pos, 4).toString(Charsets.ISO_8859_1)
            val offset = directory.u32(pos + 8)
            val length = directory.u32(pos + 12)
            if (length > MAX_TABLE_BYTES || offset > source.size || length > source.size - offset) {
                throw SfntParseException("out of bounds table '$tag': offset=$offset, length=$length, size=${source.size}")
            }
            tables[tag] = TableEntry(tag, offset, length.toInt())
        }

        val warnings = mutableListOf<String>()
        val names = mutableMapOf<Int, String>()
        val chineseNames = mutableMapOf<Int, String>()
        tables["name"]?.let { entry ->
            try {
                val records = parseNameTable(readTable(source, entry))
                selectNames(records).let { (preferred, chinese) ->
                    names.putAll(preferred)
                    chineseNames.putAll(chinese)
                }
            } catch (e: SfntParseException) {
                warnings.add("name 表解析失败: ${e.message}")
            }
        }

        var unitsPerEm: Int? = null
        tables["head"]?.let { entry ->
            try {
                val head = TableReader(readTable(source, entry))
                if (head.size >= 20) {
                    val upm = head.u16(18)
                    if (upm > 0) unitsPerEm = upm
                } else {
                    warnings.add("head 表长度不足 20 字节，无法解析 unitsPerEm")
                }
            } catch (e: SfntParseException) {
                warnings.add("head 表解析失败: ${e.message}")
            }
        }
        if (tables["head"] == null) warnings.add("head 表缺失，无法解析 unitsPerEm")

        var hheaAscender: Int? = null
        var hheaDescender: Int? = null
        var hheaLineGap: Int? = null
        tables["hhea"]?.let { entry ->
            try {
                val hhea = TableReader(readTable(source, entry))
                if (hhea.size >= 10) {
                    hheaAscender = hhea.s16(4).toInt()
                    hheaDescender = hhea.s16(6).toInt()
                    hheaLineGap = hhea.s16(8).toInt()
                } else {
                    warnings.add("hhea 表长度不足 10 字节，跳过垂直度量解析")
                }
            } catch (e: SfntParseException) {
                warnings.add("hhea 表解析失败: ${e.message}")
            }
        }

        var weightClass: Int? = null
        var isItalic = false
        var isBold = false
        var os2FsSelection: Int? = null
        var os2TypoAscender: Int? = null
        var os2TypoDescender: Int? = null
        var os2TypoLineGap: Int? = null
        var os2WinAscent: Int? = null
        var os2WinDescent: Int? = null
        tables["OS/2"]?.let { entry ->
            try {
                val os2 = TableReader(readTable(source, entry))
                if (os2.size >= 8) weightClass = os2.u16(4)
                if (os2.size >= 64) {
                    val fsSelection = os2.u16(62)
                    os2FsSelection = fsSelection
                    isBold = fsSelection and (1 shl 5) != 0
                    isItalic = fsSelection and 1 != 0
                }
                if (os2.size >= 74) {
                    os2TypoAscender = os2.s16(68).toInt()
                    os2TypoDescender = os2.s16(70).toInt()
                    os2TypoLineGap = os2.s16(72).toInt()
                }
                if (os2.size >= 78) {
                    os2WinAscent = os2.u16(74)
                    os2WinDescent = os2.u16(76)
                }
            } catch (e: SfntParseException) {
                warnings.add("OS/2 表解析失败: ${e.message}")
            }
        }

        var cmapBytes: ByteArray? = null
        tables["cmap"]?.let { entry ->
            try {
                cmapBytes = readTable(source, entry)
            } catch (e: SfntParseException) {
                warnings.add("cmap 表解析失败: ${e.message}")
            }
        }
        val cmap = try {
            cmapBytes?.let { parseCmapTable(it) } ?: CmapCoverage()
        } catch (e: SfntParseException) {
            warnings.add("cmap 表解析失败: ${e.message}")
            CmapCoverage()
        }
        if (cmap.ranges.isEmpty()) warnings.add("缺少有效的 cmap 字符映射")

        val glyphCenters = if (unitsPerEm != null &&
            (sfntVersion == "00010000" || sfntVersion == "74727565")
        ) {
            sampleGlyphCenters(source, tables, cmapBytes)
        } else {
            null
        }

        val verticalMetrics = unitsPerEm?.let { upm ->
            if (hheaAscender != null || os2TypoAscender != null || os2WinAscent != null || os2FsSelection != null) {
                VerticalMetrics(
                    unitsPerEm = upm,
                    hheaAscender = hheaAscender,
                    hheaDescender = hheaDescender,
                    hheaLineGap = hheaLineGap,
                    os2TypoAscender = os2TypoAscender,
                    os2TypoDescender = os2TypoDescender,
                    os2TypoLineGap = os2TypoLineGap,
                    os2WinAscent = os2WinAscent,
                    os2WinDescent = os2WinDescent,
                    os2FsSelection = os2FsSelection,
                    cjkGlyphCenterUpm = glyphCenters?.first,
                    digitGlyphCenterUpm = glyphCenters?.second,
                )
            } else {
                null
            }
        }

        var axes = emptyList<VariableAxis>()
        var instances = emptyList<NamedInstance>()
        tables["fvar"]?.let { entry ->
            try {
                val parsed = parseFvarTable(readTable(source, entry), names)
                axes = parsed.first
                instances = parsed.second
            } catch (e: SfntParseException) {
                warnings.add("fvar 表解析失败: ${e.message}")
            }
        }

        return FontFaceInfo(
            index = index,
            sfntVersion = sfntVersion,
            familyName = names[16] ?: names[1],
            chineseFamilyName = chineseNames[16] ?: chineseNames[1],
            subfamilyName = names[17] ?: names[2],
            fullName = names[4],
            postScriptName = names[6],
            versionString = names[5],
            weightClass = weightClass,
            isItalic = isItalic,
            isBold = isBold,
            axes = axes,
            namedInstances = instances,
            cmap = cmap,
            blockCoverages = analyseBlocks(cmap),
            sampleCoverage = analyseSample(cmap),
            tableTags = tables.keys.toList(),
            warnings = warnings,
            verticalMetrics = verticalMetrics,
        )
    }

    private fun readTable(source: FontBinarySource, entry: TableEntry): ByteArray =
        if (entry.length == 0) ByteArray(0) else source.readBytes(entry.offset, entry.length)

    /**
     * Reads real `glyf` bbox centers with minimal I/O: only the 10-byte glyph header of each
     * sampled code point is fetched from [source] via [loca]; the whole `glyf` table is never loaded.
     */
    private fun sampleGlyphCenters(
        source: FontBinarySource,
        tables: Map<String, TableEntry>,
        cmapData: ByteArray?,
    ): Pair<Float?, Float?>? {
        val head = tables["head"] ?: return null
        val loca = tables["loca"] ?: return null
        val glyf = tables["glyf"] ?: return null
        val cmap = cmapData ?: return null
        if (head.length < 52) return null
        val subtable = selectUnicodeCmapSubtable(cmap) ?: return null
        return try {
            val indexToLocFormat = u16At(source.readBytes(head.offset + 50L, 2), 0)
            if (indexToLocFormat != 0 && indexToLocFormat != 1) return null
            val locaData = readTable(source, loca)
            val offsetSize = if (indexToLocFormat == 0) 2 else 4
            val entryCount = locaData.size / offsetSize
            if (entryCount < 2) return null

            fun glyphHeaderOffset(glyphId: Int): Long? {
                val next = glyphId + 1
                if (glyphId <= 0 || next >= entryCount) return null
                val start: Long
                val end: Long
                if (indexToLocFormat == 0) {
                    val p = glyphId * 2
                    start = u16At(locaData, p).toLong() * 2L
                    end = u16At(locaData, p + 2).toLong() * 2L
                } else {
                    val p = glyphId * 4
                    start = u32At(locaData, p)
                    end = u32At(locaData, p + 4)
                }
                if (end < start || end - start < GLYF_HEADER_BYTES || end > glyf.length.toLong()) return null
                return glyf.offset + start
            }

            fun averageCenter(text: String): Float? {
                var sum = 0f
                var count = 0
                text.codePoints().forEach { cp ->
                    val glyphId = lookupGlyphId(cmap, subtable, cp) ?: return@forEach
                    val glyphOffset = glyphHeaderOffset(glyphId) ?: return@forEach
                    val header = source.readBytes(glyphOffset, GLYF_HEADER_BYTES)
                    val numberOfContours = u16At(header, 0)
                    val yMin = u16At(header, 4).toShort().toInt()
                    val yMax = u16At(header, 8).toShort().toInt()
                    if (numberOfContours != 0 && yMax > yMin) {
                        sum += (yMin + yMax) / 2f
                        count++
                    }
                }
                return if (count > 0) sum / count.toFloat() else null
            }
            averageCenter(CJK_CENTER_SAMPLE) to averageCenter(DIGIT_CENTER_SAMPLE)
        } catch (_: Exception) {
            null
        }
    }

    /** Prefers the same Unicode subtable family used by [parseCmapTable] (Format 12 over Format 4). */
    private fun selectUnicodeCmapSubtable(data: ByteArray): Pair<Int, Int>? {
        val reader = TableReader(data)
        val numTables = reader.u16(2)
        if (numTables > MAX_CMAP_SUBTABLES) return null
        var bestScore = -1
        var bestFormat = -1
        var bestOffset = -1
        for (i in 0 until numTables) {
            val pos = 4 + 8 * i
            val platformId = reader.u16(pos)
            val encodingId = reader.u16(pos + 2)
            val subOffsetLong = reader.u32(pos + 4)
            if (subOffsetLong + 2L > reader.size || subOffsetLong > Int.MAX_VALUE) continue
            val subOffset = subOffsetLong.toInt()
            val format = try {
                reader.u16(subOffset)
            } catch (_: SfntParseException) {
                continue
            }
            if (format != 4 && format != 12) continue
            val unicode = when (platformId) {
                3 -> encodingId == 1 || encodingId == 10
                0 -> true
                else -> false
            }
            if (!unicode) continue
            val score = (if (platformId == 3) 100 else 50) +
                (if (encodingId == 10) 20 else if (encodingId == 1) 10 else 0) + format
            if (score > bestScore) {
                bestScore = score
                bestFormat = format
                bestOffset = subOffset
            }
        }
        return if (bestFormat > 0) bestFormat to bestOffset else null
    }

    private fun lookupGlyphId(cmapData: ByteArray, subtable: Pair<Int, Int>, codePoint: Int): Int? {
        val reader = TableReader(cmapData)
        val (format, offset) = subtable
        return try {
            when (format) {
                4 -> glyphIdFromFormat4(reader, offset, codePoint)
                12 -> glyphIdFromFormat12(reader, offset, codePoint)
                else -> null
            }
        } catch (_: SfntParseException) {
            null
        }
    }

    private fun glyphIdFromFormat4(reader: TableReader, offset: Int, codePoint: Int): Int? {
        if (codePoint > 0xFFFF) return null
        val segCountX2 = reader.u16(offset + 6)
        if (segCountX2 == 0 || segCountX2 % 2 != 0 || segCountX2 / 2 > MAX_CMAP_SEGMENTS) return null
        val segCount = segCountX2 / 2
        val endCodesPos = offset + 14
        val startCodesPos = endCodesPos + 2 * segCount + 2
        val idDeltasPos = startCodesPos + 2 * segCount
        val idRangeOffsetsPos = idDeltasPos + 2 * segCount
        var low = 0
        var high = segCount - 1
        while (low <= high) {
            val mid = (low + high) ushr 1
            val end = reader.u16(endCodesPos + 2 * mid)
            if (codePoint > end) {
                low = mid + 1
            } else {
                val start = reader.u16(startCodesPos + 2 * mid)
                if (codePoint < start) {
                    high = mid - 1
                } else {
                    val delta = reader.s16(idDeltasPos + 2 * mid).toInt()
                    val roPos = idRangeOffsetsPos + 2 * mid
                    val ro = reader.u16(roPos)
                    val raw = if (ro == 0) {
                        (codePoint + delta) and 0xFFFF
                    } else {
                        val gid = reader.u16(roPos + ro + 2 * (codePoint - start))
                        if (gid == 0) 0 else (gid + delta) and 0xFFFF
                    }
                    return if (raw == 0) null else raw
                }
            }
        }
        return null
    }

    private fun glyphIdFromFormat12(reader: TableReader, offset: Int, codePoint: Int): Int? {
        val numGroups = reader.u32(offset + 12)
        if (numGroups > MAX_CMAP_GROUPS) return null
        var low = 0L
        var high = numGroups - 1L
        while (low <= high) {
            val mid = (low + high) ushr 1
            val pos = offset + 16 + 12 * mid.toInt()
            val start = reader.u32(pos)
            val end = reader.u32(pos + 4)
            when {
                codePoint < start -> high = mid - 1
                codePoint > end -> low = mid + 1
                else -> {
                    val glyphId = reader.u32(pos + 8) + (codePoint - start)
                    return if (glyphId > 0 && glyphId <= Int.MAX_VALUE) glyphId.toInt() else null
                }
            }
        }
        return null
    }

    private fun u16At(data: ByteArray, offset: Int): Int =
        ((data[offset].toInt() and 0xFF) shl 8) or (data[offset + 1].toInt() and 0xFF)

    private fun u32At(data: ByteArray, offset: Int): Long =
        ((data[offset].toLong() and 0xFF) shl 24) or ((data[offset + 1].toLong() and 0xFF) shl 16) or
            ((data[offset + 2].toLong() and 0xFF) shl 8) or (data[offset + 3].toLong() and 0xFF)

    private fun parseNameTable(data: ByteArray): List<NameRecord> {
        val reader = TableReader(data)
        val format = reader.u16(0)
        val count = reader.u16(2)
        val stringOffset = reader.u16(4)
        if (format != 0 && format != 1) throw SfntParseException("unsupported name table format: $format")
        if (count > MAX_NAME_RECORDS) throw SfntParseException("name record count exceeds limit: $count")
        val records = mutableListOf<NameRecord>()
        for (i in 0 until count) {
            val pos = 6 + 12 * i
            val platformId = reader.u16(pos)
            val encodingId = reader.u16(pos + 2)
            val languageId = reader.u16(pos + 4)
            val nameId = reader.u16(pos + 6)
            val length = reader.u16(pos + 8)
            val offset = reader.u16(pos + 10)
            val raw = reader.raw(stringOffset + offset, length)
            records.add(
                NameRecord(
                    platformId, encodingId, languageId, nameId,
                    decodeNameString(platformId, encodingId, raw),
                ),
            )
        }
        return records
    }

    private fun decodeNameString(platformId: Int, encodingId: Int, raw: ByteArray): String {
        if (platformId == 3 || platformId == 0) {
            return String(raw, Charsets.UTF_16BE)
        }
        if (platformId == 1) {
            val charsetName = MAC_CODECS[encodingId] ?: "x-MacRoman"
            return try {
                String(raw, Charset.forName(charsetName))
            } catch (_: Exception) {
                String(raw, Charsets.ISO_8859_1)
            }
        }
        return if (raw.size % 2 == 0) String(raw, Charsets.UTF_16BE) else String(raw, Charsets.ISO_8859_1)
    }

    private data class NameRank(val language: Int, val platform: Int, val encoding: Int) : Comparable<NameRank> {
        override fun compareTo(other: NameRank): Int =
            compareValuesBy(this, other, { it.language }, { it.platform }, { it.encoding })
    }

    private fun selectNames(records: List<NameRecord>): Pair<Map<Int, String>, Map<Int, String>> {
        val preferred = HashMap<Int, NameRank>()
        val chinese = HashMap<Int, NameRank>()
        val preferredText = HashMap<Int, String>()
        val chineseText = HashMap<Int, String>()
        for (record in records) {
            val rank = NameRank(
                languageScore(record.platformId, record.languageId),
                platformScore(record.platformId),
                record.encodingId,
            )
            val existing = preferred[record.nameId]
            if (existing == null || rank < existing) {
                preferred[record.nameId] = rank
                preferredText[record.nameId] = record.text
            }
            if (isChineseLanguage(record.platformId, record.languageId)) {
                val existingZh = chinese[record.nameId]
                if (existingZh == null || rank < existingZh) {
                    chinese[record.nameId] = rank
                    chineseText[record.nameId] = record.text
                }
            }
        }
        return preferredText to chineseText
    }

    private fun languageScore(platformId: Int, languageId: Int): Int = when (platformId) {
        3 -> WIN_LANG_SCORE[languageId] ?: 100
        1 -> MAC_LANG_SCORE[languageId] ?: 100
        else -> 100
    }

    private fun platformScore(platformId: Int): Int = when (platformId) {
        3 -> 0
        0 -> 1
        1 -> 2
        else -> 3
    }

    private fun isChineseLanguage(platformId: Int, languageId: Int): Boolean = when (platformId) {
        3 -> (languageId and 0x03FF) == 0x0004 || languageId == 0x0804
        1 -> languageId == 19 || languageId == 33
        else -> false
    }

    private fun parseFvarTable(data: ByteArray, names: Map<Int, String>): Pair<List<VariableAxis>, List<NamedInstance>> {
        val reader = TableReader(data)
        val axesOffset = reader.u16(4)
        val axisCount = reader.u16(8)
        val axisSize = reader.u16(10)
        val instanceCount = reader.u16(12)
        val instanceSize = reader.u16(14)
        if (axisCount > MAX_FVAR_AXES || instanceCount > MAX_FVAR_INSTANCES) {
            throw SfntParseException("fvar counts exceed limits: axes=$axisCount, instances=$instanceCount")
        }
        val axes = mutableListOf<VariableAxis>()
        for (i in 0 until axisCount) {
            val pos = axesOffset + i * axisSize
            val tag = reader.raw(pos, 4).toString(Charsets.ISO_8859_1)
            val flags = reader.u16(pos + 16)
            val nameId = reader.u16(pos + 18)
            axes.add(
                VariableAxis(
                    tag = tag,
                    minValue = reader.fixed(pos + 4),
                    defaultValue = reader.fixed(pos + 8),
                    maxValue = reader.fixed(pos + 12),
                    flags = flags,
                    axisNameId = nameId,
                    displayName = names[nameId],
                ),
            )
        }
        val instances = mutableListOf<NamedInstance>()
        val instanceBase = axesOffset + axisCount * axisSize
        for (i in 0 until instanceCount) {
            val pos = instanceBase + i * instanceSize
            val subfamilyNameId = reader.u16(pos)
            val coordinates = LinkedHashMap<String, Float>(axes.size)
            for (axisIndex in axes.indices) {
                coordinates[axes[axisIndex].tag] = reader.fixed(pos + 4 + 4 * axisIndex)
            }
            val postScriptNameId = if (instanceSize >= 4 + 4 * axes.size + 2) {
                reader.u16(pos + 4 + 4 * axes.size)
            } else {
                null
            }
            instances.add(
                NamedInstance(
                    subfamilyNameId = subfamilyNameId,
                    displayName = names[subfamilyNameId] ?: postScriptNameId?.let { names[it] },
                    coordinates = coordinates,
                ),
            )
        }
        return axes to instances
    }

    private fun parseCmapTable(data: ByteArray): CmapCoverage {
        val reader = TableReader(data)
        val numTables = reader.u16(2)
        if (numTables > MAX_CMAP_SUBTABLES) {
            throw SfntParseException("cmap subtable count exceeds limit: $numTables")
        }
        val ranges = mutableListOf<UnicodeRange>()
        val formats = mutableSetOf<Int>()
        for (i in 0 until numTables) {
            val pos = 4 + 8 * i
            val subOffsetLong = reader.u32(pos + 4)
            if (subOffsetLong + 2L > reader.size) continue
            val subOffset = subOffsetLong.toInt()
            val format = try {
                reader.u16(subOffset)
            } catch (_: SfntParseException) {
                continue
            }
            try {
                when (format) {
                    4 -> ranges.addAll(parseCmapFormat4(reader, subOffset))
                    12 -> ranges.addAll(parseCmapFormat12(reader, subOffset))
                    else -> continue
                }
                formats.add(format)
            } catch (_: SfntParseException) {
                // Ignore a single broken subtable; other encodings may still be valid.
            }
        }
        return CmapCoverage(formats = formats.sorted(), ranges = mergeRanges(ranges))
    }

    private fun parseCmapFormat4(reader: TableReader, offset: Int): List<UnicodeRange> {
        if (reader.u16(offset) != 4) throw SfntParseException("expected cmap format 4")
        val segCountX2 = reader.u16(offset + 6)
        if (segCountX2 == 0 || segCountX2 % 2 != 0 || segCountX2 / 2 > MAX_CMAP_SEGMENTS) {
            throw SfntParseException("invalid cmap format 4 segment count: $segCountX2")
        }
        val segCount = segCountX2 / 2
        val endCodesPos = offset + 14
        val startCodesPos = endCodesPos + 2 * segCount + 2
        val idDeltasPos = startCodesPos + 2 * segCount
        val idRangeOffsetsPos = idDeltasPos + 2 * segCount
        val ranges = mutableListOf<UnicodeRange>()
        for (i in 0 until segCount) {
            try {
                val start = reader.u16(startCodesPos + 2 * i)
                val end = reader.u16(endCodesPos + 2 * i)
                if (start == 0xFFFF && end == 0xFFFF || start > end) continue
                val delta = reader.s16(idDeltasPos + 2 * i)
                val roPos = idRangeOffsetsPos + 2 * i
                val ro = reader.u16(roPos)
                var runStart: Int? = null
                var previous: Int? = null
                for (cp in start..end) {
                    val gid = if (ro == 0) {
                        (cp + delta) and 0xFFFF
                    } else {
                        val glyphPos = roPos + ro + 2 * (cp - start)
                        reader.u16(glyphPos)
                    }
                    if (gid == 0) {
                        if (runStart != null && previous != null) ranges.add(UnicodeRange(runStart, previous))
                        runStart = null
                        previous = null
                    } else {
                        if (runStart == null) runStart = cp
                        previous = cp
                    }
                }
                if (runStart != null && previous != null) ranges.add(UnicodeRange(runStart, previous))
            } catch (_: SfntParseException) {
                continue
            }
        }
        return ranges
    }

    private fun parseCmapFormat12(reader: TableReader, offset: Int): List<UnicodeRange> {
        if (reader.u16(offset) != 12) throw SfntParseException("expected cmap format 12")
        val numGroups = reader.u32(offset + 12)
        if (numGroups > MAX_CMAP_GROUPS) throw SfntParseException("cmap format 12 group count exceeds limit: $numGroups")
        val dataStart = offset.toLong() + 16L
        if (dataStart + 12L * numGroups > reader.size) throw SfntParseException("truncated cmap format 12 groups")
        val ranges = mutableListOf<UnicodeRange>()
        for (i in 0 until numGroups.toInt()) {
            val pos = offset + 16 + 12 * i
            val start = reader.u32(pos)
            val end = reader.u32(pos + 4)
            val startGlyph = reader.u32(pos + 8)
            if (start <= end && startGlyph != 0L) {
                ranges.add(UnicodeRange(start.toInt(), end.toInt()))
            }
        }
        return ranges
    }

    private fun mergeRanges(input: List<UnicodeRange>): List<UnicodeRange> {
        if (input.isEmpty()) return emptyList()
        val sorted = input.sortedWith(compareBy<UnicodeRange> { it.start }.thenBy { it.end })
        val merged = mutableListOf<UnicodeRange>()
        for (range in sorted) {
            val last = merged.lastOrNull()
            if (last != null && range.start.toLong() <= last.end.toLong() + 1L) {
                merged[merged.lastIndex] = UnicodeRange(last.start, max(last.end, range.end))
            } else {
                merged.add(range)
            }
        }
        return merged
    }

    private fun analyseBlocks(coverage: CmapCoverage): List<BlockCoverage> =
        SfntCoverageSpec.COVERAGE_BLOCKS.map { spec ->
            val total = spec.lastCodePoint.toLong() - spec.firstCodePoint.toLong() + 1L
            BlockCoverage(
                key = spec.key,
                label = spec.label,
                supported = coverage.countIn(spec.firstCodePoint, spec.lastCodePoint),
                total = total,
            )
        }

    private fun analyseSample(coverage: CmapCoverage): SampleCoverage {
        val unique = SfntCoverageSpec.SAMPLE_TEXT.codePoints().toArray().toSet()
        val missing = unique.filterNot { coverage.supports(it) }.sorted()
        return SampleCoverage(
            sampleText = SfntCoverageSpec.SAMPLE_TEXT,
            totalUnique = unique.size,
            supportedCount = unique.size - missing.size,
            missingCodePoints = missing,
        )
    }

    private fun assess(containerType: FontContainerType, faces: List<FontFaceInfo>): DeployabilityAssessment {
        val reasons = mutableListOf<String>()
        faces.flatMap { it.warnings }.filter { it.startsWith("缺少有效") }.let { reasons.addAll(it) }
        if (faces.isEmpty() || faces.all { it.cmap.ranges.isEmpty() }) {
            reasons.add("缺少有效 cmap 字符映射或无可解析字面，判定为 INVALID")
            return DeployabilityAssessment(DeployabilityStatus.INVALID, false, false, reasons)
        }
        return when (containerType) {
            FontContainerType.TTC -> DeployabilityAssessment(
                status = DeployabilityStatus.PREVIEW_ONLY,
                previewable = true,
                deployable = false,
                reasons = listOf(
                    "TTC 多字面容器不支持直接同名覆盖单个 /product/fonts/MiSansVF.ttf，仅可预览",
                ) + reasons,
            )
            FontContainerType.OTF -> DeployabilityAssessment(
                status = DeployabilityStatus.PREVIEW_ONLY,
                previewable = true,
                deployable = false,
                reasons = listOf(
                    "OTF/CFF 轮廓格式与 TrueType 轮廓的 /product/fonts/MiSansVF.ttf 不兼容，改名无法转换格式，需配置副本方案",
                ) + reasons,
            )
            FontContainerType.TTF -> {
                val cjkBmp = faces.mapNotNull { face ->
                    face.blockCoverages.firstOrNull { it.key == "cjk_unified_ideographs_bmp" }?.supported
                }.maxOrNull() ?: 0L
                if (cjkBmp < 1000L) {
                    reasons.add("CJK 统一表意文字 BMP (U+4E00-9FFF) 覆盖仅 $cjkBmp 个码位（<1000），中文显示可能缺字")
                }
                DeployabilityAssessment(DeployabilityStatus.READY, true, true, reasons)
            }
        }
    }

    private class TableReader(val data: ByteArray) {
        val size: Int = data.size

        fun u8(offset: Int): Int = raw(offset, 1)[0].toInt() and 0xFF
        fun u16(offset: Int): Int = (u8(offset) shl 8) or u8(offset + 1)
        fun s16(offset: Int): Short = u16(offset).toShort()
        fun u32(offset: Int): Long =
            (u8(offset).toLong() shl 24) or (u8(offset + 1).toLong() shl 16) or
                (u8(offset + 2).toLong() shl 8) or u8(offset + 3).toLong()

        fun fixed(offset: Int): Float = u32(offset).toInt().toFloat() / 65536.0f

        fun raw(offset: Int, length: Int): ByteArray {
            if (offset < 0 || length < 0 || offset.toLong() + length.toLong() > size.toLong()) {
                throw SfntParseException("out of bounds: offset=$offset, length=$length, size=$size")
            }
            return data.copyOfRange(offset, offset + length)
        }
    }

    private fun ByteArray.toHex(): String {
        val chars = "0123456789abcdef"
        val sb = StringBuilder(size * 2)
        for (byte in this) {
            val value = byte.toInt() and 0xFF
            sb.append(chars[value ushr 4]).append(chars[value and 0x0F])
        }
        return sb.toString()
    }
}
