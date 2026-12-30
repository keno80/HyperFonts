package com.hyper.fonts.scheme

import com.hyper.fonts.ctl.HyperFontsCtlContract

/** MiSans*VF.ttf override targets actually present under /product/fonts/. Never includes .ttc files. */
enum class FontOverrideTarget(
    val targetPath: String,
    val runtimePath: String,
    val fileName: String,
    val displayLabel: String,
) {
    MISANS_SC(
        targetPath = HyperFontsCtlContract.TARGET_MISANS_VF,
        runtimePath = "/product/fonts/MiSansVF.ttf",
        fileName = "MiSansVF.ttf",
        displayLabel = "简体主字体，必选",
    ),
    MISANS_TC(
        targetPath = HyperFontsCtlContract.TARGET_MISANS_TC_VF,
        runtimePath = "/product/fonts/MiSansTCVF.ttf",
        fileName = "MiSansTCVF.ttf",
        displayLabel = "繁体中文",
    ),
    MISANS_JP(
        targetPath = HyperFontsCtlContract.TARGET_MISANS_JP_VF,
        runtimePath = "/product/fonts/MiSansJapaneseVF.ttf",
        fileName = "MiSansJapaneseVF.ttf",
        displayLabel = "日文汉字",
    ),
    MISANS_KR(
        targetPath = HyperFontsCtlContract.TARGET_MISANS_KR_VF,
        runtimePath = "/product/fonts/MiSansKoreanVF.ttf",
        fileName = "MiSansKoreanVF.ttf",
        displayLabel = "韩文汉字",
    ),
    MISANS_LATIN(
        targetPath = HyperFontsCtlContract.TARGET_MISANS_LATIN_VF,
        runtimePath = "/product/fonts/MiSansLatinVF.ttf",
        fileName = "MiSansLatinVF.ttf",
        displayLabel = "系统拉丁西文",
    ),
}

enum class OverrideTargetPreset(
    val label: String,
    val targets: List<FontOverrideTarget>,
) {
    SINGLE_SC("仅主字体", listOf(FontOverrideTarget.MISANS_SC)),
    CJK_LINKED(
        "简繁日韩联动（推荐）",
        listOf(
            FontOverrideTarget.MISANS_SC,
            FontOverrideTarget.MISANS_TC,
            FontOverrideTarget.MISANS_JP,
            FontOverrideTarget.MISANS_KR,
        ),
    ),
    FULL_MISANS(
        "全联动含拉丁",
        listOf(
            FontOverrideTarget.MISANS_SC,
            FontOverrideTarget.MISANS_TC,
            FontOverrideTarget.MISANS_JP,
            FontOverrideTarget.MISANS_KR,
            FontOverrideTarget.MISANS_LATIN,
        ),
    ),
}

data class ResolvedOverrideTargets(
    val preset: OverrideTargetPreset,
    val activeTargets: List<FontOverrideTarget>,
    val skippedMissingTargets: List<FontOverrideTarget>,
    val warnings: List<String>,
)

/** Resolves a preset against files that really exist on the device, without ever inventing system fonts. */
object OverrideTargetResolver {
    fun resolve(
        preset: OverrideTargetPreset,
        existsOnDevice: (String) -> Boolean,
    ): ResolvedOverrideTargets {
        val active = mutableListOf<FontOverrideTarget>()
        val skipped = mutableListOf<FontOverrideTarget>()
        val warnings = mutableListOf<String>()
        for (target in preset.targets) {
            require(HyperFontsCtlContract.isValidTarget(target.targetPath)) {
                "target not allowed by whitelist: ${target.targetPath}"
            }
            require(!target.targetPath.endsWith(".ttc", ignoreCase = true)) {
                "TTC targets are not supported: ${target.targetPath}"
            }
            if (target == FontOverrideTarget.MISANS_SC || existsOnDevice(target.runtimePath)) {
                if (target !in active) active.add(target)
            } else {
                if (target !in skipped) skipped.add(target)
                warnings.add("设备缺少 ${target.fileName}，已自动跳过，不会创建新的系统字体文件")
            }
        }
        return ResolvedOverrideTargets(
            preset = preset,
            activeTargets = active,
            skippedMissingTargets = skipped,
            warnings = warnings,
        )
    }
}
