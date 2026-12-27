package com.hyper.fonts.instancer

import com.hyper.fonts.scheme.StaticInstantiateCommandBuilder
import com.hyper.fonts.scheme.WeightMappingEngine
import com.hyper.fonts.sfnt.FontContainerType
import com.hyper.fonts.sfnt.VariableAxis
import kotlin.math.abs

/** Validates requested axis coordinates and builds safe suggested display names for static instances. */
object StaticInstanceNaming {
    private const val WGHT_TAG = "wght"
    private const val DEFAULT_VALUE_TOLERANCE = 0.001f
    private val EXTENSION = Regex("(?i)\\.(ttf|otf|ttc)$")

    fun resolvePinnedCoordinates(
        axes: List<VariableAxis>,
        requested: Map<String, Float>,
    ): Result<Map<String, Float>> {
        if (axes.isEmpty()) {
            return Result.failure(IllegalArgumentException("源字面不含可变轴，无法静态化"))
        }
        val byTag = axes.associateBy { it.tag }
        for ((tag, value) in requested) {
            val axis = byTag[tag]
                ?: return Result.failure(IllegalArgumentException("请求的可变轴 $tag 不存在于源字体中"))
            if (!value.isFinite()) {
                return Result.failure(IllegalArgumentException("可变轴 $tag 的坐标必须是有限数值：$value"))
            }
            if (value !in axis.minValue..axis.maxValue) {
                return Result.failure(
                    IllegalArgumentException(
                        "可变轴 $tag 的坐标 $value 超出范围 [${axis.minValue}, ${axis.maxValue}]",
                    ),
                )
            }
        }
        val pinned = LinkedHashMap<String, Float>(axes.size)
        axes.firstOrNull { it.tag == WGHT_TAG }?.let { wght ->
            pinned[wght.tag] = requested[wght.tag] ?: wght.defaultValue
        }
        for (axis in axes) {
            if (axis.tag == WGHT_TAG) continue
            pinned[axis.tag] = requested[axis.tag] ?: axis.defaultValue
        }
        return Result.success(pinned)
    }

    /** Formats pinned coordinates as an axis summary, e.g. `wght = 450 · opsz = 24`. */
    fun formatPinnedAxesSummary(pinnedCoordinates: Map<String, Float>): String =
        pinnedCoordinates.entries.joinToString(" · ") { (tag, value) ->
            "$tag = ${WeightMappingEngine.formatStyleValue(value)}"
        }

    fun suggestDisplayName(
        originalDisplayName: String?,
        axes: List<VariableAxis>,
        pinnedCoordinates: Map<String, Float>,
        faceIndex: Int,
        faceCount: Int,
        outputContainer: FontContainerType,
    ): String {
        val stem = StaticInstantiateCommandBuilder.sanitizeFileName(originalDisplayName)
            .replace(EXTENSION, "")
            .trim()
            .let { if (it.isEmpty() || it == "." || it == "..") "font" else it }
        val parts = StringBuilder(stem)
        if (faceCount > 1) {
            parts.append("-f").append(faceIndex)
        }
        val hasWghtAxis = axes.any { it.tag == WGHT_TAG }
        if (hasWghtAxis) {
            pinnedCoordinates[WGHT_TAG]?.let { value ->
                parts.append("-wght").append(WeightMappingEngine.formatStyleValue(value))
            }
        }
        for (axis in axes) {
            if (axis.tag == WGHT_TAG) continue
            val value = pinnedCoordinates[axis.tag] ?: continue
            if (hasWghtAxis && abs(value - axis.defaultValue) <= DEFAULT_VALUE_TOLERANCE) continue
            parts.append('-').append(axis.tag).append(WeightMappingEngine.formatStyleValue(value))
        }
        val extension = when (outputContainer) {
            FontContainerType.TTF -> ".ttf"
            FontContainerType.OTF -> ".otf"
            FontContainerType.TTC -> ".ttc"
        }
        return parts.toString() + extension
    }
}
