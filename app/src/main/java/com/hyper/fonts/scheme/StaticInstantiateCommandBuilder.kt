package com.hyper.fonts.scheme

/** Builds safe dev-machine commands for offline static instantiation of variable TTFs. */
object StaticInstantiateCommandBuilder {

    private val UNSAFE_CHARS = setOf('"', '\'', '`', ';', '|', '&', '$', '<', '>')
    private val EXTENSION = Regex("(?i)\\.(ttf|otf|ttc)$")

    /** Extracts a shell-safe trailing basename, falling back to "font.ttf" when unusable. */
    fun sanitizeFileName(rawName: String?): String {
        if (rawName == null) return "font.ttf"
        val basename = rawName.substringAfterLast('/').substringAfterLast('\\')
        val cleaned = basename
            .filter { it !in UNSAFE_CHARS && !it.isISOControl() }
            .trim()
        return if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") "font.ttf" else cleaned
    }

    /** Suggests a static TTF output name based on the sanitized stem and target wght. */
    fun suggestOutputFileName(originalDisplayName: String?, targetWght: Float): String {
        val formatted = requireFiniteWght(targetWght)
        val stem = sanitizeFileName(originalDisplayName)
            .replace(EXTENSION, "")
            .trim()
            .let { if (it.isEmpty() || it == "." || it == "..") "font" else it }
        return "$stem-wght$formatted.ttf"
    }

    /** Returns the canonical offline instantiation command for the given font and wght. */
    fun buildCommand(originalDisplayName: String?, targetWght: Float): String {
        val formatted = requireFiniteWght(targetWght)
        val input = sanitizeFileName(originalDisplayName)
        val output = suggestOutputFileName(originalDisplayName, targetWght)
        return "python tools/font_inspector.py instantiate \"$input\" --wght $formatted -o \"$output\""
    }

    private fun requireFiniteWght(targetWght: Float): String {
        require(targetWght.isFinite()) { "目标 wght 必须为有限数值：$targetWght" }
        return WeightMappingEngine.formatStyleValue(targetWght)
    }
}
