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
    suspend fun commit(releaseId: String): CtlActionResult
    suspend fun cancel(): CtlActionResult
    suspend fun rollbackToEmpty(): CtlActionResult
    suspend fun rollbackToLastVerified(): CtlActionResult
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
 * libsu-backed implementation. All mutating calls go through [CtlCommandBuilder] and
 * never write system partitions, theme directories, or reboot the device directly.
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
        )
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
