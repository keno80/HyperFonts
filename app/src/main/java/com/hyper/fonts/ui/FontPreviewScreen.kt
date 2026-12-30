package com.hyper.fonts.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hyper.fonts.ctl.DeviceModuleSnapshot
import com.hyper.fonts.data.FontLibraryRepository
import com.hyper.fonts.data.ImportedFontRecord
import com.hyper.fonts.instancer.MetricsCalibrationResult
import com.hyper.fonts.instancer.StaticInstanceResult
import com.hyper.fonts.scheme.OverrideTargetPreset
import com.hyper.fonts.scheme.WeightMappingConfig
import com.hyper.fonts.sfnt.BlockCoverage
import com.hyper.fonts.sfnt.DeployabilityStatus
import com.hyper.fonts.sfnt.FontFaceInfo
import com.hyper.fonts.sfnt.ParsedFontFile
import com.hyper.fonts.sfnt.SfntCoverageSpec
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.TabRow
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Close
import top.yukonga.miuix.kmp.icon.extended.Reset
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowBottomSheet

private data class PreviewSpecimenSection(val header: String, val body: String)

private val PREVIEW_SPECIMEN_SECTIONS = listOf(
    PreviewSpecimenSection(
        header = "— 🧀🍉 中文 🍭🧁 —",
        body = """
            我饿了，果然聪明可爱和漂亮都不能当饭吃。
            我饿了，果然聪明可爱和漂亮都不能当饭吃。
            我饿了，果然聪明可爱和漂亮都不能当饭吃。
            我饿了，果然聪明可爱和漂亮都不能当饭吃。
            我饿了，果然聪明可爱和漂亮都不能当饭吃。
            我饿了，果然聪明可爱和漂亮都不能当饭吃。
        """.trimIndent(),
    ),
    PreviewSpecimenSection(
        header = "— 🍗🥗 英文 🍔🍠 —",
        body = """
            Never mind, I'll find someone like you.
            I wish nothing but the best,for you too.
            Never mind, I'll find someone like you.
            I wish nothing but the best,for you too.
            Never mind, I'll find someone like you.
            I wish nothing but the best,for you too.
            You will still be your favorite lover.
        """.trimIndent(),
    ),
    PreviewSpecimenSection(
        header = "— 🍜🌯 韩文 🥪🍒 —",
        body = "“내가 그에게 비고가 달인데 나중에 그가 왜 그러냐고 묻자, 나는 해저월이 천상월이기 때문이라고 웃었다.그는 알아듣지 못했다는 것을 표시하고 나도 설명을 하지 않았다.”해저월은 하늘의 달이고 눈앞에 있는 사람은 속사람”이다.",
    ),
    PreviewSpecimenSection(
        header = "— 🍨🍫 Emoji 表情 🥜🍯 —",
        body = "🥰🥳🤩🧜🏻‍♀️🧜🏻‍♂️🧚🏻‍♀️🧚🏻‍♂️🐰🦄🐬🐳🐋🦌🦢🎂🍻🍶🚑🚒🚓🛵🎠🔮🔭🛁🛏️🧸🎈🎏🎀🎊🎉🎎🏮💖💕",
    ),
    PreviewSpecimenSection(
        header = "— ☕🥧 颜文字 🥮🧋 —",
        body = """
            (*^ω^*)  ٩(๑•̀.₃•́๑)۶  ٩(•̀o•́)۶  ▽(•̀o•́)▽♡  ε=(•́ω•̀)=з
            [°ᴥ°]  ʕ•̫͡•ʕ•̫͡•ʔ  •̀.̫•́✧  ฅ՞•ﻌ•՞ฅ♡
        """.trimIndent(),
    ),
    PreviewSpecimenSection(
        header = "— 🍿🍥 数字&符号 🍛🍕 —",
        body = "1234567890 ，。？！：、…… 〔〕[]「」@/&%#$^*",
    ),
)
private val PREVIEW_MODES = listOf("综合样张", "生僻字")
private const val RARE_CHARS_PREVIEW_TEXT = "𠮷 𪚥 𠀀 龘 靐 齉 麤\nCJK 扩展 A / B · 生僻字覆盖诊断"
private val DETAIL_TABS = listOf("粗细调节", "基线校准", "字符覆盖", "文件信息")
private const val DEFAULT_PREVIEW_SIZE = 15f

@Composable
fun FontPreviewScreen(
    record: ImportedFontRecord,
    repository: FontLibraryRepository,
    statusSnapshot: DeviceModuleSnapshot?,
    statusLoading: Boolean,
    statusError: String? = null,
    actionBusy: Boolean,
    deploySheetOpen: Boolean,
    onDeploySheetOpenChange: (Boolean) -> Unit,
    onRefreshStatus: () -> Unit,
    onPublishScheme: (ParsedFontFile, File, Int, WeightMappingConfig, DeviceModuleSnapshot, OverrideTargetPreset) -> Unit,
    onRecordBaseline: () -> Unit,
    onCancelPending: () -> Unit,
    onRequestReboot: () -> Unit,
    instantiating: Boolean,
    instantiateResult: StaticInstanceResult?,
    onInstantiateStatic: (ImportedFontRecord, Int, Map<String, Float>) -> Unit,
    calibratingMetrics: Boolean,
    metricsCalibrationResult: MetricsCalibrationResult?,
    onCalibrateMetrics: (ImportedFontRecord, Float) -> Unit,
    onOpenGeneratedFont: (ImportedFontRecord) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MiuixTheme.colorScheme
    var parsed: ParsedFontFile? by remember(record.id) { mutableStateOf(null) }
    var parseError: String? by remember(record.id) { mutableStateOf(null) }
    var faceIndex by remember(record.id) { mutableIntStateOf(0) }
    var detailTab by remember(record.id) { mutableIntStateOf(0) }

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

    var scenarioIndex by remember(record.id) { mutableIntStateOf(0) }
    var editCustom by remember(record.id) { mutableStateOf(false) }
    var customText by remember(record.id) { mutableStateOf(SfntCoverageSpec.SAMPLE_TEXT) }
    var fontSizeSp by remember(record.id) { mutableFloatStateOf(DEFAULT_PREVIEW_SIZE) }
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
    var ladderFamilies by remember(record.id, faceIndex) {
        mutableStateOf<Map<Float, FontFamily>>(emptyMap())
    }
    val nonWeightKey = axisSnapshot.filterKeys { it != "wght" }
        .toList().sortedBy { it.first }.toString()
    LaunchedEffect(record.id, faceIndex, face, nonWeightKey, weightSteps) {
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

    Column(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (parseError != null) {
                item {
                    NoticeBanner(
                        modifier = Modifier.sectionCard(),
                        title = "无法解析字体文件",
                        detail = parseError ?: "未知错误",
                        tone = UiTone.ERROR,
                    )
                }
            }

            if (parsedFile != null && parsedFile.faces.size > 1) {
                item {
                    Card(modifier = Modifier.sectionCard(), insideMargin = PaddingValues(16.dp)) {
                        Text(
                            text = "选择字体（共 ${parsedFile.faces.size} 款）",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.onSurfaceVariantSummary,
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            parsedFile.faces.forEach { candidate ->
                                val selected = candidate.index == faceIndex
                                TextButton(
                                    text = "#${candidate.index} · " +
                                        (candidate.familyName ?: "未命名") +
                                        (candidate.subfamilyName?.let { " ($it)" } ?: ""),
                                    onClick = { faceIndex = candidate.index },
                                    colors = if (selected) ButtonDefaults.textButtonColorsPrimary()
                                    else ButtonDefaults.textButtonColors(),
                                )
                            }
                        }
                    }
                }
            }

            item {
                Card(modifier = Modifier.sectionCard(), insideMargin = PaddingValues(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "实时字形预览",
                            modifier = Modifier.weight(1f),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.onSurfaceVariantSummary,
                        )
                        StatusPill(
                            text = "${parsed?.containerType?.name ?: record.containerType.name} · " +
                                if (face?.isVariable == true) "可变" else "静态",
                            tone = if (face?.isVariable == true) UiTone.NEUTRAL else UiTone.HIGHLIGHT,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        PREVIEW_MODES.forEachIndexed { index, label ->
                            val selected = !editCustom && scenarioIndex == index
                            TextButton(
                                text = label,
                                onClick = { scenarioIndex = index; editCustom = false },
                                colors = if (selected) ButtonDefaults.textButtonColorsPrimary()
                                else ButtonDefaults.textButtonColors(),
                            )
                        }
                        TextButton(
                            text = "自定义",
                            onClick = { editCustom = !editCustom },
                            colors = if (editCustom) ButtonDefaults.textButtonColorsPrimary()
                            else ButtonDefaults.textButtonColors(),
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = colors.surface,
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        if (!editCustom && scenarioIndex == 0) {
                            Column(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(16.dp),
                            ) {
                                PREVIEW_SPECIMEN_SECTIONS.forEach { section ->
                                    Column {
                                        Text(
                                            text = section.header,
                                            fontFamily = previewFontFamily,
                                            fontSize = (fontSizeSp * 0.92f).coerceIn(12f, 24f).sp,
                                            fontWeight = FontWeight.Medium,
                                            color = colors.onSurfaceVariantSummary,
                                        )
                                        Text(
                                            text = section.body,
                                            modifier = Modifier.padding(top = 6.dp),
                                            fontFamily = previewFontFamily,
                                            fontSize = fontSizeSp.sp,
                                            lineHeight = (fontSizeSp * 1.55f).sp,
                                            color = colors.onSurface,
                                        )
                                    }
                                }
                            }
                        } else {
                            Text(
                                text = if (editCustom) customText else RARE_CHARS_PREVIEW_TEXT,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
                                fontFamily = previewFontFamily,
                                fontSize = fontSizeSp.sp,
                                lineHeight = (fontSizeSp * 1.45f).sp,
                                color = colors.onSurface,
                            )
                        }
                    }
                    if (typefaceError != null) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "无法加载这款字体，当前预览使用系统默认字体",
                            fontSize = 12.sp,
                            color = colors.error,
                        )
                    }
                    if (editCustom) {
                        Spacer(Modifier.height(10.dp))
                        TextField(
                            value = customText,
                            onValueChange = { customText = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = "自定义混排预览文本",
                            minLines = 3,
                            maxLines = 6,
                            textStyle = TextStyle(
                                color = colors.onSurface,
                                fontFamily = previewFontFamily,
                                fontSize = 15.sp,
                            ),
                        )
                        Spacer(Modifier.height(4.dp))
                        TextButton(
                            text = "恢复默认",
                            onClick = { customText = SfntCoverageSpec.SAMPLE_TEXT },
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "字号 ${fontSizeSp.roundToInt()}sp",
                            modifier = Modifier.padding(end = 8.dp),
                            fontSize = 12.sp,
                            color = colors.onSurfaceVariantSummary,
                        )
                        Slider(
                            value = fontSizeSp,
                            onValueChange = { fontSizeSp = it },
                            modifier = Modifier.weight(1f),
                            valueRange = 12f..36f,
                            steps = 24,
                        )
                        IconButton(onClick = { fontSizeSp = DEFAULT_PREVIEW_SIZE }) {
                            Icon(MiuixIcons.Reset, contentDescription = "重置字号")
                        }
                    }
                }
            }

            item {
                TabRow(
                    modifier = Modifier.sectionCard(),
                    tabs = DETAIL_TABS,
                    selectedTabIndex = detailTab,
                    onTabSelected = { detailTab = it },
                )
            }

            when (detailTab) {
                0 -> {
                    item {
                        Card(modifier = Modifier.sectionCard(), insideMargin = PaddingValues(16.dp)) {
                            if (face == null) {
                                Text("等待字体解析…", fontSize = 13.sp, color = colors.onSurfaceVariantSummary)
                            } else if (!face.isVariable) {
                                Text(
                                    text = "这款字体的粗细是固定的，应用后不会随系统粗细滑块变化。",
                                    fontSize = 13.sp,
                                    color = colors.onSurfaceVariantSummary,
                                )
                            } else {
                                Column {
                                    PreviewMath.orderAxesForDisplay(face.axes).forEach { axis ->
                                        val current = PreviewMath.clampAxisValues(face.axes, axisSnapshot)[axis.tag]
                                            ?: axis.defaultValue
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                text = when (axis.tag) {
                                                    "wght" -> "字体粗细"
                                                    "wdth" -> "字体宽度"
                                                    else -> axis.displayName ?: axis.tag
                                                },
                                                modifier = Modifier.weight(1f),
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = colors.onSurface,
                                            )
                                            StatusPill(formatAxisNumber(current), UiTone.HIGHLIGHT)
                                        }
                                        Text(
                                            text = "范围 ${formatAxisNumber(axis.minValue)} – ${formatAxisNumber(axis.maxValue)}",
                                            fontSize = 11.sp,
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
                                        Spacer(Modifier.height(6.dp))
                                    }
                                    TextButton(
                                        text = "恢复默认设置",
                                        onClick = {
                                            axisValues.clear()
                                            axisValues.putAll(PreviewMath.clampAxisValues(face.axes, emptyMap()))
                                        },
                                    )
                                    if (face.namedInstances.isNotEmpty()) {
                                        Spacer(Modifier.height(8.dp))
                                        HorizontalDivider()
                                        Spacer(Modifier.height(8.dp))
                                        Text("预设样式", fontSize = 12.sp, color = colors.onSurfaceVariantSummary)
                                        Spacer(Modifier.height(4.dp))
                                        Row(
                                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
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
                                    if (weightSteps.isNotEmpty()) {
                                        Spacer(Modifier.height(8.dp))
                                        HorizontalDivider()
                                        Spacer(Modifier.height(8.dp))
                                        Text("粗细对比", fontSize = 12.sp, color = colors.onSurfaceVariantSummary)
                                        weightSteps.forEach { step ->
                                            Spacer(Modifier.height(4.dp))
                                            Text(
                                                text = "${step.roundToInt()} · 今天你好 HyperFonts 𠮷",
                                                fontSize = 18.sp,
                                                fontFamily = ladderFamilies[step],
                                                color = colors.onSurface,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (face?.isVariable == true) item {
                        SmallTitle(text = "应用方式")
                    }
                    if (face?.isVariable == true) item {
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
                            faceAxes = face.axes,
                            containerType = parsed?.containerType,
                            faceIndex = faceIndex,
                            faceCount = parsed?.faces?.size ?: 1,
                            currentAxisValues = axisSnapshot,
                            actionBusy = actionBusy,
                            instantiating = instantiating,
                            instantiateResult = instantiateResult,
                            onInstantiateStatic = { requested -> onInstantiateStatic(record, faceIndex, requested) },
                            onOpenGeneratedFont = onOpenGeneratedFont,
                        )
                    }
                }

                1 -> {
                    item {
                        BaselineCalibrationSection(
                            record = record,
                            parsed = parsedFile,
                            face = face,
                            previewFontFamily = previewFontFamily,
                            calibrating = calibratingMetrics,
                            actionBusy = actionBusy,
                            calibrationResult = metricsCalibrationResult,
                            onCalibrateMetrics = { shift -> onCalibrateMetrics(record, shift) },
                            onOpenGeneratedFont = onOpenGeneratedFont,
                        )
                    }
                }

                2 -> {
                    item {
                        if (face == null) {
                            Card(modifier = Modifier.sectionCard(), insideMargin = PaddingValues(16.dp)) {
                                Text("等待字体解析…", fontSize = 13.sp, color = colors.onSurfaceVariantSummary)
                            }
                        } else {
                            val coverage = face.sampleCoverage
                            Card(modifier = Modifier.sectionCard(), insideMargin = PaddingValues(16.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "混排样例覆盖率总览",
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = colors.onSurface,
                                        )
                                        Text(
                                            text = "${coverage.supportedCount} / ${coverage.totalUnique} 字符",
                                            modifier = Modifier.padding(top = 2.dp),
                                            fontSize = 11.sp,
                                            color = colors.onSurfaceVariantSummary,
                                        )
                                    }
                                    StatusPill(
                                        formatPercent(coverage.coverageRatio),
                                        if (coverage.missingCodePoints.isEmpty()) UiTone.HIGHLIGHT else UiTone.WARNING,
                                    )
                                }
                                Spacer(Modifier.height(10.dp))
                                CoverageBar(coverage.coverageRatio, low = coverage.missingCodePoints.isNotEmpty())
                                if (coverage.missingCodePoints.isNotEmpty()) {
                                    Spacer(Modifier.height(10.dp))
                                    StatusPill(
                                        text = "缺失 ${coverage.missingCodePoints.size} 字：" +
                                            coverage.missingCodePoints.take(12).joinToString(" ") { cp ->
                                                val glyph = if (Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else "?"
                                                "$glyph ${String.format(Locale.US, "U+%04X", cp)}"
                                            },
                                        tone = UiTone.ERROR,
                                    )
                                } else {
                                    Spacer(Modifier.height(8.dp))
                                    StatusPill("全覆盖 · 混排样例无缺字", UiTone.HIGHLIGHT)
                                }
                            }
                        }
                    }
                    item {
                        Card(modifier = Modifier.sectionCard(), insideMargin = PaddingValues(16.dp)) {
                            Text("8 个 Unicode 区块覆盖", modifier = Modifier.padding(bottom = 6.dp))
                            val blocks = face?.let { coverageBlocksOf(it) } ?: emptyList()
                            blocks.forEach { block ->
                                Spacer(Modifier.height(8.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = block.label,
                                        modifier = Modifier.weight(1f),
                                        fontSize = 12.sp,
                                        color = colors.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "${block.supported} / ${block.total} · ${formatPercent(block.ratio)}",
                                        fontSize = 11.sp,
                                        color = if (block.ratio < 0.8) colors.error else colors.onSurfaceVariantSummary,
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                CoverageBar(block.ratio, low = block.ratio < 0.8)
                            }
                        }
                    }
                }

                3 -> {
                    if (parsedFile == null || face == null) {
                        item {
                            Card(modifier = Modifier.sectionCard(), insideMargin = PaddingValues(16.dp)) {
                                Text("正在解析字体…", fontSize = 13.sp, color = colors.onSurfaceVariantSummary)
                            }
                        }
                    } else {
                        item {
                            Card(modifier = Modifier.sectionCard(), insideMargin = PaddingValues(16.dp)) {
                                LabelValueRow("显示名", displayNameOf(record))
                                HorizontalDivider()
                                LabelValueRow("族名", face.familyName ?: "未知")
                                HorizontalDivider()
                                LabelValueRow("中文族名", face.chineseFamilyName ?: "未知")
                                HorizontalDivider()
                                LabelValueRow("子族名", face.subfamilyName ?: "未知")
                                HorizontalDivider()
                                LabelValueRow("版本", face.versionString ?: "未知")
                                HorizontalDivider()
                                LabelValueRow("PostScript 名", face.postScriptName ?: "未知")
                            }
                        }
                        item {
                            Card(modifier = Modifier.sectionCard(), insideMargin = PaddingValues(16.dp)) {
                                LabelValueRow("容器类型", parsedFile.containerType.name)
                                HorizontalDivider()
                                LabelValueRow("文件大小", PreviewMath.formatFileSize(parsedFile.fileSizeBytes))
                                HorizontalDivider()
                                Text("SHA-256", fontSize = 13.sp, color = colors.onSurfaceVariantSummary)
                                Text(parsedFile.sha256, fontSize = 13.sp)
                                typefaceError?.let { Text(it, color = colors.error) }
                                face.axes.forEach { axis ->
                                    LabelValueRow("fvar · ${axis.tag}", "${axis.minValue} – ${axis.maxValue}")
                                }
                                HorizontalDivider()
                                val weightText = buildString {
                                    append(face.weightClass?.toString() ?: "未知")
                                    if (face.isBold) append(" · 粗体")
                                    if (face.isItalic) append(" · 斜体")
                                }
                                LabelValueRow("OS/2 usWeightClass", weightText)
                            }
                        }
                        item {
                            NoticeBanner(
                                modifier = Modifier.sectionCard(),
                                title = "应用条件：${deployabilityLabel(parsedFile.deployability.status)}",
                                detail = parsedFile.deployability.reasons.joinToString("\n") { "• $it" },
                                tone = if (parsedFile.deployability.status == DeployabilityStatus.READY) {
                                    UiTone.HIGHLIGHT
                                } else {
                                    UiTone.ERROR
                                },
                            )
                        }
                    }
                }
            }
        }

        // Sticky bottom action bar
        Surface(modifier = Modifier.fillMaxWidth(), color = colors.surface) {
            Column {
                HorizontalDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 28.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = when {
                                !record.deployable -> "仅供预览"
                                wghtAxis != null -> "跟随系统粗细滑块"
                                else -> "固定当前粗细"
                            },
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = if (statusSnapshot?.status?.hasPending == true) {
                                "已有方案等待重启"
                            } else if (!record.deployable) {
                                "在文件信息中查看原因"
                            } else {
                                "保存后需重启手机"
                            },
                            fontSize = 11.sp,
                            color = if (statusSnapshot?.status?.hasPending == true) colors.error
                            else colors.onSurfaceVariantSummary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    TextButton(
                        text = if (record.deployable) "应用此字体" else "查看原因",
                        onClick = { if (record.deployable) onDeploySheetOpenChange(true) else detailTab = 3 },
                        enabled = parsed != null,
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                    )
                }
            }
        }
    }

    WindowBottomSheet(
        show = deploySheetOpen,
        title = "确认应用字体",
        insideMargin = DpSize(16.dp, 0.dp),
        onDismissRequest = { onDeploySheetOpenChange(false) },
        endAction = {
            IconButton(onClick = { onDeploySheetOpenChange(false) }) {
                Icon(MiuixIcons.Close, contentDescription = "关闭")
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .verticalScroll(rememberScrollState())
                .padding(bottom = 16.dp),
        ) {
            SchemePublishSection(
                parsedFile = parsed,
                fontFile = repository.store.fontFileFor(record),
                displayName = displayNameOf(record),
                faceIndex = faceIndex,
                mappingConfig = mappingConfig,
                statusSnapshot = statusSnapshot,
                statusLoading = statusLoading,
                statusError = statusError,
                actionBusy = actionBusy,
                onRefreshStatus = onRefreshStatus,
                onPublish = onPublishScheme,
                onRecordBaseline = onRecordBaseline,
                onCancelPending = onCancelPending,
                onRequestReboot = onRequestReboot,
                onDismissSheet = { onDeploySheetOpenChange(false) },
            )
        }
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
