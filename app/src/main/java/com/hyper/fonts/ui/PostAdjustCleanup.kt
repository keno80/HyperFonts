package com.hyper.fonts.ui

import com.hyper.fonts.data.ImportedFontRecord

/** Context for asking whether to remove the pre-adjustment local font after a successful on-device adjustment. */
internal data class PostAdjustDeletePrompt(
    val source: ImportedFontRecord,
    val generated: ImportedFontRecord,
    val sourceIsCurrentDeviceFont: Boolean,
)

/** Returns null on failure, missing output, or when no distinct generated font was produced. */
internal fun buildPostAdjustDeletePrompt(
    source: ImportedFontRecord,
    generated: ImportedFontRecord?,
    success: Boolean,
    currentDeviceFontSha256: String?,
    activeReleaseId: String?,
): PostAdjustDeletePrompt? {
    if (!success || generated == null || generated.id == source.id) return null
    return PostAdjustDeletePrompt(
        source = source,
        generated = generated,
        sourceIsCurrentDeviceFont = resolveLibraryFontBadge(
            source.sha256,
            currentDeviceFontSha256,
            activeReleaseId,
        ) != null,
    )
}

internal fun PostAdjustDeletePrompt.summaryText(): String = buildString {
    append("已生成「${detailTitleOf(generated)}」。是否从本地字体库删除修改前的「${detailTitleOf(source)}」？不影响已生效或待生效方案。")
    if (sourceIsCurrentDeviceFont) {
        append("修改前的字体当前正在系统中使用，删除仅移除本地字体库副本，不影响系统当前显示。")
    }
}
