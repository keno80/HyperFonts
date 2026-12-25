package com.hyper.fonts.ctl

/** Four-state baseline distinction: factory baseline vs other currently visible configuration. */
enum class BaselineKind { FACTORY_BASELINE, CURRENT_VISIBLE, UNKNOWN, ABSENT }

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
)
