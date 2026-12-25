package com.hyper.fonts.ctl

/** Read-only parser for `[rules.hyperfonts]` in `/data/adb/hybrid_mount/config.toml`. */
object HybridMountRuleParser {
    private const val TARGET_SECTION = "rules.hyperfonts"
    private val SECTION_REGEX = Regex("^\\s*\\[([^\\]]+)\\]\\s*(?:#.*)?$")
    private val KEY_VALUE_REGEX = Regex("^\\s*([A-Za-z0-9_.-]+)\\s*=\\s*(.*)$")

    fun parse(configText: String?): VfsRuleStatus {
        if (configText == null || configText.isBlank()) return VfsRuleStatus.CONFIG_MISSING
        var sectionFound = false
        var mode: String? = null
        var inTargetSection = false
        for (rawLine in configText.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val sectionMatch = SECTION_REGEX.matchEntire(line)
            if (sectionMatch != null) {
                inTargetSection = sectionMatch.groupValues[1].trim() == TARGET_SECTION
                if (inTargetSection) {
                    sectionFound = true
                    mode = null
                }
                continue
            }
            if (!inTargetSection) continue
            val kv = KEY_VALUE_REGEX.matchEntire(line) ?: continue
            if (kv.groupValues[1] == "default_mode") {
                mode = parseTomlString(kv.groupValues[2])
            }
        }
        if (!sectionFound) return VfsRuleStatus.RULE_MISSING
        val declaredMode = mode ?: return VfsRuleStatus.UNKNOWN
        return if (declaredMode == "vfs") VfsRuleStatus.VFS_ENABLED else VfsRuleStatus.nonVfs(declaredMode)
    }

    private fun parseTomlString(raw: String): String {
        val value = raw.trim()
        if (value.startsWith("\"")) {
            val end = value.indexOf('"', 1)
            return if (end > 0) value.substring(1, end) else value.substring(1)
        }
        if (value.startsWith("'")) {
            val end = value.indexOf('\'', 1)
            return if (end > 0) value.substring(1, end) else value.substring(1)
        }
        return value.substringBefore('#').split(WHITESPACE, limit = 2).first().trim()
    }

    private val WHITESPACE = Regex("\\s")
}
