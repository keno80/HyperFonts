package com.hyper.fonts.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.hyper.fonts.sfnt.SfntParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** Android-side adapter: streams a content:// font into the private [FontLibraryStore]. */
class FontLibraryRepository(private val appContext: Context) {
    val store: FontLibraryStore = FontLibraryStore(appContext.filesDir)
    private val contentResolver = appContext.contentResolver

    suspend fun importFromUri(uri: Uri): ImportFontResult = withContext(Dispatchers.IO) {
        val displayName = queryDisplayName(uri) ?: uri.lastPathSegment.orEmpty().ifBlank { "imported_font" }
        val tmpDir = File(appContext.filesDir, "fonts/.tmp").apply { mkdirs() }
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
}
