package com.hyper.fonts.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hyper.fonts.ctl.BaselineKind
import com.hyper.fonts.ctl.ConfigFingerprintStatus
import com.hyper.fonts.ctl.DeviceModuleSnapshot
import com.hyper.fonts.ctl.toPreflightCheckInput
import com.hyper.fonts.scheme.DeploymentPlanValidator
import com.hyper.fonts.scheme.HyperOsWeightSpec
import com.hyper.fonts.scheme.WeightMappingConfig
import com.hyper.fonts.scheme.WeightMappingEngine
import com.hyper.fonts.scheme.WeightMappingMode
import com.hyper.fonts.sfnt.ParsedFontFile
import com.hyper.fonts.sfnt.VariableAxis
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.io.File
import kotlin.math.roundToInt

/** Weight mapping mode editor: system default / simple offset / per-core-weight pro overrides. */
@Composable
fun WeightMappingSection(
    wghtAxis: VariableAxis?,
    mappingConfig: WeightMappingConfig,
    onMappingConfigChange: (WeightMappingConfig) -> Unit,
    onApplyPreviewWght: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MiuixTheme.colorScheme
    Column(modifier = modifier.fillMaxWidth()) {
        SmallTitle(text = "字重映射模式", modifier = Modifier.padding(top = 4.dp))
        Spacer(Modifier.height(8.dp))
        Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
            if (wghtAxis == null) {
                Text(
                    text = "静态字体不含 wght 可变轴，将仅采用同名覆盖，不改写系统 XML 字重映射。",
                    fontSize = 13.sp,
                    color = colors.onSurfaceVariantSummary,
                )
                return@Card
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val modes = listOf(
                    WeightMappingMode.KEEP_SYSTEM_DEFAULT to "保持系统默认",
                    WeightMappingMode.SIMPLE to "简单模式",
                    WeightMappingMode.PRO to "专业模式",
                )
                modes.forEach { (mode, label) ->
                    val selected = mappingConfig.mode == mode
                    TextButton(
                        text = label,
                        onClick = { onMappingConfigChange(mappingConfig.copy(mode = mode)) },
                        modifier = Modifier.padding(end = 2.dp),
                        colors = if (selected) ButtonDefaults.textButtonColorsPrimary()
                        else ButtonDefaults.textButtonColors(),
                    )
                }
            }

            val resolvedResult = remember(wghtAxis, mappingConfig) {
                WeightMappingEngine.resolve(wghtAxis, mappingConfig)
            }
            val resolved = resolvedResult.getOrNull()

            when (mappingConfig.mode) {
                WeightMappingMode.KEEP_SYSTEM_DEFAULT -> {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "11 档映射摘要（系统档位 → 字体 wght）",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.onSurface,
                    )
                    Spacer(Modifier.height(4.dp))
                    if (resolved != null) {
                        MappingEntriesText(resolved.entries)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = if (resolved.requiresXmlOverlay) {
                                "超出 [150, 700] 的档位已裁剪，需要挂载 HyperOS XML 配置副本。"
                            } else {
                                "与 HyperOS 默认映射 [150, 700] 一致，仅同名覆盖，无需 XML 配置副本。"
                            },
                            fontSize = 12.sp,
                            color = if (resolved.requiresXmlOverlay) colors.error else colors.onSurfaceVariantSummary,
                        )
                        resolved.warnings.forEach { warning ->
                            Spacer(Modifier.height(4.dp))
                            Text("• $warning", fontSize = 12.sp, color = colors.error)
                        }
                    }
                }

                WeightMappingMode.SIMPLE -> {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "整体粗细偏移：${mappingConfig.simpleOffset.roundToInt()}",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.onSurface,
                    )
                    Spacer(Modifier.height(4.dp))
                    Slider(
                        value = mappingConfig.simpleOffset,
                        onValueChange = { value ->
                            onMappingConfigChange(
                                mappingConfig.copy(simpleOffset = (value / 10f).roundToInt() * 10f),
                            )
                        },
                        valueRange = -200f..200f,
                        steps = 39,
                    )
                    TextButton(
                        text = "重置为 0",
                        onClick = { onMappingConfigChange(mappingConfig.copy(simpleOffset = 0f)) },
                    )
                    Spacer(Modifier.height(6.dp))
                    MappingResultDetails(
                        resolved = resolved,
                        error = resolvedResult.exceptionOrNull()?.message,
                        onApplyPreviewWght = onApplyPreviewWght,
                    )
                }

                WeightMappingMode.PRO -> {
                    val baseline = remember(wghtAxis) { WeightMappingEngine.baselineForAxis(wghtAxis) }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "核心档位独立 wght（范围 ${formatStyleValue(wghtAxis.minValue)} – " +
                            "${formatStyleValue(wghtAxis.maxValue)}）",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.onSurface,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "未覆盖档位以基准映射自动补齐（100 / 200 / 350 / 900 / 950）；" +
                            "11 档结果将实时校验轴范围与单调不减。",
                        fontSize = 12.sp,
                        color = colors.onSurfaceVariantSummary,
                    )
                    HyperOsWeightSpec.CORE_WEIGHTS.forEach { weight ->
                        val current = mappingConfig.proOverrides[weight] ?: baseline.getValue(weight)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "系统档位 $weight → wght ${formatStyleValue(current)}" +
                                if (mappingConfig.proOverrides.containsKey(weight)) "（已覆写）" else "（基准）",
                            fontSize = 13.sp,
                            color = colors.onSurface,
                        )
                        if (wghtAxis.minValue < wghtAxis.maxValue) {
                            Slider(
                                value = current.coerceIn(wghtAxis.minValue, wghtAxis.maxValue),
                                onValueChange = { value ->
                                    onMappingConfigChange(
                                        mappingConfig.copy(
                                            proOverrides = mappingConfig.proOverrides + (weight to value),
                                        ),
                                    )
                                },
                                valueRange = wghtAxis.minValue..wghtAxis.maxValue,
                            )
                        }
                    }
                    TextButton(
                        text = "恢复基准映射",
                        onClick = { onMappingConfigChange(mappingConfig.copy(proOverrides = emptyMap())) },
                    )
                    Spacer(Modifier.height(6.dp))
                    MappingResultDetails(
                        resolved = resolved,
                        error = resolvedResult.exceptionOrNull()?.message,
                        onApplyPreviewWght = onApplyPreviewWght,
                    )
                }
            }
        }
    }
}

/** Preflight checklist, target deployment mode, and staged scheme save action. */
@Composable
fun SchemePublishSection(
    parsedFile: ParsedFontFile?,
    fontFile: File,
    faceIndex: Int,
    mappingConfig: WeightMappingConfig,
    statusSnapshot: DeviceModuleSnapshot?,
    statusLoading: Boolean,
    actionBusy: Boolean,
    actionFeedback: String?,
    actionFeedbackIsError: Boolean,
    onRefreshStatus: () -> Unit,
    onPublish: (ParsedFontFile, File, Int, WeightMappingConfig, DeviceModuleSnapshot) -> Unit,
    onRecordBaseline: () -> Unit,
    onCancelPending: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MiuixTheme.colorScheme
    Column(modifier = modifier.fillMaxWidth()) {
        SmallTitle(text = "发布字体方案（暂存校验 · 重启生效）", modifier = Modifier.padding(top = 4.dp))
        Spacer(Modifier.height(8.dp))
        Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
            if (parsedFile == null) {
                Text("正在解析字体…", fontSize = 13.sp, color = colors.onSurfaceVariantSummary)
                return@Card
            }

            val snapshot = statusSnapshot
            val validation = remember(parsedFile, faceIndex, mappingConfig, snapshot) {
                DeploymentPlanValidator.validate(
                    parsedFont = parsedFile,
                    selectedFaceIndex = faceIndex,
                    mappingConfig = mappingConfig,
                    preflight = snapshot?.toPreflightCheckInput(),
                )
            }

            Text(
                text = "目标部署方式",
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = colors.onSurface,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = if (validation.needsXmlOverlay) {
                    "同名覆盖 /product/fonts/MiSansVF.ttf + HyperOS XML 配置副本" +
                        "（/system_ext/etc/hyper_fonts.xml、hyper_font_fallback.xml）"
                } else {
                    "同名覆盖 /product/fonts/MiSansVF.ttf（不改写系统 XML 字重映射）"
                },
                fontSize = 12.sp,
                color = colors.onSurfaceVariantSummary,
            )
            Spacer(Modifier.height(10.dp))
            HorizontalDivider()
            Spacer(Modifier.height(10.dp))

            if (snapshot == null) {
                Text(
                    text = "尚未读取模块发布环境，点击下方按钮执行只读安全检查（需 Root）。",
                    fontSize = 13.sp,
                    color = colors.onSurfaceVariantSummary,
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = onRefreshStatus,
                    enabled = !statusLoading && !actionBusy,
                    colors = ButtonDefaults.buttonColorsPrimary(),
                ) {
                    Text(if (statusLoading) "正在检查…" else "检查发布环境（需 Root）")
                }
            } else {
                if (validation.blockers.isNotEmpty()) {
                    Text(
                        text = "阻断原因（须逐项解决后才能保存方案）：",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.error,
                    )
                    validation.blockers.forEach { blocker ->
                        Spacer(Modifier.height(4.dp))
                        Text("• $blocker", fontSize = 12.sp, color = colors.error)
                    }
                    Spacer(Modifier.height(10.dp))
                }

                val preflight = snapshot.preflight
                val needsBaselineRescan = snapshot.rootGranted &&
                    snapshot.ctlExecutable &&
                    preflight != null &&
                    (snapshot.status?.baseline == BaselineKind.ABSENT ||
                        preflight.configFingerprintStatus != ConfigFingerprintStatus.MATCH ||
                        !preflight.baselineXmlReady)
                if (needsBaselineRescan) {
                    TextButton(
                        text = "记录 / 复扫基线",
                        enabled = !actionBusy,
                        onClick = onRecordBaseline,
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                    )
                    Spacer(Modifier.height(4.dp))
                }

                if (validation.warnings.isNotEmpty()) {
                    Text("提示：", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = colors.onSurface)
                    validation.warnings.forEach { warning ->
                        Spacer(Modifier.height(3.dp))
                        Text("• $warning", fontSize = 12.sp, color = colors.onSurfaceVariantSummary)
                    }
                    Spacer(Modifier.height(8.dp))
                }

                val canPublish = validation.canDeploy &&
                    snapshot.rootGranted &&
                    snapshot.ctlExecutable &&
                    preflight != null &&
                    !actionBusy
                Button(
                    onClick = { onPublish(parsedFile, fontFile, faceIndex, mappingConfig, snapshot) },
                    enabled = canPublish,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColorsPrimary(),
                ) {
                    Text(if (actionBusy) "正在暂存并校验…" else "保存字体方案（重启生效）")
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "方案经独立暂存与完整校验后写入待生效态，绝不自动重启；重启前可撤销。",
                    fontSize = 12.sp,
                    color = colors.onSurfaceVariantSummary,
                )

                if (snapshot.status?.hasPending == true) {
                    Spacer(Modifier.height(8.dp))
                    HorizontalDivider()
                    Spacer(Modifier.height(8.dp))
                    TextButton(
                        text = "撤销待生效方案",
                        enabled = !actionBusy,
                        onClick = onCancelPending,
                    )
                }
            }

            if (actionFeedback != null) {
                Spacer(Modifier.height(10.dp))
                val accent = if (actionFeedbackIsError) colors.errorContainer else colors.primaryContainer
                val onAccent = if (actionFeedbackIsError) colors.onErrorContainer else colors.onPrimaryContainer
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.defaultColors(accent, onAccent),
                    insideMargin = PaddingValues(12.dp),
                ) {
                    Text(
                        text = actionFeedback,
                        fontSize = 13.sp,
                        fontWeight = if (actionFeedbackIsError) FontWeight.Normal else FontWeight.Medium,
                        color = onAccent,
                    )
                }
            }
        }
    }
}

@Composable
private fun MappingResultDetails(
    resolved: com.hyper.fonts.scheme.ResolvedWeightMapping?,
    error: String?,
    onApplyPreviewWght: (Float) -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    HorizontalDivider()
    Spacer(Modifier.height(8.dp))
    if (resolved == null) {
        Text(
            text = "映射校验失败：${error ?: "未知错误"}",
            fontSize = 12.sp,
            color = colors.error,
        )
        return
    }
    Text("11 档解析结果（系统档位 → 字体 wght）", fontSize = 13.sp, color = colors.onSurface)
    Spacer(Modifier.height(4.dp))
    MappingEntriesText(resolved.entries)
    Spacer(Modifier.height(6.dp))
    Text(
        text = if (resolved.requiresXmlOverlay) {
            "需要挂载 HyperOS XML 配置副本以适配字重映射。"
        } else {
            "采用同名覆盖，无需 XML 配置副本。"
        },
        fontSize = 12.sp,
        color = if (resolved.requiresXmlOverlay) colors.error else colors.onSurfaceVariantSummary,
    )
    resolved.warnings.forEach { warning ->
        Spacer(Modifier.height(4.dp))
        Text("• $warning", fontSize = 12.sp, color = colors.error)
    }
    Spacer(Modifier.height(8.dp))
    TextButton(
        text = "在上方预览应用 400 档 wght",
        enabled = resolved.entries.containsKey(400),
        onClick = { resolved.entries[400]?.let(onApplyPreviewWght) },
        colors = ButtonDefaults.textButtonColorsPrimary(),
    )
}

@Composable
private fun MappingEntriesText(entries: Map<Int, Float>) {
    val colors = MiuixTheme.colorScheme
    Text(
        text = HyperOsWeightSpec.SYSTEM_WEIGHTS.joinToString(" · ") { weight ->
            val value = entries[weight]
            if (value == null) "$weight→—" else "$weight→${formatStyleValue(value)}"
        },
        fontSize = 12.sp,
        color = colors.onSurfaceVariantSummary,
    )
}

private fun formatStyleValue(value: Float): String = WeightMappingEngine.formatStyleValue(value)
