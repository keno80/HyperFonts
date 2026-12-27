package com.hyper.fonts.ctl

/** Read-only parser for top-level keys and `[rules.hyperfonts]` in Hybrid Mount `config.toml`. */
object HybridMountRuleParser {
    private const val TARGET_SECTION = "rules.hyperfonts"
    private val SECTION_REGEX = Regex("^\\s*\\[([^\\]]+)\\]\\s*(?:#.*)?$")
    private val KEY_VALUE_REGEX = Regex("^\\s*([A-Za-z0-9_.-]+)\\s*=\\s*(.*)$")

    fun parse(configText: String?): VfsRuleStatus {
        if (configText == null || configText.isBlank()) return VfsRuleStatus.CONFIG_MISSING
        var sectionFound = false
        var mode: String? = null
        var inTargetSection = false
        var anySectionSeen = false
        var topDisableUmount = false
        var topDefaultMode: String? = null
        var topMountMode: String? = null
        for (rawLine in configText.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val sectionMatch = SECTION_REGEX.matchEntire(line)
            if (sectionMatch != null) {
                anySectionSeen = true
                inTargetSection = sectionMatch.groupValues[1].trim() == TARGET_SECTION
                if (inTargetSection) {
                    sectionFound = true
                    mode = null
                }
                continue
            }
            val kv = KEY_VALUE_REGEX.matchEntire(line) ?: continue
            val key = kv.groupValues[1]
            val rawValue = kv.groupValues[2]
            if (!anySectionSeen) {
                when (key) {
                    "disable_umount" -> parseTomlBoolean(rawValue)?.let { topDisableUmount = it }
                    "default_mode" -> topDefaultMode = parseTomlString(rawValue)
                    "mount_mode" -> topMountMode = parseTomlString(rawValue)
                }
            }
            if (!inTargetSection) continue
            if (key == "default_mode") {
                mode = parseTomlString(rawValue)
            }
        }
        // Fail-closed priority: explicit VFS rule > explicit overlay + disable_umount fallback >
        // any other declared mode > top-level compatibility fallback when no per-module rule exists.
        if (sectionFound && mode != null) {
            return when {
                mode == "vfs" -> VfsRuleStatus(VfsRuleKind.VFS_ENABLED, "vfs", disableUmount = topDisableUmount)
                mode == "overlay" && topDisableUmount -> VfsRuleStatus.overlayDisableUmount("overlay")
                else -> VfsRuleStatus(VfsRuleKind.NON_VFS, mode, disableUmount = topDisableUmount)
            }
        }
        if (!sectionFound && topDisableUmount &&
            (topDefaultMode == "overlay" || topMountMode == "overlay")
        ) {
            return VfsRuleStatus.overlayDisableUmount("overlay")
        }
        if (!sectionFound) return VfsRuleStatus.RULE_MISSING
        return VfsRuleStatus.UNKNOWN
    }

    private fun parseTomlBoolean(raw: String): Boolean? = when (raw.substringBefore('#').trim().lowercase()) {
        "true" -> true
        "false" -> false
        else -> null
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
