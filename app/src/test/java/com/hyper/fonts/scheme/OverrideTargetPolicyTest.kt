package com.hyper.fonts.scheme

import com.hyper.fonts.ctl.HyperFontsCtlContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OverrideTargetPolicyTest {
    private val allRuntimePaths = FontOverrideTarget.values().map { it.runtimePath }.toSet()

    private fun allPresent(runtimePath: String): Boolean = runtimePath in allRuntimePaths

    @Test
    fun singleScPresetResolvesOnlyPrimaryTarget() {
        val resolved = OverrideTargetResolver.resolve(OverrideTargetPreset.SINGLE_SC, ::allPresent)

        assertEquals(OverrideTargetPreset.SINGLE_SC, resolved.preset)
        assertEquals(listOf(FontOverrideTarget.MISANS_SC), resolved.activeTargets)
        assertTrue(resolved.skippedMissingTargets.isEmpty())
        assertTrue(resolved.warnings.isEmpty())
    }

    @Test
    fun cjkLinkedPresetResolvesScTcJpKrWhenPresent() {
        val resolved = OverrideTargetResolver.resolve(OverrideTargetPreset.CJK_LINKED, ::allPresent)

        assertEquals(
            listOf(
                FontOverrideTarget.MISANS_SC,
                FontOverrideTarget.MISANS_TC,
                FontOverrideTarget.MISANS_JP,
                FontOverrideTarget.MISANS_KR,
            ),
            resolved.activeTargets,
        )
        assertTrue(resolved.skippedMissingTargets.isEmpty())
        assertTrue(resolved.warnings.isEmpty())
    }

    @Test
    fun fullMisansPresetResolvesAllFiveTargets() {
        val resolved = OverrideTargetResolver.resolve(OverrideTargetPreset.FULL_MISANS, ::allPresent)

        assertEquals(FontOverrideTarget.values().toList(), resolved.activeTargets)
        assertTrue(resolved.skippedMissingTargets.isEmpty())
        assertTrue(resolved.warnings.isEmpty())
    }

    @Test
    fun missingLinkedTargetsAreSkippedWithPlainWarningsAndPrimaryIsAlwaysFirst() {
        val resolved = OverrideTargetResolver.resolve(OverrideTargetPreset.FULL_MISANS) { path ->
            path == "/product/fonts/MiSansVF.ttf"
        }

        assertEquals(listOf(FontOverrideTarget.MISANS_SC), resolved.activeTargets)
        assertEquals(
            listOf(
                FontOverrideTarget.MISANS_TC,
                FontOverrideTarget.MISANS_JP,
                FontOverrideTarget.MISANS_KR,
                FontOverrideTarget.MISANS_LATIN,
            ),
            resolved.skippedMissingTargets,
        )
        assertEquals(4, resolved.warnings.size)
        assertTrue(resolved.warnings[0].contains("MiSansTCVF.ttf"))
        assertTrue(resolved.warnings[1].contains("MiSansJapaneseVF.ttf"))
        assertTrue(resolved.warnings[2].contains("MiSansKoreanVF.ttf"))
        assertTrue(resolved.warnings[3].contains("MiSansLatinVF.ttf"))
        assertTrue(resolved.warnings.all { it.contains("已自动跳过") })

        // Primary target is always included first, even if the existence check returns false for it.
        val primaryOnly = OverrideTargetResolver.resolve(OverrideTargetPreset.CJK_LINKED) { false }
        assertEquals(listOf(FontOverrideTarget.MISANS_SC), primaryOnly.activeTargets)
        assertEquals(3, primaryOnly.skippedMissingTargets.size)
        assertEquals(3, primaryOnly.warnings.size)
    }

    @Test
    fun partialMissingTargetsKeepOnlyExistingOnesInOrder() {
        val resolved = OverrideTargetResolver.resolve(OverrideTargetPreset.FULL_MISANS) { path ->
            path == "/product/fonts/MiSansVF.ttf" || path == "/product/fonts/MiSansJapaneseVF.ttf"
        }

        assertEquals(listOf(FontOverrideTarget.MISANS_SC, FontOverrideTarget.MISANS_JP), resolved.activeTargets)
        assertEquals(
            listOf(FontOverrideTarget.MISANS_TC, FontOverrideTarget.MISANS_KR, FontOverrideTarget.MISANS_LATIN),
            resolved.skippedMissingTargets,
        )
    }

    @Test
    fun allTargetsAreWhitelistedUniqueAndNeverTtc() {
        val seenTargets = HashSet<String>()
        val seenRuntimePaths = HashSet<String>()
        for (target in FontOverrideTarget.values()) {
            assertTrue(HyperFontsCtlContract.isValidTarget(target.targetPath))
            assertTrue(seenTargets.add(target.targetPath))
            assertTrue(seenRuntimePaths.add(target.runtimePath))
            assertFalse(target.targetPath.endsWith(".ttc", ignoreCase = true))
            assertFalse(target.runtimePath.endsWith(".ttc", ignoreCase = true))
            assertEquals(target.targetPath.substringAfterLast('/'), target.fileName)
            assertEquals(HyperFontsCtlContract.targetToRuntimePath(target.targetPath), target.runtimePath)
            assertTrue(target.displayLabel.isNotBlank())
        }
        assertEquals("MiSansVF.ttf", FontOverrideTarget.MISANS_SC.fileName)
        assertEquals("MiSansTCVF.ttf", FontOverrideTarget.MISANS_TC.fileName)
        assertEquals("MiSansJapaneseVF.ttf", FontOverrideTarget.MISANS_JP.fileName)
        assertEquals("MiSansKoreanVF.ttf", FontOverrideTarget.MISANS_KR.fileName)
        assertEquals("韩文汉字", FontOverrideTarget.MISANS_KR.displayLabel)
        assertEquals("MiSansLatinVF.ttf", FontOverrideTarget.MISANS_LATIN.fileName)
    }

    @Test
    fun presetLabelsAndTargetSetsMatchProductContract() {
        assertEquals("仅主字体", OverrideTargetPreset.SINGLE_SC.label)
        assertEquals("简繁日韩联动（推荐）", OverrideTargetPreset.CJK_LINKED.label)
        assertEquals("全联动含拉丁", OverrideTargetPreset.FULL_MISANS.label)
        assertEquals(HyperFontsCtlContract.TARGET_MISANS_VF, FontOverrideTarget.MISANS_SC.targetPath)
        assertEquals(HyperFontsCtlContract.TARGET_MISANS_TC_VF, FontOverrideTarget.MISANS_TC.targetPath)
        assertEquals(HyperFontsCtlContract.TARGET_MISANS_JP_VF, FontOverrideTarget.MISANS_JP.targetPath)
        assertEquals(HyperFontsCtlContract.TARGET_MISANS_KR_VF, FontOverrideTarget.MISANS_KR.targetPath)
        assertEquals(HyperFontsCtlContract.TARGET_MISANS_LATIN_VF, FontOverrideTarget.MISANS_LATIN.targetPath)
    }

    @Test
    fun targetToRuntimePathMapsWhitelistedPrefixesAndRejectsOthers() {
        assertEquals(
            "/product/fonts/MiSansVF.ttf",
            HyperFontsCtlContract.targetToRuntimePath("system/product/fonts/MiSansVF.ttf"),
        )
        assertEquals(
            "/system_ext/etc/hyper_fonts.xml",
            HyperFontsCtlContract.targetToRuntimePath("system/system_ext/etc/hyper_fonts.xml"),
        )
        assertEquals(
            "/system/fonts/NotoSansCJK-Regular.ttc",
            HyperFontsCtlContract.targetToRuntimePath("system/fonts/NotoSansCJK-Regular.ttc"),
        )
        assertNull(HyperFontsCtlContract.targetToRuntimePath("/product/fonts/MiSansVF.ttf"))
        assertNull(HyperFontsCtlContract.targetToRuntimePath("vendor/fonts/Foo.ttf"))
        assertNull(HyperFontsCtlContract.targetToRuntimePath(""))
    }
}
