package com.hyper.fonts.scheme

import com.hyper.fonts.sfnt.VariableAxis
import java.util.Locale
import kotlin.math.roundToInt

/** HyperOS 4 system weight slots and the empirically observed MiSans `wght` mapping. */
object HyperOsWeightSpec {
    val SYSTEM_WEIGHTS: List<Int> = listOf(100, 200, 300, 350, 400, 500, 600, 700, 800, 900, 950)
    val CORE_WEIGHTS: List<Int> = listOf(300, 400, 500, 600, 700, 800)

    val DEFAULT_MISANS_WGHT_MAP: Map<Int, Float> = linkedMapOf(
        100 to 150f,
        200 to 200f,
        300 to 250f,
        350 to 305f,
        400 to 330f,
        500 to 380f,
        600 to 450f,
        700 to 450f,
        800 to 520f,
        900 to 630f,
        950 to 700f,
    )
}

enum class WeightMappingMode { KEEP_SYSTEM_DEFAULT, SIMPLE, PRO }

data class WeightMappingConfig(
    val mode: WeightMappingMode = WeightMappingMode.KEEP_SYSTEM_DEFAULT,
    val simpleOffset: Float = 0f,
    val proOverrides: Map<Int, Float> = emptyMap(),
)

data class ResolvedWeightMapping(
    val entries: Map<Int, Float>,
    val requiresXmlOverlay: Boolean,
    val warnings: List<String> = emptyList(),
)

object WeightMappingEngine {
    private const val PIVOT_WEIGHT = 400

    /** Baseline `wght` values for a variable font's `wght` axis. */
    fun baselineForAxis(wghtAxis: VariableAxis): Map<Int, Float> {
        val min = wghtAxis.minValue
        val default = wghtAxis.defaultValue.coerceIn(min, wghtAxis.maxValue)
        val max = wghtAxis.maxValue
        if (min <= 150f && max >= 700f && min == 150f && max == 700f) {
            return HyperOsWeightSpec.DEFAULT_MISANS_WGHT_MAP
        }
        val result = linkedMapOf<Int, Float>()
        var previous = Float.NEGATIVE_INFINITY
        for (weight in HyperOsWeightSpec.SYSTEM_WEIGHTS) {
            val raw = if (weight <= PIVOT_WEIGHT) {
                val t = (weight - 100f) / (PIVOT_WEIGHT - 100f)
                min + t * (default - min)
            } else {
                val t = (weight - PIVOT_WEIGHT).toFloat() / (950f - PIVOT_WEIGHT)
                default + t * (max - default)
            }
            val rounded = raw.roundToInt().toFloat().coerceIn(min, max)
            val monotonic = maxOf(rounded, previous)
            result[weight] = monotonic
            previous = monotonic
        }
        return result
    }

    fun resolve(wghtAxis: VariableAxis?, config: WeightMappingConfig): Result<ResolvedWeightMapping> {
        if (wghtAxis == null) {
            return when (config.mode) {
                WeightMappingMode.KEEP_SYSTEM_DEFAULT ->
                    Result.success(ResolvedWeightMapping(emptyMap(), requiresXmlOverlay = false))
                WeightMappingMode.SIMPLE, WeightMappingMode.PRO ->
                    Result.failure(IllegalArgumentException("静态字体无 wght 可变轴，无法应用${config.mode}字重映射"))
            }
        }
        val min = wghtAxis.minValue
        val max = wghtAxis.maxValue
        if (!min.isFinite() || !max.isFinite() || !wghtAxis.defaultValue.isFinite() || min > max) {
            return Result.failure(IllegalArgumentException("字体 wght 轴范围无效：[$min, ${wghtAxis.defaultValue}, $max]"))
        }

        return when (config.mode) {
            WeightMappingMode.KEEP_SYSTEM_DEFAULT -> {
                val defaults = HyperOsWeightSpec.DEFAULT_MISANS_WGHT_MAP
                if (defaults.values.all { it in min..max }) {
                    Result.success(ResolvedWeightMapping(defaults, requiresXmlOverlay = false))
                } else {
                    val clamped = linkedMapOf<Int, Float>()
                    var previous = Float.NEGATIVE_INFINITY
                    for (weight in HyperOsWeightSpec.SYSTEM_WEIGHTS) {
                        val value = maxOf(defaults.getValue(weight).coerceIn(min, max), previous)
                        clamped[weight] = value
                        previous = value
                    }
                    Result.success(
                        ResolvedWeightMapping(
                            entries = clamped,
                            requiresXmlOverlay = true,
                            warnings = listOf(
                                "字体 wght 轴范围为 [${formatStyleValue(min)}, ${formatStyleValue(max)}]，" +
                                    "与 HyperOS 默认映射 [150, 700] 不一致；已裁剪超出范围的档位，" +
                                    "需要挂载字体 XML 配置副本以适配轴范围。",
                            ),
                        ),
                    )
                }
            }
            WeightMappingMode.SIMPLE -> {
                if (!config.simpleOffset.isFinite()) {
                    return Result.failure(IllegalArgumentException("简单模式的字重偏移量必须为有限数值：${config.simpleOffset}"))
                }
                val baseline = baselineForAxis(wghtAxis)
                val entries = linkedMapOf<Int, Float>()
                var previous = Float.NEGATIVE_INFINITY
                for (weight in HyperOsWeightSpec.SYSTEM_WEIGHTS) {
                    val shifted = (baseline.getValue(weight) + config.simpleOffset)
                        .roundToInt().toFloat().coerceIn(min, max)
                    val value = maxOf(shifted, previous)
                    entries[weight] = value
                    previous = value
                }
                Result.success(
                    ResolvedWeightMapping(
                        entries = entries,
                        requiresXmlOverlay = entries != HyperOsWeightSpec.DEFAULT_MISANS_WGHT_MAP,
                    ),
                )
            }
            WeightMappingMode.PRO -> {
                val baseline = baselineForAxis(wghtAxis)
                val entries = linkedMapOf<Int, Float>()
                for (weight in HyperOsWeightSpec.SYSTEM_WEIGHTS) {
                    val value = config.proOverrides[weight] ?: baseline.getValue(weight)
                    if (!value.isFinite()) {
                        return Result.failure(IllegalArgumentException("专业模式档位 $weight 的 wght 值不是有限数值：$value"))
                    }
                    if (value !in min..max) {
                        return Result.failure(
                            IllegalArgumentException(
                                "专业模式档位 $weight 的 wght 值 $value 超出字体轴范围 " +
                                    "[${formatStyleValue(min)}, ${formatStyleValue(max)}]",
                            ),
                        )
                    }
                    val prevWeight = entries.keys.lastOrNull()
                    if (prevWeight != null && value < entries.getValue(prevWeight)) {
                        return Result.failure(
                            IllegalArgumentException(
                                "专业模式字重映射必须按系统档位单调不减：档位 $prevWeight(" +
                                    "${formatStyleValue(entries.getValue(prevWeight))}) > " +
                                    "档位 $weight(${formatStyleValue(value)})",
                            ),
                        )
                    }
                    entries[weight] = value
                }
                Result.success(
                    ResolvedWeightMapping(
                        entries = entries,
                        requiresXmlOverlay = entries != HyperOsWeightSpec.DEFAULT_MISANS_WGHT_MAP,
                    ),
                )
            }
        }
    }

    fun formatStyleValue(value: Float): String {
        if (value.isFinite() && value == value.roundToInt().toFloat()) {
            return String.format(Locale.US, "%.0f", value)
        }
        return String.format(Locale.US, "%.1f", value)
    }
}
