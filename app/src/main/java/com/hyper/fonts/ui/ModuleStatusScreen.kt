package com.hyper.fonts.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hyper.fonts.ctl.BaselineKind
import com.hyper.fonts.ctl.ConfigFingerprintStatus
import com.hyper.fonts.ctl.CtlActionState
import com.hyper.fonts.ctl.DeviceModuleSnapshot
import com.hyper.fonts.ctl.HyperFontsCtlContract
import com.hyper.fonts.ctl.ModuleVersionInfo
import com.hyper.fonts.ctl.VfsRuleKind
import com.hyper.fonts.ctl.VfsRuleStatus
import com.hyper.fonts.scheme.RebootVerifyResult
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Backup
import top.yukonga.miuix.kmp.icon.extended.Close
import top.yukonga.miuix.kmp.icon.extended.File
import top.yukonga.miuix.kmp.icon.extended.Layers
import top.yukonga.miuix.kmp.icon.extended.Lock
import top.yukonga.miuix.kmp.icon.extended.Ok
import top.yukonga.miuix.kmp.icon.extended.Report
import top.yukonga.miuix.kmp.icon.extended.Settings
import top.yukonga.miuix.kmp.icon.extended.Theme
import top.yukonga.miuix.kmp.icon.extended.Update
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowBottomSheet

private enum class RollbackConfirmation { EMPTY, LAST_VERIFIED }

private enum class HeroKind { LOADING, READY, COMPAT, PENDING, VERIFY, WARNING, ERROR }

private data class HealthState(
    val title: String,
    val description: String,
    val tone: UiTone,
    val kind: HeroKind,
    val tag: String,
)

private data class HeroPalette(
    val container: Color,
    val content: Color,
    val subtitle: Color,
    val accent: Color,
)

@Composable
fun ModuleStatusScreen(
    snapshot: DeviceModuleSnapshot?,
    loading: Boolean,
    loadError: String?,
    actionError: String?,
    actionBusy: Boolean,
    lastVerifyResult: RebootVerifyResult?,
    onRefreshStatus: () -> Unit,
    onRecordBaseline: () -> Unit,
    onCancelPending: () -> Unit,
    onRequestReboot: () -> Unit,
    onVerifyAfterReboot: () -> Unit,
    onRollbackToEmpty: () -> Unit,
    onRollbackToLastVerified: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MiuixTheme.colorScheme
    var confirmingRollback by remember { mutableStateOf<RollbackConfirmation?>(null) }
    var sheet by remember { mutableStateOf<String?>(null) }
    val status = snapshot?.status?.takeIf { snapshot.rootGranted }
    val busy = loading || actionBusy
    val enabled = snapshot?.rootGranted == true && snapshot.ctlExecutable && !busy
    val last = status?.lastVerifiedReleaseId
    val hasLast = !last.isNullOrBlank() && last != "none"
    val health = healthStateOf(snapshot, loading)
    val pending = status?.hasPending == true
    val ready = snapshot?.readyForSwitch() == true

    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            HeroStatusCard(
                health = health,
                showActions = !loading && (pending || !ready || status?.hasBootPromoted == true),
                pending = pending,
                ready = ready,
                enabled = enabled,
                busy = busy,
                onCancelPending = onCancelPending,
                onRefreshStatus = onRefreshStatus,
                onRequestReboot = onRequestReboot,
                onVerifyAfterReboot = onVerifyAfterReboot,
            )
        }
        item {
            ModuleInfoCard(
                snapshot = snapshot,
                actionError = actionError,
                onOpenDiagnostics = { sheet = "技术诊断信息" },
            )
        }
        item { SmallTitle(text = "常用操作") }
        item {
            PreferenceGroup {
                ArrowPreference(title = "检查新字体是否生效",
                    summary = lastVerifyResult?.let { "上次检查：${it.userSummary()}" }
                        ?: "重启手机后点这里，确认新字体已正常显示",
                    enabled = enabled && !pending, onClick = onVerifyAfterReboot)
                ArrowPreference(title = "重新记录系统状态",
                    summary = "系统升级或切回默认字体后点这里更新记录",
                    enabled = enabled, onClick = onRecordBaseline)
                ArrowPreference(title = "退回上次正常使用的字体",
                    summary = if (hasLast) "回到上一次成功生效的字体，重启后生效" else "暂无可用备份",
                    enabled = enabled && hasLast, onClick = { confirmingRollback = RollbackConfirmation.LAST_VERIFIED })
                ArrowPreference(title = "恢复系统默认字体",
                    summary = "移除自定义字体，还原小米自带字体，重启后生效",
                    enabled = enabled, onClick = { confirmingRollback = RollbackConfirmation.EMPTY })
            }
        }
        item { SmallTitle(text = "更多信息") }
        item {
            PreferenceGroup {
                ArrowPreference(title = "技术诊断信息", onClick = { sheet = "技术诊断信息" })
                ArrowPreference(title = "安全与恢复说明", onClick = { sheet = "安全与恢复说明" })
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }

    MiuixConfirmDialog(
        show = confirmingRollback == RollbackConfirmation.EMPTY,
        title = "恢复系统默认字体",
        summary = "重启后将移除自定义字体，恢复系统默认字体。" +
            "不会改写系统分区；重启前可撤销，且绝不自动重启。",
        confirmLabel = "确认恢复",
        onDismiss = { confirmingRollback = null },
        onConfirm = onRollbackToEmpty,
    )

    MiuixConfirmDialog(
        show = confirmingRollback == RollbackConfirmation.LAST_VERIFIED,
        title = "退回上次正常使用的字体",
        summary = "重启后将使用上一次确认正常的字体。" +
            "当前生效配置在重启前保持不变，可随时撤销。",
        confirmLabel = "确认回退",
        onDismiss = { confirmingRollback = null },
        onConfirm = onRollbackToLastVerified,
    )

    WindowBottomSheet(
        show = sheet != null,
        title = sheet.orEmpty(),
        insideMargin = DpSize(16.dp, 0.dp),
        onDismissRequest = { sheet = null },
        endAction = {
            IconButton(onClick = { sheet = null }) { Icon(MiuixIcons.Close, contentDescription = "关闭") }
        },
    ) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState())
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (sheet == "技术诊断信息") {
                val rule by produceState<String?>(null, snapshot) {
                    if (snapshot?.rootGranted == true) {
                        value = withContext(Dispatchers.IO) { readDiagnosticRule() }
                    }
                }
                SelectionContainer {
                    Text(diagnostics(snapshot, loadError, actionError, lastVerifyResult, rule), fontSize = 14.sp)
                }
            } else if (sheet != null) {
                Text("系统文件保持原样。字体模块会单独保存并检查新方案，不改写系统字体、主题目录或系统字体数据。")
                Text("应用绝不自动重启。重启前可以取消方案，只有你点击立即重启并再次确认，应用才会重启手机。")
                Text("如果字体显示异常，可在 SukiSU Ultra 中关闭 HyperFonts 模块，再重启手机恢复。")
            }
        }
    }
}

@Composable
private fun heroPalette(kind: HeroKind): HeroPalette {
    val colors = MiuixTheme.colorScheme
    val dark = isSystemInDarkTheme()
    return when (kind) {
        HeroKind.LOADING -> HeroPalette(
            container = colors.secondaryContainer,
            content = colors.onSurface,
            subtitle = colors.onSurfaceVariantSummary,
            accent = colors.onSurfaceVariantSummary,
        )
        HeroKind.READY -> HeroPalette(
            container = if (dark) Color(0xFF1A3324) else Color(0xFFE6F6EA),
            content = if (dark) Color(0xFFD8F3E0) else Color(0xFF123E24),
            subtitle = if (dark) Color(0xFFA9D8B8) else Color(0xFF2E6643),
            accent = if (dark) Color(0xFF6BD89A) else Color(0xFF1B8A4B),
        )
        HeroKind.COMPAT, HeroKind.WARNING -> HeroPalette(
            container = if (dark) Color(0xFF3A2A14) else Color(0xFFFFF3E0),
            content = if (dark) Color(0xFFFFE4BC) else Color(0xFF5C3A0E),
            subtitle = if (dark) Color(0xFFE5C593) else Color(0xFF855B24),
            accent = if (dark) Color(0xFFFFB74D) else Color(0xFFD97706),
        )
        HeroKind.PENDING, HeroKind.VERIFY -> HeroPalette(
            container = colors.primaryContainer,
            content = colors.onPrimaryContainer,
            subtitle = colors.onPrimaryContainer,
            accent = colors.onPrimaryContainer,
        )
        HeroKind.ERROR -> HeroPalette(
            container = if (dark) Color(0xFF3B1B1B) else Color(0xFFFDECEC),
            content = if (dark) Color(0xFFFFD5D5) else Color(0xFF6A1B1B),
            subtitle = if (dark) Color(0xFFE8B3B3) else Color(0xFF9A3A3A),
            accent = if (dark) Color(0xFFFF8A80) else Color(0xFFC62828),
        )
    }
}

@Composable
private fun HeroStatusCard(
    health: HealthState,
    showActions: Boolean,
    pending: Boolean,
    ready: Boolean,
    enabled: Boolean,
    busy: Boolean,
    onCancelPending: () -> Unit,
    onRefreshStatus: () -> Unit,
    onRequestReboot: () -> Unit,
    onVerifyAfterReboot: () -> Unit,
) {
    val palette = heroPalette(health.kind)
    Card(
        modifier = Modifier.sectionCard(),
        cornerRadius = 16.dp,
        insideMargin = PaddingValues(0.dp),
        colors = CardDefaults.defaultColors(color = palette.container, contentColor = palette.content),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().clipToBounds()) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(
                        start = 18.dp,
                        end = 72.dp,
                        top = 18.dp,
                        bottom = if (showActions) 14.dp else 18.dp,
                    ),
                ) {
                    Text(
                        text = health.title,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.content,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = health.description,
                        modifier = Modifier.padding(top = 6.dp),
                        fontSize = 13.sp,
                        color = palette.subtitle,
                    )
                    Text(
                        text = health.tag,
                        modifier = Modifier.padding(top = 12.dp),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.accent,
                    )
                }
                HeroStatusGlyph(
                    kind = health.kind,
                    accent = palette.accent,
                    modifier = Modifier.align(Alignment.BottomEnd)
                        .offset(x = 16.dp, y = 20.dp)
                        .size(96.dp),
                )
            }
            if (showActions) {
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .padding(start = 18.dp, end = 18.dp, bottom = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (pending) {
                        TextButton(text = "取消待生效", enabled = enabled,
                            modifier = Modifier.weight(1f), onClick = onCancelPending)
                    }
                    TextButton(
                        text = when {
                            !ready -> "刷新状态"
                            pending -> "立即重启"
                            else -> "立即核验"
                        },
                        onClick = when {
                            !ready -> onRefreshStatus
                            pending -> onRequestReboot
                            else -> onVerifyAfterReboot
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                        enabled = !busy,
                    )
                }
            }
        }
    }
}

/** Half-cropped outlined status circle echoing the SukiSU home hero icon. */
@Composable
private fun HeroStatusGlyph(kind: HeroKind, accent: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val stroke = 4.dp.toPx()
        val radius = size.minDimension / 2f - stroke / 2f - 2.dp.toPx()
        val center = Offset(size.width / 2f, size.height / 2f)
        drawCircle(color = accent, radius = radius, style = Stroke(width = stroke))
        val inner = radius * 0.48f
        when (kind) {
            HeroKind.READY -> {
                drawLine(
                    color = accent,
                    start = Offset(center.x - inner * 0.85f, center.y + inner * 0.05f),
                    end = Offset(center.x - inner * 0.18f, center.y + inner * 0.7f),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = accent,
                    start = Offset(center.x - inner * 0.18f, center.y + inner * 0.7f),
                    end = Offset(center.x + inner * 0.9f, center.y - inner * 0.65f),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
            }
            HeroKind.ERROR -> {
                val d = inner * 0.65f
                drawLine(
                    color = accent,
                    start = Offset(center.x - d, center.y - d),
                    end = Offset(center.x + d, center.y + d),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = accent,
                    start = Offset(center.x + d, center.y - d),
                    end = Offset(center.x - d, center.y + d),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
            }
            HeroKind.LOADING -> {
                drawArc(
                    color = accent,
                    startAngle = -70f,
                    sweepAngle = 260f,
                    useCenter = false,
                    topLeft = Offset(center.x - inner, center.y - inner),
                    size = Size(inner * 2f, inner * 2f),
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
            }
            HeroKind.COMPAT, HeroKind.PENDING, HeroKind.VERIFY, HeroKind.WARNING -> {
                drawLine(
                    color = accent,
                    start = Offset(center.x, center.y - inner * 0.75f),
                    end = Offset(center.x, center.y + inner * 0.2f),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
                drawCircle(color = accent, radius = stroke / 2f,
                    center = Offset(center.x, center.y + inner * 0.75f))
            }
        }
    }
}

@Composable
private fun ModuleInfoCard(
    snapshot: DeviceModuleSnapshot?,
    actionError: String?,
    onOpenDiagnostics: () -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    val status = snapshot?.status?.takeIf { snapshot.rootGranted }
    val preflight = snapshot?.preflight
    val last = status?.lastVerifiedReleaseId
    val hasLast = !last.isNullOrBlank() && last != "none"
    val activeScheme = when {
        status == null -> "未获取"
        preflight?.warnings?.any { "theme_override" in it } == true -> "无法判断"
        preflight?.themeOverride == true -> "主题字体"
        status.warnings.isNotEmpty() || status.activeReleaseId.isBlank() -> "无法判断"
        status.hasBootPromoted && status.bootPromoted.isClear -> "系统默认字体（待核验）"
        status.hasBootPromoted -> "自定义字体方案（待核验）"
        status.activeReleaseId != "none" && (status.moduleDisabled || !status.payloadPresent) -> "无法判断"
        status.activeReleaseId != "none" -> "自定义字体方案"
        preflight == null || status.baseline == BaselineKind.CURRENT_VISIBLE -> "当前系统字体"
        else -> "系统默认字体"
    }
    val pendingScheme = when {
        status == null -> "未获取"
        status.warnings.any { "pending" in it } -> "无法判断"
        status.pending.isClear -> "恢复系统默认"
        status.pending.isApply -> "新字体方案"
        status.pending.isNone -> "无"
        else -> "无法判断"
    }
    val baseline = when (status?.baseline) {
        BaselineKind.FACTORY_BASELINE -> "已备份出厂字体"
        BaselineKind.CURRENT_VISIBLE -> "已记录当前字体（非出厂原版）"
        BaselineKind.ABSENT -> "尚未记录"
        else -> "无法判断"
    }
    val lastVerified = when {
        status == null -> "未获取"
        hasLast -> "有可用备份"
        last == "none" -> "无"
        else -> "无法判断"
    }
    val moduleLabel = snapshot?.moduleLabel() ?: "未获取"
    val mountMode = when (snapshot?.vfsRuleStatus?.kind) {
        VfsRuleKind.VFS_ENABLED -> "VFS 推荐模式"
        VfsRuleKind.OVERLAY_DISABLE_UMOUNT -> "兼容模式（全局关闭隐藏）"
        VfsRuleKind.UNKNOWN, null -> "未获取"
        else -> "未配置（可能不生效）"
    }
    val rootValue = when (snapshot?.rootGranted) {
        true -> "已授权"
        false -> "未授权"
        null -> "未获取"
    }
    val themeConflict = when (preflight?.themeOverride) {
        false -> "无冲突"
        true -> "有冲突，请先切回默认字体"
        null -> "未获取"
    }
    val configCheck = when (preflight?.configFingerprintStatus) {
        ConfigFingerprintStatus.MATCH -> "正常"
        ConfigFingerprintStatus.CHANGED -> "系统配置已变，请重新记录备份"
        ConfigFingerprintStatus.NO_BASELINE -> "尚未记录"
        else -> "无法判断"
    }

    Card(
        modifier = Modifier.sectionCard(),
        cornerRadius = 16.dp,
        insideMargin = PaddingValues(horizontal = 18.dp, vertical = 16.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (status?.hasError == true || actionError != null) {
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.errorContainer)
                        .clickable(onClick = onOpenDiagnostics)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(MiuixIcons.Report, contentDescription = null,
                        modifier = Modifier.size(18.dp), tint = colors.onErrorContainer)
                    Column(modifier = Modifier.padding(start = 10.dp)) {
                        Text("上次操作出现问题", fontSize = 13.sp,
                            fontWeight = FontWeight.Medium, color = colors.onErrorContainer)
                        Text("点击查看技术诊断信息", fontSize = 12.sp, color = colors.onErrorContainer)
                    }
                }
            }
            InfoRow(MiuixIcons.Theme, "当前生效方案", activeScheme)
            InfoRow(MiuixIcons.Update, "待生效方案", pendingScheme)
            InfoRow(MiuixIcons.Backup, "初始基线 / 备份状态", baseline)
            InfoRow(MiuixIcons.Ok, "上一份已验证方案", lastVerified)
            InfoDivider()
            InfoRow(
                MiuixIcons.File, "字体模块", moduleLabel,
                highlight = moduleLabel in setOf("未安装", "已禁用", "无法使用"),
            )
            InfoRow(
                MiuixIcons.Layers, "挂载模式", mountMode,
                highlight = mountMode.startsWith("未配置"),
            )
            InfoRow(MiuixIcons.Lock, "Root 权限", rootValue, highlight = rootValue == "未授权")
            InfoRow(
                MiuixIcons.Report, "主题字体冲突", themeConflict,
                highlight = themeConflict.startsWith("有冲突"),
            )
            InfoRow(
                MiuixIcons.Settings, "系统配置检查", configCheck,
                highlight = configCheck.startsWith("系统配置已变"),
            )
        }
    }
}

@Composable
private fun InfoDivider() {
    Box(
        Modifier.fillMaxWidth()
            .padding(vertical = 2.dp)
            .background(MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.2f))
            .height(1.dp),
    )
}

@Composable
private fun InfoRow(
    icon: ImageVector,
    title: String,
    value: String,
    highlight: Boolean = false,
) {
    val colors = MiuixTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp),
            tint = if (highlight) colors.error else colors.onSurfaceVariantSummary)
        Column(modifier = Modifier.padding(start = 14.dp).weight(1f)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = colors.onSurface)
            Text(
                value,
                modifier = Modifier.padding(top = 2.dp),
                fontSize = 13.sp,
                color = if (highlight) colors.error else colors.onSurfaceVariantSummary,
            )
        }
    }
}

@Composable
private fun PreferenceGroup(content: @Composable () -> Unit) {
    Card(modifier = Modifier.sectionCard(), insideMargin = PaddingValues(0.dp)) { content() }
}

internal fun RebootVerifyResult.userSummary() =
    if (verified) "已确认字体生效" else "暂时无法确认，请查看技术诊断信息"

private fun DeviceModuleSnapshot.moduleLabel(): String = when {
    !rootGranted -> "未获取"
    !ctlAvailable && moduleVersion == null -> "未安装"
    !ctlExecutable -> "无法使用"
    status?.moduleDisabled == true || preflight?.moduleDisabled == true -> "已禁用"
    status == null -> "无法判断"
    else -> {
        val version = moduleVersion?.version?.trim()?.takeIf { it.isNotBlank() }
            ?.let { "v${it.trimStart('v', 'V')}" }
        val code = moduleVersion?.versionCode
        val detail = version.orEmpty() + code?.let {
            if (version != null) " (versionCode=$it)" else "versionCode=$it"
        }.orEmpty()
        if (detail.isEmpty()) "已启用" else "已启用 · $detail"
    }
}

internal fun DeviceModuleSnapshot.readyForSwitch() =
    rootGranted && ctlExecutable && status?.moduleDisabled == false &&
        preflight?.moduleDisabled == false && !preflight.themeOverride &&
        vfsRuleStatus.isMountChannelReady && status.warnings.isEmpty() && preflight.warnings.isEmpty() &&
        preflight.configFingerprintStatus != ConfigFingerprintStatus.CHANGED &&
        preflight.configFingerprintStatus != ConfigFingerprintStatus.UNKNOWN

private fun versionSummary(snapshot: DeviceModuleSnapshot?): String {
    val raw = snapshot?.moduleVersion?.version?.trim().orEmpty()
    val version = raw.takeIf { it.isNotEmpty() }?.let { if (it.startsWith("v", ignoreCase = true)) it else "v$it" }
        ?: "未知"
    return "版本：$version · 可以随时在字体库中更换字体"
}

private fun heroTagOf(snapshot: DeviceModuleSnapshot?): String {
    val status = snapshot?.status
    val active = status?.activeReleaseId
    val scheme = when {
        !active.isNullOrBlank() && active != "none" -> "自定义字体方案"
        status?.baseline == BaselineKind.CURRENT_VISIBLE -> "当前系统字体"
        else -> "系统默认字体"
    }
    return "VFS · $scheme"
}

private fun healthStateOf(snapshot: DeviceModuleSnapshot?, loading: Boolean): HealthState = when {
    loading -> HealthState("正在检查字体模块", "请稍候…", UiTone.NEUTRAL, HeroKind.LOADING, "正在检查")
    snapshot == null -> HealthState("未能读取模块状态", "请刷新状态后再试", UiTone.WARNING, HeroKind.WARNING, "状态未知")
    !snapshot.rootGranted -> HealthState("需要 Root 权限", "请在 SukiSU Ultra 中允许本应用获取 Root 权限，然后点击刷新", UiTone.ERROR, HeroKind.ERROR, "Root 未授权")
    !snapshot.ctlAvailable && snapshot.moduleVersion == null ->
        HealthState("尚未安装字体模块", "请在 SukiSU Ultra 中安装 HyperFonts 模块并重启手机", UiTone.ERROR, HeroKind.ERROR, "模块未安装")
    !snapshot.ctlExecutable -> HealthState("字体模块无法运行", "请在 SukiSU Ultra 中重新安装字体模块并重启手机", UiTone.ERROR, HeroKind.ERROR, "模块无法运行")
    snapshot.status?.warnings?.isNotEmpty() == true || snapshot.preflight?.warnings?.isNotEmpty() == true ->
        HealthState("模块信息不完整", "请刷新状态，或查看技术诊断信息", UiTone.WARNING, HeroKind.WARNING, "状态待确认")
    snapshot.status?.moduleDisabled == true || snapshot.preflight?.moduleDisabled == true ->
        HealthState("字体模块已禁用", "请在 SukiSU Ultra 中启用字体模块并重启手机", UiTone.WARNING, HeroKind.WARNING, "模块已禁用")
    snapshot.preflight?.themeOverride == true ->
        HealthState("请先关闭主题字体", "当前正在使用小米主题商店的字体，请先到「主题壁纸」恢复系统默认字体，否则无法更换", UiTone.WARNING, HeroKind.WARNING, "主题字体冲突")
    !snapshot.vfsRuleStatus.isMountChannelReady ->
        HealthState("字体挂载模式未就绪", "请在 Hybrid Mount 中为 HyperFonts 设置 VFS 模式，再刷新状态", UiTone.WARNING, HeroKind.WARNING, "未配置 VFS 规则")
    snapshot.preflight?.configFingerprintStatus == ConfigFingerprintStatus.CHANGED ->
        HealthState("系统字体配置有变化", "请在下方重新记录系统状态", UiTone.WARNING, HeroKind.WARNING, "配置指纹变化")
    !snapshot.readyForSwitch() -> HealthState("暂时无法确认模块状态", "请刷新重试，仍有问题时请检查模块版本和技术诊断信息", UiTone.WARNING, HeroKind.WARNING, "状态待确认")
    snapshot.status?.hasPending == true -> HealthState(
        if (snapshot.status.pending.isClear) "重启后将恢复系统默认字体" else "新字体已就绪，重启后生效",
        "方案已保存，重启手机即可启用；重启前随时可以取消", UiTone.HIGHLIGHT, HeroKind.PENDING, "待生效")
    snapshot.status?.hasBootPromoted == true -> HealthState(
        if (snapshot.status.bootPromoted.isClear) "已恢复系统字体，建议核验" else "已切换到新字体，建议核验",
        "点击下方按钮确认系统已正确加载字体", UiTone.HIGHLIGHT, HeroKind.VERIFY, "待核验")
    snapshot.vfsRuleStatus.isCompatibilityFallback -> HealthState("工作中（兼容模式）",
        "当前可正常换字，但兼容模式会影响其他模块的 Root 隐藏，推荐改用 VFS 规则", UiTone.WARNING, HeroKind.COMPAT, "兼容模式")
    else -> HealthState("工作中", versionSummary(snapshot), UiTone.HIGHLIGHT, HeroKind.READY, heroTagOf(snapshot))
}

// Read only the two fixed paths used by the status client. Never acquire a new shell here.
private fun readDiagnosticRule(): String {
    val unavailable = "未能读取规则原文"
    return runCatching {
        val shell = Shell.getCachedShell()?.takeIf { it.isRoot } ?: return unavailable
        val current = HyperFontsCtlContract.DEFAULT_CONFIG_PATH
        val legacy = HyperFontsCtlContract.LEGACY_CONFIG_PATH
        val lines = mutableListOf<String>()
        val result = shell.newJob()
            .add("if [ -f '$current' ]; then cat '$current'; else cat '$legacy'; fi")
            .to(lines, mutableListOf<String>()).exec()
        if (result.isSuccess) diagnosticRuleLines(lines).ifBlank { "未找到相关规则" } else unavailable
    }.getOrDefault(unavailable)
}

internal fun diagnosticRuleLines(lines: List<String>): String = buildString {
    var global = true
    var target = false
    for (line in lines) {
        val entry = line.substringBefore('#').trim()
        if (entry.startsWith('[')) {
            global = false
            target = entry.removePrefix("[").removeSuffix("]").trim() == "rules.hyperfonts" && entry.endsWith(']')
            if (target) appendLine(line)
        } else if ('=' in entry) {
            val key = entry.substringBefore('=').trim()
            if ((target && key == "default_mode") ||
                (global && key in setOf("default_mode", "mount_mode", "disable_umount"))) {
                appendLine(line)
            }
        }
    }
}.trimEnd()

private fun diagnostics(snapshot: DeviceModuleSnapshot?, loadError: String?, actionError: String?,
    verify: RebootVerifyResult?, rule: String?) = buildString {
    listOfNotNull(loadError, snapshot?.error, actionError).distinct().forEach { appendLine(it) }
    if (snapshot == null) appendLine("尚未读取模块状态")
    snapshot?.run {
        appendLine("Root = $rootGranted · 模块 ${moduleVersionText(moduleVersion)}")
        appendLine("hyperfonts-ctl: available=$ctlAvailable executable=$ctlExecutable")
        if (rootGranted) {
            appendLine("Hybrid Mount（当前规则原文）")
            appendLine(rule ?: "正在读取…")
        }
        appendLine("Hybrid Mount（上次状态检查）")
        appendLine(vfsRuleText(vfsRuleStatus))
        appendLine("mode=${vfsRuleStatus.mode} disable_umount=${vfsRuleStatus.disableUmount}")
        appendLine("key_miui_font_weight_scale=${systemWeightScaleText(systemFontSettings?.weightScale)}")
        appendLine("is_default_font=${isDefaultFontText(systemFontSettings?.isDefaultFont)}")
        status?.run {
            appendLine()
            appendLine("baseline=${baselineText(baseline)}")
            appendLine("active=${releaseText(activeReleaseId)}")
            appendLine("pending=${actionText(pending)}")
            appendLine("last_verified=${releaseText(lastVerifiedReleaseId)}")
            appendLine("boot_promoted=${actionText(bootPromoted)}")
            appendLine("module_disabled=${if (moduleDisabled) 1 else 0} payload_present=${if (payloadPresent) 1 else 0}")
            appendLine("last_error=$lastError")
            warnings.forEach { appendLine("解析警告：$it") }
        } ?: appendLine("status 未获取")
        preflight?.run {
            appendLine()
            appendLine("preflight module_disabled=$moduleDisabled")
            appendLine("theme_override=$themeOverride theme_fonts_dir=$themeFontsDir")
            appendLine("theme_webview_target=$themeWebviewTarget")
            appendLine("misans_overlay_target=$misansOverlayTarget")
            appendLine("config_fingerprint_status=$configFingerprintStatus")
            appendLine("config_fingerprint=$configFingerprint")
            appendLine("baseline_config_fingerprint=$baselineConfigFingerprint")
            appendLine("原始 XML 快照 baseline_xml_ready=$baselineXmlReady")
            appendLine("/product/fonts/MiSansVF.ttf SHA-256")
            appendLine(productMisansVfSha256.ifBlank { "未知" })
            warnings.forEach { appendLine("检查警告：$it") }
        } ?: appendLine("preflight 未获取")
    }
    verify?.run {
        appendLine()
        appendLine("最近一次核验（不依赖 dumpsys font）")
        appendLine(summary)
        appendLine("exit=${ctlResult.exitCode} ${ctlResult.stdout} ${ctlResult.stderr}")
        nonRootDigests.forEach { appendLine("${it.path} · ${it.sizeBytes} bytes · ${it.sha256 ?: it.error}") }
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

internal fun actionText(action: CtlActionState): String = when {
    action.isNone -> "无（none）"
    action.isApply -> "待应用（apply:${action.releaseId}）"
    action.isClear -> "待清除（clear:${action.releaseId}）"
    else -> "${action.action}:${action.releaseId}"
}
