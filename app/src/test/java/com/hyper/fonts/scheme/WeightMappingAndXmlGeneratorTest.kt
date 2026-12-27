package com.hyper.fonts.scheme

import com.hyper.fonts.sfnt.DeployabilityAssessment
import com.hyper.fonts.sfnt.DeployabilityStatus
import com.hyper.fonts.sfnt.FontContainerType
import com.hyper.fonts.sfnt.FontFaceInfo
import com.hyper.fonts.sfnt.ParsedFontFile
import com.hyper.fonts.sfnt.VariableAxis
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.security.MessageDigest

class WeightMappingAndXmlGeneratorTest {

    private fun axis(min: Float = 150f, default: Float = 330f, max: Float = 700f) =
        VariableAxis("wght", min, default, max, flags = 0, axisNameId = 256, displayName = "Weight")

    private fun parsedFont(
        containerType: FontContainerType = FontContainerType.TTF,
        wghtAxis: VariableAxis? = axis(),
        deployable: Boolean = true,
        reasons: List<String> = emptyList(),
    ): ParsedFontFile {
        val face = FontFaceInfo(
            index = 0,
            sfntVersion = "OTTO",
            axes = if (wghtAxis == null) emptyList() else listOf(wghtAxis),
        )
        return ParsedFontFile(
            containerType = containerType,
            fileSizeBytes = 1024L,
            sha256 = "a".repeat(64),
            faces = listOf(face),
            deployability = DeployabilityAssessment(
                status = if (deployable) DeployabilityStatus.READY else DeployabilityStatus.INVALID,
                previewable = true,
                deployable = deployable,
                reasons = reasons,
            ),
        )
    }

    private fun preflight(
        rootGranted: Boolean = true,
        ctlExecutable: Boolean = true,
        moduleDisabled: Boolean = false,
        themeOverrideActive: Boolean = false,
        vfsRuleEnabled: Boolean = true,
        configFingerprintChanged: Boolean = false,
        baselineXmlReady: Boolean = true,
        preflightAvailable: Boolean = true,
        mountChannelCompatFallback: Boolean = false,
    ) = PreflightCheckInput(
        rootGranted, ctlExecutable, moduleDisabled, themeOverrideActive,
        vfsRuleEnabled, configFingerprintChanged, baselineXmlReady, preflightAvailable,
        mountChannelCompatFallback,
    )

    // ---------- WeightMappingEngine ----------

    @Test
    fun baselineMatchesMisansForIsomorphicAxisAndInterpolatesOtherwise() {
        assertEquals(HyperOsWeightSpec.DEFAULT_MISANS_WGHT_MAP, WeightMappingEngine.baselineForAxis(axis()))

        val wide = WeightMappingEngine.baselineForAxis(axis(100f, 400f, 900f))
        assertEquals(11, wide.size)
        assertEquals(100f, wide[100])
        assertEquals(400f, wide[400])
        assertEquals(900f, wide[950])
        // 700 -> 400 + (700-400)/550*500 = 672.73 -> 673
        assertEquals(673f, wide[700])
        // monotonic non-decreasing
        for (i in 1 until HyperOsWeightSpec.SYSTEM_WEIGHTS.size) {
            val prev = wide.getValue(HyperOsWeightSpec.SYSTEM_WEIGHTS[i - 1])
            val cur = wide.getValue(HyperOsWeightSpec.SYSTEM_WEIGHTS[i])
            assertTrue("$prev <= $cur", cur >= prev)
        }
    }

    @Test
    fun formatStyleValueUsesIntegerOrOneDecimalWithUsLocale() {
        assertEquals("450", WeightMappingEngine.formatStyleValue(450f))
        assertEquals("150", WeightMappingEngine.formatStyleValue(150f))
        assertEquals("450.5", WeightMappingEngine.formatStyleValue(450.5f))
        assertEquals("305.3", WeightMappingEngine.formatStyleValue(305.25f))
    }

    @Test
    fun keepSystemDefaultNeedsNoOverlayOnCompatibleAxis() {
        val result = WeightMappingEngine.resolve(axis(), WeightMappingConfig())
        assertTrue(result.isSuccess)
        val mapping = result.getOrThrow()
        assertEquals(HyperOsWeightSpec.DEFAULT_MISANS_WGHT_MAP, mapping.entries)
        assertFalse(mapping.requiresXmlOverlay)
        assertTrue(mapping.warnings.isEmpty())

        val wide = WeightMappingEngine.resolve(axis(100f, 400f, 900f), WeightMappingConfig())
        assertTrue(wide.isSuccess)
        assertFalse(wide.getOrThrow().requiresXmlOverlay)
    }

    @Test
    fun keepSystemDefaultClampsAndWarnsOnNarrowAxis() {
        val result = WeightMappingEngine.resolve(axis(200f, 330f, 600f), WeightMappingConfig())
        assertTrue(result.isSuccess)
        val mapping = result.getOrThrow()
        assertTrue(mapping.requiresXmlOverlay)
        assertTrue(mapping.warnings.any { it.contains("配置副本") && it.contains("200") && it.contains("600") })
        assertEquals(200f, mapping.entries[100])
        assertEquals(200f, mapping.entries[200])
        assertEquals(600f, mapping.entries[900])
        assertEquals(600f, mapping.entries[950])
        for (i in 1 until HyperOsWeightSpec.SYSTEM_WEIGHTS.size) {
            assertTrue(mapping.entries.getValue(HyperOsWeightSpec.SYSTEM_WEIGHTS[i]) >=
                mapping.entries.getValue(HyperOsWeightSpec.SYSTEM_WEIGHTS[i - 1]))
        }
    }

    @Test
    fun simpleModeShiftsBaselineAndDetectsOverlayNeed() {
        val zero = WeightMappingEngine.resolve(axis(), WeightMappingConfig(WeightMappingMode.SIMPLE, 0f)).getOrThrow()
        assertFalse(zero.requiresXmlOverlay)
        assertEquals(HyperOsWeightSpec.DEFAULT_MISANS_WGHT_MAP, zero.entries)

        val shifted = WeightMappingEngine.resolve(
            axis(), WeightMappingConfig(WeightMappingMode.SIMPLE, -20f),
        ).getOrThrow()
        assertTrue(shifted.requiresXmlOverlay)
        assertEquals(150f, shifted.entries[100]) // clamped to axis min
        assertEquals(310f, shifted.entries[400])
        assertEquals(680f, shifted.entries[950])

        val clamped = WeightMappingEngine.resolve(
            axis(), WeightMappingConfig(WeightMappingMode.SIMPLE, 100f),
        ).getOrThrow()
        assertEquals(550f, clamped.entries[700])
        assertEquals(700f, clamped.entries[950])
    }

    @Test
    fun proModeMergesOverridesAndRejectsOutOfRangeOrNonMonotonic() {
        val valid = WeightMappingEngine.resolve(
            axis(),
            WeightMappingConfig(WeightMappingMode.PRO, proOverrides = mapOf(400 to 360f, 700 to 500f)),
        ).getOrThrow()
        assertTrue(valid.requiresXmlOverlay)
        assertEquals(360f, valid.entries[400])
        assertEquals(500f, valid.entries[700])
        assertEquals(250f, valid.entries[300])

        val outOfRange = WeightMappingEngine.resolve(
            axis(), WeightMappingConfig(WeightMappingMode.PRO, proOverrides = mapOf(400 to 800f)),
        )
        assertTrue(outOfRange.isFailure)
        assertTrue(outOfRange.exceptionOrNull()!!.message!!.contains("400"))
        assertTrue(outOfRange.exceptionOrNull()!!.message!!.contains("800"))

        val nonMonotonic = WeightMappingEngine.resolve(
            axis(), WeightMappingConfig(WeightMappingMode.PRO, proOverrides = mapOf(400 to 600f, 500 to 400f)),
        )
        assertTrue(nonMonotonic.isFailure)
        assertTrue(nonMonotonic.exceptionOrNull()!!.message!!.contains("单调不减"))
        assertTrue(nonMonotonic.exceptionOrNull()!!.message!!.contains("400"))
        assertTrue(nonMonotonic.exceptionOrNull()!!.message!!.contains("500"))

        val nonFinite = WeightMappingEngine.resolve(
            axis(), WeightMappingConfig(WeightMappingMode.PRO, proOverrides = mapOf(700 to Float.NaN)),
        )
        assertTrue(nonFinite.isFailure)
        assertTrue(nonFinite.exceptionOrNull()!!.message!!.contains("有限数值"))
    }

    @Test
    fun staticFontRejectsMappingModesExceptKeepDefault() {
        val keep = WeightMappingEngine.resolve(null, WeightMappingConfig())
        assertTrue(keep.isSuccess)
        assertTrue(keep.getOrThrow().entries.isEmpty())
        assertFalse(keep.getOrThrow().requiresXmlOverlay)

        for (mode in listOf(WeightMappingMode.SIMPLE, WeightMappingMode.PRO)) {
            val failure = WeightMappingEngine.resolve(null, WeightMappingConfig(mode))
            assertTrue(failure.isFailure)
            assertTrue(failure.exceptionOrNull()!!.message!!.contains("静态字体无 wght"))
        }
    }

    // ---------- HyperFontXmlGenerator ----------

    private fun hyperFontsSample(): String = """
<?xml version="1.0" encoding="utf-8"?>
<!-- HyperOS 4 system font configuration baseline snapshot -->
<familyset version="23">
    <!-- PRIMARY SANS-SERIF OVERLAY: do not touch fallback order -->
    <family name="sans-serif">
        <font weight="100" style="normal" postScriptName="MiSansVF">MiSansVF_Overlay.ttf
            <axis tag="wght" stylevalue="150"/>
        </font>
        <font weight="200" style="normal" postScriptName="MiSansVF">MiSansVF_Overlay.ttf
            <axis tag="wght" stylevalue="200" />
        </font>
        <font weight="300" style="normal" postScriptName="MiSansVF">MiSansVF_Overlay.ttf
            <axis tag="wght" stylevalue="250"/>
        </font>
        <font weight="350" style="normal" postScriptName="MiSansVF">MiSansVF_Overlay.ttf
            <axis tag="wght" stylevalue="305"/>
        </font>
        <font weight="400" style="normal" postScriptName="MiSansVF">MiSansVF_Overlay.ttf
            <axis tag="wght" stylevalue="330"/>
        </font>
        <font weight="500" style="normal" postScriptName="MiSansVF">MiSansVF_Overlay.ttf
            <axis tag="wght" stylevalue="380"/>
        </font>
        <font weight="600" style="normal" postScriptName="MiSansVF">MiSansVF_Overlay.ttf
            <axis tag="wght" stylevalue="450"/>
        </font>
        <font weight="700" style="normal" postScriptName="MiSansVF">MiSansVF_Overlay.ttf
            <axis tag="wght" stylevalue="450"/>
        </font>
        <font weight="800" style="normal" postScriptName="MiSansVF">MiSansVF_Overlay.ttf
            <axis tag="wght" stylevalue="520"/>
        </font>
        <font weight="900" style="normal" postScriptName="MiSansVF">MiSansVF_Overlay.ttf
            <axis tag="wght" stylevalue="630"/>
        </font>
        <font weight="950" style="normal" postScriptName="MiSansVF">MiSansVF_Overlay.ttf
            <axis tag="wght" stylevalue="700"/>
        </font>
    </family>
    <!-- Default unnamed latin family must not be modified -->
    <family>
        <font weight="100" style="normal" postScriptName="MiSansLatinVF">MiSansLatinVF.ttf
            <axis tag="wght" stylevalue="150"/>
        </font>
        <font weight="400" style="normal" postScriptName="MiSansLatinVF">MiSansLatinVF.ttf
            <axis tag="wght" stylevalue="330"/>
        </font>
    </family>
    <family lang="zh-Hans">
        <font weight="100" style="normal" postScriptName="MiSansVF">MiSansVF.ttf
            <axis tag="wght" stylevalue="150"/>
        </font>
        <font weight="200" style="normal" postScriptName="MiSansVF">MiSansVF.ttf
            <axis tag="wght" stylevalue="200"/>
        </font>
        <font weight="300" style="normal" postScriptName="MiSansVF">MiSansVF.ttf
            <axis tag="wght" stylevalue="250"/>
        </font>
        <font weight="350" style="normal" postScriptName="MiSansVF">MiSansVF.ttf
            <axis tag="wght" stylevalue="305"/>
        </font>
        <font weight="400" style="normal" postScriptName="MiSansVF">MiSansVF.ttf
            <axis tag="wght" stylevalue="330"/>
        </font>
        <font weight="500" style="normal" postScriptName="MiSansVF">MiSansVF.ttf
            <axis tag="wght" stylevalue="380"/>
        </font>
        <font weight="600" style="normal" postScriptName="MiSansVF">MiSansVF.ttf
            <axis tag="wght" stylevalue="450"/>
        </font>
        <font weight="700" style="normal" postScriptName="MiSansVF">MiSansVF.ttf
            <axis tag="wght" stylevalue="450"/>
        </font>
        <font weight="800" style="normal" postScriptName="MiSansVF">MiSansVF.ttf
            <axis tag="wght" stylevalue="520"/>
        </font>
        <font weight="900" style="normal" postScriptName="MiSansVF">MiSansVF.ttf
            <axis tag="wght" stylevalue="630"/>
        </font>
        <font weight="950" style="normal" postScriptName="MiSansVF">MiSansVF.ttf
            <axis tag="wght" stylevalue="700"/>
        </font>
        <font weight="400" style="normal" postScriptName="NotoSansCJK-Regular">NotoSansCJK-Regular.ttc
        </font>
    </family>
    <!-- RARE GLYPHS / MONO / SYMBOL / EMOJI: immutable -->
    <family lang="zh">
        <font weight="400" style="normal" postScriptName="MiSansL3">MiSansL3.otf
        </font>
    </family>
    <family name="monospace">
        <font weight="400" style="normal">DroidSansMono.ttf
        </font>
    </family>
    <family lang="und-Zsye">
        <font weight="400" style="normal">NotoColorEmoji.ttf
        </font>
    </family>
    <alias name="sans-serif-medium" to="sans-serif" weight="500"/>
    <alias name="sans-serif-condensed" to="sans-serif" />
</familyset>
""".trimIndent()

    private fun fallbackSample(): String = """
<?xml version="1.0" encoding="utf-8"?>
<!-- hyper_font_fallback.xml baseline -->
<familyset>
    <family lang="zh-Hans">
        <font weight='100' style="normal" postScriptName="MiSansVF">MiSansVF.ttf
            <axis stylevalue='150' tag='wght'/>
        </font>
        <font weight='400' style="normal" postScriptName="MiSansVF">MiSansVF.ttf
            <axis tag='wght'   stylevalue='330' />
        </font>
        <font weight='950' style="normal" postScriptName="MiSansVF">MiSansVF.ttf
            <axis tag='wght' stylevalue='700'/>
        </font>
        <font weight='400' style="normal" postScriptName="MiSansVF">MiSansVF.ttf
        </font>
    </family>
    <!-- PRESERVE ME -->
    <family name="monospace">
        <font weight="400" style="normal">DroidSansMono.ttf
        </font>
    </family>
    <alias name="fallback-alias" to="sans-serif" />
</familyset>
""".trimIndent()

    @Test
    fun rewritesRealisticHyperFontsXmlPreservingAllOtherBytes() {
        val source = hyperFontsSample()
        val custom = mapOf(
            100 to 200f, 200 to 220f, 300 to 250f, 350 to 305f, 400 to 340f,
            500 to 400f, 600 to 470f, 700 to 500f, 800 to 560f, 900 to 650f, 950 to 700f,
        )
        val result = HyperFontXmlGenerator.rewriteXml(source, custom, 150f..700f).getOrThrow()

        assertEquals(22, result.updatedFontNodes)
        assertEquals(6, result.familyCount)
        assertEquals(2, result.aliasCount)
        assertEquals(64, result.sha256.length)
        assertEquals(result.sha256, result.sha256.lowercase())
        val expectedSha = MessageDigest.getInstance("SHA-256")
            .digest(result.xmlContent.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        assertEquals(expectedSha, result.sha256)

        // Comments, other families, rare glyphs, monospace, emoji and aliases byte-identical.
        for (preserved in listOf(
            "<!-- HyperOS 4 system font configuration baseline snapshot -->",
            "<!-- PRIMARY SANS-SERIF OVERLAY: do not touch fallback order -->",
            "<!-- Default unnamed latin family must not be modified -->",
            "<!-- RARE GLYPHS / MONO / SYMBOL / EMOJI: immutable -->",
            "MiSansLatinVF.ttf\n            <axis tag=\"wght\" stylevalue=\"150\"/>",
            "MiSansLatinVF.ttf\n            <axis tag=\"wght\" stylevalue=\"330\"/>",
            "MiSansL3.otf",
            "DroidSansMono.ttf",
            "NotoColorEmoji.ttf",
            "NotoSansCJK-Regular.ttc",
            "<alias name=\"sans-serif-medium\" to=\"sans-serif\" weight=\"500\"/>",
            "<alias name=\"sans-serif-condensed\" to=\"sans-serif\" />",
        )) {
            assertTrue("missing preserved fragment: $preserved", result.xmlContent.contains(preserved))
        }
        // Expected stylevalue count: 22 target nodes + 2 MiSansLatinVF nodes.
        assertEquals(24, Regex("stylevalue=\"").findAll(result.xmlContent).count())

        // Build the exact expected XML by replacing only the 22 target stylevalues in order.
        val defaultValues = listOf("150", "200", "250", "305", "330", "380", "450", "450", "520", "630", "700")
        val customValues = listOf("200", "220", "250", "305", "340", "400", "470", "500", "560", "650", "700")
        var expected = source
        for (familyStart in listOf("<family name=\"sans-serif\">", "<family lang=\"zh-Hans\">")) {
            val familyBegin = expected.indexOf(familyStart)
            val familyEnd = expected.indexOf("</family>", familyBegin)
            var section = expected.substring(familyBegin, familyEnd)
            for (idx in defaultValues.indices) {
                val weight = HyperOsWeightSpec.SYSTEM_WEIGHTS[idx]
                val fontStart = section.indexOf("<font weight=\"$weight\"")
                assertTrue("font weight $weight not found", fontStart >= 0)
                val fontEnd = section.indexOf("</font>", fontStart)
                val fontBlock = section.substring(fontStart, fontEnd)
                val marker = "stylevalue=\"${defaultValues[idx]}\""
                assertTrue("target axis not found at weight $weight", fontBlock.contains(marker))
                section = section.substring(0, fontStart) +
                    fontBlock.replace(marker, "stylevalue=\"${customValues[idx]}\"") +
                    section.substring(fontEnd)
            }
            expected = expected.substring(0, familyBegin) + section + expected.substring(familyEnd)
        }
        assertEquals(expected, result.xmlContent)
    }

    @Test
    fun handlesUnversionedFallbackXmlWithSingleQuotesAndMissingWghtAxis() {
        val source = fallbackSample()
        val result = HyperFontXmlGenerator.rewriteXml(source, mapOf(100 to 160f, 400 to 350f, 950 to 680f), 150f..700f)
            .getOrThrow()
        assertEquals(4, result.updatedFontNodes)
        assertEquals(2, result.familyCount)
        assertEquals(1, result.aliasCount)
        assertTrue(result.xmlContent.contains("<axis stylevalue='160' tag='wght'/>"))
        assertTrue(result.xmlContent.contains("<axis tag='wght'   stylevalue='350' />"))
        assertTrue(result.xmlContent.contains("<axis tag='wght' stylevalue='680'/>"))
        // Missing wght axis is inserted before </font> for the 4th target node (weight 400 duplicate).
        assertTrue(result.xmlContent.contains("<axis tag=\"wght\" stylevalue=\"350\"/></font>"))
        assertTrue(result.xmlContent.contains("<!-- hyper_font_fallback.xml baseline -->"))
        assertTrue(result.xmlContent.contains("<!-- PRESERVE ME -->"))
        assertTrue(result.xmlContent.contains("DroidSansMono.ttf"))
        assertTrue(result.xmlContent.contains("<alias name=\"fallback-alias\" to=\"sans-serif\" />"))
    }

    @Test
    fun appendsWghtAxisAfterExistingOpszAndWritesOneDecimalStyleValue() {
        val source = """
            <?xml version="1.0" encoding="utf-8"?>
            <familyset>
                <family name="sans-serif">
                    <font weight="400" style="normal">MiSansVF_Overlay.ttf
                        <axis tag="opsz" stylevalue="14"/>
                    </font>
                    <font weight="700" style="normal">MiSansVF_Overlay.ttf
                        <axis tag="opsz" stylevalue="14"/>
                        <axis tag="wght" stylevalue="450"/>
                    </font>
                </family>
            </familyset>
        """.trimIndent()
        val result = HyperFontXmlGenerator.rewriteXml(
            source, mapOf(400 to 450.25f, 700 to 500.25f), 150f..700f,
        ).getOrThrow()

        assertEquals(2, result.updatedFontNodes)
        assertTrue(result.xmlContent.contains(
            "            <axis tag=\"opsz\" stylevalue=\"14\"/>\n" +
                "        <axis tag=\"wght\" stylevalue=\"450.3\"/></font>",
        ))
        assertTrue(result.xmlContent.contains(
            "            <axis tag=\"opsz\" stylevalue=\"14\"/>\n" +
                "            <axis tag=\"wght\" stylevalue=\"500.3\"/>",
        ))
    }

    @Test
    fun rejectsIncompatibleOrUnsafeXml() {
        val source = hyperFontsSample()
        val noMatch = HyperFontXmlGenerator.rewriteXml(source, mapOf(400 to 330f), 150f..700f, setOf("Missing.ttf"))
        assertTrue(noMatch.isFailure)
        assertTrue(noMatch.exceptionOrNull()!!.message!!.contains("未命中"))

        val wrongRoot = HyperFontXmlGenerator.rewriteXml("<resources><font>Test.ttf</font></resources>", mapOf(400 to 330f), 150f..700f)
        assertTrue(wrongRoot.isFailure)
        assertTrue(wrongRoot.exceptionOrNull()!!.message!!.contains("familyset"))

        val xxe = """<?xml version="1.0"?><!DOCTYPE familyset [<!ENTITY xxe SYSTEM "file:///etc/passwd">]><familyset><font>&xxe;</font></familyset>"""
        val rejected = HyperFontXmlGenerator.rewriteXml(xxe, mapOf(400 to 330f), 150f..700f)
        assertTrue(rejected.isFailure)
        assertTrue(rejected.exceptionOrNull()!!.message!!.contains("DOCTYPE"))

        val outOfRange = HyperFontXmlGenerator.rewriteXml(source, mapOf(400 to 800f), 150f..700f)
        assertTrue(outOfRange.isFailure)
        assertTrue(outOfRange.exceptionOrNull()!!.message!!.contains("stylevalue"))
    }

    // ---------- DeploymentPlanValidator ----------

    @Test
    fun allowsVerifiedVariableTtfWithReadyPreflight() {
        val result = DeploymentPlanValidator.validate(
            parsedFont(), 0, WeightMappingConfig(), preflight(),
        )
        assertTrue(result.blockers.toString(), result.canDeploy)
        assertTrue(result.blockers.isEmpty())
        assertFalse(result.needsXmlOverlay)
        assertNotNull(result.resolvedMapping)
        assertEquals(HyperOsWeightSpec.DEFAULT_MISANS_WGHT_MAP, result.resolvedMapping!!.entries)
    }

    @Test
    fun blocksNonTtfFaceAndDeployabilityProblems() {
        for (container in listOf(FontContainerType.OTF, FontContainerType.TTC)) {
            val result = DeploymentPlanValidator.validate(
                parsedFont(containerType = container), 0, WeightMappingConfig(), null,
            )
            assertFalse(result.canDeploy)
            assertTrue(result.blockers.any { it.contains("仅支持 TTF") && it.contains(container.name) })
        }
        val notDeployable = DeploymentPlanValidator.validate(
            parsedFont(deployable = false, reasons = listOf("非可变字体")), 0, WeightMappingConfig(), null,
        )
        assertTrue(notDeployable.blockers.any { it.contains("非可变字体") })

        val wrongFace = DeploymentPlanValidator.validate(parsedFont(), 1, WeightMappingConfig(), null)
        assertTrue(wrongFace.blockers.any { it.contains("第 0 个 face") })

        val staticSimple = DeploymentPlanValidator.validate(
            parsedFont(wghtAxis = null), 0, WeightMappingConfig(WeightMappingMode.SIMPLE, 10f), null,
        )
        assertTrue(staticSimple.blockers.any { it.contains("静态字体无 wght") })
    }

    @Test
    fun checksEveryPreflightBlockerAndXmlOverlayRequirement() {
        val base = preflight()
        val cases: List<Pair<PreflightCheckInput, String>> = listOf(
            base.copy(rootGranted = false) to "Root 权限",
            base.copy(ctlExecutable = false) to "CLI",
            base.copy(moduleDisabled = true) to "模块未启用",
            base.copy(themeOverrideActive = true) to "主题管理器",
            base.copy(vfsRuleEnabled = false) to "VFS",
            base.copy(configFingerprintChanged = true) to "指纹",
            base.copy(preflightAvailable = false) to "更新模块",
        )
        for ((input, keyword) in cases) {
            val result = DeploymentPlanValidator.validate(parsedFont(), 0, WeightMappingConfig(), input)
            assertFalse("expected blocker containing $keyword", result.canDeploy)
            assertTrue(result.blockers.any { it.contains(keyword) })
        }

        val narrowAxisFont = parsedFont(wghtAxis = axis(200f, 330f, 600f))
        val missingSnapshot = DeploymentPlanValidator.validate(
            narrowAxisFont, 0, WeightMappingConfig(), base.copy(baselineXmlReady = false),
        )
        assertFalse(missingSnapshot.canDeploy)
        assertTrue(missingSnapshot.needsXmlOverlay)
        assertTrue(missingSnapshot.warnings.isNotEmpty())
        assertTrue(missingSnapshot.blockers.any { it.contains("XML 快照未就绪") })

        val readySnapshot = DeploymentPlanValidator.validate(
            narrowAxisFont, 0, WeightMappingConfig(), base,
        )
        assertTrue(readySnapshot.blockers.toString(), readySnapshot.canDeploy)
        assertTrue(readySnapshot.needsXmlOverlay)
    }

    @Test
    fun allowsOverlayDisableUmountCompatibilityFallbackWithRiskWarning() {
        val compat = preflight(vfsRuleEnabled = true, mountChannelCompatFallback = true)
        val result = DeploymentPlanValidator.validate(parsedFont(), 0, WeightMappingConfig(), compat)
        assertTrue(result.blockers.toString(), result.canDeploy)
        assertTrue(result.blockers.isEmpty())
        assertTrue(result.warnings.any {
            it.contains("非 VFS 兼容通道") &&
                it.contains("overlay + disable_umount = true") &&
                it.contains("全局关闭元模块 umount 隐藏") &&
                it.contains("[rules.hyperfonts] default_mode = \"vfs\"")
        })

        // Fail-closed: compat flag alone can never enable deployment when the channel is not ready.
        val blocked = DeploymentPlanValidator.validate(
            parsedFont(), 0, WeightMappingConfig(),
            preflight(vfsRuleEnabled = false, mountChannelCompatFallback = true),
        )
        assertFalse(blocked.canDeploy)
        assertTrue(blocked.blockers.any { it.contains("VFS") && it.contains("overlay + disable_umount = true") })
        assertFalse(blocked.warnings.any { it.contains("非 VFS 兼容通道") })

        val normalVfs = DeploymentPlanValidator.validate(
            parsedFont(), 0, WeightMappingConfig(), preflight(),
        )
        assertTrue(normalVfs.canDeploy)
        assertFalse(normalVfs.warnings.any { it.contains("非 VFS 兼容通道") })
    }

    @Test
    fun blocksOutdatedModuleWithUpgradeHintInsteadOfThemeOverride() {
        val outdated = preflight(preflightAvailable = false)
        val result = DeploymentPlanValidator.validate(parsedFont(), 0, WeightMappingConfig(), outdated)
        assertFalse(result.canDeploy)
        assertTrue(result.blockers.any { it.contains("preflight / stage-bundle") && it.contains("更新模块") })
        assertFalse(result.blockers.any { it.contains("主题管理器") })

        // When Root or CLI is already blocked, do not emit a duplicate upgrade hint.
        val noRoot = DeploymentPlanValidator.validate(
            parsedFont(), 0, WeightMappingConfig(), outdated.copy(rootGranted = false),
        )
        assertFalse(noRoot.canDeploy)
        assertTrue(noRoot.blockers.any { it.contains("Root 权限") })
        assertFalse(noRoot.blockers.any { it.contains("更新模块") })

        val noCli = DeploymentPlanValidator.validate(
            parsedFont(), 0, WeightMappingConfig(), outdated.copy(ctlExecutable = false),
        )
        assertFalse(noCli.canDeploy)
        assertTrue(noCli.blockers.any { it.contains("CLI") })
        assertFalse(noCli.blockers.any { it.contains("更新模块") })
    }
}
