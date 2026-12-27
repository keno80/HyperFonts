package com.hyper.fonts.data

import com.hyper.fonts.sfnt.FontContainerType
import com.hyper.fonts.sfnt.SfntParser
import java.io.File
import java.io.FileInputStream
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipFile

/** Pure-Kotlin/JVM ZIP inspection and single-entry extraction for font imports. */
data class ZipFontEntry(
    val entryName: String,
    val displayFileName: String,
    val folderHint: String?,
    val containerType: FontContainerType,
    val sizeBytes: Long,
)

object FontArchiveInspector {
    const val MAX_LISTED_ENTRIES = 200
    const val MAX_ENTRY_BYTES = 150L * 1024L * 1024L

    private const val BUFFER_SIZE = 64 * 1024
    private val ZIP_MAGIC = byteArrayOf(0x50, 0x4B, 0x03, 0x04)

    fun isZipMagic(bytes: ByteArray): Boolean {
        if (bytes.size < 4) return false
        for (i in 0..3) {
            if (bytes[i] != ZIP_MAGIC[i]) return false
        }
        return true
    }

    /** Lists valid font entries in [zipFile], skipping unsafe, hidden, oversized and non-SFNT entries. */
    fun listFontEntries(zipFile: File): List<ZipFontEntry> {
        val found = mutableListOf<ZipFontEntry>()
        ZipFile(zipFile).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.isDirectory) continue
                val rawName = entry.name
                val normalized = rawName.replace('\\', '/')
                if (normalized.startsWith("__MACOSX/") || normalized.contains("/__MACOSX/")) continue
                val fileName = normalized.substringAfterLast('/')
                if (fileName.isEmpty() || fileName.startsWith("._")) continue
                val containerType = when (fileName.substringAfterLast('.', "").lowercase(Locale.US)) {
                    "ttf" -> FontContainerType.TTF
                    "otf" -> FontContainerType.OTF
                    "ttc" -> FontContainerType.TTC
                    else -> continue
                }
                val declaredSize = entry.size
                if (declaredSize > MAX_ENTRY_BYTES) continue
                val magic = ByteArray(4)
                var filled = 0
                zip.getInputStream(entry).use { input ->
                    while (filled < 4) {
                        val read = input.read(magic, filled, 4 - filled)
                        if (read <= 0) break
                        filled += read
                    }
                }
                if (filled < 4 || !SfntParser.hasValidSfntMagic(magic)) continue
                val folder = normalized.substringBeforeLast('/', "")
                found += ZipFontEntry(
                    entryName = rawName,
                    displayFileName = fileName,
                    folderHint = folder.ifEmpty { null },
                    containerType = containerType,
                    sizeBytes = if (declaredSize < 0L) -1L else declaredSize,
                )
                if (found.size >= MAX_LISTED_ENTRIES) break
            }
        }
        return found.sortedWith { a, b ->
            val cmp = naturalCompareIgnoreCase(a.displayFileName, b.displayFileName)
            if (cmp != 0) cmp else a.entryName.compareTo(b.entryName)
        }
    }

    /**
     * Extracts exactly [entryName] into a random UUID file under [tmpDir].
     * [entryName] is only used as a ZipFile lookup key and never joined into the output path,
     * so malicious ZIP paths cannot escape [tmpDir].
     */
    fun extractEntryToTempFile(
        zipFile: File,
        entryName: String,
        tmpDir: File,
        maxBytes: Long = MAX_ENTRY_BYTES,
    ): File {
        require(maxBytes > 0L) { "maxBytes must be positive" }
        if (!tmpDir.isDirectory && !tmpDir.mkdirs()) {
            throw IllegalStateException("无法创建临时目录: ${tmpDir.path}")
        }
        val tempFile = File(tmpDir, "font-entry-${UUID.randomUUID()}.tmp")
        try {
            ZipFile(zipFile).use { zip ->
                val entry = zip.getEntry(entryName)
                    ?: throw IllegalArgumentException("压缩包中未找到所选字体条目")
                if (entry.isDirectory) throw IllegalArgumentException("所选条目不是字体文件")
                if (entry.size > maxBytes) {
                    throw IllegalStateException("字体文件超过大小限制（${entry.size} bytes）")
                }
                zip.getInputStream(entry).use { input ->
                    tempFile.outputStream().use { output ->
                        val buffer = ByteArray(BUFFER_SIZE)
                        var total = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            total += read
                            if (total > maxBytes) {
                                throw IllegalStateException("解压后的字体超过大小限制（$maxBytes bytes）")
                            }
                            output.write(buffer, 0, read)
                        }
                        if (total <= 0L) throw IllegalArgumentException("所选字体文件为空")
                    }
                }
            }
            val magic = ByteArray(4)
            var filled = 0
            FileInputStream(tempFile).use { input ->
                while (filled < 4) {
                    val read = input.read(magic, filled, 4 - filled)
                    if (read <= 0) break
                    filled += read
                }
            }
            if (filled < 4 || !SfntParser.hasValidSfntMagic(magic)) {
                throw IllegalArgumentException("所选文件不是有效的 SFNT 字体")
            }
            return tempFile
        } catch (e: Throwable) {
            if (tempFile.exists()) tempFile.delete()
            throw e
        }
    }

    /** Case-insensitive natural order so Font2 sorts before Font10. */
    private fun naturalCompareIgnoreCase(a: String, b: String): Int {
        val left = a.lowercase(Locale.US)
        val right = b.lowercase(Locale.US)
        var i = 0
        var j = 0
        while (i < left.length && j < right.length) {
            val lc = left[i]
            val rc = right[j]
            if (lc.isDigit() && rc.isDigit()) {
                var li = i
                var rj = j
                while (li < left.length && left[li].isDigit()) li++
                while (rj < right.length && right[rj].isDigit()) rj++
                val lnum = left.substring(i, li).trimStart('0').ifEmpty { "0" }
                val rnum = right.substring(j, rj).trimStart('0').ifEmpty { "0" }
                val cmp = when {
                    lnum.length != rnum.length -> lnum.length.compareTo(rnum.length)
                    else -> lnum.compareTo(rnum)
                }
                if (cmp != 0) return cmp
                i = li
                j = rj
            } else {
                val cmp = lc.compareTo(rc)
                if (cmp != 0) return cmp
                i++
                j++
            }
        }
        return (left.length - i).compareTo(right.length - j)
    }
}
