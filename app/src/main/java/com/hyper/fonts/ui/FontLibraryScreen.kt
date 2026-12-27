package com.hyper.fonts.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hyper.fonts.data.ImportedFontRecord
import com.hyper.fonts.sfnt.DeployabilityStatus
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Delete
import top.yukonga.miuix.kmp.theme.MiuixTheme

enum class ImportFeedbackKind { LOADING, SUCCESS, DUPLICATE, ERROR }

data class ImportFeedback(val kind: ImportFeedbackKind, val message: String)

internal fun displayNameOf(record: ImportedFontRecord): String =
    record.chineseFamilyName ?: record.familyName ?: record.originalDisplayName

internal fun deployabilityLabel(status: DeployabilityStatus): String = when (status) {
    DeployabilityStatus.READY -> "可同名覆盖"
    DeployabilityStatus.PREVIEW_ONLY -> "仅预览"
    DeployabilityStatus.INVALID -> "无效"
}

@Composable
fun FontLibraryScreen(
    fonts: List<ImportedFontRecord>,
    importFeedback: ImportFeedback?,
    onDismissFeedback: () -> Unit,
    onImportClick: () -> Unit,
    onFontClick: (ImportedFontRecord) -> Unit,
    onDeleteFont: (ImportedFontRecord) -> Unit,
    currentDeviceFontSha256: String? = null,
    activeReleaseId: String? = null,
    modifier: Modifier = Modifier,
) {
    val colors = MiuixTheme.colorScheme
    var confirmingDeleteId: String? by remember { mutableStateOf(null) }

    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
                Text(
                    text = "已导入 ${fonts.size} 个字体",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.onSurface,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "普通应用权限下导入与解析，不改动系统分区；支持 TTF / OTF / TTC。",
                    fontSize = 13.sp,
                    color = colors.onSurfaceVariantSummary,
                )
            }
        }

        if (importFeedback != null) {
            item {
                val accent = when (importFeedback.kind) {
                    ImportFeedbackKind.LOADING -> colors.primaryContainer
                    ImportFeedbackKind.SUCCESS, ImportFeedbackKind.DUPLICATE -> colors.secondaryContainer
                    ImportFeedbackKind.ERROR -> colors.errorContainer
                }
                val onAccent = when (importFeedback.kind) {
                    ImportFeedbackKind.LOADING -> colors.onPrimaryContainer
                    ImportFeedbackKind.SUCCESS, ImportFeedbackKind.DUPLICATE -> colors.onSurface
                    ImportFeedbackKind.ERROR -> colors.onErrorContainer
                }
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.defaultColors(accent, onAccent),
                    insideMargin = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = importFeedback.message,
                            modifier = Modifier.weight(1f),
                            fontSize = 13.sp,
                            color = onAccent,
                        )
                        Spacer(Modifier.width(8.dp))
                        TextButton(text = "关闭", onClick = onDismissFeedback)
                    }
                }
            }
        }

        if (fonts.isEmpty()) {
            item {
                Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(20.dp)) {
                    Text(
                        text = "字体库还是空的",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.onSurface,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "导入一个 TTF / OTF / TTC 字体文件即可在应用内查看实时预览、可变轴与字符覆盖诊断。",
                        fontSize = 13.sp,
                        color = colors.onSurfaceVariantSummary,
                    )
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = onImportClick) {
                        Text("导入字体文件")
                    }
                }
            }
        } else {
            item {
                SmallTitle(text = "本地字体", modifier = Modifier.padding(top = 4.dp))
            }
            items(fonts, key = { it.id }) { record ->
                val confirming = confirmingDeleteId == record.id
                Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(14.dp)) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                confirmingDeleteId = null
                                onFontClick(record)
                            },
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = displayNameOf(record),
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = record.originalDisplayName,
                                    fontSize = 12.sp,
                                    color = colors.onSurfaceVariantSummary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            IconButton(
                                onClick = {
                                    confirmingDeleteId = if (confirming) null else record.id
                                },
                            ) {
                                Icon(
                                    imageVector = MiuixIcons.Delete,
                                    contentDescription = "删除字体",
                                    tint = if (confirming) colors.error else colors.onSurfaceVariantSummary,
                                )
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            val badge = resolveLibraryFontBadge(
                                fontSha256 = record.sha256,
                                deviceProductSha256 = currentDeviceFontSha256,
                                activeReleaseId = activeReleaseId,
                            )
                            if (badge != null) {
                                HighlightChip(badge.label())
                            }
                            MetaChip(record.containerType.name)
                            MetaChip(PreviewMath.formatFileSize(record.fileSizeBytes))
                            MetaChip(deployabilityLabel(record.deployabilityStatus))
                        }
                        if (confirming) {
                            Spacer(Modifier.height(10.dp))
                            HorizontalDivider()
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = "确认从应用字体库删除「${displayNameOf(record)}」？",
                                fontSize = 13.sp,
                                color = colors.onSurface,
                            )
                            Spacer(Modifier.height(4.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(text = "取消", onClick = { confirmingDeleteId = null })
                                TextButton(
                                    text = "确认删除",
                                    onClick = {
                                        confirmingDeleteId = null
                                        onDeleteFont(record)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HighlightChip(text: String) {
    val colors = MiuixTheme.colorScheme
    Surface(
        color = colors.primaryContainer,
        shape = RoundedCornerShape(8.dp),
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = colors.onPrimaryContainer,
        )
    }
}

@Composable
private fun MetaChip(text: String) {
    val colors = MiuixTheme.colorScheme
    Surface(
        color = colors.secondaryContainer,
        shape = RoundedCornerShape(8.dp),
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            fontSize = 11.sp,
            color = colors.onSurface,
        )
    }
}
