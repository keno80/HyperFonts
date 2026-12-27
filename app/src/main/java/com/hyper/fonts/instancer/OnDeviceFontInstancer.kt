package com.hyper.fonts.instancer

import com.hyper.fonts.data.FontLibraryStore
import com.hyper.fonts.data.ImportedFontRecord
import com.hyper.fonts.sfnt.DeployabilityStatus
import com.hyper.fonts.sfnt.FontContainerType
import com.hyper.fonts.sfnt.ParsedFontFile
import com.hyper.fonts.sfnt.SfntParser
import java.io.File
import java.util.UUID

data class StaticInstanceRequest(
    val sourceFile: File,
    val originalDisplayName: String,
    val faceIndex: Int = 0,
    val requestedAxes: Map<String, Float>,
)

data class StaticInstanceResult(
    val success: Boolean,
    val record: ImportedFontRecord? = null,
    val parsedOutput: ParsedFontFile? = null,
    val alreadyExisted: Boolean = false,
    val suggestedDisplayName: String? = null,
    val pinnedCoordinates: Map<String, Float> = emptyMap(),
    val warnings: List<String> = emptyList(),
    val errorMessage: String? = null,
)

/**
 * Blocks on on-device static instantiation under ordinary app permissions, validates the output
 * strictly, and imports it into the application-private font library. No Root or system writes.
 */
class OnDeviceFontInstancer(
    private val backend: FontInstancerBackend = NativeFontInstancer,
    private val store: FontLibraryStore,
    private val workDir: File,
) {
    fun instantiateAndImport(request: StaticInstanceRequest): StaticInstanceResult {
        if (!request.sourceFile.isFile || request.sourceFile.length() <= 0L) {
            return failure("源字体文件不存在或为空：${request.sourceFile.absolutePath}")
        }
        val parsedSource = try {
            SfntParser.parseFile(request.sourceFile)
        } catch (e: Exception) {
            return failure("解析源字体失败：${e.message ?: e.javaClass.simpleName}")
        }
        if (request.faceIndex !in parsedSource.faces.indices) {
            return failure(
                "字体字面索引超出范围：${request.faceIndex}（可用范围 0..${parsedSource.faces.lastIndex}）",
            )
        }
        val sourceFace = parsedSource.faces[request.faceIndex]
        if (!sourceFace.isVariable) {
            return failure("所选字面不是可变字体，无法静态化：${request.originalDisplayName}")
        }
        val pinnedCoordinates = StaticInstanceNaming.resolvePinnedCoordinates(
            sourceFace.axes,
            request.requestedAxes,
        ).fold(
            onSuccess = { it },
            onFailure = { return failure(it.message ?: "可变轴坐标无效") },
        )

        val jobTempDir = File(workDir, "inst-${UUID.randomUUID()}")
        return try {
            if (!jobTempDir.mkdirs() && !jobTempDir.isDirectory) {
                return failure("无法创建静态化临时目录：${jobTempDir.absolutePath}")
            }
            val tempOutput = File(jobTempDir, "static_output.font")
            if (tempOutput.canonicalPath == request.sourceFile.canonicalPath) {
                return failure("临时输出路径与源字体相同，已拒绝静态化")
            }

            val outcome = backend.instantiate(
                request.sourceFile,
                tempOutput,
                request.faceIndex,
                pinnedCoordinates,
            )
            if (!outcome.success) {
                return failure(outcome.errorMessage ?: "Native 静态化引擎返回失败")
            }
            if (!tempOutput.isFile || tempOutput.length() <= 0L) {
                return failure("静态化引擎未写出有效字体文件")
            }

            val parsedOutput = try {
                SfntParser.parseFile(tempOutput)
            } catch (e: Exception) {
                return failure("静态化产物解析失败：${e.message ?: e.javaClass.simpleName}")
            }
            if (parsedOutput.deployability.status == DeployabilityStatus.INVALID) {
                return failure("静态化产物无效：缺少有效字面或 cmap 字符映射")
            }
            if (parsedOutput.faces.size != 1) {
                return failure("静态化产物必须为单字面字体，实际包含 ${parsedOutput.faces.size} 个字面")
            }
            val outputFace = parsedOutput.faces.single()
            if (outputFace.isVariable || outputFace.axes.isNotEmpty()) {
                return failure("静态化产物仍包含可变轴数据，已拒绝导入")
            }
            val residualTables = VARIABLE_TABLE_TAGS.filter { it in outputFace.tableTags }
            if (residualTables.isNotEmpty()) {
                return failure("静态化产物仍残留可变表：${residualTables.joinToString("、")}，已拒绝导入")
            }
            if (outputFace.cmap.codepointCount <= 0L) {
                return failure("静态化产物缺少有效 cmap 字符映射，已拒绝导入")
            }

            val warnings = mutableListOf<String>()
            if (sourceFace.sampleCoverage.supportedCount > 0 && outputFace.sampleCoverage.supportedCount == 0) {
                return failure("静态化产物丢失全部混排样例字符覆盖，已拒绝导入")
            }
            if (outputFace.sampleCoverage.supportedCount < sourceFace.sampleCoverage.supportedCount) {
                warnings.add(
                    "静态化产物混排样例覆盖由 ${sourceFace.sampleCoverage.supportedCount} 个字符降为 " +
                        "${outputFace.sampleCoverage.supportedCount} 个字符，可能存在部分缺字",
                )
            }
            if (parsedOutput.containerType != FontContainerType.TTF) {
                warnings.add(
                    "产物为 ${parsedOutput.containerType.name} 格式，仅支持预览，不可同名覆盖 " +
                        "/product/fonts/MiSansVF.ttf",
                )
            }

            val suggestedDisplayName = StaticInstanceNaming.suggestDisplayName(
                originalDisplayName = request.originalDisplayName,
                axes = sourceFace.axes,
                pinnedCoordinates = pinnedCoordinates,
                faceIndex = request.faceIndex,
                faceCount = parsedSource.faces.size,
                outputContainer = parsedOutput.containerType,
            )
            val importResult = store.importFile(tempOutput, suggestedDisplayName)
            if (!importResult.success) {
                return StaticInstanceResult(
                    success = false,
                    suggestedDisplayName = suggestedDisplayName,
                    pinnedCoordinates = pinnedCoordinates,
                    warnings = warnings,
                    errorMessage = importResult.errorMessage,
                )
            }
            StaticInstanceResult(
                success = true,
                record = importResult.record,
                parsedOutput = importResult.parsed ?: parsedOutput,
                alreadyExisted = importResult.alreadyExisted,
                suggestedDisplayName = suggestedDisplayName,
                pinnedCoordinates = pinnedCoordinates,
                warnings = warnings,
            )
        } finally {
            runCatching { jobTempDir.deleteRecursively() }
        }
    }

    private fun failure(message: String): StaticInstanceResult =
        StaticInstanceResult(success = false, errorMessage = message)

    companion object {
        private val VARIABLE_TABLE_TAGS = listOf("fvar", "gvar", "avar", "HVAR", "VVAR", "MVAR", "cvar")
    }
}
