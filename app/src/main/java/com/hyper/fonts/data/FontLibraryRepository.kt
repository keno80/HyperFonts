package com.hyper.fonts.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.hyper.fonts.sfnt.SfntParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream
import java.util.UUID
import java.util.zip.ZipException

/** Result of inspecting a SAF document before deciding whether a font picker is needed. */
sealed interface ImportInspectionResult {
    data class SingleFont(val result: ImportFontResult) : ImportInspectionResult
    data class ZipSelection(
        val zipFile: File,
        val archiveDisplayName: String,
        val entries: List<ZipFontEntry>,
    ) : ImportInspectionResult
    data class Error(val message: String) : ImportInspectionResult
}

/** Android-side adapter: streams a content:// font into the private [FontLibraryStore]. */
class FontLibraryRepository(private val appContext: Context) {
    val store: FontLibraryStore = FontLibraryStore(appContext.filesDir)
    private val contentResolver = appContext.contentResolver
    private val zipImportDir = File(appContext.cacheDir, "zip_imports")
    private val tmpDir = File(appContext.filesDir, "fonts/.tmp")
    private var stagedZipFile: File? = null

    init {
        tmpDir.mkdirs()
    }

    /** Removes any staged ZIP from a previous unfinished selection. */
    @Synchronized
    fun discardPendingZip() {
        stagedZipFile?.delete()
        stagedZipFile = null
        zipImportDir.listFiles()?.forEach { it.delete() }
    }

    suspend fun importFromUri(uri: Uri): ImportFontResult = withContext(Dispatchers.IO) {
        discardPendingZip()
        val displayName = queryDisplayName(uri) ?: uri.lastPathSegment.orEmpty().ifBlank { "imported_font" }
        val tempFile = File(tmpDir, "uri-import-${UUID.randomUUID()}.tmp")
        try {
            val input = try {
                contentResolver.openInputStream(uri)
            } catch (e: Exception) {
                return@withContext ImportFontResult(false, errorMessage = "无法打开所选文件: ${e.message}")
            } ?: return@withContext ImportFontResult(false, errorMessage = "无法打开所选文件")

            input.use { stream ->
                val magic = ByteArray(4)
                var filled = 0
                while (filled < 4) {
                    val read = stream.read(magic, filled, 4 - filled)
                    if (read <= 0) break
                    filled += read
                }
                if (filled < 4 || !SfntParser.hasValidSfntMagic(magic)) {
                    return@withContext ImportFontResult(false, errorMessage = "不支持的字体格式（SFNT 魔数不匹配）")
                }
                tempFile.outputStream().use { output ->
                    output.write(magic, 0, filled)
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = stream.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                    }
                }
            }
            store.importFile(tempFile, displayName)
        } catch (e: Exception) {
            ImportFontResult(false, errorMessage = "导入字体失败: ${e.message}")
        } finally {
            if (tempFile.exists()) tempFile.delete()
        }
    }

    /** Inspects a SAF document: single font imports immediately, multi-font ZIP returns a selection. */
    suspend fun inspectImportUri(uri: Uri): ImportInspectionResult = withContext(Dispatchers.IO) {
        discardPendingZip()
        val displayName = queryDisplayName(uri) ?: uri.lastPathSegment.orEmpty().ifBlank { "imported_font" }
        zipImportDir.mkdirs()
        val tempFile = File(zipImportDir, "import-${UUID.randomUUID()}.tmp")
        var keepTempZip = false
        try {
            val input = try {
                contentResolver.openInputStream(uri)
            } catch (e: Exception) {
                return@withContext ImportInspectionResult.Error("无法打开所选文件: ${e.message}")
            } ?: return@withContext ImportInspectionResult.Error("无法打开所选文件")

            val magic = ByteArray(4)
            var filled = 0
            input.use { stream ->
                while (filled < 4) {
                    val read = stream.read(magic, filled, 4 - filled)
                    if (read <= 0) break
                    filled += read
                }
                if (filled < 4) {
                    return@withContext ImportInspectionResult.Error(
                        "不支持的文件格式，请选择 TTF、OTF、TTC 或包含字体的 ZIP 压缩包",
                    )
                }
                when {
                    SfntParser.hasValidSfntMagic(magic) -> {
                        tempFile.outputStream().use { output ->
                            output.write(magic, 0, filled)
                            copyCapped(stream, output, FontArchiveInspector.MAX_ENTRY_BYTES + filled)
                        }
                    }
                    FontArchiveInspector.isZipMagic(magic) -> {
                        tempFile.outputStream().use { output ->
                            output.write(magic, 0, filled)
                            copyCapped(stream, output, MAX_ZIP_BYTES + filled)
                        }
                    }
                    else -> return@withContext ImportInspectionResult.Error(
                        "不支持的文件格式，请选择 TTF、OTF、TTC 或包含字体的 ZIP 压缩包",
                    )
                }
            }

            if (SfntParser.hasValidSfntMagic(magic)) {
                return@withContext ImportInspectionResult.SingleFont(store.importFile(tempFile, displayName))
            }

            val entries = try {
                FontArchiveInspector.listFontEntries(tempFile)
            } catch (e: ZipException) {
                return@withContext ImportInspectionResult.Error("压缩包无法读取：${e.message ?: "文件已损坏"}")
            }
            when (entries.size) {
                0 -> return@withContext ImportInspectionResult.Error("压缩包内未找到有效的 TTF、OTF 或 TTC 字体文件")
                1 -> {
                    val entry = entries.first()
                    val extracted = FontArchiveInspector.extractEntryToTempFile(tempFile, entry.entryName, tmpDir)
                    try {
                        return@withContext ImportInspectionResult.SingleFont(
                            store.importFile(extracted, entry.displayFileName),
                        )
                    } finally {
                        extracted.delete()
                    }
                }
                else -> {
                    keepTempZip = true
                    stagedZipFile = tempFile
                    return@withContext ImportInspectionResult.ZipSelection(
                        zipFile = tempFile,
                        archiveDisplayName = displayName,
                        entries = entries,
                    )
                }
            }
        } catch (e: Exception) {
            ImportInspectionResult.Error("导入失败：${e.message ?: "未知原因"}")
        } finally {
            if (!keepTempZip && tempFile.exists()) tempFile.delete()
        }
    }

    /** Extracts and imports only the chosen ZIP entry; always cleans up both temp files. */
    suspend fun importFromZipEntry(pendingZipFile: File, entry: ZipFontEntry): ImportFontResult =
        withContext(Dispatchers.IO) {
            var extracted: File? = null
            try {
                extracted = FontArchiveInspector.extractEntryToTempFile(pendingZipFile, entry.entryName, tmpDir)
                store.importFile(extracted, entry.displayFileName)
            } catch (e: Exception) {
                ImportFontResult(false, errorMessage = "导入字体失败: ${e.message}")
            } finally {
                extracted?.delete()
                pendingZipFile.delete()
                synchronized(this@FontLibraryRepository) {
                    if (stagedZipFile == pendingZipFile) stagedZipFile = null
                }
            }
        }

    private fun copyCapped(
        input: java.io.InputStream,
        output: OutputStream,
        maxBytes: Long,
    ) {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            total += read
            if (total > maxBytes) throw IllegalStateException("文件超过大小限制")
            output.write(buffer, 0, read)
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        if (uri.scheme != "content") return null
        return try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
            }
        } catch (_: Exception) {
            null
        }
    }

    private companion object {
        const val MAX_ZIP_BYTES = 512L * 1024L * 1024L
    }
}
