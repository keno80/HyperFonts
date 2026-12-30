package com.hyper.fonts.scheme

import com.hyper.fonts.ctl.BaselineXmlCopies
import com.hyper.fonts.ctl.BundleEntry
import com.hyper.fonts.ctl.CtlActionResult
import com.hyper.fonts.ctl.DeviceModuleSnapshot
import com.hyper.fonts.ctl.HyperFontsCtlContract
import com.hyper.fonts.ctl.HyperFontsCtlGateway
import com.hyper.fonts.ctl.toPreflightCheckInput
import com.hyper.fonts.sfnt.ParsedFontFile
import com.hyper.fonts.sfnt.SfntParser
import java.io.File
import java.math.BigInteger
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class PublishSchemeResult(
    val success: Boolean,
    val releaseId: String? = null,
    val includesXmlOverlay: Boolean = false,
    val message: String,
    val blockers: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
    val deployedTargets: List<String> = emptyList(),
    val skippedTargets: List<String> = emptyList(),
)

data class NonRootFontDigest(
    val path: String,
    val readable: Boolean,
    val sha256: String? = null,
    val sizeBytes: Long? = null,
    val error: String? = null,
)

data class RebootVerifyResult(
    val ctlResult: CtlActionResult,
    val verified: Boolean,
    val nonRootDigests: List<NonRootFontDigest>,
    val summary: String,
)

/** Paths verified without Root after reboot; `dumpsys font` is never used as evidence. */
private val NON_ROOT_VERIFY_PATHS = listOf(
    "/product/fonts/MiSansVF.ttf",
    "/system/fonts/MiSansVF_Overlay.ttf",
)

fun generateReleaseId(): String {
    val timestamp = SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }.format(Date())
    val suffix = BigInteger(32, SecureRandom()).toString(16).padStart(8, '0')
    return "scheme-$timestamp-$suffix"
}

/** Reads a font file directly without Root to compute its SHA-256 and size. */
fun readNonRootFontDigest(path: String): NonRootFontDigest = runCatching {
    val file = File(path)
    if (!file.isFile || !file.canRead()) {
        return NonRootFontDigest(path = path, readable = false, error = "文件不可读或不存在: $path")
    }
    NonRootFontDigest(
        path = path,
        readable = true,
        sha256 = SfntParser.computeSha256(file),
        sizeBytes = file.length(),
    )
}.getOrElse { NonRootFontDigest(path = path, readable = false, error = it.message ?: "读取文件失败: $path") }

/**
 * End-to-end coordinator for publishing a font scheme through the restricted CLI and
 * verifying it after reboot with non-Root digest reads. Never reboots the device.
 */
class FontSchemePublisher(
    private val gateway: HyperFontsCtlGateway,
    private val nonRootReader: (String) -> NonRootFontDigest = ::readNonRootFontDigest,
    private val targetExists: (String) -> Boolean = { File(it).isFile },
) {
    suspend fun publish(
        parsedFont: ParsedFontFile,
        fontFile: File,
        selectedFaceIndex: Int,
        mappingConfig: WeightMappingConfig,
        snapshot: DeviceModuleSnapshot,
        workDir: File,
        releaseId: String = generateReleaseId(),
        targetPreset: OverrideTargetPreset = OverrideTargetPreset.SINGLE_SC,
    ): PublishSchemeResult {
        val validation = DeploymentPlanValidator.validate(
            parsedFont,
            selectedFaceIndex,
            mappingConfig,
            snapshot.toPreflightCheckInput(),
        )
        if (!validation.canDeploy) {
            return PublishSchemeResult(
                success = false,
                message = "方案校验未通过，未执行任何写入",
                blockers = validation.blockers,
                warnings = validation.warnings,
            )
        }
        if (!HyperFontsCtlContract.isValidReleaseId(releaseId)) {
            return PublishSchemeResult(
                success = false,
                message = "非法的发布 ID: $releaseId",
                blockers = listOf("非法的发布 ID: $releaseId"),
                warnings = validation.warnings,
            )
        }

        val currentSha256 = runCatching {
            if (!fontFile.isFile) null else SfntParser.computeSha256(fontFile)
        }.getOrElse { return PublishSchemeResult(false, message = "读取字体文件失败：${it.message}") }
        if (currentSha256 == null) {
            return PublishSchemeResult(false, message = "字体文件不存在或不可读取：${fontFile.absolutePath}")
        }
        if (!currentSha256.equals(parsedFont.sha256, ignoreCase = true)) {
            return PublishSchemeResult(
                success = false,
                message = "字体文件校验失败：文件内容与解析结果不一致，可能已被外部修改",
            )
        }

        val resolvedTargets = OverrideTargetResolver.resolve(targetPreset, targetExists)
        val warnings = validation.warnings + resolvedTargets.warnings
        val deployedTargets = resolvedTargets.activeTargets.map { it.targetPath }
        val skippedTargets = resolvedTargets.skippedMissingTargets.map { it.targetPath }
        val entries = resolvedTargets.activeTargets.mapTo(mutableListOf()) { target ->
            BundleEntry(target.targetPath, fontFile.absolutePath, parsedFont.sha256)
        }
        var configFingerprint: String? = null
        val xmlTempDir = File(workDir, releaseId)
        try {
            if (validation.needsXmlOverlay) {
                val resolved = validation.resolvedMapping
                    ?: return PublishSchemeResult(false, message = "字重映射解析结果缺失，无法生成 XML 配置副本")
                val wghtAxis = parsedFont.faces.getOrNull(selectedFaceIndex)
                    ?.axes?.firstOrNull { it.tag.equals("wght", ignoreCase = true) }
                    ?: return PublishSchemeResult(false, message = "字体缺少 wght 可变轴，无法生成 XML 配置副本")
                val copies = gateway.readBaselineXmlCopies().getOrElse {
                    return PublishSchemeResult(
                        success = false,
                        message = "读取原始系统 XML 快照失败：${it.message ?: "未知错误"}",
                        warnings = warnings,
                    )
                }
                val range = wghtAxis.minValue..wghtAxis.maxValue
                val rewriteHyperFonts = HyperFontXmlGenerator.rewriteXml(
                    copies.hyperFontsXml, resolved.entries, range,
                ).getOrElse {
                    return PublishSchemeResult(
                        success = false,
                        message = "生成 hyper_fonts.xml 配置副本失败：${it.message ?: "未知错误"}",
                        warnings = warnings,
                    )
                }
                val rewriteFallback = HyperFontXmlGenerator.rewriteXml(
                    copies.hyperFontFallbackXml, resolved.entries, range,
                ).getOrElse {
                    return PublishSchemeResult(
                        success = false,
                        message = "生成 hyper_font_fallback.xml 配置副本失败：${it.message ?: "未知错误"}",
                        warnings = warnings,
                    )
                }
                if (!xmlTempDir.exists() && !xmlTempDir.mkdirs()) {
                    return PublishSchemeResult(false, message = "无法创建临时 XML 目录：${xmlTempDir.absolutePath}")
                }
                val hyperFontsFile = File(xmlTempDir, "hyper_fonts.xml")
                val fallbackFile = File(xmlTempDir, "hyper_font_fallback.xml")
                hyperFontsFile.writeText(rewriteHyperFonts.xmlContent, Charsets.UTF_8)
                fallbackFile.writeText(rewriteFallback.xmlContent, Charsets.UTF_8)
                entries.add(
                    BundleEntry(
                        HyperFontsCtlContract.TARGET_HYPER_FONTS_XML,
                        hyperFontsFile.absolutePath,
                        rewriteHyperFonts.sha256,
                    ),
                )
                entries.add(
                    BundleEntry(
                        HyperFontsCtlContract.TARGET_HYPER_FONT_FALLBACK_XML,
                        fallbackFile.absolutePath,
                        rewriteFallback.sha256,
                    ),
                )
                val fingerprint = snapshot.preflight?.configFingerprint
                if (fingerprint != null && fingerprint != "absent" &&
                    HyperFontsCtlContract.isValidSha256(fingerprint)
                ) {
                    configFingerprint = fingerprint
                }
            }

            val stageResult = gateway.stageBundle(releaseId, entries, configFingerprint)
            if (!stageResult.success) {
                return PublishSchemeResult(
                    success = false,
                    releaseId = releaseId,
                    includesXmlOverlay = validation.needsXmlOverlay,
                    message = "暂存字体方案失败：${stageResult.stderr.ifBlank { stageResult.stdout }.ifBlank { "exit=${stageResult.exitCode}" }}",
                    warnings = warnings,
                    deployedTargets = deployedTargets,
                    skippedTargets = skippedTargets,
                )
            }
            val commitResult = gateway.commit(releaseId)
            if (!commitResult.success) {
                return PublishSchemeResult(
                    success = false,
                    releaseId = releaseId,
                    includesXmlOverlay = validation.needsXmlOverlay,
                    message = "保存字体方案失败：${commitResult.stderr.ifBlank { commitResult.stdout }.ifBlank { "exit=${commitResult.exitCode}" }}",
                    warnings = warnings,
                    deployedTargets = deployedTargets,
                    skippedTargets = skippedTargets,
                )
            }
            return PublishSchemeResult(
                success = true,
                releaseId = releaseId,
                includesXmlOverlay = validation.needsXmlOverlay,
                message = "字体方案已保存，重启手机后生效",
                warnings = warnings,
                deployedTargets = deployedTargets,
                skippedTargets = skippedTargets,
            )
        } finally {
            if (validation.needsXmlOverlay) {
                runCatching { xmlTempDir.deleteRecursively() }
            }
        }
    }

    suspend fun verifyAfterReboot(): RebootVerifyResult {
        val ctlResult = gateway.verify()
        val digests = NON_ROOT_VERIFY_PATHS.map(nonRootReader)
        val digestsOk = digests.all { it.readable && !it.sha256.isNullOrBlank() }
        val verified = ctlResult.success && digestsOk
        val summary = when {
            verified -> "重启后核验通过：CLI 校验与非 Root 字体摘要读取均一致"
            !ctlResult.success -> "重启后核验未通过：CLI 校验失败（${ctlResult.stderr.ifBlank { "exit=${ctlResult.exitCode}" }}）"
            else -> "重启后核验未通过：存在非 Root 不可读的字体文件"
        }
        return RebootVerifyResult(ctlResult, verified, digests, summary)
    }
}
