package com.hyper.fonts.ctl

import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Restricted interface to the module CLI; [queryDeviceStatus] is strictly read-only. */
interface HyperFontsCtlGateway {
    suspend fun queryDeviceStatus(): DeviceModuleSnapshot
    suspend fun verify(): CtlActionResult
    suspend fun stageSingle(
        target: String,
        sourcePath: String,
        sha256: String,
        releaseId: String,
    ): CtlActionResult
    suspend fun stageBundle(
        releaseId: String,
        entries: List<BundleEntry>,
        configFingerprint: String? = null,
    ): CtlActionResult = CtlActionResult(false, -1, "", "网关不支持 stageBundle")
    suspend fun recordBaseline(mode: String = "default"): CtlActionResult =
        CtlActionResult(false, -1, "", "网关不支持 recordBaseline")
    suspend fun readBaselineXmlCopies(): Result<BaselineXmlCopies> =
        Result.failure(IllegalStateException("网关不支持读取原始系统 XML 快照"))
    suspend fun commit(releaseId: String): CtlActionResult
    suspend fun cancel(): CtlActionResult
    suspend fun rollbackToEmpty(): CtlActionResult
    suspend fun rollbackToLastVerified(): CtlActionResult
    /** Explicit user-confirmed manual reboot; never invoked automatically by publish/rollback/commit. */
    suspend fun rebootDevice(): CtlActionResult =
        CtlActionResult(false, -1, "", "网关不支持手动重启")
}

/**
 * libsu caches the first non-root Shell when root access has not been granted yet.
 * Drop that stale cached shell so a later root grant is picked up on refresh.
 */
private fun acquireRootShell(): Shell {
    val cached = Shell.getCachedShell()
    if (cached != null && !cached.isRoot) {
        runCatching { cached.close() }
    }
    return Shell.getShell()
}

/**
 * libsu-backed implementation. All CLI mutating calls go through [CtlCommandBuilder] and
 * never write system partitions or theme directories; the device is rebooted only by the
 * explicit, confirmed [rebootDevice] call.
 */
class LibsuHyperFontsCtlClient(
    private val ctlPath: String = HyperFontsCtlContract.DEFAULT_CTL_PATH,
    private val configPath: String = HyperFontsCtlContract.DEFAULT_CONFIG_PATH,
    private val shellProvider: () -> Shell = ::acquireRootShell,
) : HyperFontsCtlGateway {

    override suspend fun queryDeviceStatus(): DeviceModuleSnapshot = withContext(Dispatchers.IO) {
        val shell = shellProvider()
        if (!shell.isRoot) {
            return@withContext DeviceModuleSnapshot(
                rootGranted = false,
                ctlAvailable = false,
                ctlExecutable = false,
                status = null,
                vfsRuleStatus = VfsRuleStatus.UNKNOWN,
                error = "未获得 Root 权限，无法读取模块状态",
            )
        }
        val quotedCtl = CtlCommandBuilder.quote(ctlPath)
        val quotedConfig = CtlCommandBuilder.quote(configPath)

        val ctlState = runCommand(
            shell,
            "if [ -f $quotedCtl ] && [ -x $quotedCtl ]; then printf EXECUTABLE; " +
                "elif [ -f $quotedCtl ]; then printf PRESENT_NOT_EXECUTABLE; else printf MISSING; fi",
        ).stdout.trim()
        val ctlAvailable = ctlState != "MISSING"
        val ctlExecutable = ctlState == "EXECUTABLE"

        val statusText = if (ctlExecutable) runCommand(shell, "$quotedCtl status").stdout else null
        val parsedStatus = statusText?.let { CtlStatusParser.parse(it) }
        // Read-only primary font digest of the pending release; absent/malformed manifest stays null.
        val pendingFontSha256 = if (parsedStatus?.pending?.isApply == true) {
            runCatching {
                val manifestPath = HyperFontsCtlContract.releaseManifestPath(parsedStatus.pending.releaseId)
                    ?: return@runCatching null
                val quotedManifest = CtlCommandBuilder.quote(manifestPath)
                val manifest = runCommand(shell, "if [ -f $quotedManifest ]; then cat $quotedManifest; fi")
                manifest.takeIf { it.success }?.stdout
                    ?.let { ReleaseManifestParser.extractPrimaryFontSha256(it) }
            }.getOrNull()
        } else {
            null
        }
        // Older modules without `preflight` return non-zero; keep preflight = null without
        // breaking the existing status view.
        val preflightResult = if (ctlExecutable) runCommand(shell, "$quotedCtl preflight") else null
        val parsedPreflight = preflightResult
            ?.takeIf { it.success && it.stdout.isNotBlank() }
            ?.let { PreflightParser.parse(it.stdout) }

        val quotedLegacyConfig = CtlCommandBuilder.quote(HyperFontsCtlContract.LEGACY_CONFIG_PATH)
        val configCheck = buildString {
            append("if [ -f $quotedConfig ]; then printf PRESENT; ")
            if (configPath == HyperFontsCtlContract.DEFAULT_CONFIG_PATH) {
                append("elif [ -f $quotedLegacyConfig ]; then printf LEGACY_PRESENT; ")
            }
            append("else printf MISSING; fi")
        }
        val configState = runCommand(shell, configCheck).stdout.trim()
        val configText = when (configState) {
            "PRESENT" -> runCommand(shell, "cat $quotedConfig").stdout
            "LEGACY_PRESENT" -> runCommand(shell, "cat $quotedLegacyConfig").stdout
            else -> null
        }
        val vfsRuleStatus = if (configText == null) VfsRuleStatus.CONFIG_MISSING else HybridMountRuleParser.parse(configText)

        val quotedModuleProp = CtlCommandBuilder.quote(HyperFontsCtlContract.DEFAULT_MODULE_PROP_PATH)
        val modulePropResult = runCommand(shell, "if [ -f $quotedModuleProp ]; then cat $quotedModuleProp; fi")
        val moduleVersion = if (modulePropResult.success) {
            ModulePropParser.parse(modulePropResult.stdout)
        } else {
            null
        }

        val systemWeightScale = runCommand(shell, "settings get system key_miui_font_weight_scale")
            .takeIf { it.success }?.stdout?.trim()
        val globalWeightScale = runCommand(shell, "settings get global key_miui_font_weight_scale")
            .takeIf { it.success }?.stdout?.trim()
        val globalIsDefaultFont = runCommand(shell, "settings get global is_default_font")
            .takeIf { it.success }?.stdout?.trim()
        val systemFontSettings = SystemFontSettingsParser.parse(
            systemWeightScale, globalWeightScale, globalIsDefaultFont,
        )

        val error = when {
            !ctlAvailable -> "未找到 hyperfonts-ctl: $ctlPath"
            !ctlExecutable -> "hyperfonts-ctl 不可执行: $ctlPath"
            parsedStatus?.hasError == true -> parsedStatus.lastError
            else -> null
        }
        DeviceModuleSnapshot(
            rootGranted = true,
            ctlAvailable = ctlAvailable,
            ctlExecutable = ctlExecutable,
            status = parsedStatus,
            vfsRuleStatus = vfsRuleStatus,
            error = error,
            preflight = parsedPreflight,
            moduleVersion = moduleVersion,
            systemFontSettings = systemFontSettings,
            pendingFontSha256 = pendingFontSha256,
        )
    }

    override suspend fun recordBaseline(mode: String): CtlActionResult =
        execute(runCatching { CtlCommandBuilder.recordBaseline(mode) }.getOrElse { return rejected(it) })

    override suspend fun stageBundle(
        releaseId: String,
        entries: List<BundleEntry>,
        configFingerprint: String?,
    ): CtlActionResult = execute(
        runCatching { CtlCommandBuilder.stageBundle(releaseId, entries, configFingerprint) }
            .getOrElse { return rejected(it) },
    )

    override suspend fun readBaselineXmlCopies(): Result<BaselineXmlCopies> = withContext(Dispatchers.IO) {
        val shell = shellProvider()
        if (!shell.isRoot) {
            return@withContext Result.failure(IllegalStateException("未获得 Root 权限，无法读取原始系统 XML 快照"))
        }
        val quotedHyperFonts = CtlCommandBuilder.quote(HyperFontsCtlContract.BASELINE_XML_HYPER_FONTS)
        val quotedFallback = CtlCommandBuilder.quote(HyperFontsCtlContract.BASELINE_XML_HYPER_FONT_FALLBACK)
        val presence = runCommand(shell, "[ -s $quotedHyperFonts ] && [ -s $quotedFallback ]")
        if (!presence.success) {
            return@withContext Result.failure(IllegalStateException("原始系统 XML 快照不存在或为空，无法生成配置副本"))
        }
        val hyperFonts = runCommand(shell, "cat $quotedHyperFonts")
        val fallback = runCommand(shell, "cat $quotedFallback")
        if (!hyperFonts.success || hyperFonts.stdout.isBlank() || !fallback.success || fallback.stdout.isBlank()) {
            return@withContext Result.failure(IllegalStateException("读取原始系统 XML 快照失败"))
        }
        Result.success(BaselineXmlCopies(hyperFonts.stdout, fallback.stdout))
    }

    override suspend fun verify(): CtlActionResult =
        execute(CtlCommandBuilder.verify())

    override suspend fun stageSingle(
        target: String,
        sourcePath: String,
        sha256: String,
        releaseId: String,
    ): CtlActionResult = execute(
        runCatching { CtlCommandBuilder.stageSingle(target, sourcePath, sha256, releaseId) }
            .getOrElse { return rejected(it) },
    )

    override suspend fun commit(releaseId: String): CtlActionResult =
        execute(runCatching { CtlCommandBuilder.commit(releaseId) }.getOrElse { return rejected(it) })

    override suspend fun cancel(): CtlActionResult =
        execute(CtlCommandBuilder.cancel())

    override suspend fun rollbackToEmpty(): CtlActionResult =
        execute(CtlCommandBuilder.rollbackToEmpty())

    override suspend fun rollbackToLastVerified(): CtlActionResult =
        execute(CtlCommandBuilder.rollbackToLastVerified())

    override suspend fun rebootDevice(): CtlActionResult = withContext(Dispatchers.IO) {
        val shell = shellProvider()
        if (!shell.isRoot) {
            return@withContext CtlActionResult(false, -1, "", "未获得 Root 权限")
        }
        val result = runCommand(shell, HyperFontsCtlContract.REBOOT_COMMAND)
        CtlActionResult(result.success, result.exitCode, result.stdout, result.stderr)
    }

    private suspend fun execute(subCommand: String): CtlActionResult = withContext(Dispatchers.IO) {
        val shell = shellProvider()
        if (!shell.isRoot) {
            return@withContext CtlActionResult(false, -1, "", "未获得 Root 权限")
        }
        val result = runCommand(shell, "${CtlCommandBuilder.quote(ctlPath)} $subCommand")
        CtlActionResult(result.success, result.exitCode, result.stdout, result.stderr)
    }

    private fun rejected(error: Throwable): CtlActionResult =
        CtlActionResult(false, -1, "", "参数未通过白名单校验: ${error.message}")

    private fun runCommand(shell: Shell, command: String): RawResult {
        val out = mutableListOf<String>()
        val err = mutableListOf<String>()
        val result = shell.newJob().add(command).to(out, err).exec()
        return RawResult(result.isSuccess, result.code, out.joinToString("\n"), err.joinToString("\n"))
    }

    private data class RawResult(val success: Boolean, val exitCode: Int, val stdout: String, val stderr: String)
}
