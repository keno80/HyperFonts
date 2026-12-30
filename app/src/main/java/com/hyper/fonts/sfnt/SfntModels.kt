package com.hyper.fonts.sfnt

import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

enum class FontContainerType { TTF, OTF, TTC }

data class VariableAxis(
    val tag: String,
    val minValue: Float,
    val defaultValue: Float,
    val maxValue: Float,
    val flags: Int,
    val axisNameId: Int,
    val displayName: String?,
)

data class NamedInstance(
    val subfamilyNameId: Int,
    val displayName: String?,
    val coordinates: Map<String, Float>,
)

/** Inclusive Unicode code point interval; merged with adjacent/overlapping ranges. */
data class UnicodeRange(val start: Int, val end: Int) {
    init {
        require(start <= end) { "invalid unicode range: $start..$end" }
    }
}

data class CmapCoverage(
    val formats: List<Int> = emptyList(),
    val ranges: List<UnicodeRange> = emptyList(),
) {
    val primaryFormat: Int? get() = formats.maxOrNull()
    val codepointCount: Long get() = ranges.sumOf { (it.end.toLong() - it.start.toLong()) + 1L }

    fun supports(codePoint: Int): Boolean {
        var low = 0
        var high = ranges.lastIndex
        while (low <= high) {
            val mid = (low + high) ushr 1
            val range = ranges[mid]
            when {
                codePoint < range.start -> high = mid - 1
                codePoint > range.end -> low = mid + 1
                else -> return true
            }
        }
        return false
    }

    fun countIn(low: Int, high: Int): Long {
        if (low > high || ranges.isEmpty()) return 0L
        var lo = 0
        var hi = ranges.lastIndex
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (ranges[mid].end < low) lo = mid + 1 else hi = mid - 1
        }
        var total = 0L
        for (i in lo..ranges.lastIndex) {
            val range = ranges[i]
            if (range.start > high) break
            total += min(range.end.toLong(), high.toLong()) - maxOf(range.start.toLong(), low.toLong()) + 1L
        }
        return total
    }
}

data class BlockCoverage(
    val key: String,
    val label: String,
    val supported: Long,
    val total: Long,
) {
    val ratio: Double get() = if (total > 0) supported.toDouble() / total.toDouble() else 0.0
}

/** Coverage of [SfntCoverageSpec.SAMPLE_TEXT]: unique code points only. */
data class SampleCoverage(
    val sampleText: String,
    val totalUnique: Int,
    val supportedCount: Int,
    val missingCodePoints: List<Int>,
) {
    val coverageRatio: Double get() = if (totalUnique > 0) supportedCount.toDouble() / totalUnique.toDouble() else 1.0
}

/** Vertical metrics parsed from `head`, `hhea`, `OS/2` and sampled `glyf` outlines. */
data class VerticalMetrics(
    val unitsPerEm: Int,
    val hheaAscender: Int? = null,
    val hheaDescender: Int? = null,
    val hheaLineGap: Int? = null,
    val os2TypoAscender: Int? = null,
    val os2TypoDescender: Int? = null,
    val os2TypoLineGap: Int? = null,
    val os2WinAscent: Int? = null,
    val os2WinDescent: Int? = null,
    val os2FsSelection: Int? = null,
    val cjkGlyphCenterUpm: Float? = null,
    val digitGlyphCenterUpm: Float? = null,
) {
    val useTypoMetrics: Boolean get() = os2FsSelection != null && (os2FsSelection and (1 shl 7)) != 0

    val hheaLineHeight: Int?
        get() = if (hheaAscender != null && hheaDescender != null) {
            hheaAscender - hheaDescender
        } else {
            null
        }

    /** Line box midpoint relative to the baseline, expressed in em (negative means below baseline). */
    val lineBoxCenterRatio: Float?
        get() = if (unitsPerEm > 0 && hheaAscender != null && hheaDescender != null) {
            (hheaAscender.toFloat() + hheaDescender.toFloat()) / 2f / unitsPerEm.toFloat()
        } else {
            null
        }

    val typoLineBoxCenterRatio: Float?
        get() = if (unitsPerEm > 0 && os2TypoAscender != null && os2TypoDescender != null) {
            (os2TypoAscender.toFloat() + os2TypoDescender.toFloat()) / 2f / unitsPerEm.toFloat()
        } else {
            null
        }

    /** Positive means the glyph outline sits below the hhea line box center (needs positive upward shift). */
    val cjkOffsetPercent: Float?
        get() = offsetPercentOf(cjkGlyphCenterUpm)

    val digitOffsetPercent: Float?
        get() = offsetPercentOf(digitGlyphCenterUpm)

    /** Calibration percent derived from real glyph centers; calibrated against stock MiSansVF digits. */
    val recommendedShiftEmPercent: Float?
        get() {
            val cjk = cjkOffsetPercent
            val digit = digitOffsetPercent
            val raw = when {
                cjk != null && digit != null -> (cjk + (digit - 1.0f)) / 2f
                cjk != null -> cjk
                digit != null -> digit - 1.0f
                else -> return null
            }
            return ((raw * 10f).roundToInt() / 10f).coerceIn(-15.0f, 15.0f)
        }

    val isNearlyCentered: Boolean
        get() = recommendedShiftEmPercent?.let { abs(it) <= 0.8f } ?: false

    private fun offsetPercentOf(glyphCenterUpm: Float?): Float? =
        if (unitsPerEm > 0 && hheaAscender != null && hheaDescender != null && glyphCenterUpm != null) {
            ((hheaAscender.toFloat() + hheaDescender.toFloat()) / 2f - glyphCenterUpm) /
                unitsPerEm.toFloat() * 100f
        } else {
            null
        }
}

enum class DeployabilityStatus { READY, PREVIEW_ONLY, INVALID }

data class DeployabilityAssessment(
    val status: DeployabilityStatus,
    val previewable: Boolean,
    val deployable: Boolean,
    val reasons: List<String>,
)

data class FontFaceInfo(
    val index: Int,
    val sfntVersion: String,
    val familyName: String? = null,
    val chineseFamilyName: String? = null,
    val subfamilyName: String? = null,
    val fullName: String? = null,
    val postScriptName: String? = null,
    val versionString: String? = null,
    val weightClass: Int? = null,
    val isItalic: Boolean = false,
    val isBold: Boolean = false,
    val axes: List<VariableAxis> = emptyList(),
    val namedInstances: List<NamedInstance> = emptyList(),
    val cmap: CmapCoverage = CmapCoverage(),
    val blockCoverages: List<BlockCoverage> = emptyList(),
    val sampleCoverage: SampleCoverage = SampleCoverage(SfntCoverageSpec.SAMPLE_TEXT, 0, 0, emptyList()),
    val tableTags: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
    val verticalMetrics: VerticalMetrics? = null,
) {
    val isVariable: Boolean get() = axes.isNotEmpty()
}

data class ParsedFontFile(
    val containerType: FontContainerType,
    val fileSizeBytes: Long,
    val sha256: String,
    val faces: List<FontFaceInfo>,
    val deployability: DeployabilityAssessment,
)

data class CoverageBlockSpec(
    val key: String,
    val label: String,
    val firstCodePoint: Int,
    val lastCodePoint: Int,
)

/** Coverage blocks and mixed-script sample aligned with `probe/sfnt_inspector.py`. */
object SfntCoverageSpec {
    const val SAMPLE_TEXT = "今天 09:41，电量 85% · HyperFonts 你好，世界！￥128.00 𠮷 😊"

    val COVERAGE_BLOCKS: List<CoverageBlockSpec> = listOf(
        CoverageBlockSpec("basic_latin", "基础拉丁 (U+0021-007E)", 0x0021, 0x007E),
        CoverageBlockSpec("digits", "数字 (U+0030-0039)", 0x0030, 0x0039),
        CoverageBlockSpec("common_cjk_punctuation", "常用中文标点 (U+3000-303F, U+FF00-FFEF)", 0x3000, 0x303F),
        CoverageBlockSpec("fullwidth_forms", "全角字符 (U+FF00-FFEF)", 0xFF00, 0xFFEF),
        CoverageBlockSpec("cjk_unified_ideographs_bmp", "CJK 统一表意文字 BMP (U+4E00-9FFF)", 0x4E00, 0x9FFF),
        CoverageBlockSpec("cjk_extension_b", "CJK 扩展 B (U+20000-2A6DF)", 0x20000, 0x2A6DF),
        CoverageBlockSpec("symbols", "符号 (U+2000-206F, U+20A0-27BF)", 0x2000, 0x27BF),
        CoverageBlockSpec("emoji", "Emoji 及补充平面图形 (U+1F000-1FAFF)", 0x1F000, 0x1FAFF),
    )
}
