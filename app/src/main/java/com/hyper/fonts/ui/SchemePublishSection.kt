package com.hyper.fonts.ui

import android.content.ClipData
import android.content.ClipboardManager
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hyper.fonts.ctl.BaselineKind
import com.hyper.fonts.ctl.ConfigFingerprintStatus
import com.hyper.fonts.ctl.DeviceModuleSnapshot
import com.hyper.fonts.ctl.toPreflightCheckInput
import com.hyper.fonts.data.ImportedFontRecord
import com.hyper.fonts.instancer.StaticInstanceNaming
import com.hyper.fonts.instancer.StaticInstanceResult
import com.hyper.fonts.scheme.DeploymentPlanValidator
import com.hyper.fonts.scheme.HyperOsWeightSpec
import com.hyper.fonts.scheme.StaticInstantiateCommandBuilder
import com.hyper.fonts.scheme.WeightMappingConfig
import com.hyper.fonts.scheme.WeightMappingEngine
import com.hyper.fonts.scheme.WeightMappingMode
import com.hyper.fonts.sfnt.FontContainerType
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

/** HyperOS 4 weight strategy: on-device static instantiation, single-file override, or experimental XML mapping. */
@Composable
fun WeightMappingSection(
    wghtAxis: VariableAxis?,
    mappingConfig: WeightMappingConfig,
    onMappingConfigChange: (WeightMappingConfig) -> Unit,
    onApplyPreviewWght: (Float) -> Unit,
    originalDisplayName: String,
    currentPreviewWght: Float?,
    staticWeightClass: Int?,
    faceAxes: List<VariableAxis>,
    containerType: FontContainerType?,
    faceIndex: Int,
    faceCount: Int,
    currentAxisValues: Map<String, Float>,
    actionBusy: Boolean,
    instantiating: Boolean,
    instantiateResult: StaticInstanceResult?,
    onInstantiateStatic: (Map<String, Float>) -> Unit,
    onOpenGeneratedFont: (ImportedFontRecord) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MiuixTheme.colorScheme
    Column(modifier = modifier.fillMaxWidth()) {
        SmallTitle(text = "HyperOS 4 字重策略", modifier = Modifier.padding(top = 4.dp))
        Spacer(Modifier.height(8.dp))
        Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
            if (faceAxes.isEmpty()) {
                Text(
                    text = "当前为静态字体（usWeightClass = ${staticWeightClass ?: "未知"}），" +
                        "不含 wght 可变轴。将采用单文件同名覆盖 /product/fonts/MiSansVF.ttf，" +
                        "可直接锁定当前字重；系统粗细滑块不会动态改变笔画粗细。",
                    fontSize = 13.sp,
                    color = colors.onSurfaceVariantSummary,
                )
                return@Card
            }

            val effectiveWght = (currentPreviewWght ?: wghtAxis?.defaultValue ?: 400f)
                .takeIf { it.isFinite() } ?: 400f
            val resolvedPinned = StaticInstanceNaming.resolvePinnedCoordinates(
                faceAxes,
                currentAxisValues,
            ).getOrNull()
            val pinnedSummary = resolvedPinned?.let { StaticInstanceNaming.formatPinnedAxesSummary(it) }
            val suggestedOutputName = resolvedPinned?.let {
                StaticInstanceNaming.suggestDisplayName(
                    originalDisplayName = originalDisplayName,
                    axes = faceAxes,
                    pinnedCoordinates = it,
                    faceIndex = faceIndex,
                    faceCount = faceCount,
                    outputContainer = FontContainerType.TTF,
                )
            }
            val instantiateCommand = StaticInstantiateCommandBuilder.buildCommand(
                originalDisplayName,
                effectiveWght,
            )
            val context = LocalContext.current
            var copiedCommand by remember(instantiateCommand) { mutableStateOf(false) }
            var showOfflineCmd by remember { mutableStateOf(false) }

            Text(
                text = "路径 1 · 保留系统粗细滑块联动（推荐）",
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = colors.onSurface,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = if (containerType == FontContainerType.TTF && wghtAxis != null) {
                    "直接单文件覆盖 /product/fonts/MiSansVF.ttf（零 XML 覆盖），" +
                        "部署重启后可在「系统设置 → 字体样式和大小」拖动粗细滑块实时调节字重。"
                } else {
                    val formatNote = "当前字体为 ${containerType?.name ?: "未知"} 格式" +
                        if (wghtAxis == null) "且不含 wght 轴" else ""
                    "$formatNote，无法直接同名覆盖保留滑块联动；" +
                        "可通过下方路径 2 在设备端静态化为单字面静态字体后再部署。"
                },
                fontSize = 12.sp,
                color = colors.onSurfaceVariantSummary,
            )
            Spacer(Modifier.height(10.dp))
            HorizontalDivider()
            Spacer(Modifier.height(10.dp))

            Text(
                text = "路径 2 · 锁定目标字重（设备端静态化）",
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = colors.onSurface,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "当前锁定坐标：${pinnedSummary ?: "坐标无效，请检查上方可变轴设置"}",
                fontSize = 12.sp,
                color = colors.onSurface,
            )
            if (suggestedOutputName != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "预计输出名称：$suggestedOutputName（实际扩展名以产物格式为准）",
                    fontSize = 12.sp,
                    color = colors.onSurfaceVariantSummary,
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = "使用应用内置 HarfBuzz 在私有目录离线静态化（移除 fvar 等可变表），" +
                    "无需 Root，不修改源字体，自动校验并加入字体库。",
                fontSize = 12.sp,
                color = colors.onSurfaceVariantSummary,
            )
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = { resolvedPinned?.let(onInstantiateStatic) },
                enabled = !instantiating && !actionBusy && resolvedPinned != null,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColorsPrimary(),
            ) {
                Text(if (instantiating) "正在设备端静态化…" else "生成静态字体并加入字体库")
            }

            val result = instantiateResult
            if (result != null) {
                Spacer(Modifier.height(8.dp))
                val accent = if (result.success) colors.primaryContainer else colors.errorContainer
                val onAccent = if (result.success) colors.onPrimaryContainer else colors.onErrorContainer
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.defaultColors(accent, onAccent),
                    insideMargin = PaddingValues(12.dp),
                ) {
                    if (!result.success) {
                        Text(
                            text = "设备端静态化失败：${result.errorMessage ?: "未知错误"}",
                            fontSize = 13.sp,
                            color = onAccent,
                        )
                    } else {
                        Text(
                            text = if (result.alreadyExisted) {
                                "字体库中已存在相同静态字体（SHA-256 去重）"
                            } else {
                                "已生成静态字体并加入字体库"
                            },
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = onAccent,
                        )
                        val record = result.record
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "显示名：${record?.originalDisplayName ?: result.suggestedDisplayName ?: "未知"}",
                            fontSize = 12.sp,
                            color = onAccent,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "文件大小：" + PreviewMath.formatFileSize(
                                record?.fileSizeBytes ?: result.parsedOutput?.fileSizeBytes ?: 0L,
                            ),
                            fontSize = 12.sp,
                            color = onAccent,
                        )
                        result.parsedOutput?.faces?.firstOrNull()?.weightClass?.let { weightClass ->
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "静态 usWeightClass：$weightClass",
                                fontSize = 12.sp,
                                color = onAccent,
                            )
                        }
                        val status = result.parsedOutput?.deployability?.status ?: record?.deployabilityStatus
                        if (status != null) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "可部署性：${deployabilityLabel(status)}",
                                fontSize = 12.sp,
                                color = onAccent,
                            )
                        }
                        result.warnings.forEach { warning ->
                            Spacer(Modifier.height(2.dp))
                            Text("• $warning", fontSize = 12.sp, color = onAccent)
                        }
                        if (record != null) {
                            Spacer(Modifier.height(8.dp))
                            Button(
                                onClick = { onOpenGeneratedFont(record) },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColorsPrimary(),
                            ) {
                                Text(
                                    if (record.deployable) "打开该静态字体去部署" else "打开该静态字体预览",
                                )
                            }
                        }
                    }
                }
            }

            if (wghtAxis != null) {
                Spacer(Modifier.height(10.dp))
                HorizontalDivider()
                Spacer(Modifier.height(10.dp))

                TextButton(
                    text = if (showOfflineCmd) "收起开发机离线静态化命令" else "高级：查看开发机离线静态化命令",
                    onClick = { showOfflineCmd = !showOfflineCmd },
                )
                if (showOfflineCmd) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "也可在开发机运行以下命令静态化（移除 fvar），再将生成的静态 TTF 导入本应用单文件覆盖：",
                        fontSize = 12.sp,
                        color = colors.onSurfaceVariantSummary,
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                    ) {
                        Text(
                            text = instantiateCommand,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            color = colors.onSurface,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    TextButton(
                        text = "复制静态化命令",
                        onClick = {
                            val clipboard = context.getSystemService(ClipboardManager::class.java)
                            clipboard?.setPrimaryClip(
                                ClipData.newPlainText("HyperFonts instantiate", instantiateCommand),
                            )
                            copiedCommand = true
                        },
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                    )
                    if (copiedCommand) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "已复制到剪贴板",
                            fontSize = 12.sp,
                            color = colors.primary,
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))
                HorizontalDivider()
                Spacer(Modifier.height(10.dp))

                var showExperimentalXml by remember(wghtAxis) {
                    mutableStateOf(mappingConfig.mode != WeightMappingMode.KEEP_SYSTEM_DEFAULT)
                }
                TextButton(
                    text = if (showExperimentalXml) "收起实验性 XML 映射" else "展开实验性 XML 映射",
                    onClick = { showExperimentalXml = !showExperimentalXml },
                )
                if (!showExperimentalXml && mappingConfig.mode != WeightMappingMode.KEEP_SYSTEM_DEFAULT) {
                    Spacer(Modifier.height(4.dp))
                    TextButton(
                        text = "切回推荐单文件覆盖",
                        onClick = { onMappingConfigChange(WeightMappingConfig()) },
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                    )
                }
                if (showExperimentalXml) {
                    Spacer(Modifier.height(8.dp))
                    ExperimentalXmlMappingContent(
                        wghtAxis = wghtAxis,
                        mappingConfig = mappingConfig,
                        onMappingConfigChange = onMappingConfigChange,
                        onApplyPreviewWght = onApplyPreviewWght,
                    )
                }
            }
        }
    }
}

/** Legacy XML weight mapping editor, retained for compatibility research and unusual axis ranges. */
@Composable
private fun ExperimentalXmlMappingContent(
    wghtAxis: VariableAxis,
    mappingConfig: WeightMappingConfig,
    onMappingConfigChange: (WeightMappingConfig) -> Unit,
    onApplyPreviewWght: (Float) -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    Text(
        text = "M4 真机实测确认：HyperOS 4 由系统粗细滑块显式控制可变字体 wght 轴，" +
            "仅改写 hyper_fonts.xml / hyper_font_fallback.xml 的 stylevalue 对 MiSansVF.ttf 渲染粗细无效；" +
            "以下选项仅保留用于兼容性研究或非常规轴范围测试。",
        fontSize = 12.sp,
        color = colors.error,
    )
    Spacer(Modifier.height(10.dp))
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
    onRebootDevice: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MiuixTheme.colorScheme
    var confirmingReboot by remember { mutableStateOf(false) }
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
            val hasWghtAxis = parsedFile.faces.getOrNull(faceIndex)?.axes?.any { it.tag == "wght" } == true

            Text(
                text = "目标部署方式",
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = colors.onSurface,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = when {
                    validation.needsXmlOverlay ->
                        "实验性 · 同名覆盖 /product/fonts/MiSansVF.ttf + HyperOS XML 配置副本" +
                            "（/system_ext/etc/hyper_fonts.xml、hyper_font_fallback.xml；" +
                            "注意 HyperOS 4 实测该副本不改变 MiSansVF 渲染粗细）"
                    hasWghtAxis ->
                        "推荐 · 单文件同名覆盖 /product/fonts/MiSansVF.ttf" +
                            "（保留 HyperOS 4 粗细滑块联动，零 XML 覆盖）"
                    else ->
                        "单文件同名覆盖 /product/fonts/MiSansVF.ttf（静态字体，锁定当前字重）"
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
                        onClick = {
                            confirmingReboot = false
                            onCancelPending()
                        },
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = { confirmingReboot = !confirmingReboot },
                        enabled = !actionBusy,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColorsPrimary(),
                    ) {
                        Text("立即重启使方案生效")
                    }
                    if (confirmingReboot && !actionBusy) {
                        RebootConfirmBar(
                            enabled = !actionBusy,
                            onCancel = { confirmingReboot = false },
                            onConfirm = {
                                confirmingReboot = false
                                onRebootDevice()
                            },
                        )
                    }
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
