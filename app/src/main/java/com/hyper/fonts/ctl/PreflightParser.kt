package com.hyper.fonts.ctl

/** Parser for the 10 fixed `key=value` lines of `hyperfonts-ctl preflight`. */
object PreflightParser {
    fun parse(text: String): PreflightReport = parse(text.lineSequence().toList())

    fun parse(lines: List<String>): PreflightReport {
        val values = LinkedHashMap<String, String>()
        val warnings = mutableListOf<String>()
        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            val separator = trimmed.indexOf('=')
            if (separator <= 0) {
                warnings.add("忽略无法解析的 preflight 行: $trimmed")
                continue
            }
            val key = trimmed.substring(0, separator)
            val value = trimmed.substring(separator + 1).trim()
            if (values.containsKey(key)) warnings.add("重复的 preflight 键: $key")
            values[key] = value
        }
        for (required in REQUIRED_KEYS) {
            if (!values.containsKey(required)) warnings.add("缺少 preflight 键: $required")
        }

        // Boolean flags fail closed: theme_override / module_disabled default to true,
        // while theme_fonts_dir / baseline_xml_ready default to false.
        val themeOverride = parseFlag("theme_override", values["theme_override"], warnings, defaultOnMissing = true)
        val themeFontsDir = parseFlag("theme_fonts_dir", values["theme_fonts_dir"], warnings, defaultOnMissing = false)
        val baselineXmlReady = parseFlag("baseline_xml_ready", values["baseline_xml_ready"], warnings, defaultOnMissing = false)
        val moduleDisabled = parseFlag("module_disabled", values["module_disabled"], warnings, defaultOnMissing = true)

        val configFingerprint = values["config_fingerprint"] ?: ""
        val baselineConfigFingerprint = values["baseline_config_fingerprint"] ?: ""
        for ((key, fp) in listOf(
            "config_fingerprint" to configFingerprint,
            "baseline_config_fingerprint" to baselineConfigFingerprint,
        )) {
            if (fp.isNotEmpty() && fp != "absent" && !HyperFontsCtlContract.isValidSha256(fp)) {
                warnings.add("$key 不是合法的 64 位十六进制摘要: $fp")
            }
        }

        val fingerprintStatus = when (values["config_fingerprint_status"]) {
            "match" -> ConfigFingerprintStatus.MATCH
            "changed" -> ConfigFingerprintStatus.CHANGED
            "no_baseline" -> ConfigFingerprintStatus.NO_BASELINE
            "unknown" -> ConfigFingerprintStatus.UNKNOWN
            null -> ConfigFingerprintStatus.UNKNOWN
            else -> {
                warnings.add("未知的 config_fingerprint_status 值: ${values["config_fingerprint_status"]}")
                ConfigFingerprintStatus.UNKNOWN
            }
        }

        return PreflightReport(
            themeOverride = themeOverride,
            themeFontsDir = themeFontsDir,
            themeWebviewTarget = values["theme_webview_target"] ?: "",
            misansOverlayTarget = values["misans_overlay_target"] ?: "",
            productMisansVfSha256 = values["product_misansvf_sha256"] ?: "",
            configFingerprint = configFingerprint,
            baselineConfigFingerprint = baselineConfigFingerprint,
            configFingerprintStatus = fingerprintStatus,
            baselineXmlReady = baselineXmlReady,
            moduleDisabled = moduleDisabled,
            warnings = warnings,
        )
    }

    private fun parseFlag(
        key: String,
        raw: String?,
        warnings: MutableList<String>,
        defaultOnMissing: Boolean,
    ): Boolean = when (raw) {
        "0" -> false
        "1" -> true
        null -> defaultOnMissing
        else -> {
            warnings.add("$key 应为 0 或 1，实际为: $raw")
            defaultOnMissing
        }
    }

    private val REQUIRED_KEYS = listOf(
        "theme_override", "theme_fonts_dir", "theme_webview_target", "misans_overlay_target",
        "product_misansvf_sha256", "config_fingerprint", "baseline_config_fingerprint",
        "config_fingerprint_status", "baseline_xml_ready", "module_disabled",
    )
}
