package com.hyper.fonts.scheme

import com.hyper.fonts.ctl.BaselineXmlCopies
import com.hyper.fonts.ctl.BundleEntry
import com.hyper.fonts.ctl.CtlActionResult
import com.hyper.fonts.ctl.CtlStatusParser
import com.hyper.fonts.ctl.DeviceModuleSnapshot
import com.hyper.fonts.ctl.HyperFontsCtlContract
import com.hyper.fonts.ctl.HyperFontsCtlGateway
import com.hyper.fonts.ctl.PreflightParser
import com.hyper.fonts.ctl.VfsRuleStatus
import com.hyper.fonts.sfnt.DeployabilityAssessment
import com.hyper.fonts.sfnt.DeployabilityStatus
import com.hyper.fonts.sfnt.FontContainerType
import com.hyper.fonts.sfnt.FontFaceInfo
import com.hyper.fonts.sfnt.ParsedFontFile
import com.hyper.fonts.sfnt.SfntParser
import com.hyper.fonts.sfnt.VariableAxis
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FontSchemePublisherTest {
    @get:Rule val tempFolder = TemporaryFolder()

    private val sha = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"

    private class FakeGateway(
        var verifyResult: CtlActionResult = CtlActionResult(true, 0, "VERIFIED", ""),
        var stageResult: CtlActionResult = CtlActionResult(true, 0, "STAGED", ""),
        var commitResult: CtlActionResult = CtlActionResult(true, 0, "COMMITTED", ""),
        var baselineXml: BaselineXmlCopies? = null,
        var snapshot: DeviceModuleSnapshot? = null,
    ) : HyperFontsCtlGateway {
        val events = mutableListOf<String>()
        var stagedEntries: List<BundleEntry> = emptyList()
        var stagedFingerprint: String? = null
        var stagedContents: Map<String, String> = emptyMap()
        var commitId: String? = null
        var rebootCalls: Int = 0

        override suspend fun queryDeviceStatus(): DeviceModuleSnapshot =
            snapshot ?: error("snapshot not configured")

        override suspend fun verify(): CtlActionResult {
            events.add("verify")
            return verifyResult
        }

        override suspend fun stageSingle(
            target: String, sourcePath: String, sha256: String, releaseId: String,
        ): CtlActionResult {
            events.add("stageSingle")
            return stageResult
        }

        override suspend fun stageBundle(
            releaseId: String, entries: List<BundleEntry>, configFingerprint: String?,
        ): CtlActionResult {
            events.add("stageBundle:$releaseId")
            stagedEntries = entries
            stagedFingerprint = configFingerprint
            stagedContents = entries.associate { it.target to File(it.sourcePath).readText(Charsets.UTF_8) }
            return stageResult
        }

        override suspend fun recordBaseline(mode: String): CtlActionResult {
            events.add("recordBaseline:$mode")
            return CtlActionResult(true, 0, "BASELINE_RECORDED", "")
        }

        override suspend fun readBaselineXmlCopies(): Result<BaselineXmlCopies> {
            events.add("readBaselineXmlCopies")
            return baselineXml?.let { Result.success(it) }
                ?: Result.failure(IllegalStateException("原始系统 XML 快照缺失"))
        }

        override suspend fun commit(releaseId: String): CtlActionResult {
            events.add("commit:$releaseId")
            commitId = releaseId
            return commitResult
        }

        override suspend fun cancel(): CtlActionResult = CtlActionResult(true, 0, "", "")
        override suspend fun rollbackToEmpty(): CtlActionResult = CtlActionResult(true, 0, "", "")
        override suspend fun rollbackToLastVerified(): CtlActionResult = CtlActionResult(true, 0, "", "")
        override suspend fun rebootDevice(): CtlActionResult {
            rebootCalls++
            events.add("rebootDevice")
            return CtlActionResult(true, 0, "", "")
        }
    }

    private fun preflightText(
        configFingerprint: String = sha,
        status: String = "match",
        themeOverride: Int = 0,
        baselineXmlReady: Int = 1,
        moduleDisabled: Int = 0,
    ): String = """
        theme_override=$themeOverride
        theme_fonts_dir=0
        theme_webview_target=absent
        misans_overlay_target=/product/fonts/MiSansVF.ttf
        product_misansvf_sha256=$sha
        config_fingerprint=$configFingerprint
        baseline_config_fingerprint=$sha
        config_fingerprint_status=$status
        baseline_xml_ready=$baselineXmlReady
        module_disabled=$moduleDisabled
    """.trimIndent()

    private fun snapshot(
        preflightText: String = preflightText(),
        vfsRuleStatus: VfsRuleStatus = VfsRuleStatus.VFS_ENABLED,
        rootGranted: Boolean = true,
        ctlExecutable: Boolean = true,
    ): DeviceModuleSnapshot = DeviceModuleSnapshot(
        rootGranted = rootGranted,
        ctlAvailable = true,
        ctlExecutable = ctlExecutable,
        status = CtlStatusParser.parse("module_disabled=0"),
        vfsRuleStatus = vfsRuleStatus,
        preflight = PreflightParser.parse(preflightText),
    )

    private fun writeFakeFont(min: Float = 150f, max: Float = 700f): Pair<File, ParsedFontFile> {
        val file = tempFolder.newFile("sample-${min.toInt()}-${max.toInt()}.ttf")
        file.writeBytes("fake-font-content-for-hash-verification".toByteArray(Charsets.UTF_8))
        val parsed = ParsedFontFile(
            containerType = FontContainerType.TTF,
            fileSizeBytes = file.length(),
            sha256 = SfntParser.computeSha256(file),
            faces = listOf(
                FontFaceInfo(
                    index = 0,
                    sfntVersion = "00010000",
                    axes = listOf(VariableAxis("wght", min, 330f, max, 0, 256, "Weight")),
                ),
            ),
            deployability = DeployabilityAssessment(DeployabilityStatus.READY, true, true, emptyList()),
        )
        return file to parsed
    }

    private fun baselineCopies(): BaselineXmlCopies = BaselineXmlCopies(
        hyperFontsXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <familyset>
                <family name="sans-serif">
                    <font weight="100" style="normal">MiSansVF_Overlay.ttf
                        <axis tag="wght" stylevalue="150"/>
                    </font>
                    <font weight="400" style="normal">MiSansVF_Overlay.ttf
                        <axis tag="wght" stylevalue="330"/>
                    </font>
                </family>
            </familyset>
        """.trimIndent(),
        hyperFontFallbackXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <familyset>
                <family lang="zh-Hans">
                    <font weight="400" style="normal">MiSansVF.ttf
                        <axis tag="wght" stylevalue="330"/>
                    </font>
                    <font weight="700" style="normal">MiSansVF.ttf
                        <axis tag="wght" stylevalue="450"/>
                    </font>
                    <font weight="950" style="normal">MiSansVF.ttf
                        <axis tag="wght" stylevalue="700"/>
                    </font>
                </family>
            </familyset>
        """.trimIndent(),
    )

    private fun workDir(): File = tempFolder.newFolder()

    @Test
    fun publishSameNameOverlayStagesOneEntryAndCommitsWithoutReboot() = runBlocking {
        val (font, parsed) = writeFakeFont()
        val gateway = FakeGateway()
        val publisher = FontSchemePublisher(gateway)
        val releaseId = "scheme-pure-1"
        val work = workDir()

        val result = publisher.publish(
            parsedFont = parsed,
            fontFile = font,
            selectedFaceIndex = 0,
            mappingConfig = WeightMappingConfig(mode = WeightMappingMode.KEEP_SYSTEM_DEFAULT),
            snapshot = snapshot(),
            workDir = work,
            releaseId = releaseId,
        )

        assertTrue(result.success)
        assertEquals(releaseId, result.releaseId)
        assertFalse(result.includesXmlOverlay)
        assertEquals("字体方案已保存，重启手机后生效", result.message)
        assertTrue(result.blockers.isEmpty())
        assertEquals(listOf("stageBundle:$releaseId", "commit:$releaseId"), gateway.events)
        assertEquals(1, gateway.stagedEntries.size)
        assertEquals(
            BundleEntry(HyperFontsCtlContract.TARGET_MISANS_VF, font.absolutePath, parsed.sha256),
            gateway.stagedEntries.single(),
        )
        assertNull(gateway.stagedFingerprint)
        assertEquals(releaseId, gateway.commitId)
        assertEquals(0, gateway.rebootCalls)
        assertFalse(File(work, releaseId).exists())
    }

    @Test
    fun publishWithXmlOverlayRewritesBothSnapshotsAndCleansTempDir() = runBlocking {
        val (font, parsed) = writeFakeFont(min = 200f, max = 600f)
        val work = workDir()
        val releaseId = "scheme-xml-1"
        val gateway = FakeGateway(baselineXml = baselineCopies())
        val publisher = FontSchemePublisher(gateway)

        val result = publisher.publish(
            parsedFont = parsed,
            fontFile = font,
            selectedFaceIndex = 0,
            mappingConfig = WeightMappingConfig(),
            snapshot = snapshot(preflightText(configFingerprint = sha, status = "match")),
            workDir = work,
            releaseId = releaseId,
        )

        assertTrue("blockers=${result.blockers}", result.success)
        assertTrue(result.includesXmlOverlay)
        assertEquals("字体方案已保存，重启手机后生效", result.message)
        assertEquals(listOf("readBaselineXmlCopies", "stageBundle:$releaseId", "commit:$releaseId"), gateway.events)
        assertEquals(3, gateway.stagedEntries.size)
        assertEquals(HyperFontsCtlContract.TARGET_MISANS_VF, gateway.stagedEntries[0].target)
        assertEquals(HyperFontsCtlContract.TARGET_HYPER_FONTS_XML, gateway.stagedEntries[1].target)
        assertEquals(HyperFontsCtlContract.TARGET_HYPER_FONT_FALLBACK_XML, gateway.stagedEntries[2].target)
        assertEquals(sha, gateway.stagedFingerprint)
        assertTrue(gateway.stagedContents.getValue(HyperFontsCtlContract.TARGET_HYPER_FONTS_XML)
            .contains("stylevalue=\"200\""))
        assertTrue(gateway.stagedContents.getValue(HyperFontsCtlContract.TARGET_HYPER_FONT_FALLBACK_XML)
            .contains("stylevalue=\"600\""))
        assertFalse(File(work, releaseId).exists())
    }

    @Test
    fun publishBlocksUnsafePreconditionsWithoutAnyWriteCommand() = runBlocking {
        val (font, parsed) = writeFakeFont(min = 200f, max = 600f)
        val config = WeightMappingConfig()
        val work = workDir()

        val cases = listOf(
            "主题覆盖" to snapshot(preflightText(themeOverride = 1)),
            "非 VFS" to snapshot(vfsRuleStatus = VfsRuleStatus.nonVfs("overlay")),
            "缺少 XML 快照" to snapshot(preflightText(baselineXmlReady = 0)),
            "无 preflight" to snapshot().copy(preflight = null),
            "模块禁用" to snapshot(preflightText(moduleDisabled = 1)),
            "指纹变化" to snapshot(preflightText(status = "changed")),
        )
        for ((label, state) in cases) {
            val gateway = FakeGateway(baselineXml = baselineCopies())
            val result = FontSchemePublisher(gateway).publish(
                parsedFont = parsed, fontFile = font, selectedFaceIndex = 0,
                mappingConfig = config, snapshot = state, workDir = work, releaseId = "scheme-blocked",
            )
            assertFalse("$label 应被阻断", result.success)
            assertTrue("$label 应给出 blockers", result.blockers.isNotEmpty())
            assertTrue("$label 不应执行任何写命令: ${gateway.events}", gateway.events.isEmpty())
            assertEquals("$label 不应触发重启", 0, gateway.rebootCalls)
        }

        val otfGateway = FakeGateway(baselineXml = baselineCopies())
        val otfResult = FontSchemePublisher(otfGateway).publish(
            parsedFont = parsed.copy(containerType = FontContainerType.OTF),
            fontFile = font, selectedFaceIndex = 0, mappingConfig = config,
            snapshot = snapshot(), workDir = work, releaseId = "scheme-blocked",
        )
        assertFalse(otfResult.success)
        assertTrue(otfResult.blockers.any { it.contains("TTF") })
        assertTrue(otfGateway.events.isEmpty())
    }

    @Test
    fun publishAllowsOverlayDisableUmountCompatChannelWithWarningAndBlocksOtherNonVfs() = runBlocking {
        val (font, parsed) = writeFakeFont()
        val compatGateway = FakeGateway()
        val compatResult = FontSchemePublisher(compatGateway).publish(
            parsedFont = parsed, fontFile = font, selectedFaceIndex = 0,
            mappingConfig = WeightMappingConfig(mode = WeightMappingMode.KEEP_SYSTEM_DEFAULT),
            snapshot = snapshot(vfsRuleStatus = VfsRuleStatus.overlayDisableUmount()),
            workDir = workDir(), releaseId = "scheme-compat-1",
        )
        assertTrue("blockers=${compatResult.blockers}", compatResult.success)
        assertTrue(compatResult.blockers.isEmpty())
        assertTrue(compatResult.warnings.any {
            it.contains("非 VFS 兼容通道") && it.contains("overlay + disable_umount = true")
        })
        assertEquals(listOf("stageBundle:scheme-compat-1", "commit:scheme-compat-1"), compatGateway.events)

        for (rule in listOf(
            VfsRuleStatus.RULE_MISSING,
            VfsRuleStatus.CONFIG_MISSING,
            VfsRuleStatus.UNKNOWN,
            VfsRuleStatus.nonVfs("overlay"),
        )) {
            val blockedGateway = FakeGateway()
            val blocked = FontSchemePublisher(blockedGateway).publish(
                parsedFont = parsed, fontFile = font, selectedFaceIndex = 0,
                mappingConfig = WeightMappingConfig(),
                snapshot = snapshot(vfsRuleStatus = rule),
                workDir = workDir(), releaseId = "scheme-blocked",
            )
            assertFalse("${rule.kind} 应被阻断", blocked.success)
            assertTrue(blocked.blockers.any { it.contains("VFS") })
            assertTrue("${rule.kind} 不应执行任何写命令", blockedGateway.events.isEmpty())
        }
    }

    @Test
    fun publishRejectsTamperedOrMissingFontFile() = runBlocking {
        val (font, parsed) = writeFakeFont()
        font.writeBytes("tampered-content".toByteArray(Charsets.UTF_8))
        val gateway = FakeGateway()
        val result = FontSchemePublisher(gateway).publish(
            parsedFont = parsed, fontFile = font, selectedFaceIndex = 0,
            mappingConfig = WeightMappingConfig(), snapshot = snapshot(),
            workDir = workDir(), releaseId = "scheme-tampered",
        )
        assertFalse(result.success)
        assertTrue(result.message.contains("校验失败"))
        assertTrue(gateway.events.isEmpty())

        val missing = File(tempFolder.root, "missing.ttf")
        val missingResult = FontSchemePublisher(FakeGateway()).publish(
            parsedFont = parsed, fontFile = missing, selectedFaceIndex = 0,
            mappingConfig = WeightMappingConfig(), snapshot = snapshot(),
            workDir = workDir(), releaseId = "scheme-missing",
        )
        assertFalse(missingResult.success)
        assertTrue(missingResult.message.contains("不存在"))
    }

    @Test
    fun publishStopsOnStageOrCommitFailureAndStillCleansXmlTempDir() = runBlocking {
        val (font, parsed) = writeFakeFont(min = 200f, max = 600f)
        val work = workDir()
        val releaseId = "scheme-xml-fail"

        val stageFail = FakeGateway(
            baselineXml = baselineCopies(),
            stageResult = CtlActionResult(false, 1, "", "config fingerprint mismatch"),
        )
        val stageResult = FontSchemePublisher(stageFail).publish(
            parsedFont = parsed, fontFile = font, selectedFaceIndex = 0,
            mappingConfig = WeightMappingConfig(), snapshot = snapshot(),
            workDir = work, releaseId = releaseId,
        )
        assertFalse(stageResult.success)
        assertTrue(stageResult.message.contains("暂存字体方案失败"))
        assertTrue(stageResult.message.contains("config fingerprint mismatch"))
        assertEquals(listOf("readBaselineXmlCopies", "stageBundle:$releaseId"), stageFail.events)
        assertNull(stageFail.commitId)
        assertEquals(0, stageFail.rebootCalls)
        assertFalse(File(work, releaseId).exists())

        val commitFail = FakeGateway(
            baselineXml = baselineCopies(),
            commitResult = CtlActionResult(false, 2, "", "commit refused"),
        )
        val commitResult = FontSchemePublisher(commitFail).publish(
            parsedFont = parsed, fontFile = font, selectedFaceIndex = 0,
            mappingConfig = WeightMappingConfig(), snapshot = snapshot(),
            workDir = work, releaseId = releaseId,
        )
        assertFalse(commitResult.success)
        assertTrue(commitResult.message.contains("保存字体方案失败"))
        assertEquals(releaseId, commitFail.commitId)
        assertEquals(0, commitFail.rebootCalls)
        assertFalse(File(work, releaseId).exists())
    }

    @Test
    fun explicitRebootIsRecordedByGatewayButNeverTriggeredByPublish() = runBlocking {
        val (font, parsed) = writeFakeFont()
        val gateway = FakeGateway(commitResult = CtlActionResult(false, 9, "", "commit denied"))
        val result = FontSchemePublisher(gateway).publish(
            parsedFont = parsed, fontFile = font, selectedFaceIndex = 0,
            mappingConfig = WeightMappingConfig(mode = WeightMappingMode.KEEP_SYSTEM_DEFAULT),
            snapshot = snapshot(), workDir = workDir(), releaseId = "scheme-no-reboot",
        )
        assertFalse(result.success)
        assertEquals(0, gateway.rebootCalls)
        assertFalse(gateway.events.contains("rebootDevice"))

        // Proves FakeGateway records explicit reboot calls rather than silently ignoring them.
        assertTrue(gateway.rebootDevice().success)
        assertEquals(1, gateway.rebootCalls)
        assertEquals("rebootDevice", gateway.events.last())
    }

    @Test
    fun verifyAfterRebootAggregatesCtlAndNonRootDigests() = runBlocking {
        val digests = mutableMapOf<String, NonRootFontDigest>()
        val reader: (String) -> NonRootFontDigest = { path ->
            digests[path] ?: NonRootFontDigest(path, readable = false, error = "not readable")
        }
        val gateway = FakeGateway()
        val publisher = FontSchemePublisher(gateway, reader)

        for (path in listOf("/product/fonts/MiSansVF.ttf", "/system/fonts/MiSansVF_Overlay.ttf")) {
            digests[path] = NonRootFontDigest(path, readable = true, sha256 = sha, sizeBytes = 1024L)
        }
        val ok = publisher.verifyAfterReboot()
        assertEquals(listOf("verify"), gateway.events)
        assertTrue(ok.verified)
        assertEquals(2, ok.nonRootDigests.size)
        assertEquals(sha, ok.nonRootDigests.first().sha256)
        assertEquals(1024L, ok.nonRootDigests.first().sizeBytes)
        assertTrue(ok.summary.contains("通过"))

        digests["/system/fonts/MiSansVF_Overlay.ttf"] =
            NonRootFontDigest("/system/fonts/MiSansVF_Overlay.ttf", readable = false, error = "EACCES")
        val unreadable = publisher.verifyAfterReboot()
        assertFalse(unreadable.verified)
        assertFalse(unreadable.nonRootDigests[1].readable)
        assertTrue(unreadable.summary.contains("未通过"))

        digests["/system/fonts/MiSansVF_Overlay.ttf"] =
            NonRootFontDigest("/system/fonts/MiSansVF_Overlay.ttf", readable = true, sha256 = sha)
        val failedGateway = FakeGateway(verifyResult = CtlActionResult(false, 3, "", "verify failed"))
        val ctlFailed = FontSchemePublisher(failedGateway, reader).verifyAfterReboot()
        assertFalse(ctlFailed.verified)
        assertTrue(ctlFailed.summary.contains("CLI 校验失败"))
    }

    @Test
    fun publishFullMisansPresetStagesAllTargetsAndXmlCopies() = runBlocking {
        val (font, parsed) = writeFakeFont(min = 200f, max = 600f)
        val work = workDir()
        val releaseId = "scheme-linked-1"
        val gateway = FakeGateway(baselineXml = baselineCopies())
        val publisher = FontSchemePublisher(gateway, targetExists = { true })

        val result = publisher.publish(
            parsedFont = parsed,
            fontFile = font,
            selectedFaceIndex = 0,
            mappingConfig = WeightMappingConfig(),
            snapshot = snapshot(),
            workDir = work,
            releaseId = releaseId,
            targetPreset = OverrideTargetPreset.FULL_MISANS,
        )

        assertTrue("blockers=${result.blockers}", result.success)
        assertTrue(result.includesXmlOverlay)
        assertEquals(7, gateway.stagedEntries.size)
        assertEquals(
            listOf(
                HyperFontsCtlContract.TARGET_MISANS_VF,
                HyperFontsCtlContract.TARGET_MISANS_TC_VF,
                HyperFontsCtlContract.TARGET_MISANS_JP_VF,
                HyperFontsCtlContract.TARGET_MISANS_KR_VF,
                HyperFontsCtlContract.TARGET_MISANS_LATIN_VF,
                HyperFontsCtlContract.TARGET_HYPER_FONTS_XML,
                HyperFontsCtlContract.TARGET_HYPER_FONT_FALLBACK_XML,
            ),
            gateway.stagedEntries.map { it.target },
        )
        gateway.stagedEntries.take(5).forEach { entry ->
            assertEquals(BundleEntry(entry.target, font.absolutePath, parsed.sha256), entry)
        }
        assertEquals(
            listOf(
                HyperFontsCtlContract.TARGET_MISANS_VF,
                HyperFontsCtlContract.TARGET_MISANS_TC_VF,
                HyperFontsCtlContract.TARGET_MISANS_JP_VF,
                HyperFontsCtlContract.TARGET_MISANS_KR_VF,
                HyperFontsCtlContract.TARGET_MISANS_LATIN_VF,
            ),
            result.deployedTargets,
        )
        assertTrue(result.skippedTargets.isEmpty())
        assertTrue(result.warnings.none { it.contains("已自动跳过") })
        assertEquals(0, gateway.rebootCalls)
        assertFalse(File(work, releaseId).exists())
    }

    @Test
    fun publishLinkedPresetSkipsMissingTargetsAndMergesWarnings() = runBlocking {
        val (font, parsed) = writeFakeFont()
        val gateway = FakeGateway()
        val present = setOf(
            "/product/fonts/MiSansVF.ttf",
            "/product/fonts/MiSansJapaneseVF.ttf",
        )
        val publisher = FontSchemePublisher(gateway, targetExists = { it in present })

        val result = publisher.publish(
            parsedFont = parsed,
            fontFile = font,
            selectedFaceIndex = 0,
            mappingConfig = WeightMappingConfig(mode = WeightMappingMode.KEEP_SYSTEM_DEFAULT),
            snapshot = snapshot(),
            workDir = workDir(),
            releaseId = "scheme-linked-missing",
            targetPreset = OverrideTargetPreset.FULL_MISANS,
        )

        assertTrue("blockers=${result.blockers}", result.success)
        assertEquals(
            listOf(
                BundleEntry(HyperFontsCtlContract.TARGET_MISANS_VF, font.absolutePath, parsed.sha256),
                BundleEntry(HyperFontsCtlContract.TARGET_MISANS_JP_VF, font.absolutePath, parsed.sha256),
            ),
            gateway.stagedEntries,
        )
        assertEquals(
            listOf(HyperFontsCtlContract.TARGET_MISANS_VF, HyperFontsCtlContract.TARGET_MISANS_JP_VF),
            result.deployedTargets,
        )
        assertEquals(
            listOf(
                HyperFontsCtlContract.TARGET_MISANS_TC_VF,
                HyperFontsCtlContract.TARGET_MISANS_KR_VF,
                HyperFontsCtlContract.TARGET_MISANS_LATIN_VF,
            ),
            result.skippedTargets,
        )
        assertEquals(3, result.warnings.size)
        assertTrue(result.warnings.any { it.contains("MiSansTCVF.ttf") })
        assertTrue(result.warnings.any { it.contains("MiSansKoreanVF.ttf") })
        assertTrue(result.warnings.any { it.contains("MiSansLatinVF.ttf") })
        assertEquals(0, gateway.rebootCalls)
    }

    @Test
    fun generateReleaseIdMatchesWhitelist() {
        val id = generateReleaseId()
        assertTrue(HyperFontsCtlContract.isValidReleaseId(id))
        assertNotNull(id)
    }
}
