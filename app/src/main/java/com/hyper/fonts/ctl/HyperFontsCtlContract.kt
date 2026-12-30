package com.hyper.fonts.ctl

/** Whitelist contract mirroring `module/template/bin/hyperfonts-ctl`. Pure Kotlin, no Android dependencies. */
object HyperFontsCtlContract {
    const val DEFAULT_CTL_PATH = "/data/adb/modules/hyperfonts/bin/hyperfonts-ctl"
    const val DEFAULT_MODULE_PROP_PATH = "/data/adb/modules/hyperfonts/module.prop"
    const val DEFAULT_CONFIG_PATH = "/data/adb/hybrid-mount/config.toml"
    const val LEGACY_CONFIG_PATH = "/data/adb/hybrid_mount/config.toml"
    const val BASELINE_XML_HYPER_FONTS = "/data/adb/hyperfonts/baseline_xml/hyper_fonts.xml"
    const val BASELINE_XML_HYPER_FONT_FALLBACK = "/data/adb/hyperfonts/baseline_xml/hyper_font_fallback.xml"
    const val RELEASES_DIR = "/data/adb/hyperfonts/releases"
    const val TARGET_MISANS_VF = "system/product/fonts/MiSansVF.ttf"
    const val TARGET_MISANS_TC_VF = "system/product/fonts/MiSansTCVF.ttf"
    const val TARGET_MISANS_JP_VF = "system/product/fonts/MiSansJapaneseVF.ttf"
    const val TARGET_MISANS_KR_VF = "system/product/fonts/MiSansKoreanVF.ttf"
    const val TARGET_MISANS_LATIN_VF = "system/product/fonts/MiSansLatinVF.ttf"
    const val TARGET_HYPER_FONTS_XML = "system/system_ext/etc/hyper_fonts.xml"
    const val TARGET_HYPER_FONT_FALLBACK_XML = "system/system_ext/etc/hyper_font_fallback.xml"
    /** Fixed command for explicit user-confirmed manual reboot; never concatenate external arguments. */
    const val REBOOT_COMMAND = "svc power reboot"

    private val ID_REGEX = Regex("^[A-Za-z0-9._-]+$")
    private val NAME_REGEX = Regex("^[A-Za-z0-9._-]+$")
    private val SHA256_REGEX = Regex("^[0-9a-fA-F]{64}$")
    private val TARGET_PREFIXES = listOf(
        "system/fonts/",
        "system/product/fonts/",
        "system/system_ext/etc/",
    )
    private val FORBIDDEN_SOURCE_CHARS = setOf(
        '\'', '"', '`', ';', '|', '&', '$', '(', ')', '<', '>', '*', '?', '\\', '\n', '\r',
    )

    /** Mirrors shell `valid_id`: non-empty, no leading '-', not '.'/'..', alnum + . _ -. */
    fun isValidReleaseId(id: String): Boolean =
        id.isNotEmpty() && id != "." && id != ".." && !id.startsWith("-") && ID_REGEX.matches(id)

    /** Mirrors shell `valid_target`: whitelisted prefix + single safe filename segment. */
    fun isValidTarget(target: String): Boolean {
        val prefix = TARGET_PREFIXES.firstOrNull { target.startsWith(it) } ?: return false
        val name = target.substring(prefix.length)
        return name.isNotEmpty() && name != "." && name != ".." && NAME_REGEX.matches(name)
    }

    fun isValidSha256(hex: String): Boolean = SHA256_REGEX.matches(hex)

    /** Read-only path to a release's manifest; returns null for invalid release ids. */
    fun releaseManifestPath(releaseId: String): String? =
        if (isValidReleaseId(releaseId)) "$RELEASES_DIR/$releaseId/manifest.tsv" else null

    /** Maps a whitelisted module target path to its on-device runtime path; unknown prefixes return null. */
    fun targetToRuntimePath(target: String): String? = when {
        target.startsWith("system/product/") -> "/product/" + target.removePrefix("system/product/")
        target.startsWith("system/system_ext/") -> "/system_ext/" + target.removePrefix("system/system_ext/")
        target.startsWith("system/fonts/") -> "/system/fonts/" + target.removePrefix("system/fonts/")
        else -> null
    }

    /** Absolute, single-quote-safe path: no whitespace, control chars, shell metacharacters, or '..'. */
    fun isValidSourcePath(path: String): Boolean {
        if (path.isEmpty() || !path.startsWith("/")) return false
        if (path.contains("..")) return false
        if (path.any { it.isWhitespace() || it.isISOControl() || it in FORBIDDEN_SOURCE_CHARS }) return false
        return true
    }
}

/** Builds only fixed, whitelisted `hyperfonts-ctl` subcommands; throws on invalid arguments. */
object CtlCommandBuilder {
    internal fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    fun status(): String = "status"
    fun preflight(): String = "preflight"
    fun verify(): String = "verify"
    fun cancel(): String = "cancel"
    fun rollbackToEmpty(): String = "rollback --to-empty"
    fun rollbackToLastVerified(): String = "rollback --to-last-verified"

    fun recordBaseline(mode: String = "default"): String {
        require(mode in BASELINE_MODES) { "invalid baseline mode: $mode" }
        return "record-baseline --mode ${quote(mode)}"
    }

    fun stageBundle(
        releaseId: String,
        entries: List<BundleEntry>,
        configFingerprint: String? = null,
    ): String {
        require(HyperFontsCtlContract.isValidReleaseId(releaseId)) { "invalid release id: $releaseId" }
        require(entries.size in 1..16) { "bundle entry count must be in 1..16: ${entries.size}" }
        val seenTargets = HashSet<String>()
        for (entry in entries) {
            require(HyperFontsCtlContract.isValidTarget(entry.target)) { "target not allowed by whitelist: ${entry.target}" }
            require(seenTargets.add(entry.target)) { "duplicate target in bundle: ${entry.target}" }
            require(HyperFontsCtlContract.isValidSourcePath(entry.sourcePath)) {
                "invalid source path: ${entry.sourcePath}"
            }
            require(HyperFontsCtlContract.isValidSha256(entry.sha256)) { "invalid sha256: ${entry.sha256}" }
        }
        if (!configFingerprint.isNullOrEmpty()) {
            require(HyperFontsCtlContract.isValidSha256(configFingerprint)) {
                "invalid config fingerprint: $configFingerprint"
            }
        }
        return buildString {
            append("stage-bundle --id ").append(quote(releaseId))
            if (!configFingerprint.isNullOrEmpty()) {
                append(" --config-fingerprint ").append(quote(configFingerprint))
            }
            for (entry in entries) {
                append(" --entry ")
                    .append(quote(entry.target)).append(' ')
                    .append(quote(entry.sourcePath)).append(' ')
                    .append(quote(entry.sha256))
            }
        }
    }

    private val BASELINE_MODES = setOf("default", "theme_override", "unknown")

    fun stageSingle(target: String, sourcePath: String, sha256: String, releaseId: String): String {
        require(HyperFontsCtlContract.isValidTarget(target)) { "target not allowed by whitelist: $target" }
        require(HyperFontsCtlContract.isValidSourcePath(sourcePath)) { "invalid source path: $sourcePath" }
        require(HyperFontsCtlContract.isValidSha256(sha256)) { "invalid sha256: $sha256" }
        require(HyperFontsCtlContract.isValidReleaseId(releaseId)) { "invalid release id: $releaseId" }
        return listOf(
            "stage-single",
            "--target", quote(target),
            "--source", quote(sourcePath),
            "--sha256", quote(sha256),
            "--id", quote(releaseId),
        ).joinToString(" ")
    }

    fun commit(releaseId: String): String {
        require(HyperFontsCtlContract.isValidReleaseId(releaseId)) { "invalid release id: $releaseId" }
        return "commit --id ${quote(releaseId)}"
    }
}
