package com.hyper.fonts.instancer

import com.hyper.fonts.data.FontLibraryStore
import com.hyper.fonts.data.ImportedFontRecord
import com.hyper.fonts.scheme.StaticInstantiateCommandBuilder
import com.hyper.fonts.sfnt.DeployabilityStatus
import com.hyper.fonts.sfnt.FontContainerType
import com.hyper.fonts.sfnt.MetricsRewriter
import com.hyper.fonts.sfnt.ParsedFontFile
import com.hyper.fonts.sfnt.SfntParser
import com.hyper.fonts.sfnt.VerticalMetrics
import com.hyper.fonts.sfnt.VerticalMetricsRewriter
import java.io.File
import java.util.Locale
import java.util.UUID

data class MetricsCalibrationRequest(
    val sourceFile: File,
    val originalDisplayName: String,
    val shiftEmPercent: Float,
)

data class MetricsCalibrationResult(
    val success: Boolean,
    val record: ImportedFontRecord? = null,
    val parsedOutput: ParsedFontFile? = null,
    val alreadyExisted: Boolean = false,
    val suggestedDisplayName: String? = null,
    val appliedDeltaUpm: Int? = null,
    val beforeMetrics: VerticalMetrics? = null,
    val afterMetrics: VerticalMetrics? = null,
    val warnings: List<String> = emptyList(),
    val errorMessage: String? = null,
)

/**
 * Calibrates vertical metrics of a TTF offline under ordinary app permissions, validates the
 * rewritten binary strictly, then deduplicates and imports it into the application-private font
 * library. No Root or system writes are involved.
 */
class OnDeviceMetricsCalibrator(
    private val store: FontLibraryStore,
    private val workDir: File,
    private val rewriter: MetricsRewriter = VerticalMetricsRewriter,
) {
    fun calibrateAndImport(request: MetricsCalibrationRequest): MetricsCalibrationResult {
        if (!request.sourceFile.isFile || request.sourceFile.length() <= 0L) {
            return failure("源字体文件不存在或为空：${request.sourceFile.absolutePath}")
        }
        val parsedSource = try {
            SfntParser.parseFile(request.sourceFile)
        } catch (e: Exception) {
            return failure("解析源字体失败：${e.message ?: e.javaClass.simpleName}")
        }
        if (parsedSource.containerType != FontContainerType.TTF || parsedSource.faces.size != 1) {
            return failure("仅支持单字面 TrueType (TTF) 字体的垂直度量校准")
        }
        val sourceFace = parsedSource.faces.single()
        val beforeMetrics = sourceFace.verticalMetrics
            ?: return failure("源字体缺少有效的 head/hhea 垂直度量信息")

        val jobTempDir = File(workDir, "metrics-${UUID.randomUUID()}")
        return try {
            if (!jobTempDir.mkdirs() && !jobTempDir.isDirectory) {
                return failure("无法创建校准临时目录：${jobTempDir.absolutePath}", beforeMetrics = beforeMetrics)
            }
            val tempOutput = File(jobTempDir, "calibrated_output.ttf")
            if (tempOutput.canonicalPath == request.sourceFile.canonicalPath) {
                return failure("临时输出路径与源字体相同，已拒绝校准", beforeMetrics = beforeMetrics)
            }

            val rewrite = try {
                rewriter.rewrite(request.sourceFile, tempOutput, request.shiftEmPercent)
            } catch (e: Exception) {
                return failure(
                    "垂直度量校准失败：${e.message ?: e.javaClass.simpleName}",
                    beforeMetrics = beforeMetrics,
                )
            }
            if (!tempOutput.isFile || tempOutput.length() <= 0L) {
                return failure("校准引擎未写出有效字体文件", beforeMetrics = beforeMetrics)
            }
            if (!VerticalMetricsRewriter.verifyPatchedChecksums(tempOutput)) {
                return failure("校准产物 SFNT 表校验和或 checkSumAdjustment 校验失败", beforeMetrics = beforeMetrics)
            }

            val parsedOutput = try {
                SfntParser.parseFile(tempOutput)
            } catch (e: Exception) {
                return failure("校准产物解析失败：${e.message ?: e.javaClass.simpleName}", beforeMetrics = beforeMetrics)
            }
            if (parsedOutput.containerType != FontContainerType.TTF || parsedOutput.faces.size != 1) {
                return failure("校准产物必须为单字面 TTF 字体", beforeMetrics = beforeMetrics)
            }
            if (parsedOutput.deployability.status == DeployabilityStatus.INVALID) {
                return failure("校准产物无效：缺少有效字面或 cmap 字符映射", beforeMetrics = beforeMetrics)
            }
            val outputFace = parsedOutput.faces.single()
            val afterMetrics = outputFace.verticalMetrics
                ?: return failure("校准产物缺少有效的垂直度量信息", beforeMetrics = beforeMetrics)

            val shiftError = verifyMetricsShift(beforeMetrics, afterMetrics, rewrite.deltaUpm)
            if (shiftError != null) {
                return failure(shiftError, beforeMetrics = beforeMetrics, afterMetrics = afterMetrics)
            }
            if (outputFace.tableTags != sourceFace.tableTags) {
                return failure(
                    "校准前后表目录不一致：${sourceFace.tableTags} -> ${outputFace.tableTags}",
                    beforeMetrics = beforeMetrics,
                    afterMetrics = afterMetrics,
                )
            }
            if (outputFace.cmap.codepointCount < sourceFace.cmap.codepointCount) {
                return failure(
                    "校准产物 cmap 覆盖减少：${sourceFace.cmap.codepointCount} -> ${outputFace.cmap.codepointCount}",
                    beforeMetrics = beforeMetrics,
                    afterMetrics = afterMetrics,
                )
            }
            if (sourceFace.sampleCoverage.supportedCount > 0 &&
                outputFace.sampleCoverage.supportedCount < sourceFace.sampleCoverage.supportedCount
            ) {
                return failure(
                    "校准产物丢失混排样例字符覆盖：" +
                        "${sourceFace.sampleCoverage.supportedCount} -> ${outputFace.sampleCoverage.supportedCount}",
                    beforeMetrics = beforeMetrics,
                    afterMetrics = afterMetrics,
                )
            }
            if (sourceFace.isVariable || "fvar" in sourceFace.tableTags) {
                if ("fvar" !in outputFace.tableTags ||
                    outputFace.axes != sourceFace.axes ||
                    outputFace.namedInstances != sourceFace.namedInstances
                ) {
                    return failure(
                        "可变字体 fvar 轴或命名实例未完好保留",
                        beforeMetrics = beforeMetrics,
                        afterMetrics = afterMetrics,
                    )
                }
            }

            val warnings = mutableListOf<String>()
            if (beforeMetrics.os2WinAscent != null && afterMetrics.os2WinAscent != null) {
                val expectedAsc = (beforeMetrics.os2WinAscent - rewrite.deltaUpm).coerceIn(0, 65535)
                if (expectedAsc != beforeMetrics.os2WinAscent - rewrite.deltaUpm) {
                    warnings.add("OS/2.usWinAscent 已按 uint16 范围饱和裁剪为 $expectedAsc")
                }
            }
            if (beforeMetrics.os2WinDescent != null && afterMetrics.os2WinDescent != null) {
                val expectedDesc = (beforeMetrics.os2WinDescent + rewrite.deltaUpm).coerceIn(0, 65535)
                if (expectedDesc != beforeMetrics.os2WinDescent + rewrite.deltaUpm) {
                    warnings.add("OS/2.usWinDescent 已按 uint16 范围饱和裁剪为 $expectedDesc")
                }
            }

            val suggestedDisplayName = suggestDisplayName(request.originalDisplayName, request.shiftEmPercent)
            val importResult = store.importFile(tempOutput, suggestedDisplayName)
            if (!importResult.success) {
                return MetricsCalibrationResult(
                    success = false,
                    suggestedDisplayName = suggestedDisplayName,
                    appliedDeltaUpm = rewrite.deltaUpm,
                    beforeMetrics = beforeMetrics,
                    afterMetrics = afterMetrics,
                    warnings = warnings,
                    errorMessage = importResult.errorMessage,
                )
            }
            MetricsCalibrationResult(
                success = true,
                record = importResult.record,
                parsedOutput = importResult.parsed ?: parsedOutput,
                alreadyExisted = importResult.alreadyExisted,
                suggestedDisplayName = suggestedDisplayName,
                appliedDeltaUpm = rewrite.deltaUpm,
                beforeMetrics = beforeMetrics,
                afterMetrics = afterMetrics,
                warnings = warnings,
            )
        } finally {
            runCatching { jobTempDir.deleteRecursively() }
        }
    }

    private fun failure(
        message: String,
        beforeMetrics: VerticalMetrics? = null,
        afterMetrics: VerticalMetrics? = null,
    ): MetricsCalibrationResult = MetricsCalibrationResult(
        success = false,
        beforeMetrics = beforeMetrics,
        afterMetrics = afterMetrics,
        errorMessage = message,
    )

    companion object {
        private val EXTENSION = Regex("(?i)\\.(ttf|otf|ttc)$")
        private val EXISTING_SUFFIX = Regex("(?i)[-_ ]?基线[+-]?\\d+(?:\\.\\d+)?%$")

        /** Builds a safe suggested name such as `MiSans-基线+4.3%.ttf`, avoiding suffix stacking. */
        fun suggestDisplayName(originalDisplayName: String?, shiftEmPercent: Float): String {
            val stem = StaticInstantiateCommandBuilder.sanitizeFileName(originalDisplayName)
                .replace(EXTENSION, "")
                .replace(EXISTING_SUFFIX, "")
                .trimEnd('-', '_', ' ')
                .trim()
                .let { if (it.isEmpty() || it == "." || it == "..") "font" else it }
            val percent = String.format(Locale.US, "%+.1f", shiftEmPercent)
            return "$stem-基线$percent%.ttf"
        }

        private fun verifyMetricsShift(
            before: VerticalMetrics,
            after: VerticalMetrics,
            deltaUpm: Int,
        ): String? {
            if (after.unitsPerEm != before.unitsPerEm || after.os2FsSelection != before.os2FsSelection) {
                return "校准前后 unitsPerEm 或 OS/2.fsSelection 发生变化"
            }
            val beforeAsc = before.hheaAscender
            val beforeDesc = before.hheaDescender
            val afterAsc = after.hheaAscender
            val afterDesc = after.hheaDescender
            if (beforeAsc == null || beforeDesc == null || afterAsc == null || afterDesc == null ||
                afterAsc != beforeAsc - deltaUpm || afterDesc != beforeDesc - deltaUpm ||
                after.hheaLineGap != before.hheaLineGap
            ) {
                return "校准后 hhea 垂直度量未按 deltaUpm=$deltaUpm 精确变化"
            }
            if (after.hheaLineHeight != before.hheaLineHeight) {
                return "校准后 hhea 行高发生变化，已拒绝导入"
            }
            if (before.os2TypoAscender != null && after.os2TypoAscender != before.os2TypoAscender - deltaUpm) {
                return "校准后 OS/2.sTypoAscender 未按 deltaUpm=$deltaUpm 变化"
            }
            if (before.os2TypoDescender != null && after.os2TypoDescender != before.os2TypoDescender - deltaUpm) {
                return "校准后 OS/2.sTypoDescender 未按 deltaUpm=$deltaUpm 变化"
            }
            if (before.os2TypoLineGap != null && after.os2TypoLineGap != before.os2TypoLineGap) {
                return "校准后 OS/2.sTypoLineGap 发生变化"
            }
            if (before.os2WinAscent != null &&
                after.os2WinAscent != (before.os2WinAscent - deltaUpm).coerceIn(0, 65535)
            ) {
                return "校准后 OS/2.usWinAscent 不符合预期"
            }
            if (before.os2WinDescent != null &&
                after.os2WinDescent != (before.os2WinDescent + deltaUpm).coerceIn(0, 65535)
            ) {
                return "校准后 OS/2.usWinDescent 不符合预期"
            }
            return null
        }
    }
}
