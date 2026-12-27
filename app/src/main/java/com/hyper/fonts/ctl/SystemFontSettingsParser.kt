package com.hyper.fonts.ctl

/** Read-only parser for HyperOS 4 system font settings queried via `settings get`. */
object SystemFontSettingsParser {
    fun parse(
        systemWeightScale: String?,
        globalWeightScale: String?,
        globalIsDefaultFont: String?,
    ): SystemFontSettings = SystemFontSettings(
        weightScale = parseInteger(systemWeightScale) ?: parseInteger(globalWeightScale),
        isDefaultFont = parseInteger(globalIsDefaultFont),
    )

    private fun parseInteger(raw: String?): Int? {
        val value = raw?.trim() ?: return null
        if (value.isEmpty() || value.equals("null", ignoreCase = true)) return null
        return value.toIntOrNull()
    }
}
