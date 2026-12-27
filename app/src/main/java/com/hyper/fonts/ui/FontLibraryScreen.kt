package com.hyper.fonts.ui

import android.graphics.Typeface
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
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
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Clear
import top.yukonga.miuix.kmp.icon.extended.Delete
import top.yukonga.miuix.kmp.icon.extended.Search
import top.yukonga.miuix.kmp.theme.MiuixTheme

enum class ImportFeedbackKind { ERROR }

data class ImportFeedback(val kind: ImportFeedbackKind, val message: String)

internal fun displayNameOf(record: ImportedFontRecord): String =
    record.chineseFamilyName ?: record.familyName ?: record.originalDisplayName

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
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(vertical = 12.dp),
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

        item { Spacer(Modifier.height(24.dp)) }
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

@Composable
private fun FontLibraryCard(
    record: ImportedFontRecord,
    fontFamily: FontFamily?,
    badge: LibraryFontBadge?,
    onClick: () -> Unit,
    onDeleteClick: () -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    Card(modifier = Modifier.sectionCard(), insideMargin = PaddingValues(16.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = displayNameOf(record),
                modifier = Modifier.weight(1f),
                fontFamily = fontFamily,
                fontSize = 17.sp,
                fontWeight = FontWeight.Medium,
                color = colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(8.dp))
            if (badge != null) {
                StatusPill(if (badge == LibraryFontBadge.ACTIVE_SCHEME) "正在使用" else "系统当前", badgeTone(badge))
            }
            Spacer(Modifier.width(6.dp))
            StatusPill(deployabilityLabel(record.deployabilityStatus), deployabilityTone(record.deployabilityStatus))
        }

        Spacer(Modifier.height(8.dp))
        GlyphStage(
            text = "今天 09:41 · HyperFonts 你好世界 85%",
            fontFamily = fontFamily,
            fontSizeSp = 15f,
            modifier = Modifier.clickable(onClick = onClick),
        )

        Spacer(Modifier.height(8.dp))
        HorizontalDivider()
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "${record.containerType.name} · ${PreviewMath.formatFileSize(record.fileSizeBytes)} · ${record.originalDisplayName}",
                modifier = Modifier
                    .weight(1f)
                    .clickable(onClick = onClick),
                fontFamily = fontFamily,
                fontSize = 11.sp,
                color = colors.onSurfaceVariantSummary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            IconButton(onClick = onDeleteClick) {
                Icon(MiuixIcons.Delete, contentDescription = "删除字体", tint = colors.onSurfaceVariantSummary)
            }
        }
    }
}
