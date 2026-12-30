package com.hyper.fonts.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hyper.fonts.data.ImportedFontRecord
import com.hyper.fonts.instancer.MetricsCalibrationResult
import com.hyper.fonts.instancer.OnDeviceMetricsCalibrator
import com.hyper.fonts.sfnt.FontContainerType
import com.hyper.fonts.sfnt.FontFaceInfo
import com.hyper.fonts.sfnt.ParsedFontFile
import java.util.Locale
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val CALIBRATION_PRESETS = listOf(
    "重置 0%" to 0f,
    "-2.0% 下移" to -2.0f,
    "+2.0% 上移" to 2.0f,
    "+4.0% 上移" to 4.0f,
)

/** Vertical baseline calibration tab content: live visual preview, offline generation and metrics info. */
@Composable
internal fun BaselineCalibrationSection(
    record: ImportedFontRecord,
    parsed: ParsedFontFile?,
    face: FontFaceInfo?,
    previewFontFamily: FontFamily?,
    calibrating: Boolean,
    actionBusy: Boolean,
    calibrationResult: MetricsCalibrationResult?,
    onCalibrateMetrics: (Float) -> Unit,
    onOpenGeneratedFont: (ImportedFontRecord) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MiuixTheme.colorScheme
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (parsed == null || face == null) {
            Card(modifier = Modifier.sectionCard(), insideMargin = PaddingValues(16.dp)) {
                Text("等待字体解析…", fontSize = 13.sp, color = colors.onSurfaceVariantSummary)
            }
            return@Column
        }
        val metrics = face.verticalMetrics
        val supported = parsed.containerType == FontContainerType.TTF && parsed.faces.size == 1 && metrics != null
        if (!supported) {
            NoticeBanner(
                modifier = Modifier.sectionCard(),
                title = "当前字体不支持垂直度量校准",
                detail = "仅支持单字面 TTF 字体（同时兼容静态与可变 TTF）进行垂直度量校准。" +
                    "当前字体为 ${parsed.containerType.name} · ${parsed.faces.size} 个字面" +
                    if (metrics == null) "，或缺少有效的 head/hhea 垂直度量表。" else "。",
                tone = UiTone.WARNING,
            )
            return@Column
        }

        var shiftEmPercent by remember(record.id) { mutableFloatStateOf(0f) }
        val deltaUpm = (metrics.unitsPerEm.toFloat() * shiftEmPercent / 100f).roundToInt()
        val direction = when {
            deltaUpm > 0 -> "上移"
            deltaUpm < 0 -> "下移"
            else -> "未偏移"
        }
        val cjkOffset = metrics.cjkOffsetPercent
        val digitOffset = metrics.digitOffsetPercent
        val recommended = metrics.recommendedShiftEmPercent
        val offsetsLabel = "汉字 ${cjkOffset?.let(::formatShiftPercent) ?: "未知"} · " +
            "数字 ${digitOffset?.let(::formatShiftPercent) ?: "未知"}"
        val diagnosis = when {
            recommended == null -> "未检测到可采样的 glyf 轮廓，请根据上方预览手动观察并调节。"
            metrics.isNearlyCentered -> "当前字形已基本居中（$offsetsLabel），通常无需校准"
            recommended > 0 -> "检测到字形偏低（$offsetsLabel），建议上移 ${formatShiftPercent(recommended)}"
            else -> "检测到字形偏高（$offsetsLabel），建议下移 ${formatShiftPercent(recommended)}"
        }
        val presets = if (recommended != null && !metrics.isNearlyCentered) {
            listOf("推荐 ${formatShiftPercent(recommended)}" to recommended) + CALIBRATION_PRESETS
        } else {
            CALIBRATION_PRESETS
        }

        Card(modifier = Modifier.sectionCard(), insideMargin = PaddingValues(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "状态栏 / 胶囊实时预览",
                    modifier = Modifier.weight(1f),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.onSurface,
                )
                StatusPill("校准预览（模拟视觉位移）", UiTone.NEUTRAL)
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = "按当前偏移量模拟文字在固定容器中的上下留白；正值上移、负值下移，仅作视觉预估，不改动系统显示。",
                fontSize = 12.sp,
                color = colors.onSurfaceVariantSummary,
            )
            Spacer(Modifier.height(10.dp))
            if (shiftEmPercent != 0f) {
                StatusBarPreview(previewFontFamily, 0f, "原始位置")
                Spacer(Modifier.height(8.dp))
                StatusBarPreview(previewFontFamily, shiftEmPercent, "校准后 ${formatShiftPercent(shiftEmPercent)}")
                Spacer(Modifier.height(12.dp))
                CapsulePreview(previewFontFamily, 0f, "原始位置")
                Spacer(Modifier.height(8.dp))
                CapsulePreview(previewFontFamily, shiftEmPercent, "校准后 ${formatShiftPercent(shiftEmPercent)}")
            } else {
                StatusBarPreview(previewFontFamily, 0f, "当前位置（未偏移）")
                Spacer(Modifier.height(12.dp))
                CapsulePreview(previewFontFamily, 0f, "当前位置（未偏移）")
            }
        }

        Card(modifier = Modifier.sectionCard(), insideMargin = PaddingValues(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "校准调节",
                    modifier = Modifier.weight(1f),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.onSurface,
                )
                StatusPill(formatShiftPercent(shiftEmPercent), UiTone.HIGHLIGHT)
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = "自动诊断：$diagnosis",
                fontSize = 12.sp,
                color = colors.onSurfaceVariantSummary,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "预计 deltaUpm = $deltaUpm · $direction" +
                    (if (shiftEmPercent == 0f) "（拖动滑块或选择预设开始校准）" else ""),
                fontSize = 12.sp,
                color = colors.onSurfaceVariantSummary,
            )
            Spacer(Modifier.height(8.dp))
            Slider(
                value = shiftEmPercent,
                onValueChange = { shiftEmPercent = (it * 10f).roundToInt() / 10f },
                modifier = Modifier.fillMaxWidth(),
                valueRange = -15f..15f,
                steps = 299,
            )
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                presets.forEach { (label, value) ->
                    val selected = shiftEmPercent == value
                    TextButton(
                        text = label,
                        onClick = { shiftEmPercent = value },
                        colors = if (selected) ButtonDefaults.textButtonColorsPrimary()
                        else ButtonDefaults.textButtonColors(),
                    )
                }
            }
            if (shiftEmPercent != 0f) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "预计生成文件名：" +
                        OnDeviceMetricsCalibrator.suggestDisplayName(record.originalDisplayName, shiftEmPercent),
                    fontSize = 12.sp,
                    color = colors.onSurfaceVariantSummary,
                )
            }
            Spacer(Modifier.height(10.dp))
            TextButton(
                text = if (calibrating) "正在生成校准字体…" else "生成校准字体并加入字体库",
                onClick = { onCalibrateMetrics(shiftEmPercent) },
                modifier = Modifier.fillMaxWidth(),
                enabled = shiftEmPercent != 0f && deltaUpm != 0 && !calibrating && !actionBusy,
                colors = ButtonDefaults.textButtonColorsPrimary(),
            )

            val result = calibrationResult
            if (result != null) {
                Spacer(Modifier.height(10.dp))
                HorizontalDivider()
                Spacer(Modifier.height(10.dp))
                StatusPill(
                    text = when {
                        !result.success -> "校准失败"
                        result.alreadyExisted -> "已存在"
                        else -> "校准成功"
                    },
                    tone = when {
                        !result.success -> UiTone.ERROR
                        result.alreadyExisted -> UiTone.NEUTRAL
                        else -> UiTone.HIGHLIGHT
                    },
                )
                Spacer(Modifier.height(6.dp))
                if (!result.success) {
                    Text(
                        text = result.errorMessage ?: "未知错误",
                        fontSize = 12.sp,
                        color = colors.error,
                    )
                } else {
                    val generated = result.record
                    Text(
                        text = "显示名：${generated?.originalDisplayName ?: result.suggestedDisplayName ?: "未知"}",
                        fontSize = 12.sp,
                        color = colors.onSurface,
                    )
                    Text(
                        text = "文件大小：" + PreviewMath.formatFileSize(
                            generated?.fileSizeBytes ?: result.parsedOutput?.fileSizeBytes ?: 0L,
                        ),
                        fontSize = 12.sp,
                        color = colors.onSurfaceVariantSummary,
                    )
                    val before = result.beforeMetrics
                    val after = result.afterMetrics
                    if (before != null && after != null) {
                        Text(
                            text = "hhea ascender/descender：" +
                                "${before.hheaAscender ?: "?"}/${before.hheaDescender ?: "?"} → " +
                                "${after.hheaAscender ?: "?"}/${after.hheaDescender ?: "?"}" +
                                (result.appliedDeltaUpm?.let { "（deltaUpm=$it）" } ?: ""),
                            fontSize = 12.sp,
                            color = colors.onSurfaceVariantSummary,
                        )
                    }
                    result.warnings.forEach { warning ->
                        Text("• $warning", fontSize = 12.sp, color = colors.error)
                    }
                    if (generated != null) {
                        Spacer(Modifier.height(8.dp))
                        TextButton(
                            text = "打开并应用",
                            onClick = { onOpenGeneratedFont(generated) },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                        )
                    }
                }
            }
        }

        Card(modifier = Modifier.sectionCard(), insideMargin = PaddingValues(16.dp)) {
            Text("当前垂直度量", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = colors.onSurface)
            Spacer(Modifier.height(4.dp))
            LabelValueRow("UPM", metrics.unitsPerEm.toString())
            HorizontalDivider()
            Text("hhea", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = colors.onSurfaceVariantSummary)
            LabelValueRow("ascender", metrics.hheaAscender?.toString() ?: "未知")
            LabelValueRow("descender", metrics.hheaDescender?.toString() ?: "未知")
            LabelValueRow("lineGap", metrics.hheaLineGap?.toString() ?: "未知")
            LabelValueRow("行高", metrics.hheaLineHeight?.toString() ?: "未知")
            LabelValueRow(
                "行框中点占比（em）",
                metrics.lineBoxCenterRatio?.let { String.format(Locale.US, "%+.3f em", it) } ?: "未知",
            )
            HorizontalDivider()
            Text("OS/2", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = colors.onSurfaceVariantSummary)
            LabelValueRow("sTypoAscender", metrics.os2TypoAscender?.toString() ?: "未知")
            LabelValueRow("sTypoDescender", metrics.os2TypoDescender?.toString() ?: "未知")
            LabelValueRow("usWinAscent", metrics.os2WinAscent?.toString() ?: "未知")
            LabelValueRow("usWinDescent", metrics.os2WinDescent?.toString() ?: "未知")
            if (metrics.cjkGlyphCenterUpm != null || metrics.digitGlyphCenterUpm != null ||
                cjkOffset != null || digitOffset != null
            ) {
                HorizontalDivider()
                Text(
                    "glyf 轮廓中心（采样）",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.onSurfaceVariantSummary,
                )
                metrics.cjkGlyphCenterUpm?.let {
                    LabelValueRow("汉字轮廓中心", String.format(Locale.US, "%+.1f", it))
                }
                metrics.digitGlyphCenterUpm?.let {
                    LabelValueRow("数字轮廓中心", String.format(Locale.US, "%+.1f", it))
                }
                cjkOffset?.let { LabelValueRow("汉字相对 hhea 偏移", formatShiftPercent(it)) }
                digitOffset?.let { LabelValueRow("数字相对 hhea 偏移", formatShiftPercent(it)) }
                recommended?.let { LabelValueRow("推荐校准值", formatShiftPercent(it)) }
            }
        }
    }
}

@Composable
private fun StatusBarPreview(
    fontFamily: FontFamily?,
    shiftEmPercent: Float,
    label: String,
) {
    val colors = MiuixTheme.colorScheme
    Column {
        Text(text = label, fontSize = 11.sp, color = colors.onSurfaceVariantSummary)
        Spacer(Modifier.height(4.dp))
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = colors.surfaceContainerHighest,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, colors.outline.copy(alpha = 0.5f)),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().height(46.dp).padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ShiftedPreviewText(
                    text = "09:41",
                    fontFamily = fontFamily,
                    shiftEmPercent = shiftEmPercent,
                    color = colors.onSurface,
                    fontWeight = FontWeight.Medium,
                )
                ShiftedPreviewText(
                    text = "正在使用 HyperFonts",
                    fontFamily = fontFamily,
                    fontSizeSp = 13f,
                    shiftEmPercent = shiftEmPercent,
                    color = colors.onSurface,
                    modifier = Modifier.weight(1f),
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                )
                ShiftedPreviewText(
                    text = "85%",
                    fontFamily = fontFamily,
                    fontSizeSp = 13f,
                    shiftEmPercent = shiftEmPercent,
                    color = colors.onSurface,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

@Composable
private fun CapsulePreview(
    fontFamily: FontFamily?,
    shiftEmPercent: Float,
    label: String,
) {
    val colors = MiuixTheme.colorScheme
    Column {
        Text(text = label, fontSize = 11.sp, color = colors.onSurfaceVariantSummary)
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            listOf("立即应用", "默认字体", "中英混排 2026").forEachIndexed { index, text ->
                val primary = index == 0
                Surface(
                    color = if (primary) colors.primaryContainer else colors.surfaceContainerHighest,
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, colors.outline.copy(alpha = 0.5f)),
                ) {
                    Box(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        ShiftedPreviewText(
                            text = text,
                            fontFamily = fontFamily,
                            shiftEmPercent = shiftEmPercent,
                            color = if (primary) colors.onPrimaryContainer else colors.onSurface,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ShiftedPreviewText(
    text: String,
    fontFamily: FontFamily?,
    fontSizeSp: Float = 14f,
    shiftEmPercent: Float,
    color: Color,
    modifier: Modifier = Modifier,
    fontWeight: FontWeight = FontWeight.Normal,
    textAlign: TextAlign? = null,
) {
    val fontSizePx = with(LocalDensity.current) { fontSizeSp.sp.toPx() }
    Text(
        text = text,
        modifier = modifier.graphicsLayer {
            translationY = -fontSizePx * (shiftEmPercent / 100f)
        },
        fontFamily = fontFamily,
        fontSize = fontSizeSp.sp,
        fontWeight = fontWeight,
        color = color,
        textAlign = textAlign,
        maxLines = 1,
    )
}

private fun formatShiftPercent(value: Float): String = String.format(Locale.US, "%+.1f%%", value)
