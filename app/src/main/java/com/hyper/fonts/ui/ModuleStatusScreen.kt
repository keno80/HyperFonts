package com.hyper.fonts.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hyper.fonts.ctl.BaselineKind
import com.hyper.fonts.ctl.ConfigFingerprintStatus
import com.hyper.fonts.ctl.CtlActionState
import com.hyper.fonts.ctl.DeviceModuleSnapshot
import com.hyper.fonts.ctl.ModuleVersionInfo
import com.hyper.fonts.ctl.VfsRuleKind
import com.hyper.fonts.ctl.VfsRuleStatus
import com.hyper.fonts.scheme.RebootVerifyResult
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

private enum class RollbackConfirmation { EMPTY, LAST_VERIFIED }

@Composable
fun ModuleStatusScreen(
    snapshot: DeviceModuleSnapshot?,
    loading: Boolean,
    loadError: String?,
    actionBusy: Boolean,
    actionFeedback: String?,
    actionFeedbackIsError: Boolean,
    lastVerifyResult: RebootVerifyResult?,
    onRefreshStatus: () -> Unit,
    onRecordBaseline: () -> Unit,
    onCancelPending: () -> Unit,
    onRebootDevice: () -> Unit,
    onVerifyAfterReboot: () -> Unit,
    onRollbackToEmpty: () -> Unit,
    onRollbackToLastVerified: () -> Unit,
    onDismissActionFeedback: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MiuixTheme.colorScheme
    var confirmingRollback by remember { mutableStateOf<RollbackConfirmation?>(null) }
    var confirmingReboot by remember { mutableStateOf(false) }
    val status = snapshot?.status
    val operationsEnabled = snapshot?.rootGranted == true && snapshot.ctlExecutable && !actionBusy
    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { SmallTitle(text = "运行环境与挂载通道（只读）", modifier = Modifier.padding(top = 4.dp)) }
        item {
            Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
                if (loading) {
                    Text("正在读取模块只读状态…", fontSize = 14.sp, color = colors.onSurfaceVariantSummary)
                } else if (snapshot == null) {
                    Text(
                        text = loadError ?: "尚未读取模块状态，点击右上角「刷新」进行只读探测。",
                        fontSize = 13.sp,
                        color = colors.error,
                    )
                } else {
                    StatusRow("Root 权限", if (snapshot.rootGranted) "已获得" else "未获得")
                    StatusRow("模块版本", moduleVersionText(snapshot.moduleVersion))
                    StatusRow(
                        "hyperfonts-ctl",
                        when {
                            !snapshot.rootGranted -> "未知（未获得 Root 权限）"
                            snapshot.ctlExecutable -> "可用且可执行"
                            snapshot.ctlAvailable -> "存在但不可执行"
                            else -> "未找到"
                        },
                    )
                    val vfsRuleValueColor = when (snapshot.vfsRuleStatus.kind) {
                        VfsRuleKind.VFS_ENABLED -> colors.primary
                        VfsRuleKind.OVERLAY_DISABLE_UMOUNT -> colors.onSurface
                        VfsRuleKind.NON_VFS -> colors.error
                        VfsRuleKind.RULE_MISSING, VfsRuleKind.CONFIG_MISSING, VfsRuleKind.UNKNOWN ->
                            colors.onSurfaceVariantSummary
                    }
                    StatusRow(
                        "Hybrid Mount VFS 规则",
                        vfsRuleText(snapshot.vfsRuleStatus),
                        valueColor = vfsRuleValueColor,
                    )
                    StatusRow("系统粗细滑块", systemWeightScaleText(snapshot.systemFontSettings?.weightScale))
                    StatusRow("系统默认字体标志", isDefaultFontText(snapshot.systemFontSettings?.isDefaultFont))
                    val status = snapshot.status
                    StatusRow("模块禁用态", if (status == null) "未知" else if (status.moduleDisabled) "是（module_disabled=1）" else "否（module_disabled=0）")
                    StatusRow("载荷树存在性", if (status == null) "未知" else if (status.payloadPresent) "存在（payload_present=1）" else "不存在（payload_present=0）")
                    if (snapshot.error != null) {
                        Spacer(Modifier.height(8.dp))
                        Text("探测提示：${snapshot.error}", fontSize = 12.sp, color = colors.error)
                    }
                }
            }
        }

        item { SmallTitle(text = "四类方案状态（严格区分）") }
        item {
            Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
                val status = snapshot?.status
                if (status == null) {
                    Text("暂无可解析的 hyperfonts-ctl status 输出。", fontSize = 13.sp, color = colors.onSurfaceVariantSummary)
                } else {
                    StatusRow("初始基线 / 当前可见配置", baselineText(status.baseline))
                    StatusRow("当前生效方案", releaseText(status.activeReleaseId))
                    StatusRow("待生效方案", actionText(status.pending))
                    StatusRow("上一份已验证方案", releaseText(status.lastVerifiedReleaseId))
                    if (status.hasBootPromoted) {
                        StatusRow("开机自动提升", actionText(status.bootPromoted))
                    }
                    if (status.hasError) {
                        Spacer(Modifier.height(8.dp))
                        Text("最近错误：${status.lastError}", fontSize = 12.sp, color = colors.error)
                    }
                    if (status.warnings.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        HorizontalDivider()
                        Spacer(Modifier.height(6.dp))
                        Text("解析警告：", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = colors.onSurface)
                        status.warnings.forEach { warning ->
                            Spacer(Modifier.height(3.dp))
                            Text("• $warning", fontSize = 12.sp, color = colors.onSurfaceVariantSummary)
                        }
                    }
                }
            }
        }

        item { SmallTitle(text = "前置安全检查") }
        item {
            Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
                val preflight = snapshot?.preflight
                when {
                    preflight != null -> {
                        StatusRow(
                            "主题覆盖态",
                            if (preflight.themeOverride) "已激活（阻断部署）" else "未激活",
                            valueColor = if (preflight.themeOverride) colors.error else colors.onSurface,
                        )
                        val fingerprintText = when (preflight.configFingerprintStatus) {
                            ConfigFingerprintStatus.MATCH -> "匹配"
                            ConfigFingerprintStatus.CHANGED -> "已变化（需复扫基线）"
                            ConfigFingerprintStatus.NO_BASELINE -> "未记录基线"
                            ConfigFingerprintStatus.UNKNOWN -> "未知"
                        }
                        StatusRow(
                            "系统配置指纹",
                            fingerprintText,
                            valueColor = when (preflight.configFingerprintStatus) {
                                ConfigFingerprintStatus.MATCH -> colors.primary
                                ConfigFingerprintStatus.CHANGED, ConfigFingerprintStatus.UNKNOWN -> colors.error
                                ConfigFingerprintStatus.NO_BASELINE -> colors.onSurfaceVariantSummary
                            },
                        )
                        StatusRow(
                            "原始系统 XML 快照",
                            if (preflight.baselineXmlReady) "已就绪" else "未就绪",
                            valueColor = if (preflight.baselineXmlReady) colors.primary else colors.error,
                        )
                        StatusRow(
                            "/product/fonts/MiSansVF.ttf SHA-256",
                            if (preflight.productMisansVfSha256.isBlank()) {
                                "未知"
                            } else {
                                "${preflight.productMisansVfSha256.take(16)}…"
                            },
                        )
                        if (preflight.warnings.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            HorizontalDivider()
                            Spacer(Modifier.height(6.dp))
                            Text("检查警告：", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = colors.onSurface)
                            preflight.warnings.forEach { warning ->
                                Spacer(Modifier.height(3.dp))
                                Text("• $warning", fontSize = 12.sp, color = colors.onSurfaceVariantSummary)
                            }
                        }
                    }
                    snapshot != null && snapshot.rootGranted && snapshot.ctlExecutable -> {
                        Text(
                            text = "当前已安装模块未提供 preflight 能力（可能为 M1 版本），" +
                                "更新模块后可启用完整 M3 发布与配置副本功能。",
                            fontSize = 13.sp,
                            color = colors.onSurfaceVariantSummary,
                        )
                    }
                    else -> {
                        Text(
                            text = if (loading) "正在读取前置安全检查…" else
                                "尚未获取前置安全检查结果（需 Root 且受限管理 CLI 可执行）。",
                            fontSize = 13.sp,
                            color = colors.onSurfaceVariantSummary,
                        )
                        Spacer(Modifier.height(6.dp))
                        TextButton(
                            text = "刷新只读状态",
                            enabled = !loading,
                            onClick = onRefreshStatus,
                        )
                    }
                }
            }
        }

        item { SmallTitle(text = "方案管理与恢复（重启生效）") }
        item {
            Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
                if (actionFeedback != null) {
                    val accent = if (actionFeedbackIsError) colors.errorContainer else colors.primaryContainer
                    val onAccent = if (actionFeedbackIsError) colors.onErrorContainer else colors.onPrimaryContainer
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.defaultColors(accent, onAccent),
                        insideMargin = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = actionFeedback,
                                modifier = Modifier.weight(1f),
                                fontSize = 13.sp,
                                color = onAccent,
                            )
                            Spacer(Modifier.width(8.dp))
                            TextButton(text = "关闭", onClick = onDismissActionFeedback)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                }
                if (actionBusy) {
                    Text("正在执行模块操作，完成后将自动刷新状态…", fontSize = 13.sp, color = colors.primary)
                    Spacer(Modifier.height(10.dp))
                }
                if (!operationsEnabled && !actionBusy) {
                    Text(
                        text = "需获得 Root 权限且 hyperfonts-ctl 可执行后方可执行方案管理与恢复操作。",
                        fontSize = 13.sp,
                        color = colors.onSurfaceVariantSummary,
                    )
                    Spacer(Modifier.height(10.dp))
                }

                Button(
                    onClick = onRecordBaseline,
                    enabled = operationsEnabled,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("记录 / 复扫当前基线")
                }
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = onCancelPending,
                    enabled = operationsEnabled && status?.hasPending == true,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("撤销待生效方案")
                }
                if (operationsEnabled && status?.hasPending == true) {
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = { confirmingReboot = !confirmingReboot },
                        enabled = operationsEnabled,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColorsPrimary(),
                    ) {
                        Text("立即重启使方案生效")
                    }
                    if (confirmingReboot) {
                        RebootConfirmBar(
                            enabled = operationsEnabled,
                            onCancel = { confirmingReboot = false },
                            onConfirm = {
                                confirmingReboot = false
                                onRebootDevice()
                            },
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = onVerifyAfterReboot,
                    enabled = operationsEnabled,
                    modifier = Modifier.fillMaxWidth(),
                    colors = if (status?.hasBootPromoted == true) ButtonDefaults.buttonColorsPrimary()
                    else ButtonDefaults.buttonColors(),
                ) {
                    Text("重启后核验生效")
                }

                if (lastVerifyResult != null) {
                    Spacer(Modifier.height(10.dp))
                    HorizontalDivider()
                    Spacer(Modifier.height(8.dp))
                    Text("最近一次重启后核验", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = colors.onSurface)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = lastVerifyResult.summary,
                        fontSize = 12.sp,
                        color = if (lastVerifyResult.verified) colors.primary else colors.error,
                    )
                    lastVerifyResult.nonRootDigests.forEach { digest ->
                        Spacer(Modifier.height(4.dp))
                        StatusRow(
                            label = digest.path,
                            value = if (digest.readable && !digest.sha256.isNullOrBlank()) {
                                "${digest.sha256.take(16)}… · ${PreviewMath.formatFileSize(digest.sizeBytes ?: 0L)}"
                            } else {
                                "不可读：${digest.error ?: "未知原因"}"
                            },
                            valueColor = if (digest.readable) colors.onSurface else colors.error,
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))
                HorizontalDivider()
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = {
                        confirmingRollback = if (confirmingRollback == RollbackConfirmation.EMPTY) {
                            null
                        } else {
                            RollbackConfirmation.EMPTY
                        }
                    },
                    enabled = operationsEnabled,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("恢复系统默认字体")
                }
                if (confirmingRollback == RollbackConfirmation.EMPTY) {
                    RollbackConfirmBar(
                        question = "确认计划清除覆盖并恢复系统默认字体（重启后生效）？",
                        confirmLabel = "确认清除",
                        enabled = operationsEnabled,
                        onCancel = { confirmingRollback = null },
                        onConfirm = {
                            confirmingRollback = null
                            onRollbackToEmpty()
                        },
                    )
                }

                Spacer(Modifier.height(8.dp))
                val lastVerified = status?.lastVerifiedReleaseId
                Button(
                    onClick = {
                        confirmingRollback = if (confirmingRollback == RollbackConfirmation.LAST_VERIFIED) {
                            null
                        } else {
                            RollbackConfirmation.LAST_VERIFIED
                        }
                    },
                    enabled = operationsEnabled && lastVerified != null &&
                        lastVerified.isNotEmpty() && lastVerified != "none",
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("回退上一份已验证方案")
                }
                if (confirmingRollback == RollbackConfirmation.LAST_VERIFIED) {
                    RollbackConfirmBar(
                        question = "确认回退上一份已验证方案（重启后生效）？",
                        confirmLabel = "确认回退",
                        enabled = operationsEnabled,
                        onCancel = { confirmingRollback = null },
                        onConfirm = {
                            confirmingRollback = null
                            onRollbackToLastVerified()
                        },
                    )
                }
            }
        }

        item { SmallTitle(text = "安全与恢复边界说明") }
        item {
            Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
                Text(
                    text = "所有变更均经受限白名单 CLI 暂存校验后写入待生效态，重启前可撤销；" +
                        "保存方案或回退绝不自动重启，仅在用户显式点击并二次确认「立即重启」后才发起重启。",
                    fontSize = 13.sp,
                    color = colors.onSurface,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "客户端绝不直接写入系统分区、厂商主题目录或 /data/fonts；" +
                        "不以 dumpsys font 判定生效，重启后通过 CLI 校验与非 Root 字体摘要读取核验。",
                    fontSize = 13.sp,
                    color = colors.onSurfaceVariantSummary,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "如遇异常，可随时在 SukiSU Ultra 中禁用 HyperFonts 模块后重启兜底恢复。",
                    fontSize = 13.sp,
                    color = colors.onSurfaceVariantSummary,
                )
            }
        }
    }
}

@Composable
internal fun RebootConfirmBar(
    enabled: Boolean,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    Spacer(Modifier.height(8.dp))
    HorizontalDivider()
    Spacer(Modifier.height(8.dp))
    Text(
        text = "确认立即重启手机以使待生效方案生效？请确保其他应用数据已保存。",
        fontSize = 13.sp,
        color = colors.error,
    )
    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(text = "稍后重启", onClick = onCancel)
        TextButton(
            text = "确认重启",
            enabled = enabled,
            onClick = onConfirm,
            colors = ButtonDefaults.textButtonColorsPrimary(),
        )
    }
}

@Composable
private fun RollbackConfirmBar(
    question: String,
    confirmLabel: String,
    enabled: Boolean,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    Spacer(Modifier.height(8.dp))
    HorizontalDivider()
    Spacer(Modifier.height(8.dp))
    Text(text = question, fontSize = 13.sp, color = colors.error)
    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(text = "取消", onClick = onCancel)
        TextButton(
            text = confirmLabel,
            enabled = enabled,
            onClick = onConfirm,
            colors = ButtonDefaults.textButtonColorsPrimary(),
        )
    }
}

@Composable
private fun StatusRow(label: String, value: String, valueColor: Color? = null) {
    val colors = MiuixTheme.colorScheme
    androidx.compose.foundation.layout.Row(
        modifier = androidx.compose.ui.Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            modifier = androidx.compose.ui.Modifier.padding(end = 12.dp),
            fontSize = 13.sp,
            color = colors.onSurfaceVariantSummary,
        )
        Text(
            text = value,
            modifier = androidx.compose.ui.Modifier.weight(1f),
            fontSize = 13.sp,
            color = valueColor ?: colors.onSurface,
            textAlign = TextAlign.End,
        )
    }
}

private fun vfsRuleText(status: VfsRuleStatus): String = when (status.kind) {
    VfsRuleKind.VFS_ENABLED -> "[rules.hyperfonts] default_mode = \"vfs\" 已启用"
    VfsRuleKind.OVERLAY_DISABLE_UMOUNT ->
        "兼容通道：overlay + disable_umount = true（会全局关闭 umount 隐藏，推荐改用 VFS）"
    VfsRuleKind.NON_VFS -> "非 VFS 模式（default_mode = \"${status.mode}\"），存在 kernel_umount 风险"
    VfsRuleKind.RULE_MISSING -> "未配置 [rules.hyperfonts] 规则"
    VfsRuleKind.CONFIG_MISSING -> "未检测到 Hybrid Mount 配置文件"
    VfsRuleKind.UNKNOWN -> "未知（未能确定规则状态）"
}

private fun moduleVersionText(info: ModuleVersionInfo?): String {
    val version = info?.version?.trim()?.takeIf { it.isNotEmpty() }
    val code = info?.versionCode
    val displayVersion = version?.let { if (it.startsWith("v", ignoreCase = true)) it else "v$it" }
    return when {
        displayVersion != null && code != null -> "$displayVersion (versionCode=$code)"
        displayVersion != null -> displayVersion
        code != null -> "未知（versionCode=$code）"
        else -> "未知"
    }
}

private fun systemWeightScaleText(weightScale: Int?): String = when (weightScale) {
    null -> "未知"
    50 -> "50（默认）"
    else -> "$weightScale"
}

private fun isDefaultFontText(value: Int?): String = when (value) {
    null -> "未知"
    1 -> "1（系统默认）"
    2 -> "2（主题字体覆盖）"
    else -> "$value"
}

private fun baselineText(kind: BaselineKind): String = when (kind) {
    BaselineKind.FACTORY_BASELINE -> "出厂基线（factory_baseline）"
    BaselineKind.CURRENT_VISIBLE -> "当前可见配置（current_visible）：检测到其他覆盖，不可直接认定为出厂基线"
    BaselineKind.UNKNOWN -> "未知（unknown）：无法确定基线来源"
    BaselineKind.ABSENT -> "无基线（absent）"
}

private fun releaseText(id: String): String = if (id == "none" || id.isEmpty()) "无（none）" else id

private fun actionText(action: CtlActionState): String = when {
    action.isNone -> "无（none）"
    action.isApply -> "待应用（apply:${action.releaseId}）"
    action.isClear -> "待清除（clear:${action.releaseId}）"
    else -> "${action.action}:${action.releaseId}"
}
