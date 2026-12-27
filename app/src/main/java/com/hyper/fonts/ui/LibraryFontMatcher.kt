package com.hyper.fonts.ui

import com.hyper.fonts.ctl.HyperFontsCtlContract

/** Badge semantics distinguishing an active scheme, the system font, and a non-Root digest match. */
enum class LibraryFontBadge {
    ACTIVE_SCHEME,
    SYSTEM_CURRENT_FONT,
    CURRENT_DEVICE_FONT,
}

/**
 * Matches a library font against the device's current MiSansVF digest without Root access.
 * `activeReleaseId == null` means module status has not been queried yet (non-Root cold start).
 */
fun resolveLibraryFontBadge(
    fontSha256: String,
    deviceProductSha256: String?,
    activeReleaseId: String?,
): LibraryFontBadge? {
    if (deviceProductSha256 == null ||
        !HyperFontsCtlContract.isValidSha256(deviceProductSha256) ||
        !fontSha256.equals(deviceProductSha256, ignoreCase = true)
    ) {
        return null
    }
    return when {
        activeReleaseId == null -> LibraryFontBadge.CURRENT_DEVICE_FONT
        activeReleaseId == "none" -> LibraryFontBadge.SYSTEM_CURRENT_FONT
        activeReleaseId.isNotEmpty() -> LibraryFontBadge.ACTIVE_SCHEME
        else -> null
    }
}

internal fun LibraryFontBadge.label(): String = when (this) {
    LibraryFontBadge.ACTIVE_SCHEME -> "当前生效方案"
    LibraryFontBadge.SYSTEM_CURRENT_FONT -> "系统当前字体"
    LibraryFontBadge.CURRENT_DEVICE_FONT -> "当前设备字体"
}
