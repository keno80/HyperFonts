package com.hyper.fonts.data

import com.hyper.fonts.ctl.HyperFontsCtlContract
import java.io.File

/**
 * Application-private `releaseId -> fontLabel` cache used when the device manifest
 * cannot identify a font name. Stored as escaped UTF-8 TSV and replaced atomically
 * via a temporary file + rename. Pure Kotlin (`java.io.File` only) for JVM tests.
 */
class SchemeLabelStore(private val file: File) {
    @Synchronized
    fun loadAll(): Map<String, String> = loadEntries().toMap()

    /** Records the most recent label for [releaseId], keeping at most 32 entries. */
    @Synchronized
    fun record(releaseId: String, label: String): Map<String, String> {
        if (!HyperFontsCtlContract.isValidReleaseId(releaseId)) return loadAll()
        val cleanLabel = label.sanitize()
        if (cleanLabel.isEmpty()) return loadAll()
        val entries = loadEntries().filter { it.first != releaseId }.toMutableList()
        entries.add(0, releaseId to cleanLabel)
        val kept = entries.take(MAX_ENTRIES)
        writeEntries(kept)
        return kept.toMap()
    }

    private fun loadEntries(): List<Pair<String, String>> {
        if (!file.isFile) return emptyList()
        return runCatching {
            file.readLines(Charsets.UTF_8).mapNotNull { line ->
                val separator = line.indexOf('\t')
                if (separator <= 0) return@mapNotNull null
                val releaseId = line.substring(0, separator)
                if (!HyperFontsCtlContract.isValidReleaseId(releaseId)) return@mapNotNull null
                val label = line.substring(separator + 1).sanitize()
                if (label.isEmpty()) null else releaseId to label
            }.take(MAX_ENTRIES)
        }.getOrDefault(emptyList())
    }

    private fun String.sanitize(): String =
        filter { it != '\r' && it != '\n' && it != '\t' }.trim()

    private fun writeEntries(entries: List<Pair<String, String>>) {
        val parent = file.parentFile ?: return
        if (!parent.isDirectory && !parent.mkdirs() && !parent.isDirectory) return
        val tmp = File(parent, file.name + ".tmp")
        try {
            val content = buildString {
                entries.forEach { (id, label) -> append(id).append('\t').append(label).append('\n') }
            }
            tmp.writeText(content, Charsets.UTF_8)
            if (tmp.renameTo(file)) return
            // Windows cannot rename over an existing target.
            if (file.isFile && file.delete() && tmp.renameTo(file)) return
        } catch (_: Exception) {
            // Keep the previously persisted labels intact on I/O failure.
        } finally {
            if (tmp.isFile) runCatching { tmp.delete() }
        }
    }

    companion object {
        private const val MAX_ENTRIES = 32
    }
}
