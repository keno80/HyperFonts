package com.hyper.fonts.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hyper.fonts.data.ZipFontEntry
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Clear
import top.yukonga.miuix.kmp.icon.extended.Close
import top.yukonga.miuix.kmp.icon.extended.Search
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowBottomSheet

/** Bottom sheet listing font entries from a ZIP archive; tapping one imports only that font. */
@Composable
fun ZipFontPickerSheet(
    show: Boolean,
    archiveDisplayName: String,
    entries: List<ZipFontEntry>,
    onDismiss: () -> Unit,
    onEntrySelected: (ZipFontEntry) -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    var filter by remember(show, archiveDisplayName) { mutableStateOf("") }
    WindowBottomSheet(
        show = show,
        title = "选择要导入的字体",
        insideMargin = DpSize(16.dp, 0.dp),
        onDismissRequest = onDismiss,
        endAction = {
            IconButton(onClick = onDismiss) {
                Icon(MiuixIcons.Close, contentDescription = "关闭")
            }
        },
    ) {
        val query = filter.trim().lowercase()
        val visible = if (query.isEmpty()) entries else entries.filter {
            it.displayFileName.lowercase().contains(query) ||
                it.folderHint?.lowercase()?.contains(query) == true
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .verticalScroll(rememberScrollState())
                .padding(top = 10.dp, bottom = 16.dp),
        ) {
            Text(
                text = "来自「$archiveDisplayName」· 共 ${entries.size} 个字体，点击只导入选中的那一个",
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 10.dp),
                fontSize = 13.sp,
                color = colors.onSurfaceVariantSummary,
            )
            if (entries.size > 6) {
                TextField(
                    value = filter,
                    onValueChange = { filter = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = "筛选字体名称",
                    singleLine = true,
                    leadingIcon = { Icon(MiuixIcons.Search, contentDescription = null) },
                    trailingIcon = {
                        if (filter.isNotEmpty()) {
                            IconButton(onClick = { filter = "" }) {
                                Icon(MiuixIcons.Clear, contentDescription = "清除筛选")
                            }
                        }
                    },
                )
                Spacer(Modifier.height(10.dp))
            }
            if (visible.isNotEmpty()) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.defaultColors(color = colors.surface),
                    insideMargin = PaddingValues(0.dp),
                ) {
                    visible.forEachIndexed { index, entry ->
                        if (index > 0) HorizontalDivider()
                        val sizeText = if (entry.sizeBytes >= 0L) {
                            PreviewMath.formatFileSize(entry.sizeBytes)
                        } else {
                            "未知大小"
                        }
                        val summary = buildString {
                            append(entry.containerType.name)
                            append(" · ")
                            append(sizeText)
                            if (!entry.folderHint.isNullOrEmpty()) append(" · ").append(entry.folderHint)
                        }
                        BasicComponent(
                            title = entry.displayFileName,
                            summary = summary,
                            onClick = { onEntrySelected(entry) },
                        )
                    }
                }
            }
        }
    }
}
