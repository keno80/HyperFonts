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
import com.hyper.fonts.scheme.OverrideTargetPreset
import com.hyper.fonts.scheme.OverrideTargetResolver
import com.hyper.fonts.scheme.StaticInstantiateCommandBuilder
import com.hyper.fonts.scheme.WeightMappingConfig
import com.hyper.fonts.scheme.WeightMappingEngine
import com.hyper.fonts.scheme.WeightMappingMode
import com.hyper.fonts.sfnt.FontContainerType
import com.hyper.fonts.sfnt.ParsedFontFile
import com.hyper.fonts.sfnt.VariableAxis
import java.io.File
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** HyperOS 4 weight strategy: on-device static instantiation, single-file override, or experimental XML mapping. */
@Composable
fun WeightMappingSection(
    wghtAxis: VariableAxis?,
    mappingConfig: WeightMappingConfig,
    onMappingConfigChange: (WeightMappingConfig) -> Unit,
    onApplyPreviewWght: (Float) -> Unit,
    originalDisplayName: String,
    currentPreviewWght: Float?,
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
        val effectiveWght = (currentPreviewWght ?: wghtAxis?.defaultValue ?: 400f)
            .takeIf { it.isFinite() } ?: 400f
        val resolvedPinned = StaticInstanceNaming.resolvePinnedCoordinates(
            faceAxes,
            currentAxisValues,
        ).getOrNull()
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

        // Path 1 · recommended
        Card(modifier = Modifier.sectionCard(), insideMargin = PaddingValues(16.dp)) {
            val followsSystem = containerType == FontContainerType.TTF && wghtAxis != null
            Text(
                text = if (followsSystem) "跟随系统粗细滑块（推荐）" else "无法跟随系统粗细滑块",
                fontSize = 16.sp, fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = if (followsSystem) "应用重启后，仍可在系统设置里自由调节字体粗细"
                    else "请使用支持调节粗细的 TTF 字体，或在下方生成独立字体。",
                fontSize = 12.sp,
                color = colors.onSurfaceVariantSummary,
            )
        }

        Spacer(Modifier.height(10.dp))
        // Path 2 · static instance
        Card(modifier = Modifier.sectionCard(), insideMargin = PaddingValues(16.dp)) {
            Text("固定当前粗细（生成独立字体）", fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(6.dp))
            Text("在手机本地生成固定粗细的字体并加入字体库，不再随系统滑块变化",
                fontSize = 14.sp, color = colors.onSurfaceVariantSummary)
            if (resolvedPinned == null) Text("无法生成，请检查上方的调节范围", color = colors.error)
            if (suggestedOutputName != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "预计文件名：$suggestedOutputName",
                    fontSize = 12.sp,
                    color = colors.onSurfaceVariantSummary,
                )
            }
            Spacer(Modifier.height(10.dp))
            TextButton(
                text = if (instantiating) "正在生成…" else "生成并加入字体库",
                onClick = { resolvedPinned?.let(onInstantiateStatic) },
                enabled = !instantiating && !actionBusy && resolvedPinned != null,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.textButtonColorsPrimary(),
            )

            val result = instantiateResult
            if (result != null) {
                Spacer(Modifier.height(10.dp))
                val onAccent = if (result.success) colors.onSurface else colors.error
                Column(
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (!result.success) {
                        Text(
                            text = "生成失败，请检查字体文件或查看下方详情",
                            fontSize = 13.sp,
                            color = onAccent,
                        )
                    } else {
                        Text(
                            text = if (result.alreadyExisted) {
                                "字体库中已有相同的字体"
                            } else {
                                "已生成独立字体并加入字体库"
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
                        val status = result.parsedOutput?.deployability?.status ?: record?.deployabilityStatus
                        if (status != null) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "应用条件：${deployabilityLabel(status)}",
                                fontSize = 12.sp,
                                color = onAccent,
                            )
                        }
                        if (record != null) {
                            Spacer(Modifier.height(8.dp))
                            TextButton(
                                text = if (record.deployable) "打开并应用" else "打开预览",
                                onClick = { onOpenGeneratedFont(record) },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.textButtonColorsPrimary(),
                            )
                        }
                    }
                }
            }
        }

        instantiateResult?.let { result ->
            val details = listOfNotNull(
                result.errorMessage,
                result.parsedOutput?.let { "usWeightClass = ${it.faces.firstOrNull()?.weightClass}\nSHA-256 = ${it.sha256}" },
                resolvedPinned?.let { StaticInstanceNaming.formatPinnedAxesSummary(it) },
            ) + result.warnings
            if (details.isNotEmpty()) {
                var showDetails by remember(result) { mutableStateOf(false) }
                TextButton(text = if (showDetails) "收起详情" else "查看生成详情",
                    modifier = Modifier.sectionCard(), onClick = { showDetails = !showDetails })
                if (showDetails) Text(details.joinToString("\n"), modifier = Modifier.padding(horizontal = 28.dp))
            }
        }
        if (wghtAxis != null) {
            Spacer(Modifier.height(10.dp))
            var advancedOpen by remember { mutableStateOf(false) }
            Card(modifier = Modifier.sectionCard(), insideMargin = PaddingValues(0.dp)) {
                ArrowPreference(
                    title = "高级选项",
                    summary = if (advancedOpen) "点击收起" else "离线生成命令和实验性粗细设置",
                    onClick = { advancedOpen = !advancedOpen },
                )
                if (advancedOpen) {
                    HorizontalDivider()
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Text(
                            text = "开发机离线静态化命令（wght = ${effectiveWght.roundToInt()}）",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.onSurface,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "也可在开发机运行以下命令静态化（移除 fvar），再导入应用单文件覆盖：",
                            fontSize = 11.sp,
                            color = colors.onSurfaceVariantSummary,
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                            Text(
                                text = instantiateCommand,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                color = colors.onSurface,
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        TextButton(
                            text = if (copiedCommand) "已复制到剪贴板" else "复制静态化命令",
                            onClick = {
                                val clipboard = context.getSystemService(ClipboardManager::class.java)
                                clipboard?.setPrimaryClip(
                                    ClipData.newPlainText("HyperFonts instantiate", instantiateCommand),
                                )
                                copiedCommand = true
                            },
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                        )
                        Spacer(Modifier.height(10.dp))
                        HorizontalDivider()
                        Spacer(Modifier.height(10.dp))
                        ExperimentalXmlMappingContent(
                            wghtAxis = wghtAxis,
                            mappingConfig = mappingConfig,
                            onMappingConfigChange = onMappingConfigChange,
                            onApplyPreviewWght = onApplyPreviewWght,
                        )
                    }
                }
            }
            if (!advancedOpen && mappingConfig.mode != WeightMappingMode.KEEP_SYSTEM_DEFAULT) {
                Spacer(Modifier.height(6.dp))
                TextButton(
                    text = "恢复系统默认调节方式",
                    modifier = Modifier.sectionCard(),
                    onClick = { onMappingConfigChange(WeightMappingConfig()) },
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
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
    NoticeBanner(
        title = "实验性 XML 映射 · HyperOS 4 实测限制",
        detail = "仅改写 hyper_fonts.xml / hyper_font_fallback.xml 的 stylevalue 对 MiSansVF.ttf 渲染粗细无效；" +
            "以下选项仅保留用于兼容性研究或非常规轴范围测试，不推荐用于发布。",
        tone = UiTone.ERROR,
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

/** Content for the "部署方案确认" BottomSheet: preflight checklist, blockers, and staged save action. */
@Composable
fun SchemePublishSection(
    parsedFile: ParsedFontFile?,
    fontFile: File,
    displayName: String,
    faceIndex: Int,
    mappingConfig: WeightMappingConfig,
    statusSnapshot: DeviceModuleSnapshot?,
    statusLoading: Boolean,
    statusError: String? = null,
    actionBusy: Boolean,
    onRefreshStatus: () -> Unit,
    onPublish: (ParsedFontFile, File, Int, WeightMappingConfig, DeviceModuleSnapshot, OverrideTargetPreset) -> Unit,
    onRecordBaseline: () -> Unit,
    onCancelPending: () -> Unit,
    onRequestReboot: () -> Unit,
    onDismissSheet: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MiuixTheme.colorScheme
    var targetPreset by remember { mutableStateOf(OverrideTargetPreset.CJK_LINKED) }
    Column(modifier = modifier.fillMaxWidth()) {
        if (parsedFile == null) {
            Text("正在解析字体…", fontSize = 13.sp, color = colors.onSurfaceVariantSummary)
            return@Column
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

        LabelValueRow("所选字体", displayName)
        LabelValueRow("应用方式", when {
            validation.needsXmlOverlay -> "实验性粗细设置"
            hasWghtAxis -> "跟随系统粗细滑块"
            else -> "固定当前粗细"
        })
        if (validation.needsXmlOverlay) {
            Text("实验性设置会使用系统配置副本，在 HyperOS 4 上可能无法改变粗细。", fontSize = 14.sp)
        }
        Spacer(Modifier.height(16.dp))
        val resolvedTargets = remember(targetPreset) {
            OverrideTargetResolver.resolve(targetPreset) { File(it).isFile }
        }
        Text("覆盖范围", fontSize = 16.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OverrideTargetPreset.values().forEach { preset ->
                val selected = targetPreset == preset
                TextButton(
                    text = preset.label,
                    onClick = { targetPreset = preset },
                    modifier = Modifier.padding(end = 2.dp),
                    colors = if (selected) ButtonDefaults.textButtonColorsPrimary()
                    else ButtonDefaults.textButtonColors(),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = "将联动覆盖 ${resolvedTargets.activeTargets.size} 个字体：" +
                resolvedTargets.activeTargets.joinToString("、") { it.fileName },
            fontSize = 13.sp,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "可缓解 Google Play / Instagram 等应用简繁及中韩汉字混杂；仅覆盖设备已存在的 MiSans*VF.ttf，不触碰 NotoSansCJK.ttc",
            fontSize = 12.sp,
            color = colors.onSurfaceVariantSummary,
        )
        if (resolvedTargets.skippedMissingTargets.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = "已跳过设备缺少的字体：${resolvedTargets.skippedMissingTargets.joinToString("、") { it.fileName }}",
                fontSize = 12.sp,
                color = colors.error,
            )
        }
        Spacer(Modifier.height(16.dp))
        if (snapshot == null) {
            if (statusLoading) {
                Text("正在检查运行环境…", fontSize = 14.sp, color = colors.onSurfaceVariantSummary)
                return@Column
            }
            Text(
                text = "环境检查未完成：${statusError ?: "请重新检查手机是否支持更换字体"}。检查需要 Root 权限，不会修改系统文件。",
                fontSize = 14.sp,
                color = colors.error,
            )
            Spacer(Modifier.height(12.dp))
            TextButton(
                text = "重新检查",
                onClick = onRefreshStatus, enabled = !statusLoading && !actionBusy,
                modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.textButtonColorsPrimary(),
            )
            return@Column
        }

        val preflight = snapshot.preflight
        val status = snapshot.status
        val busy = statusLoading || actionBusy
        val needsRecord = snapshot.rootGranted && snapshot.ctlExecutable && preflight != null &&
            !preflight.themeOverride && !preflight.moduleDisabled &&
            (status?.baseline == BaselineKind.ABSENT ||
                preflight.configFingerprintStatus != ConfigFingerprintStatus.MATCH || !preflight.baselineXmlReady)
        val reasons = buildList {
            if (!snapshot.error.isNullOrBlank()) add(snapshot.error)
            if (!parsedFile.deployability.deployable) add("这款字体只能预览，请在文件信息里查看原因")
            if (parsedFile.containerType != FontContainerType.TTF) add("请使用 TTF 文件，修改扩展名无法转换字体格式")
            if (faceIndex != 0 || parsedFile.faces.getOrNull(faceIndex) == null) add("请选择文件中的第一款字体")
            if (validation.resolvedMapping == null) add("粗细设置无效，请在高级选项中恢复默认设置")
            when {
                !snapshot.rootGranted -> add("尚未授权 Root，请先在 SukiSU Ultra 中允许")
                !snapshot.ctlExecutable -> add("请在 SukiSU Ultra 中安装或更新字体模块，然后重启手机")
                preflight == null || status == null -> add("无法完成检查，请刷新或更新字体模块")
                else -> {
                    if (preflight.moduleDisabled || status.moduleDisabled) add("请在 SukiSU Ultra 中启用字体模块并重启")
                    if (preflight.themeOverride) add("检测到正在使用主题字体，请先到主题壁纸恢复默认字体")
                    if (!snapshot.vfsRuleStatus.isMountChannelReady) add("请在 Hybrid Mount 中为字体模块设置 VFS 模式")
                    if (preflight.configFingerprintStatus == ConfigFingerprintStatus.CHANGED ||
                        preflight.configFingerprintStatus == ConfigFingerprintStatus.UNKNOWN) {
                        add("系统配置有变化或无法确认，请先重新记录系统状态")
                    }
                    if (validation.needsXmlOverlay && !preflight.baselineXmlReady) add("缺少原始配置备份，请先重新记录系统状态")
                    if (preflight.warnings.isNotEmpty() || status.warnings.isNotEmpty()) add("状态信息不完整，请刷新并查看技术诊断信息")
                }
            }
            if (isEmpty() && !validation.canDeploy) add("方案未通过检查，请展开查看检查详情")
        }
        if (reasons.isNotEmpty()) {
            NoticeBanner("暂时无法应用", reasons.joinToString("\n"), UiTone.ERROR)
            if (snapshot.vfsRuleStatus.isCompatibilityFallback) {
                Text("兼容模式会全局关闭隐藏，影响其他模块的 Root 隐藏，推荐改用 VFS 规则。", color = colors.error)
            }
            if (!validation.resolvedMapping?.warnings.isNullOrEmpty()) {
                Text("部分粗细设置可能与预期不同，请查看检查详情。", color = colors.error)
            }
            if (validation.blockers.isNotEmpty() || validation.warnings.isNotEmpty()) {
                var details by remember(snapshot) { mutableStateOf(false) }
                TextButton(text = if (details) "收起检查详情" else "查看检查详情", onClick = { details = !details })
                if (details) Text((validation.blockers + validation.warnings).joinToString("\n"), fontSize = 13.sp)
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(text = if (statusLoading) "正在检查…" else "重新检查",
                    enabled = !busy, onClick = onRefreshStatus, modifier = Modifier.weight(1f))
                if (needsRecord) {
                    TextButton(text = "重新记录系统状态", enabled = !busy,
                        onClick = onRecordBaseline, modifier = Modifier.weight(1f))
                }
            }
            return@Column
        }

        if (status?.hasPending == true) {
            Text(if (status.pending.isClear) "重启后将恢复系统默认字体" else "已有方案等待重启，取消后可保存其他方案")
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(text = "取消待生效", onClick = onCancelPending, modifier = Modifier.weight(1f),
                    enabled = !busy && snapshot.rootGranted && snapshot.ctlExecutable)
                TextButton(text = "立即重启", onClick = {
                    onDismissSheet()
                    onRequestReboot()
                }, enabled = !busy && snapshot.readyForSwitch(), modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary())
            }
        } else {
            Text("方案会单独保存，重启后生效，重启前可随时取消，绝不自动重启。", fontSize = 14.sp,
                color = colors.onSurfaceVariantSummary)
            Spacer(Modifier.height(12.dp))
            TextButton(
                text = if (actionBusy) "正在处理…" else "保存方案（重启后生效）",
                onClick = { onPublish(parsedFile, fontFile, faceIndex, mappingConfig, snapshot, targetPreset) },
                enabled = !busy && validation.canDeploy && snapshot.readyForSwitch(),
                modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.textButtonColorsPrimary(),
            )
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
