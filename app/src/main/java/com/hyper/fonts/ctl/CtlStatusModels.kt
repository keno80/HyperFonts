package com.hyper.fonts.ctl

import com.hyper.fonts.scheme.PreflightCheckInput

/** Four-state baseline distinction: factory baseline vs other currently visible configuration. */
enum class BaselineKind { FACTORY_BASELINE, CURRENT_VISIBLE, UNKNOWN, ABSENT }

/** Config fingerprint comparison reported by `hyperfonts-ctl preflight`. */
enum class ConfigFingerprintStatus { MATCH, CHANGED, NO_BASELINE, UNKNOWN }

/** Strictly read-only report produced by `hyperfonts-ctl preflight`. */
data class PreflightReport(
    val themeOverride: Boolean,
    val themeFontsDir: Boolean,
    val themeWebviewTarget: String,
    val misansOverlayTarget: String,
    val productMisansVfSha256: String,
    val configFingerprint: String,
    val baselineConfigFingerprint: String,
    val configFingerprintStatus: ConfigFingerprintStatus,
    val baselineXmlReady: Boolean,
    val moduleDisabled: Boolean,
    val warnings: List<String> = emptyList(),
)

/** One `--entry <target> <source> <sha256>` of `hyperfonts-ctl stage-bundle`. */
data class BundleEntry(val target: String, val sourcePath: String, val sha256: String)

/** Non-empty original system XML snapshots stored under the module state directory. */
data class BaselineXmlCopies(val hyperFontsXml: String, val hyperFontFallbackXml: String)

/** `action:id` pair from `pending` / `boot_promoted`, e.g. `apply:single-2026...` or `clear:none`. */
data class CtlActionState(val action: String, val releaseId: String) {
    val isNone: Boolean get() = action == "none"
    val isApply: Boolean get() = action == "apply"
    val isClear: Boolean get() = action == "clear"
}

data class CtlStatus(
    val baseline: BaselineKind,
    val activeReleaseId: String,
    val pending: CtlActionState,
    val lastVerifiedReleaseId: String,
    val bootPromoted: CtlActionState,
    val moduleDisabled: Boolean,
    val payloadPresent: Boolean,
    val lastError: String,
    val warnings: List<String> = emptyList(),
) {
    val hasPending: Boolean get() = !pending.isNone
    val hasBootPromoted: Boolean get() = !bootPromoted.isNone
    val hasError: Boolean get() = lastError.isNotEmpty() && lastError != "none"
}

data class CtlActionResult(
    val success: Boolean,
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
)

enum class VfsRuleKind { VFS_ENABLED, NON_VFS, RULE_MISSING, CONFIG_MISSING, UNKNOWN }

data class VfsRuleStatus(val kind: VfsRuleKind, val mode: String? = null) {
    companion object {
        val VFS_ENABLED = VfsRuleStatus(VfsRuleKind.VFS_ENABLED, "vfs")
        val RULE_MISSING = VfsRuleStatus(VfsRuleKind.RULE_MISSING)
        val CONFIG_MISSING = VfsRuleStatus(VfsRuleKind.CONFIG_MISSING)
        val UNKNOWN = VfsRuleStatus(VfsRuleKind.UNKNOWN)
        fun nonVfs(mode: String) = VfsRuleStatus(VfsRuleKind.NON_VFS, mode)
    }
}

/** Strictly read-only snapshot produced by [HyperFontsCtlGateway.queryDeviceStatus]. */
data class DeviceModuleSnapshot(
    val rootGranted: Boolean,
    val ctlAvailable: Boolean,
    val ctlExecutable: Boolean,
    val status: CtlStatus?,
    val vfsRuleStatus: VfsRuleStatus,
    val error: String? = null,
    val preflight: PreflightReport? = null,
)

/**
 * Converts the read-only snapshot into deployment preflight input.
 * Unknown values fail closed: missing preflight or conservatively parsed flags must never
 * allow a deployment to proceed.
 */
fun DeviceModuleSnapshot.toPreflightCheckInput(): PreflightCheckInput = PreflightCheckInput(
    rootGranted = rootGranted,
    ctlExecutable = ctlExecutable,
    moduleDisabled = preflight?.moduleDisabled ?: (status?.moduleDisabled ?: true),
    themeOverrideActive = preflight?.themeOverride == true,
    vfsRuleEnabled = vfsRuleStatus.kind == VfsRuleKind.VFS_ENABLED,
    configFingerprintChanged = when (preflight?.configFingerprintStatus) {
        ConfigFingerprintStatus.CHANGED, ConfigFingerprintStatus.UNKNOWN -> true
        else -> false
    },
    baselineXmlReady = preflight?.baselineXmlReady == true,
    preflightAvailable = preflight != null,
)
