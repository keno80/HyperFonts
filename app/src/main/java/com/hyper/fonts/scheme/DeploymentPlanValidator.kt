package com.hyper.fonts.scheme

import com.hyper.fonts.sfnt.FontContainerType
import com.hyper.fonts.sfnt.ParsedFontFile

data class PreflightCheckInput(
    val rootGranted: Boolean,
    val ctlExecutable: Boolean,
    val moduleDisabled: Boolean,
    val themeOverrideActive: Boolean,
    val vfsRuleEnabled: Boolean,
    val configFingerprintChanged: Boolean,
    val baselineXmlReady: Boolean,
    val preflightAvailable: Boolean = true,
    val mountChannelCompatFallback: Boolean = false,
)

data class PlanValidationResult(
    val canDeploy: Boolean,
    val blockers: List<String>,
    val warnings: List<String>,
    val resolvedMapping: ResolvedWeightMapping?,
    val needsXmlOverlay: Boolean,
)

/** Guards every deployment plan before staging or publishing files. */
object DeploymentPlanValidator {
    fun validate(
        parsedFont: ParsedFontFile,
        selectedFaceIndex: Int,
        mappingConfig: WeightMappingConfig,
        preflight: PreflightCheckInput?,
    ): PlanValidationResult {
        val blockers = mutableListOf<String>()
        val warnings = mutableListOf<String>()

        if (!parsedFont.deployability.deployable) {
            val reason = parsedFont.deployability.reasons.joinToString("；")
            blockers.add("字体文件不可部署：${reason.ifEmpty { "部署状态为 ${parsedFont.deployability.status}" }}")
        }
        if (parsedFont.containerType != FontContainerType.TTF) {
            blockers.add(
                "同名覆盖 MiSansVF.ttf 仅支持 TTF 格式，当前字体为 ${parsedFont.containerType}，" +
                    "不可改名转换格式后直接覆盖",
            )
        }
        val face = parsedFont.faces.getOrNull(selectedFaceIndex)
        if (selectedFaceIndex != 0 || face == null) {
            blockers.add("同名覆盖仅支持字体集合中的第 0 个 face，当前选择索引为 $selectedFaceIndex")
        }

        val wghtAxis = face?.axes?.firstOrNull { it.tag.equals("wght", ignoreCase = true) }
        val resolved = WeightMappingEngine.resolve(wghtAxis, mappingConfig).fold(
            onSuccess = { it },
            onFailure = { blockers.add(it.message ?: "字重映射解析失败"); null },
        )
        if (resolved != null) {
            warnings.addAll(resolved.warnings)
        }
        val needsXmlOverlay = resolved?.requiresXmlOverlay ?: false

        if (preflight != null) {
            if (!preflight.rootGranted) blockers.add("未获得 Root 权限，无法执行受限部署")
            if (!preflight.ctlExecutable) blockers.add("受限管理 CLI 不可执行，无法执行暂存与发布")
            if (preflight.moduleDisabled) blockers.add("HyperFonts 模块未启用，挂载覆盖不会生效")
            if (preflight.themeOverrideActive) {
                blockers.add("主题管理器字体覆盖处于激活态，须先关闭主题字体以避免覆盖优先级冲突")
            }
            if (!preflight.vfsRuleEnabled) {
                blockers.add("未启用 Hybrid Mount VFS 规则，且未配置兼容的 overlay + disable_umount = true 通道，无法保证挂载路径生效")
            }
            if (preflight.vfsRuleEnabled && preflight.mountChannelCompatFallback) {
                warnings.add(
                    "当前使用非 VFS 兼容通道（overlay + disable_umount = true），会全局关闭元模块 umount 隐藏并降低其他模块的 Root 隐蔽性；" +
                        "推荐改用 [rules.hyperfonts] default_mode = \"vfs\"。",
                )
            }
            if (preflight.configFingerprintChanged) {
                blockers.add("系统字体配置指纹已变化，须先复扫基线配置后再部署")
            }
            if (needsXmlOverlay && !preflight.baselineXmlReady) {
                blockers.add("需要挂载 HyperOS 字体 XML 配置副本，但原始系统 XML 快照未就绪")
            }
            if (!preflight.preflightAvailable && preflight.rootGranted && preflight.ctlExecutable) {
                blockers.add("当前已安装模块未提供 preflight / stage-bundle 能力（可能为 M1 旧版），请先更新模块后再发布")
            }
        }

        return PlanValidationResult(
            canDeploy = blockers.isEmpty(),
            blockers = blockers,
            warnings = warnings,
            resolvedMapping = resolved,
            needsXmlOverlay = needsXmlOverlay,
        )
    }
}
