package com.hyper.fonts.ui

import android.graphics.Typeface
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hyper.fonts.data.FontLibraryRepository
import com.hyper.fonts.data.ImportedFontRecord
import com.hyper.fonts.sfnt.DeployabilityStatus
import com.hyper.fonts.sfnt.FontContainerType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Clear
import top.yukonga.miuix.kmp.icon.extended.Delete
import top.yukonga.miuix.kmp.icon.extended.Search
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import top.yukonga.miuix.kmp.utils.overScrollVertical

enum class ImportFeedbackKind { ERROR }

data class ImportFeedback(val kind: ImportFeedbackKind, val message: String)

internal fun displayNameOf(record: ImportedFontRecord): String =
    record.chineseFamilyName ?: record.familyName ?: record.originalDisplayName

/** Matches derived-name suffixes produced by OnDeviceMetricsCalibrator and StaticInstanceNaming. */
private val DERIVED_NAME_SUFFIX = Regex(
    "(?:[-_ ])((?:基线[+-]?\\d+(?:\\.\\d+)?%|" +
        "(?:f|face)\\d+(?:-[A-Za-z]{3,4}[\\d.]+)*|" +
        "wght[\\d.]+(?:-[A-Za-z]{3,4}[\\d.]+)*))$",
    RegexOption.IGNORE_CASE,
)

/** Adds the calibration/static-instance suffix when the internal family name hides it. */
internal fun detailTitleOf(record: ImportedFontRecord): String {
    val base = displayNameOf(record)
    val stem = record.originalDisplayName.replace(Regex("(?i)\\.(ttf|otf|ttc)$"), "")
    val suffix = DERIVED_NAME_SUFFIX.find(stem)?.groupValues?.getOrNull(1) ?: return base
    return if (base.contains(suffix)) base else "$base · $suffix"
}

/** Stably moves fonts matching the current active/device font to the top of the library list. */
internal fun sortFontsWithActiveFirst(
    fonts: List<ImportedFontRecord>,
    currentDeviceFontSha256: String?,
    activeReleaseId: String?,
): List<ImportedFontRecord> {
    val (active, others) = fonts.withIndex().partition { (_, record) ->
        resolveLibraryFontBadge(record.sha256, currentDeviceFontSha256, activeReleaseId) != null
    }
    if (active.isEmpty()) return fonts
    return active.map { it.value } + others.map { it.value }
}

internal fun deployabilityLabel(status: DeployabilityStatus): String = when (status) {
    DeployabilityStatus.READY -> "可直接应用"
    DeployabilityStatus.PREVIEW_ONLY -> "仅预览"
    DeployabilityStatus.INVALID -> "无效"
}

@Composable
fun FontLibraryScreen(
    fonts: List<ImportedFontRecord>,
    repository: FontLibraryRepository,
    importing: Boolean,
    searchOpen: Boolean,
    onSearchOpenChange: (Boolean) -> Unit,
    onImportClick: () -> Unit,
    onFontClick: (ImportedFontRecord) -> Unit,
    onDeleteFont: (ImportedFontRecord) -> Unit,
    currentDeviceFontSha256: String? = null,
    activeReleaseId: String? = null,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    modifier: Modifier = Modifier,
) {
    val colors = MiuixTheme.colorScheme
    var searchQuery by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<ImportedFontRecord?>(null) }

    // Async real-glyph FontFamily cache keyed by record id; never blocks composition.
    val familyCache = remember { mutableStateMapOf<String, FontFamily?>() }
    LaunchedEffect(fonts) {
        val validIds = fonts.map { it.id }.toSet()
        (familyCache.keys - validIds).forEach { familyCache.remove(it) }
        val pending = fonts.filter { !familyCache.containsKey(it.id) }
        if (pending.isEmpty()) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) {
            pending.associate { record ->
                record.id to runCatching {
                    val builder = Typeface.Builder(repository.store.fontFileFor(record))
                    if (record.containerType == FontContainerType.TTC) builder.setTtcIndex(0)
                    FontFamily(builder.build())
                }.getOrNull()
            }
        }
        familyCache.putAll(loaded)
    }

    val sortedFonts = remember(fonts, currentDeviceFontSha256, activeReleaseId) {
        sortFontsWithActiveFirst(fonts, currentDeviceFontSha256, activeReleaseId)
    }
    val query = if (searchOpen) searchQuery.trim().lowercase() else ""
    val filtered = sortedFonts.filter { record ->
        query.isEmpty() || listOfNotNull(
            displayNameOf(record),
            record.originalDisplayName,
            record.fileName,
            record.familyName,
            record.chineseFamilyName,
        ).any { it.lowercase().contains(query) }
    }

    val listState = rememberLazyListState()
    LaunchedEffect(searchOpen) {
        if (searchOpen) listState.scrollToItem(0)
    }
    LazyColumn(
        state = listState,
        modifier = modifier
            .fillMaxSize()
            .overScrollVertical(),
        contentPadding = PaddingValues(
            top = contentPadding.calculateTopPadding() + 8.dp,
            bottom = contentPadding.calculateBottomPadding() + 12.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (searchOpen) {
            item {
                TextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    modifier = Modifier.sectionCard(),
                    label = "搜索字体名称或文件名",
                    singleLine = true,
                    leadingIcon = { Icon(MiuixIcons.Search, contentDescription = null) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(MiuixIcons.Clear, contentDescription = "清除搜索")
                            }
                        }
                    },
                )
            }
        }

        item {
            SmallTitle(
                text = "本地字体 · ${filtered.size} 项" + if (importing) " · 正在导入…" else "",
                modifier = Modifier.padding(top = 2.dp),
            )
        }

        if (fonts.isEmpty()) {
            item {
                Card(modifier = Modifier.sectionCard(), insideMargin = PaddingValues(16.dp)) {
                    Text(
                        text = "字体库还是空的",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.onSurface,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "导入 TTF、OTF、TTC 或包含字体的 ZIP 文件，看看文字在手机上的显示效果。",
                        fontSize = 13.sp,
                        color = colors.onSurfaceVariantSummary,
                    )
                    Spacer(Modifier.height(16.dp))
                    TextButton(
                        text = "导入字体文件",
                        enabled = !importing,
                        onClick = onImportClick,
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                    )
                }
            }
        } else if (filtered.isEmpty()) {
            item {
                Card(modifier = Modifier.sectionCard(), insideMargin = PaddingValues(16.dp)) {
                    Text(
                        text = "没有匹配的字体，试试换个关键词",
                        fontSize = 13.sp,
                        color = colors.onSurfaceVariantSummary,
                    )
                    Spacer(Modifier.height(8.dp))
                    TextButton(
                        text = "清除搜索",
                        onClick = {
                            searchQuery = ""
                            onSearchOpenChange(false)
                        },
                    )
                }
            }
        } else {
            items(filtered, key = { it.id }) { record ->
                FontLibraryCard(
                    record = record,
                    fontFamily = familyCache[record.id],
                    badge = resolveLibraryFontBadge(
                        fontSha256 = record.sha256,
                        deviceProductSha256 = currentDeviceFontSha256,
                        activeReleaseId = activeReleaseId,
                    ),
                    onClick = { onFontClick(record) },
                    onDeleteClick = { deleteTarget = record },
                )
            }
        }
    }

    MiuixConfirmDialog(
        show = deleteTarget != null,
        title = "删除本地字体",
        summary = deleteTarget?.let {
            "确认从应用字体库删除「${displayNameOf(it)}」？不影响已生效或待生效方案。"
        } ?: "",
        confirmLabel = "确认删除",
        onDismiss = { deleteTarget = null },
        onConfirm = { deleteTarget?.let(onDeleteFont) },
    )
}

private fun badgeText(badge: LibraryFontBadge): String = when (badge) {
    LibraryFontBadge.ACTIVE_SCHEME -> "正在使用"
    LibraryFontBadge.SYSTEM_CURRENT_FONT -> "系统当前"
    LibraryFontBadge.CURRENT_DEVICE_FONT -> "当前设备"
}

private fun nonReadyDeployabilityTone(status: DeployabilityStatus): UiTone =
    if (status == DeployabilityStatus.INVALID) UiTone.ERROR else UiTone.WARNING

@Composable
private fun FontLibraryCard(
    record: ImportedFontRecord,
    fontFamily: FontFamily?,
    badge: LibraryFontBadge?,
    onClick: () -> Unit,
    onDeleteClick: () -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    val displayName = displayNameOf(record)
    val metaLine = buildString {
        append(record.containerType.name)
        append(" · ")
        append(PreviewMath.formatFileSize(record.fileSizeBytes))
        if (record.originalDisplayName != displayName) {
            append(" · ")
            append(record.originalDisplayName)
        }
    }
    Card(
        modifier = Modifier.sectionCard(),
        cornerRadius = CardDefaults.CornerRadius,
        insideMargin = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        pressFeedbackType = PressFeedbackType.Sink,
        onClick = onClick,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = displayName,
                    modifier = Modifier.weight(1f),
                    fontFamily = fontFamily,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (badge != null) {
                    Spacer(Modifier.width(8.dp))
                    StatusPill(badgeText(badge), badgeTone(badge))
                }
                if (record.deployabilityStatus != DeployabilityStatus.READY) {
                    Spacer(Modifier.width(6.dp))
                    StatusPill(
                        text = deployabilityLabel(record.deployabilityStatus),
                        tone = nonReadyDeployabilityTone(record.deployabilityStatus),
                    )
                }
                Spacer(Modifier.width(4.dp))
                IconButton(
                    onClick = onDeleteClick,
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(
                        MiuixIcons.Delete,
                        contentDescription = "删除字体",
                        modifier = Modifier.size(18.dp),
                        tint = colors.onSurfaceVariantSummary,
                    )
                }
            }
            Text(
                text = metaLine,
                modifier = Modifier.padding(top = 2.dp),
                fontSize = 12.sp,
                color = colors.onSurfaceVariantSummary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            Spacer(Modifier.height(10.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = colors.surface,
                shape = RoundedCornerShape(12.dp),
            ) {
                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                    Text(
                        text = "我饿了，果然聪明可爱和漂亮都不能当饭吃。",
                        fontFamily = fontFamily,
                        fontSize = 19.sp,
                        lineHeight = 26.sp,
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "Never mind, I'll find someone like you · 0123456789",
                        modifier = Modifier.padding(top = 4.dp),
                        fontFamily = fontFamily,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        color = colors.onSurfaceVariantSummary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
