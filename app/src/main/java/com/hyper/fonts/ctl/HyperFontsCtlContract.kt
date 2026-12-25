package com.hyper.fonts.ctl

/** Whitelist contract mirroring `module/template/bin/hyperfonts-ctl`. Pure Kotlin, no Android dependencies. */
object HyperFontsCtlContract {
    const val DEFAULT_CTL_PATH = "/data/adb/modules/hyperfonts/bin/hyperfonts-ctl"
    const val DEFAULT_CONFIG_PATH = "/data/adb/hybrid-mount/config.toml"
    const val LEGACY_CONFIG_PATH = "/data/adb/hybrid_mount/config.toml"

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
    fun verify(): String = "verify"
    fun cancel(): String = "cancel"
    fun rollbackToEmpty(): String = "rollback --to-empty"
    fun rollbackToLastVerified(): String = "rollback --to-last-verified"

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
