package com.hyper.fonts.ui

import com.hyper.fonts.sfnt.VariableAxis
import java.util.Locale
import kotlin.math.abs

/** Pure, unit-testable helpers for the font preview UI. */
object PreviewMath {
    private const val EPSILON = 0.5f

    /** Put `wght` first for display while preserving the relative order of all other axes. */
    fun orderAxesForDisplay(axes: List<VariableAxis>): List<VariableAxis> {
        val weight = axes.filter { it.tag == "wght" }
        val others = axes.filterNot { it.tag == "wght" }
        return weight + others
    }

    /** Clamp every axis to [minValue, maxValue], falling back to defaultValue for absent or NaN values. */
    fun clampAxisValues(axes: List<VariableAxis>, current: Map<String, Float>): Map<String, Float> =
        axes.associate { axis ->
            val fallback = axis.defaultValue.coerceIn(axis.minValue, axis.maxValue)
            val raw = current[axis.tag] ?: fallback
            val bounded = if (raw.isNaN()) fallback else raw.coerceIn(axis.minValue, axis.maxValue)
            axis.tag to bounded
        }

    /** Pick 3..5 representative weight steps inside the axis range, always including min, default and max. */
    fun sampleWeightSteps(wghtAxis: VariableAxis): List<Float> {
        val min = wghtAxis.minValue
        val max = wghtAxis.maxValue
        if (min > max) return emptyList()
        val result = mutableListOf<Float>()
        fun add(value: Float) {
            if (result.none { abs(it - value) <= EPSILON }) result.add(value)
        }
        add(min)
        add(wghtAxis.defaultValue.coerceIn(min, max))
        add(max)
        for (candidate in listOf(400f, 600f, 700f)) {
            if (result.size >= 5) break
            if (candidate in min..max) add(candidate)
        }
        return result.sorted()
    }

    /** Format a byte count as B / KB / MB using one decimal place for larger units. */
    fun formatFileSize(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        if (safe < 1024L) return "$safe B"
        val kb = safe / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
        return String.format(Locale.US, "%.1f MB", kb / 1024.0)
    }
}
