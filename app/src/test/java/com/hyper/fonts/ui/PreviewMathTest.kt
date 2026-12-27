package com.hyper.fonts.ui

import com.hyper.fonts.sfnt.VariableAxis
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewMathTest {
    private fun axis(
        tag: String,
        min: Float,
        default: Float,
        max: Float,
    ): VariableAxis = VariableAxis(
        tag = tag,
        minValue = min,
        defaultValue = default,
        maxValue = max,
        flags = 0,
        axisNameId = 0,
        displayName = null,
    )

    @Test
    fun orderAxesForDisplayPutsWghtFirstAndPreservesOthers() {
        val axes = listOf(axis("wdth", 75f, 100f, 125f), axis("opsz", 8f, 14f, 36f), axis("wght", 100f, 400f, 900f))
        assertEquals(listOf("wght", "wdth", "opsz"), PreviewMath.orderAxesForDisplay(axes).map { it.tag })
    }

    @Test
    fun orderAxesForDisplayHandlesNoWghtAndEmpty() {
        val axes = listOf(axis("wdth", 75f, 100f, 125f), axis("slnt", -10f, 0f, 0f))
        assertEquals(listOf("wdth", "slnt"), PreviewMath.orderAxesForDisplay(axes).map { it.tag })
        assertTrue(PreviewMath.orderAxesForDisplay(emptyList()).isEmpty())
    }

    @Test
    fun clampAxisValuesClampsOutOfRangeAndFillsMissingAndNaN() {
        val axes = listOf(axis("wght", 100f, 400f, 900f), axis("wdth", 75f, 100f, 125f), axis("opsz", 8f, 14f, 36f))
        val clamped = PreviewMath.clampAxisValues(
            axes,
            mapOf("wght" to 20f, "wdth" to 200f, "opsz" to Float.NaN, "unknown" to 999f),
        )
        assertEquals(100f, clamped["wght"])
        assertEquals(125f, clamped["wdth"])
        assertEquals(14f, clamped["opsz"])
        assertEquals(3, clamped.size)
    }

    @Test
    fun clampAxisValuesReturnsEmptyForNoAxes() {
        assertTrue(PreviewMath.clampAxisValues(emptyList(), mapOf("wght" to 400f)).isEmpty())
    }

    @Test
    fun sampleWeightStepsIncludesMinDefaultMaxAndRepresentativeSteps() {
        val steps = PreviewMath.sampleWeightSteps(axis("wght", 100f, 400f, 900f))
        assertEquals(listOf(100f, 400f, 600f, 700f, 900f), steps)
        assertEquals(steps.sorted(), steps)
        assertTrue(steps.size in 3..5)
    }

    @Test
    fun sampleWeightStepsDeduplicatesAndHandlesNarrowOrInvalidRanges() {
        val default500 = PreviewMath.sampleWeightSteps(axis("wght", 100f, 500f, 900f))
        assertEquals(listOf(100f, 400f, 500f, 600f, 900f), default500)
        assertEquals(listOf(400f), PreviewMath.sampleWeightSteps(axis("wght", 400f, 400f, 400f)))
        assertEquals(listOf(300f, 400f, 500f), PreviewMath.sampleWeightSteps(axis("wght", 300f, 400f, 500f)))
        assertTrue(PreviewMath.sampleWeightSteps(axis("wght", 900f, 400f, 100f)).isEmpty())
    }

    @Test
    fun formatFileSizeHandlesBKBAndMB() {
        assertEquals("0 B", PreviewMath.formatFileSize(0L))
        assertEquals("0 B", PreviewMath.formatFileSize(-1L))
        assertEquals("512 B", PreviewMath.formatFileSize(512L))
        assertEquals("1023 B", PreviewMath.formatFileSize(1023L))
        assertEquals("1.0 KB", PreviewMath.formatFileSize(1024L))
        assertEquals("1.5 KB", PreviewMath.formatFileSize(1536L))
        assertEquals("1.0 MB", PreviewMath.formatFileSize(1024L * 1024L))
        assertEquals("5.5 MB", PreviewMath.formatFileSize(5L * 1024L * 1024L + 512L * 1024L))
    }

    @Test
    fun resolveLibraryFontBadgeRejectsMissingInvalidAndMismatchedDigests() {
        val sha = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        val other = "ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff"
        assertNull(resolveLibraryFontBadge(sha, null, "scheme-1"))
        assertNull(resolveLibraryFontBadge(sha, "", "scheme-1"))
        assertNull(resolveLibraryFontBadge(sha, sha.drop(1), null))
        assertNull(resolveLibraryFontBadge(sha, sha + "0", "none"))
        assertNull(resolveLibraryFontBadge(sha, "g" + sha.drop(1), null))
        assertNull(resolveLibraryFontBadge(sha, other, "scheme-1"))
        assertNull(resolveLibraryFontBadge(sha, sha, ""))
    }

    @Test
    fun resolveLibraryFontBadgeDistinguishesActiveSchemeSystemFontAndNonRootMatch() {
        val sha = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        assertEquals(
            LibraryFontBadge.ACTIVE_SCHEME,
            resolveLibraryFontBadge(sha.uppercase(), sha, "scheme-20261227T120000Z"),
        )
        assertEquals(
            LibraryFontBadge.ACTIVE_SCHEME,
            resolveLibraryFontBadge(sha, sha.uppercase(), "scheme-20261227T120000Z"),
        )
        assertEquals(
            LibraryFontBadge.SYSTEM_CURRENT_FONT,
            resolveLibraryFontBadge(sha.uppercase(), sha, "none"),
        )
        assertEquals(
            LibraryFontBadge.CURRENT_DEVICE_FONT,
            resolveLibraryFontBadge(sha.uppercase(), sha, null),
        )
        assertEquals("当前生效方案", LibraryFontBadge.ACTIVE_SCHEME.label())
        assertEquals("系统当前字体", LibraryFontBadge.SYSTEM_CURRENT_FONT.label())
        assertEquals("当前设备字体", LibraryFontBadge.CURRENT_DEVICE_FONT.label())
    }
}
