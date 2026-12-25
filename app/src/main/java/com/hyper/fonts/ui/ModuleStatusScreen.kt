package com.hyper.fonts.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hyper.fonts.ctl.BaselineKind
import com.hyper.fonts.ctl.CtlActionState
import com.hyper.fonts.ctl.DeviceModuleSnapshot
import com.hyper.fonts.ctl.VfsRuleKind
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun ModuleStatusScreen(
    snapshot: DeviceModuleSnapshot?,
    loading: Boolean,
    loadError: String?,
    modifier: Modifier = Modifier,
) {
    val colors = MiuixTheme.colorScheme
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
                    StatusRow(
                        "hyperfonts-ctl",
                        when {
                            !snapshot.rootGranted -> "未知（未获得 Root 权限）"
                            snapshot.ctlExecutable -> "可用且可执行"
                            snapshot.ctlAvailable -> "存在但不可执行"
                            else -> "未找到"
                        },
                    )
                    StatusRow("Hybrid Mount VFS 规则", vfsRuleText(snapshot.vfsRuleStatus.kind, snapshot.vfsRuleStatus.mode))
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

        item { SmallTitle(text = "受限边界说明（M2 只读阶段）") }
        item {
            Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
                Text(
                    text = "本页仅执行只读状态探测；客户端受限白名单契约（stage-single / commit / " +
                        "cancel / rollback / verify）已就绪，真实方案发布与恢复交互将在 M3 阶段开放。",
                    fontSize = 13.sp,
                    color = colors.onSurface,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "客户端不直接写入系统分区、厂商主题目录或 /data/fonts，所有挂载覆盖由模块侧受控执行。",
                    fontSize = 13.sp,
                    color = colors.onSurfaceVariantSummary,
                )
            }
        }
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

private fun vfsRuleText(kind: VfsRuleKind, mode: String?): String = when (kind) {
    VfsRuleKind.VFS_ENABLED -> "[rules.hyperfonts] default_mode = \"vfs\" 已启用"
    VfsRuleKind.NON_VFS -> "非 VFS 模式（default_mode = \"$mode\"），存在 kernel_umount 风险"
    VfsRuleKind.RULE_MISSING -> "未配置 [rules.hyperfonts] 规则"
    VfsRuleKind.CONFIG_MISSING -> "未检测到 Hybrid Mount 配置文件"
    VfsRuleKind.UNKNOWN -> "未知（未能确定规则状态）"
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
