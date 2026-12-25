package com.hyper.fonts.ctl

/** Parser for the 8-line `hyperfonts-ctl status` key=value output. */
object CtlStatusParser {
    private const val NONE = "none"

    fun parse(text: String): CtlStatus = parse(text.lineSequence().toList())

    fun parse(lines: List<String>): CtlStatus {
        val values = LinkedHashMap<String, String>()
        val warnings = mutableListOf<String>()
        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            val separator = trimmed.indexOf('=')
            if (separator <= 0) {
                warnings.add("忽略无法解析的 status 行: $trimmed")
                continue
            }
            val key = trimmed.substring(0, separator)
            val value = trimmed.substring(separator + 1).trim()
            if (values.containsKey(key)) warnings.add("重复的状态键: $key")
            values[key] = value
        }
        for (required in REQUIRED_KEYS) {
            if (!values.containsKey(required)) warnings.add("缺少状态键: $required")
        }

        val baselineText = values["baseline"] ?: "absent"
        val baseline = when (baselineText) {
            "factory_baseline" -> BaselineKind.FACTORY_BASELINE
            "current_visible" -> BaselineKind.CURRENT_VISIBLE
            "unknown" -> BaselineKind.UNKNOWN
            "absent" -> BaselineKind.ABSENT
            else -> {
                warnings.add("未知的 baseline 值: $baselineText")
                BaselineKind.UNKNOWN
            }
        }
        val pending = parseActionState("pending", values["pending"], warnings)
        val bootPromoted = parseActionState("boot_promoted", values["boot_promoted"], warnings)
        val moduleDisabled = parseFlag("module_disabled", values["module_disabled"], warnings)
        val payloadPresent = parseFlag("payload_present", values["payload_present"], warnings)

        return CtlStatus(
            baseline = baseline,
            activeReleaseId = values["active"] ?: NONE,
            pending = pending,
            lastVerifiedReleaseId = values["last_verified"] ?: NONE,
            bootPromoted = bootPromoted,
            moduleDisabled = moduleDisabled,
            payloadPresent = payloadPresent,
            lastError = values["last_error"] ?: NONE,
            warnings = warnings,
        )
    }

    private fun parseActionState(key: String, raw: String?, warnings: MutableList<String>): CtlActionState {
        if (raw == null) return CtlActionState(NONE, NONE)
        val separator = raw.indexOf(':')
        if (separator < 0 || separator == raw.lastIndex || separator == 0) {
            warnings.add("$key 格式异常（应为 action:id）: $raw")
            return CtlActionState(NONE, NONE)
        }
        val action = raw.substring(0, separator)
        val id = raw.substring(separator + 1)
        if (action !in setOf("none", "apply", "clear")) {
            warnings.add("$key 包含未知 action: $action")
        }
        if (action != "none" && action != "clear" && !HyperFontsCtlContract.isValidReleaseId(id)) {
            warnings.add("$key 包含非法 release id: $id")
            return CtlActionState(NONE, NONE)
        }
        return CtlActionState(action, id)
    }

    private fun parseFlag(key: String, raw: String?, warnings: MutableList<String>): Boolean =
        when (raw) {
            "0" -> false
            "1" -> true
            null -> false
            else -> {
                warnings.add("$key 应为 0 或 1，实际为: $raw")
                false
            }
        }

    private val REQUIRED_KEYS = listOf(
        "baseline", "active", "pending", "last_verified",
        "boot_promoted", "module_disabled", "payload_present", "last_error",
    )
}
