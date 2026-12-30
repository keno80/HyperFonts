package com.hyper.fonts.ctl

/** Read-only parser for `/data/adb/hyperfonts/releases/<releaseId>/manifest.tsv`. */
object ReleaseManifestParser {
    private val FONT_EXTENSION = Regex("(?i)\\.(ttf|otf|ttc)$")

    /**
     * Manifest rows are `<target>\t<sha256>\t<size>\t<kind>`.
     * Prefers the primary MiSansVF target, otherwise falls back to the first
     * valid font entry; malformed rows and invalid digests are ignored.
     */
    fun extractPrimaryFontSha256(manifestText: String): String? {
        var firstFont: String? = null
        for (rawLine in manifestText.lineSequence()) {
            val columns = rawLine.trimEnd('\r').split('\t')
            if (columns.size < 2) continue
            val target = columns[0].trim()
            val sha = columns[1].trim()
            if (!HyperFontsCtlContract.isValidSha256(sha)) continue
            val lowerSha = sha.lowercase()
            if (target == HyperFontsCtlContract.TARGET_MISANS_VF) return lowerSha
            if (firstFont == null && FONT_EXTENSION.containsMatchIn(target)) firstFont = lowerSha
        }
        return firstFont
    }
}
