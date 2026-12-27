package com.hyper.fonts.ctl

/** Read-only parser for installed module `module.prop` version metadata. */
object ModulePropParser {
    fun parse(text: String?): ModuleVersionInfo? {
        if (text == null) return null
        var version: String? = null
        var versionCode: Int? = null
        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val separator = line.indexOf('=')
            if (separator <= 0) continue
            val key = line.substring(0, separator).trim()
            val value = line.substring(separator + 1).substringBefore('#').trim()
            when (key) {
                "version" -> version = value.takeIf { it.isNotEmpty() }
                "versionCode" -> versionCode = value.toIntOrNull()
            }
        }
        if (version == null && versionCode == null) return null
        return ModuleVersionInfo(version, versionCode)
    }
}
