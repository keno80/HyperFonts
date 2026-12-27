package com.hyper.fonts.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hyper.fonts.ctl.DeviceModuleSnapshot
import com.hyper.fonts.data.FontLibraryRepository
import com.hyper.fonts.data.ImportedFontRecord
import com.hyper.fonts.instancer.StaticInstanceResult
import com.hyper.fonts.scheme.WeightMappingConfig
import com.hyper.fonts.sfnt.BlockCoverage
import com.hyper.fonts.sfnt.DeployabilityStatus
import com.hyper.fonts.sfnt.FontFaceInfo
import com.hyper.fonts.sfnt.ParsedFontFile
import com.hyper.fonts.sfnt.SfntCoverageSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun FontPreviewScreen(
    record: ImportedFontRecord,
    repository: FontLibraryRepository,
    statusSnapshot: DeviceModuleSnapshot?,
    statusLoading: Boolean,
    actionBusy: Boolean,
    actionFeedback: String?,
    actionFeedbackIsError: Boolean,
    onRefreshStatus: () -> Unit,
    onPublishScheme: (ParsedFontFile, File, Int, WeightMappingConfig, DeviceModuleSnapshot) -> Unit,
    onRecordBaseline: () -> Unit,
    onCancelPending: () -> Unit,
    onRebootDevice: () -> Unit,
    instantiating: Boolean,
    instantiateResult: StaticInstanceResult?,
    onInstantiateStatic: (ImportedFontRecord, Int, Map<String, Float>) -> Unit,
    onOpenGeneratedFont: (ImportedFontRecord) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MiuixTheme.colorScheme
    var parsed: ParsedFontFile? by remember(record.id) { mutableStateOf(null) }
    var parseError: String? by remember(record.id) { mutableStateOf(null) }
    var faceIndex by remember(record.id) { mutableIntStateOf(0) }

    LaunchedEffect(record.id) {
        val result = withContext(Dispatchers.IO) {
            runCatching { repository.store.inspectFont(record) }
        }
        parsed = result.getOrNull()
        parseError = result.exceptionOrNull()?.message
        faceIndex = 0
    }

    LaunchedEffect(parsed) {
        val faceCount = parsed?.faces?.size ?: 0
        if (faceCount > 0 && faceIndex !in 0 until faceCount) faceIndex = 0
    }

    val face: FontFaceInfo? = parsed?.faces?.getOrNull(faceIndex)
    val axisValues = remember(record.id, faceIndex) { mutableStateMapOf<String, Float>() }
    LaunchedEffect(face) {
        if (face != null) {
            axisValues.clear()
            axisValues.putAll(PreviewMath.clampAxisValues(face.axes, emptyMap()))
        }
    }

    var previewText by remember(record.id) { mutableStateOf(SfntCoverageSpec.SAMPLE_TEXT) }
    var fontSizeSp by remember(record.id) { mutableFloatStateOf(22f) }
    var mappingConfig by remember(record.id) { mutableStateOf(WeightMappingConfig()) }
    var previewFontFamily by remember(record.id, faceIndex) { mutableStateOf<FontFamily?>(null) }
    var typefaceError by remember(record.id, faceIndex) { mutableStateOf<String?>(null) }
    val axisSnapshot = axisValues.toMap()

    LaunchedEffect(record.id, faceIndex, face, axisSnapshot) {
        val currentParsed = parsed
        val currentFace = face
        if (currentParsed == null || currentFace == null) {
            previewFontFamily = null
            typefaceError = null
            return@LaunchedEffect
        }
        val result = PreviewTypefaceLoader.load(
            file = repository.store.fontFileFor(record),
            containerType = currentParsed.containerType,
            face = currentFace,
            axisValues = axisSnapshot,
        )
        previewFontFamily = result.fontFamily
        typefaceError = result.errorMessage
    }

    val wghtAxis = face?.axes?.firstOrNull { it.tag == "wght" }
    val weightSteps = remember(wghtAxis) {
        wghtAxis?.let { PreviewMath.sampleWeightSteps(it) } ?: emptyList()
    }
    val nonWeightAxes = axisValues.filterKeys { it != "wght" }.toMap()
    var ladderFamilies by remember(record.id, faceIndex) { mutableStateOf<Map<Float, FontFamily>>(emptyMap()) }

    LaunchedEffect(record.id, faceIndex, face, nonWeightAxes, weightSteps) {
        val currentParsed = parsed
        val currentFace = face
        if (currentParsed == null || currentFace == null || wghtAxis == null) {
            ladderFamilies = emptyMap()
            return@LaunchedEffect
        }
        val file = repository.store.fontFileFor(record)
        ladderFamilies = weightSteps.associateWith { step ->
            val merged = axisValues.toMap() + ("wght" to step)
            PreviewTypefaceLoader.load(file, currentParsed.containerType, currentFace, merged).fontFamily
        }.mapNotNull { (step, family) -> family?.let { step to it } }.toMap()
    }

    val parsedFile = parsed
    if (parseError != null) {
        LazyColumn(
            modifier = modifier.fillMaxWidth(),
            contentPadding = PaddingValues(16.dp),
        ) {
            item {
                Card(insideMargin = PaddingValues(16.dp)) {
                    Text("无法解析字体文件：$parseError", fontSize = 14.sp, color = colors.error)
                }
            }
        }
        return
    }

    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { SmallTitle(text = "基础信息与可部署性评估", modifier = Modifier.padding(top = 4.dp)) }
        item {
            Card(insideMargin = PaddingValues(16.dp)) {
                if (parsedFile == null || face == null) {
                    Text("正在解析字体…", fontSize = 14.sp, color = colors.onSurfaceVariantSummary)
                } else {
                    InfoRow("显示名", displayNameOf(record))
                    InfoRow("族名", face.familyName ?: "未知")
                    InfoRow("中文族名", face.chineseFamilyName ?: "未知")
                    InfoRow("子族名", face.subfamilyName ?: "未知")
                    InfoRow("版本", face.versionString ?: "未知")
                    InfoRow("PostScript 名", face.postScriptName ?: "未知")
                    InfoRow("容器类型", parsedFile.containerType.name)
                    InfoRow("文件大小", PreviewMath.formatFileSize(parsedFile.fileSizeBytes))
                    InfoRow("SHA-256", "${parsedFile.sha256.take(16)}…")
                    val weightText = buildString {
                        append(face.weightClass?.toString() ?: "未知")
                        if (face.isBold) append(" · 粗体")
                        if (face.isItalic) append(" · 斜体")
                    }
                    InfoRow("OS/2 usWeightClass", weightText)
                    Spacer(Modifier.height(8.dp))
                    HorizontalDivider()
                    Spacer(Modifier.height(8.dp))
                    InfoRow(
                        label = "可部署性",
                        value = deployabilityLabel(parsedFile.deployability.status),
                        valueColor = if (parsedFile.deployability.status == DeployabilityStatus.READY) colors.primary else colors.error,
                    )
                    parsedFile.deployability.reasons.forEach { reason ->
                        Spacer(Modifier.height(4.dp))
                        Text("• $reason", fontSize = 12.sp, color = colors.onSurfaceVariantSummary)
                    }
                }
            }
        }

        if (parsedFile != null && parsedFile.faces.size > 1) {
            item {
                SmallTitle(text = "TTC 字面选择（${parsedFile.faces.size} 个字面）")
            }
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    parsedFile.faces.forEach { candidate ->
                        val selected = candidate.index == faceIndex
                        TextButton(
                            text = "#${candidate.index} · " +
                                (candidate.familyName ?: "未命名") +
                                (candidate.subfamilyName?.let { " ($it)" } ?: ""),
                            onClick = { faceIndex = candidate.index },
                            modifier = Modifier.padding(end = 4.dp),
                            colors = if (selected) ButtonDefaults.textButtonColorsPrimary()
                            else ButtonDefaults.textButtonColors(),
                        )
                    }
                }
            }
        }

        item { SmallTitle(text = "实时预览") }
        item {
            Card(insideMargin = PaddingValues(16.dp)) {
                TextField(
                    value = previewText,
                    onValueChange = { previewText = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = "自定义混排预览文本",
                    minLines = 3,
                    maxLines = 6,
                    textStyle = TextStyle(
                        color = colors.onSurface,
                        fontFamily = previewFontFamily,
                        fontSize = fontSizeSp.sp,
                        lineHeight = (fontSizeSp * 1.35f).sp,
                    ),
                )
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(text = "恢复默认样例", onClick = { previewText = SfntCoverageSpec.SAMPLE_TEXT })
                }
                if (typefaceError != null) {
                    Spacer(Modifier.height(4.dp))
                    Text("Typeface 构建失败：$typefaceError", fontSize = 12.sp, color = colors.error)
                }
                Spacer(Modifier.height(10.dp))
                HorizontalDivider()
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "字号：${fontSizeSp.roundToInt()} sp",
                    fontSize = 13.sp,
                    color = colors.onSurfaceVariantSummary,
                )
                Spacer(Modifier.height(4.dp))
                Slider(
                    value = fontSizeSp,
                    onValueChange = { fontSizeSp = it },
                    valueRange = 12f..48f,
                    steps = 36,
                )
                Spacer(Modifier.height(12.dp))
                HorizontalDivider()
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "标题 22sp · HyperFonts 字体预览",
                    fontSize = 22.sp,
                    fontFamily = previewFontFamily,
                    color = colors.onSurface,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "正文 15sp · 今天 09:41，电量 85% · HyperFonts 你好，世界！",
                    fontSize = 15.sp,
                    fontFamily = previewFontFamily,
                    color = colors.onSurface,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "09:41 · 85% · ￥128.00",
                    fontSize = 15.sp,
                    fontFamily = previewFontFamily,
                    color = colors.onSurface,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "生僻字与 Emoji：𠮷 😊",
                    fontSize = 15.sp,
                    fontFamily = previewFontFamily,
                    color = colors.onSurface,
                )
            }
        }

        item { SmallTitle(text = "可变轴试调") }
        item {
            Card(insideMargin = PaddingValues(16.dp)) {
                if (face == null) {
                    Text("等待字体解析…", fontSize = 13.sp, color = colors.onSurfaceVariantSummary)
                } else if (!face.isVariable) {
                    Text(
                        text = "静态字体不含 fvar 可变轴（usWeightClass = ${face.weightClass ?: "未知"}），" +
                            "首版不做人工笔画扩张或收缩。",
                        fontSize = 13.sp,
                        color = colors.onSurfaceVariantSummary,
                    )
                } else {
                    PreviewMath.orderAxesForDisplay(face.axes).forEach { axis ->
                        val current = PreviewMath.clampAxisValues(face.axes, axisSnapshot)[axis.tag]
                            ?: axis.defaultValue
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "${axis.tag} · ${axis.displayName ?: axis.tag}",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.onSurface,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "范围 ${formatAxisNumber(axis.minValue)} – ${formatAxisNumber(axis.maxValue)}" +
                                " · 当前 ${formatAxisNumber(current)}",
                            fontSize = 12.sp,
                            color = colors.onSurfaceVariantSummary,
                        )
                        if (axis.minValue < axis.maxValue) {
                            Slider(
                                value = current,
                                onValueChange = { newValue ->
                                    axisValues[axis.tag] = newValue.coerceIn(axis.minValue, axis.maxValue)
                                },
                                valueRange = axis.minValue..axis.maxValue,
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    TextButton(
                        text = "重置默认轴",
                        onClick = {
                            axisValues.clear()
                            axisValues.putAll(PreviewMath.clampAxisValues(face.axes, emptyMap()))
                        },
                    )
                    if (face.namedInstances.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        HorizontalDivider()
                        Spacer(Modifier.height(8.dp))
                        Text("命名实例", fontSize = 13.sp, color = colors.onSurfaceVariantSummary)
                        Spacer(Modifier.height(4.dp))
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            face.namedInstances.forEach { instance ->
                                TextButton(
                                    text = instance.displayName
                                        ?: instance.coordinates.entries.joinToString(", ") { "${it.key}=${it.value}" },
                                    onClick = {
                                        axisValues.clear()
                                        axisValues.putAll(
                                            PreviewMath.clampAxisValues(face.axes, instance.coordinates),
                                        )
                                    },
                                )
                            }
                        }
                    }
                    if (wghtAxis != null && weightSteps.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        HorizontalDivider()
                        Spacer(Modifier.height(8.dp))
                        Text("多字重阶梯对比预览", fontSize = 13.sp, color = colors.onSurfaceVariantSummary)
                        weightSteps.forEach { step ->
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "wght ${step.roundToInt()} · 今天你好 HyperFonts 𠮷",
                                fontSize = 20.sp,
                                fontFamily = ladderFamilies[step],
                                color = colors.onSurface,
                            )
                        }
                    }
                }
            }
        }

        item {
            WeightMappingSection(
                wghtAxis = wghtAxis,
                mappingConfig = mappingConfig,
                onMappingConfigChange = { mappingConfig = it },
                onApplyPreviewWght = { value ->
                    if (wghtAxis != null) {
                        axisValues["wght"] = value.coerceIn(wghtAxis.minValue, wghtAxis.maxValue)
                    }
                },
                originalDisplayName = record.originalDisplayName,
                currentPreviewWght = axisSnapshot["wght"] ?: wghtAxis?.defaultValue,
                staticWeightClass = face?.weightClass,
                faceAxes = face?.axes ?: emptyList(),
                containerType = parsedFile?.containerType,
                faceIndex = faceIndex,
                faceCount = parsedFile?.faces?.size ?: 1,
                currentAxisValues = axisSnapshot,
                actionBusy = actionBusy,
                instantiating = instantiating,
                instantiateResult = instantiateResult,
                onInstantiateStatic = { requested -> onInstantiateStatic(record, faceIndex, requested) },
                onOpenGeneratedFont = onOpenGeneratedFont,
            )
        }

        item {
            SchemePublishSection(
                parsedFile = parsedFile,
                fontFile = repository.store.fontFileFor(record),
                faceIndex = faceIndex,
                mappingConfig = mappingConfig,
                statusSnapshot = statusSnapshot,
                statusLoading = statusLoading,
                actionBusy = actionBusy,
                actionFeedback = actionFeedback,
                actionFeedbackIsError = actionFeedbackIsError,
                onRefreshStatus = onRefreshStatus,
                onPublish = onPublishScheme,
                onRecordBaseline = onRecordBaseline,
                onCancelPending = onCancelPending,
                onRebootDevice = onRebootDevice,
            )
        }

        item { SmallTitle(text = "字符覆盖与缺字诊断") }
        item {
            Card(insideMargin = PaddingValues(16.dp)) {
                if (face == null) {
                    Text("等待字体解析…", fontSize = 13.sp, color = colors.onSurfaceVariantSummary)
                } else {
                    val coverage = face.sampleCoverage
                    Text(
                        text = "默认混排样例覆盖：${coverage.supportedCount} / ${coverage.totalUnique}" +
                            "（${formatPercent(coverage.coverageRatio)}）",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.onSurface,
                    )
                    if (coverage.missingCodePoints.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "缺失字符（${coverage.missingCodePoints.size}）：",
                            fontSize = 12.sp,
                            color = colors.error,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = coverage.missingCodePoints.joinToString("  ") { cp ->
                                val glyph = if (Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else "?"
                                "$glyph ${String.format(Locale.US, "U+%04X", cp)}"
                            },
                            fontSize = 12.sp,
                            color = colors.error,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    HorizontalDivider()
                    Spacer(Modifier.height(8.dp))
                    val blocks = coverageBlocksOf(face)
                    blocks.forEach { block ->
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "${block.label}：${block.supported} / ${block.total}" +
                                "（${formatPercent(block.ratio)}）",
                            fontSize = 12.sp,
                            color = colors.onSurfaceVariantSummary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InfoRow(
    label: String,
    value: String,
    valueColor: androidx.compose.ui.graphics.Color? = null,
) {
    val colors = MiuixTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(end = 12.dp),
            fontSize = 13.sp,
            color = colors.onSurfaceVariantSummary,
        )
        Text(
            text = value,
            modifier = Modifier.weight(1f),
            fontSize = 13.sp,
            color = valueColor ?: colors.onSurface,
            textAlign = TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun formatAxisNumber(value: Float): String =
    if (value == value.roundToInt().toFloat()) value.roundToInt().toString()
    else String.format(Locale.US, "%.1f", value)

private fun formatPercent(ratio: Double): String = String.format(Locale.US, "%.1f%%", ratio * 100.0)

private fun coverageBlocksOf(face: FontFaceInfo): List<BlockCoverage> =
    face.blockCoverages.ifEmpty {
        SfntCoverageSpec.COVERAGE_BLOCKS.map { spec ->
            BlockCoverage(
                key = spec.key,
                label = spec.label,
                supported = face.cmap.countIn(spec.firstCodePoint, spec.lastCodePoint),
                total = spec.lastCodePoint.toLong() - spec.firstCodePoint.toLong() + 1L,
            )
        }
    }
