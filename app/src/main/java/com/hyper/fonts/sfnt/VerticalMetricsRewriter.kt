package com.hyper.fonts.sfnt

import java.io.File
import java.io.IOException
import kotlin.math.roundToInt

/** Raised when the source font cannot be safely rewritten for vertical metric calibration. */
class VerticalMetricsRewriteException(message: String) : IOException(message)

data class VerticalMetricsRewrite(
    val deltaUpm: Int,
    val before: VerticalMetrics,
    val after: VerticalMetrics,
)

data class RewriteBytesResult(
    val bytes: ByteArray,
    val deltaUpm: Int,
    val before: VerticalMetrics,
    val after: VerticalMetrics,
)

fun interface MetricsRewriter {
    fun rewrite(source: File, target: File, shiftEmPercent: Float): VerticalMetricsRewrite
}

/**
 * Pure-Kotlin in-place patcher for `hhea` / `OS/2` vertical metrics of single-face TrueType fonts.
 * `glyf`, `gvar`, hinting and all other tables are copied byte-for-byte, so static and variable
 * TTFs are both supported without instantiation. The source file is never modified.
 */
object VerticalMetricsRewriter : MetricsRewriter {
    const val MIN_SHIFT_EM_PERCENT = -15.0f
    const val MAX_SHIFT_EM_PERCENT = 15.0f

    private const val HEAD_MIN_LENGTH = 20
    private const val HHEA_MIN_LENGTH = 10
    private const val HEAD_CHECKSUM_ADJUSTMENT_OFFSET = 8
    private const val HHEA_ASCENDER_OFFSET = 4
    private const val HHEA_DESCENDER_OFFSET = 6
    private const val OS2_TYPO_ASCENDER_OFFSET = 68
    private const val OS2_TYPO_DESCENDER_OFFSET = 70
    private const val OS2_WIN_ASCENT_OFFSET = 74
    private const val OS2_WIN_DESCENT_OFFSET = 76
    private val CHECKSUM_MAGIC = 0xB1B0AFBAu.toLong()
    private const val UINT16_MAX = 65535
    private val INT16_RANGE = Short.MIN_VALUE.toInt()..Short.MAX_VALUE.toInt()

    private data class DirEntry(val tag: String, val checksumOffset: Int, val offset: Long, val length: Int)

    override fun rewrite(source: File, target: File, shiftEmPercent: Float): VerticalMetricsRewrite {
        require(source.isFile && source.length() > 0L) { "源字体文件不存在或为空：${source.path}" }
        require(source.canonicalPath != target.canonicalPath) { "目标文件不得与源文件相同：${source.path}" }
        val result = rewriteBytes(source.readBytes(), shiftEmPercent)
        target.parentFile?.mkdirs()
        target.writeBytes(result.bytes)
        return VerticalMetricsRewrite(result.deltaUpm, result.before, result.after)
    }

    fun rewriteBytes(sourceBytes: ByteArray, shiftEmPercent: Float): RewriteBytesResult {
        validateShift(shiftEmPercent)
        val parsed = try {
            SfntParser.parseBytes(sourceBytes)
        } catch (e: SfntParseException) {
            throw VerticalMetricsRewriteException("源字体解析失败：${e.message}")
        }
        if (parsed.containerType != FontContainerType.TTF) {
            throw VerticalMetricsRewriteException(
                "仅支持单字面 TrueType (TTF) 字体，当前容器为 ${parsed.containerType.name}",
            )
        }
        if (parsed.faces.size != 1) {
            throw VerticalMetricsRewriteException("仅支持单字面 TTF，实际包含 ${parsed.faces.size} 个字面")
        }
        val before = parsed.faces.single().verticalMetrics
            ?: throw VerticalMetricsRewriteException("缺少有效的 head/hhea 垂直度量表")
        val oldHheaAsc = before.hheaAscender
            ?: throw VerticalMetricsRewriteException("缺少 hhea.ascender，无法校准")
        val oldHheaDesc = before.hheaDescender
            ?: throw VerticalMetricsRewriteException("缺少 hhea.descender，无法校准")

        val deltaUpm = (before.unitsPerEm.toFloat() * shiftEmPercent / 100f).roundToInt()
        if (deltaUpm == 0) {
            throw VerticalMetricsRewriteException("按 $shiftEmPercent% 计算的偏移量为 0 UPM，无法校准")
        }

        val newHheaAsc = requireInt16(oldHheaAsc - deltaUpm, "hhea.ascender")
        val newHheaDesc = requireInt16(oldHheaDesc - deltaUpm, "hhea.descender")
        if (newHheaAsc <= newHheaDesc) {
            throw VerticalMetricsRewriteException(
                "校准后 hhea.ascender ($newHheaAsc) 必须大于 hhea.descender ($newHheaDesc)",
            )
        }
        if (newHheaAsc.toLong() - newHheaDesc.toLong() != oldHheaAsc.toLong() - oldHheaDesc.toLong()) {
            throw VerticalMetricsRewriteException("校准后 hhea 行高发生溢出变化，已拒绝写入")
        }
        val newTypoAsc = before.os2TypoAscender?.let { requireInt16(it - deltaUpm, "OS/2.sTypoAscender") }
        val newTypoDesc = before.os2TypoDescender?.let { requireInt16(it - deltaUpm, "OS/2.sTypoDescender") }
        val newWinAsc = before.os2WinAscent?.let { (it - deltaUpm).coerceIn(0, UINT16_MAX) }
        val newWinDesc = before.os2WinDescent?.let { (it + deltaUpm).coerceIn(0, UINT16_MAX) }

        val directory = parseDirectory(sourceBytes)
        val dirEnd = 12L + 16L * directory.size
        val head = directory.lastOrNull { it.tag == "head" }
            ?: throw VerticalMetricsRewriteException("缺少 head 表")
        val hhea = directory.lastOrNull { it.tag == "hhea" }
            ?: throw VerticalMetricsRewriteException("缺少 hhea 表")
        val os2 = directory.lastOrNull { it.tag == "OS/2" }
        validateEntry(head, HEAD_MIN_LENGTH, dirEnd)
        validateEntry(hhea, HHEA_MIN_LENGTH, dirEnd)
        os2?.let { validateEntry(it, 0, dirEnd) }

        val output = sourceBytes.copyOf()
        val hheaOffset = hhea.offset.toInt()
        writeS16(output, hheaOffset + HHEA_ASCENDER_OFFSET, newHheaAsc)
        writeS16(output, hheaOffset + HHEA_DESCENDER_OFFSET, newHheaDesc)
        if (os2 != null) {
            val os2Offset = os2.offset.toInt()
            if (newTypoAsc != null) writeS16(output, os2Offset + OS2_TYPO_ASCENDER_OFFSET, newTypoAsc)
            if (newTypoDesc != null) writeS16(output, os2Offset + OS2_TYPO_DESCENDER_OFFSET, newTypoDesc)
            if (newWinAsc != null) writeU16(output, os2Offset + OS2_WIN_ASCENT_OFFSET, newWinAsc)
            if (newWinDesc != null) writeU16(output, os2Offset + OS2_WIN_DESCENT_OFFSET, newWinDesc)
            writeU32(output, os2.checksumOffset, tableChecksum(output, os2Offset, os2.length))
        }
        writeU32(output, hhea.checksumOffset, tableChecksum(output, hheaOffset, hhea.length))

        val headAdjOffset = head.offset.toInt() + HEAD_CHECKSUM_ADJUSTMENT_OFFSET
        writeU32(output, headAdjOffset, 0L)
        writeU32(output, head.checksumOffset, tableChecksum(output, head.offset.toInt(), head.length, headAdjOffset))
        val fileSum = fileChecksum(output)
        val adjustment = (CHECKSUM_MAGIC - fileSum) and 0xFFFFFFFFL
        writeU32(output, headAdjOffset, adjustment)
        check(fileChecksum(output) == CHECKSUM_MAGIC) { "checkSumAdjustment 自校验失败" }

        val after = before.copy(
            hheaAscender = newHheaAsc,
            hheaDescender = newHheaDesc,
            os2TypoAscender = newTypoAsc ?: before.os2TypoAscender,
            os2TypoDescender = newTypoDesc ?: before.os2TypoDescender,
            os2WinAscent = newWinAsc ?: before.os2WinAscent,
            os2WinDescent = newWinDesc ?: before.os2WinDescent,
        )
        return RewriteBytesResult(output, deltaUpm, before, after)
    }

    /** Verifies every table directory checksum and the whole-file `head.checkSumAdjustment`. */
    fun verifyChecksums(bytes: ByteArray): Boolean = try {
        val directory = parseDirectory(bytes)
        val head = directory.lastOrNull { it.tag == "head" } ?: return false
        if (head.length < HEAD_MIN_LENGTH) return false
        val headAdjOffset = head.offset.toInt() + HEAD_CHECKSUM_ADJUSTMENT_OFFSET
        directory.all { entry ->
            val expected = readU32(bytes, entry.checksumOffset)
            val zeroOffset = if (entry.tag == "head") headAdjOffset else -1
            expected == tableChecksum(bytes, entry.offset.toInt(), entry.length, zeroOffset)
        } && fileChecksum(bytes) == CHECKSUM_MAGIC
    } catch (_: Exception) {
        false
    }

    fun verifyChecksums(file: File): Boolean = verifyChecksums(file.readBytes())

    /**
     * Verifies only the table directory checksums of tables rewritten by calibration
     * (`head`, `hhea`, and `OS/2` when present) plus the whole-file `head.checkSumAdjustment`.
     * Third-party TTFs often carry non-conformant directory checksums in unrelated tables
     * (such as `name`, `DSIG` or `glyf`); validating those would reject valid fonts.
     */
    fun verifyPatchedChecksums(bytes: ByteArray): Boolean = try {
        val directory = parseDirectory(bytes)
        val head = directory.lastOrNull { it.tag == "head" } ?: return false
        val hhea = directory.lastOrNull { it.tag == "hhea" } ?: return false
        if (head.length < HEAD_MIN_LENGTH || hhea.length < HHEA_MIN_LENGTH) return false
        val headAdjOffset = head.offset.toInt() + HEAD_CHECKSUM_ADJUSTMENT_OFFSET
        val patchedTags = buildSet {
            add("head")
            add("hhea")
            if (directory.any { it.tag == "OS/2" }) add("OS/2")
        }
        directory.filter { it.tag in patchedTags }.all { entry ->
            val expected = readU32(bytes, entry.checksumOffset)
            val zeroOffset = if (entry.tag == "head") headAdjOffset else -1
            expected == tableChecksum(bytes, entry.offset.toInt(), entry.length, zeroOffset)
        } && fileChecksum(bytes) == CHECKSUM_MAGIC
    } catch (_: Exception) {
        false
    }

    fun verifyPatchedChecksums(file: File): Boolean = verifyPatchedChecksums(file.readBytes())

    private fun validateShift(shiftEmPercent: Float) {
        require(shiftEmPercent.isFinite()) { "校准比例必须是有限数值：$shiftEmPercent" }
        require(shiftEmPercent in MIN_SHIFT_EM_PERCENT..MAX_SHIFT_EM_PERCENT) {
            "校准比例超出范围 [$MIN_SHIFT_EM_PERCENT, $MAX_SHIFT_EM_PERCENT]：$shiftEmPercent"
        }
        require(shiftEmPercent != 0f) { "校准比例不能为 0" }
    }

    private fun requireInt16(value: Int, field: String): Int {
        if (value !in INT16_RANGE) {
            throw VerticalMetricsRewriteException("$field 调整后为 $value，超出 int16 范围 [-32768, 32767]")
        }
        return value
    }

    private fun parseDirectory(bytes: ByteArray): List<DirEntry> {
        if (bytes.size < 12L) throw VerticalMetricsRewriteException("SFNT 头部不完整")
        val numTables = readU16(bytes, 4)
        val dirEnd = 12L + 16L * numTables
        if (dirEnd > bytes.size) throw VerticalMetricsRewriteException("表目录超出文件末尾")
        val entries = mutableListOf<DirEntry>()
        for (i in 0 until numTables) {
            val pos = 12 + 16 * i
            val tag = String(bytes, pos, 4, Charsets.ISO_8859_1)
            val offset = readU32(bytes, pos + 8)
            val length = readU32(bytes, pos + 12)
            if (length > Int.MAX_VALUE || offset > bytes.size || length > bytes.size - offset) {
                throw VerticalMetricsRewriteException("表 '$tag' 的 offset/length 越界：offset=$offset, length=$length")
            }
            entries.add(DirEntry(tag, pos + 4, offset, length.toInt()))
        }
        return entries
    }

    private fun validateEntry(entry: DirEntry, minLength: Int, dirEnd: Long) {
        if (entry.offset == 0L || entry.offset < dirEnd) {
            throw VerticalMetricsRewriteException(
                "表 '${entry.tag}' 的 offset=${entry.offset} 落在 SFNT 头部或表目录内",
            )
        }
        if (entry.length < minLength) {
            throw VerticalMetricsRewriteException("表 '${entry.tag}' 长度不足 ${minLength} 字节：${entry.length}")
        }
    }

    /** Sums 4-byte big-endian unsigned words, padding the tail virtually with zeros. */
    private fun tableChecksum(data: ByteArray, offset: Int, length: Int, zeroOffset: Int = -1): Long {
        var sum = 0L
        val end = offset + length
        var pos = offset
        while (pos < end) {
            for (i in pos until pos + 4) {
                val byte = if (i >= end || (zeroOffset >= 0 && i in zeroOffset until zeroOffset + 4)) {
                    0
                } else {
                    data[i].toInt() and 0xFF
                }
                sum = (sum + (byte.toLong() shl (24 - 8 * (i - pos)))) and 0xFFFFFFFFL
            }
            pos += 4
        }
        return sum
    }

    private fun fileChecksum(data: ByteArray): Long = tableChecksum(data, 0, data.size)

    private fun readU16(data: ByteArray, pos: Int): Int =
        ((data[pos].toInt() and 0xFF) shl 8) or (data[pos + 1].toInt() and 0xFF)

    private fun writeU16(data: ByteArray, pos: Int, value: Int) {
        data[pos] = ((value ushr 8) and 0xFF).toByte()
        data[pos + 1] = (value and 0xFF).toByte()
    }

    private fun writeS16(data: ByteArray, pos: Int, value: Int) = writeU16(data, pos, value and 0xFFFF)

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
