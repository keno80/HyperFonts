package com.hyper.fonts.data

import com.hyper.fonts.sfnt.DeployabilityStatus
import com.hyper.fonts.sfnt.FontContainerType
import com.hyper.fonts.sfnt.ParsedFontFile
import com.hyper.fonts.sfnt.SfntParseException
import com.hyper.fonts.sfnt.SfntParser
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

data class ImportedFontRecord(
    val id: String,
    val sha256: String,
    val fileName: String,
    val originalDisplayName: String,
    val familyName: String?,
    val chineseFamilyName: String?,
    val subfamilyName: String?,
    val containerType: FontContainerType,
    val deployabilityStatus: DeployabilityStatus,
    val fileSizeBytes: Long,
    val importedAtMillis: Long,
    val previewable: Boolean,
    val deployable: Boolean,
)

data class ImportFontResult(
    val success: Boolean,
    val record: ImportedFontRecord? = null,
    val alreadyExisted: Boolean = false,
    val parsed: ParsedFontFile? = null,
    val errorMessage: String? = null,
)

/**
 * Application-private font library. Only writes under [baseDir]/fonts; index is stored as
 * escaped UTF-8 TSV and replaced atomically via a temporary file.
 */
class FontLibraryStore(baseDir: File) {
    private val fontsDir = File(baseDir, "fonts")
    private val indexFile = File(fontsDir, "index.tsv")
    private val tmpDir = File(fontsDir, ".tmp")
    private val fileNamePattern = Regex("^[A-Za-z0-9._-]+$")

    init {
        fontsDir.mkdirs()
        tmpDir.mkdirs()
    }

    @Synchronized
    fun importFile(sourceFile: File, originalDisplayName: String): ImportFontResult {
        if (!sourceFile.isFile || sourceFile.length() <= 0L) {
            return ImportFontResult(false, errorMessage = "源文件不存在或为空")
        }
        val magic = ByteArray(4)
        try {
            sourceFile.inputStream().use { input ->
                var filled = 0
                while (filled < 4) {
                    val read = input.read(magic, filled, 4 - filled)
                    if (read <= 0) break
                    filled += read
                }
                if (filled < 4) return ImportFontResult(false, errorMessage = "文件过短，不是有效的 SFNT 字体")
            }
        } catch (e: Exception) {
            return ImportFontResult(false, errorMessage = "读取源文件失败: ${e.message}")
        }
        if (!SfntParser.hasValidSfntMagic(magic)) {
            return ImportFontResult(false, errorMessage = "不支持的字体格式（SFNT 魔数不匹配）")
        }

        val sha256 = try {
            SfntParser.computeSha256(sourceFile)
        } catch (e: Exception) {
            return ImportFontResult(false, errorMessage = "计算 SHA-256 失败: ${e.message}")
        }

        val existing = loadIndex().firstOrNull { it.sha256 == sha256 && fontFileFor(it).isFile }
        if (existing != null) {
            return ImportFontResult(true, record = existing, alreadyExisted = true)
        }

        val parsed = try {
            SfntParser.parseFile(sourceFile)
        } catch (e: SfntParseException) {
            return ImportFontResult(false, errorMessage = "字体解析失败: ${e.message}")
        } catch (e: Exception) {
            return ImportFontResult(false, errorMessage = "字体解析失败: ${e.message}")
        }
        if (parsed.deployability.status == DeployabilityStatus.INVALID) {
            return ImportFontResult(false, errorMessage = "字体无效：缺少有效字面或 cmap 字符映射")
        }

        val extension = when (parsed.containerType) {
            FontContainerType.TTF -> "ttf"
            FontContainerType.OTF -> "otf"
            FontContainerType.TTC -> "ttc"
        }
        val storedName = "${sha256.take(16)}.$extension"
        val destination = File(fontsDir, storedName)
        tmpDir.mkdirs()
        val tempCopy = File(tmpDir, "${storedName}.${System.nanoTime()}.tmp")
        try {
            sourceFile.inputStream().use { input ->
                tempCopy.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                    }
                }
            }
            if (SfntParser.computeSha256(tempCopy) != sha256) {
                return ImportFontResult(false, errorMessage = "复制校验失败：源文件在读取期间发生变化")
            }
            atomicMove(tempCopy, destination)

            val face = parsed.faces.firstOrNull()
            val record = ImportedFontRecord(
                id = sha256,
                sha256 = sha256,
                fileName = storedName,
                originalDisplayName = originalDisplayName.ifBlank { storedName },
                familyName = face?.familyName,
                chineseFamilyName = face?.chineseFamilyName,
                subfamilyName = face?.subfamilyName,
                containerType = parsed.containerType,
                deployabilityStatus = parsed.deployability.status,
                fileSizeBytes = sourceFile.length(),
                importedAtMillis = System.currentTimeMillis(),
                previewable = parsed.deployability.previewable,
                deployable = parsed.deployability.deployable,
            )
            try {
                val updated = loadIndex().filterNot { it.id == record.id } + record
                writeIndex(updated)
            } catch (e: Exception) {
                destination.delete()
                return ImportFontResult(false, errorMessage = "写入字体索引失败: ${e.message}")
            }
            return ImportFontResult(true, record = record, parsed = parsed)
        } catch (e: Exception) {
            return ImportFontResult(false, errorMessage = "导入字体失败: ${e.message}")
        } finally {
            if (tempCopy.exists()) tempCopy.delete()
        }
    }

    @Synchronized
    fun listFonts(): List<ImportedFontRecord> =
        loadIndex()
            .filter { fontFileFor(it).isFile }
            .sortedWith(compareByDescending<ImportedFontRecord> { it.importedAtMillis }.thenBy { it.id })

    @Synchronized
    fun inspectFont(record: ImportedFontRecord): ParsedFontFile {
        val file = fontFileFor(record)
        require(file.isFile) { "imported font file missing: ${file.path}" }
        return SfntParser.parseFile(file)
    }

    @Synchronized
    fun deleteFont(id: String): Boolean {
        val records = loadIndex()
        val matched = records.filter { it.id == id }
        if (matched.isEmpty()) return false
        for (record in matched) {
            val file = fontFileFor(record)
            if (file.exists() && !file.delete()) return false
        }
        writeIndex(records.filterNot { it.id == id })
        return true
    }

    fun fontFileFor(record: ImportedFontRecord): File {
        if (!fileNamePattern.matches(record.fileName) || record.fileName == "." || record.fileName == "..") {
            return File(fontsDir, "__invalid_record__")
        }
        return File(fontsDir, record.fileName)
    }

    private fun loadIndex(): List<ImportedFontRecord> {
        if (!indexFile.isFile) return emptyList()
        val lines = indexFile.readText(Charsets.UTF_8).lineSequence().filter { it.isNotBlank() }.toList()
        if (lines.isEmpty() || !lines.first().startsWith("v1\t")) return emptyList()
        return lines.drop(1).mapNotNull { line ->
            val fields = splitFields(line)
            if (fields.size < 13) return@mapNotNull null
            val id = decodeField(fields[0]) ?: return@mapNotNull null
            val sha256 = decodeField(fields[1]) ?: return@mapNotNull null
            val fileName = decodeField(fields[2]) ?: return@mapNotNull null
            if (!fileNamePattern.matches(fileName) || fileName == "." || fileName == "..") return@mapNotNull null
            val containerType = runCatching { FontContainerType.valueOf(fields[7]) }.getOrNull() ?: return@mapNotNull null
            val status = runCatching { DeployabilityStatus.valueOf(fields[8]) }.getOrNull() ?: return@mapNotNull null
            ImportedFontRecord(
                id = id,
                sha256 = sha256,
                fileName = fileName,
                originalDisplayName = decodeField(fields[3]) ?: fileName,
                familyName = decodeField(fields[4]),
                chineseFamilyName = decodeField(fields[5]),
                subfamilyName = decodeField(fields[6]),
                containerType = containerType,
                deployabilityStatus = status,
                fileSizeBytes = fields[9].toLongOrNull() ?: 0L,
                importedAtMillis = fields[10].toLongOrNull() ?: 0L,
                previewable = fields[11] == "1",
                deployable = fields[12] == "1",
            )
        }
    }

    private fun writeIndex(records: List<ImportedFontRecord>) {
        val header = listOf(
            "v1", "id", "sha256", "fileName", "originalDisplayName",
            "familyName", "chineseFamilyName", "subfamilyName",
            "containerType", "deployabilityStatus", "fileSizeBytes",
            "importedAtMillis", "previewable", "deployable",
        )
        val lines = buildList {
            add(header.joinToString("\t"))
            for (r in records) {
                add(
                    listOf(
                        encodeField(r.id), encodeField(r.sha256), encodeField(r.fileName),
                        encodeField(r.originalDisplayName), encodeField(r.familyName),
                        encodeField(r.chineseFamilyName), encodeField(r.subfamilyName),
                        r.containerType.name, r.deployabilityStatus.name,
                        r.fileSizeBytes.toString(), r.importedAtMillis.toString(),
                        if (r.previewable) "1" else "0", if (r.deployable) "1" else "0",
                    ).joinToString("\t"),
                )
            }
        }
        val temp = File(fontsDir, "index.tsv.tmp")
        temp.writeText(lines.joinToString("\n") + "\n", Charsets.UTF_8)
        try {
            atomicMove(temp, indexFile)
        } catch (e: Exception) {
            if (temp.exists()) temp.delete()
            throw e
        }
    }

    private fun atomicMove(source: File, target: File) {
        try {
            Files.move(
                source.toPath(), target.toPath(),
                StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (_: java.nio.file.FileSystemException) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun encodeField(value: String?): String {
        if (value == null) return ""
        return "s:" + value
            .replace("\\", "\\\\")
            .replace("\t", "\\t")
            .replace("\n", "\\n")
            .replace("\r", "\\r")
    }

    private fun decodeField(field: String): String? {
        if (field.isEmpty()) return null
        val body = if (field.startsWith("s:")) field.substring(2) else field
        val sb = StringBuilder(body.length)
        var i = 0
        while (i < body.length) {
            val c = body[i]
            if (c == '\\' && i + 1 < body.length) {
                when (body[i + 1]) {
                    't' -> sb.append('\t')
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    '\\' -> sb.append('\\')
                    else -> sb.append(body[i + 1])
                }
                i += 2
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }

    private fun splitFields(line: String): List<String> {
        val result = mutableListOf<String>()
        val sb = StringBuilder()
        var i = 0
        while (i < line.length) {
            val c = line[i]
            if (c == '\\' && i + 1 < line.length) {
                sb.append(c).append(line[i + 1])
                i += 2
            } else if (c == '\t') {
                result.add(sb.toString())
                sb.clear()
                i++
            } else {
                sb.append(c)
                i++
            }
        }
        result.add(sb.toString())
        return result
    }
}
