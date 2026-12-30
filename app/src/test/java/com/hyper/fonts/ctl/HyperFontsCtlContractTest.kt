package com.hyper.fonts.ctl

import com.hyper.fonts.scheme.PreflightCheckInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class HyperFontsCtlContractTest {
    private val sha = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"

    @Test
    fun validatesReleaseIdsLikeShellValidId() {
        for (valid in listOf("single-20261225T120000Z", "v1.0", "rel_1", "a")) {
            assertTrue("expected valid id: $valid", HyperFontsCtlContract.isValidReleaseId(valid))
        }
        for (invalid in listOf("", ".", "..", "-bad", "a/b", "a b", "a;b", "a'b", "中文", "a\$b")) {
            assertFalse("expected invalid id: $invalid", HyperFontsCtlContract.isValidReleaseId(invalid))
        }
    }

    @Test
    fun validatesTargetsAgainstWhitelist() {
        for (valid in listOf(
            "system/fonts/MiSansVF.ttf",
            "system/product/fonts/MiSansVF.ttf",
            "system/product/fonts/MiSansKoreanVF.ttf",
            "system/system_ext/etc/hyper_fonts.xml",
            "system/fonts/.hyperfonts_m1_canary",
        )) {
            assertTrue("expected valid target: $valid", HyperFontsCtlContract.isValidTarget(valid))
        }
        for (invalid in listOf(
            "", "system/fonts/", "system/fonts/../fonts/evil.ttf", "system/fonts/sub/a.ttf",
            "system/fonts/..", "system/fonts/.", "system/framework/a.jar", "vendor/fonts/a.ttf",
            "/system/fonts/a.ttf", "system/fonts/a b.ttf", "system/fonts/a;b.ttf",
            "system/fonts/a'b.ttf", "system/fonts/中文.ttf", "data/system/theme/fonts/a.ttf",
        )) {
            assertFalse("expected invalid target: $invalid", HyperFontsCtlContract.isValidTarget(invalid))
        }
    }

    @Test
    fun validatesSha256() {
        assertTrue(HyperFontsCtlContract.isValidSha256(sha))
        assertTrue(HyperFontsCtlContract.isValidSha256(sha.uppercase()))
        assertFalse(HyperFontsCtlContract.isValidSha256(sha.drop(1)))
        assertFalse(HyperFontsCtlContract.isValidSha256(sha + "a"))
        assertFalse(HyperFontsCtlContract.isValidSha256("g" + sha.drop(1)))
        assertFalse(HyperFontsCtlContract.isValidSha256(""))
    }

    @Test
    fun validatesSourcePathsAndBlocksInjection() {
        for (valid in listOf(
            "/data/app/~~abc123/com.hyper.fonts-xyz==/files/fonts/0123456789abcdef.ttf",
            "/data/local/tmp/font.ttf",
            "/sdcard/Download/MyFont-1.0.ttf",
        )) {
            assertTrue("expected valid source: $valid", HyperFontsCtlContract.isValidSourcePath(valid))
        }
        for (invalid in listOf(
            "", "relative/path.ttf", "/data/local/tmp/../secret.ttf", "/data/local/tmp/..",
            "/data/local/tmp/a b.ttf", "/data/local/tmp/a\tb.ttf", "/data/local/tmp/a\nb.ttf",
            "/data/local/tmp/a;rm -rf /", "/data/local/tmp/a' && echo pwned #",
            "/data/local/tmp/a\"b", "/data/local/tmp/a`id`", "/data/local/tmp/a|sh",
            "/data/local/tmp/a&b", "/data/local/tmp/\$(id)", "/data/local/tmp/(a)",
            "/data/local/tmp/a\\b",
        )) {
            assertFalse("expected invalid source: $invalid", HyperFontsCtlContract.isValidSourcePath(invalid))
        }
    }

    @Test
    fun buildsOnlyFixedRestrictedCommands() {
        assertEquals("status", CtlCommandBuilder.status())
        assertEquals("verify", CtlCommandBuilder.verify())
        assertEquals("cancel", CtlCommandBuilder.cancel())
        assertEquals("rollback --to-empty", CtlCommandBuilder.rollbackToEmpty())
        assertEquals("rollback --to-last-verified", CtlCommandBuilder.rollbackToLastVerified())
        assertEquals("commit --id 'single-20261225T120000Z'", CtlCommandBuilder.commit("single-20261225T120000Z"))
        assertEquals(
            "stage-single --target 'system/product/fonts/MiSansVF.ttf' " +
                "--source '/data/app/~~a/com.hyper.fonts-1/files/fonts/0123456789abcdef.ttf' " +
                "--sha256 '$sha' --id 'single-1'",
            CtlCommandBuilder.stageSingle(
                "system/product/fonts/MiSansVF.ttf",
                "/data/app/~~a/com.hyper.fonts-1/files/fonts/0123456789abcdef.ttf",
                sha,
                "single-1",
            ),
        )
    }

    @Test
    fun rebootCommandIsFixedWithoutAnyExternalArguments() {
        assertEquals("svc power reboot", HyperFontsCtlContract.REBOOT_COMMAND)
    }

    @Test
    fun commandBuilderRejectsAnyWhitelistViolation() {
        assertRejected { CtlCommandBuilder.commit("../escape") }
        assertRejected { CtlCommandBuilder.commit("a; rm -rf /") }
        assertRejected {
            CtlCommandBuilder.stageSingle("system/fonts/../evil.ttf", "/data/local/tmp/a.ttf", sha, "single-1")
        }
        assertRejected {
            CtlCommandBuilder.stageSingle("system/product/fonts/a.ttf", "/data/local/tmp/a.ttf; id", sha, "single-1")
        }
        assertRejected {
            CtlCommandBuilder.stageSingle("system/product/fonts/a.ttf", "/data/local/tmp/a.ttf", "bad", "single-1")
        }
        assertRejected {
            CtlCommandBuilder.stageSingle("system/product/fonts/a.ttf", "/data/local/tmp/a.ttf", sha, "-bad")
        }
    }

    @Test
    fun buildsNewWhitelistedCommandsAndRejectsInvalidArguments() {
        assertEquals("preflight", CtlCommandBuilder.preflight())
        assertEquals("record-baseline --mode 'default'", CtlCommandBuilder.recordBaseline())
        assertEquals("record-baseline --mode 'theme_override'", CtlCommandBuilder.recordBaseline("theme_override"))
        assertEquals("record-baseline --mode 'unknown'", CtlCommandBuilder.recordBaseline("unknown"))
        for (invalid in listOf("", "foo", "DEFAULT", "default; id", "default --force")) {
            assertRejected { CtlCommandBuilder.recordBaseline(invalid) }
        }

        val entries = listOf(
            BundleEntry(HyperFontsCtlContract.TARGET_MISANS_VF, "/data/local/tmp/font.ttf", sha),
            BundleEntry(
                HyperFontsCtlContract.TARGET_HYPER_FONTS_XML,
                "/data/local/tmp/hyper_fonts.xml", sha.uppercase(),
            ),
        )
        assertEquals(
            "stage-bundle --id 'bundle-1' --config-fingerprint '$sha' " +
                "--entry 'system/product/fonts/MiSansVF.ttf' '/data/local/tmp/font.ttf' '$sha' " +
                "--entry 'system/system_ext/etc/hyper_fonts.xml' '/data/local/tmp/hyper_fonts.xml' '${sha.uppercase()}'",
            CtlCommandBuilder.stageBundle("bundle-1", entries, sha),
        )
        assertEquals(
            "stage-bundle --id 'bundle-1' " +
                "--entry 'system/product/fonts/MiSansVF.ttf' '/data/local/tmp/font.ttf' '$sha'",
            CtlCommandBuilder.stageBundle("bundle-1", entries.take(1)),
        )
        assertEquals(
            "stage-bundle --id 'bundle-1' " +
                "--entry 'system/product/fonts/MiSansVF.ttf' '/data/local/tmp/font.ttf' '$sha'",
            CtlCommandBuilder.stageBundle("bundle-1", entries.take(1), ""),
        )

        assertRejected { CtlCommandBuilder.stageBundle("../escape", entries.take(1)) }
        assertRejected { CtlCommandBuilder.stageBundle("bundle-1", emptyList()) }
        assertRejected {
            CtlCommandBuilder.stageBundle(
                "bundle-1",
                List(17) { BundleEntry(HyperFontsCtlContract.TARGET_MISANS_VF, "/data/local/tmp/font.ttf", sha) },
            )
        }
        assertRejected {
            CtlCommandBuilder.stageBundle(
                "bundle-1",
                listOf(
                    BundleEntry(HyperFontsCtlContract.TARGET_MISANS_VF, "/data/local/tmp/font.ttf", sha),
                    BundleEntry(HyperFontsCtlContract.TARGET_MISANS_VF, "/data/local/tmp/font2.ttf", sha),
                ),
            )
        }
        assertRejected {
            CtlCommandBuilder.stageBundle(
                "bundle-1",
                listOf(BundleEntry("data/system/theme/fonts/evil.ttf", "/data/local/tmp/font.ttf", sha)),
            )
        }
        assertRejected {
            CtlCommandBuilder.stageBundle(
                "bundle-1",
                listOf(BundleEntry(HyperFontsCtlContract.TARGET_MISANS_VF, "/data/local/tmp/font.ttf; id", sha)),
            )
        }
        assertRejected {
            CtlCommandBuilder.stageBundle(
                "bundle-1",
                listOf(BundleEntry(HyperFontsCtlContract.TARGET_MISANS_VF, "/data/local/tmp/font.ttf", "bad")),
            )
        }
        assertRejected { CtlCommandBuilder.stageBundle("bundle-1", entries.take(1), "not-a-sha256") }
        assertRejected { CtlCommandBuilder.stageBundle("bundle-1", entries.take(1), sha.drop(1)) }

        assertEquals("/data/adb/hyperfonts/baseline_xml/hyper_fonts.xml", HyperFontsCtlContract.BASELINE_XML_HYPER_FONTS)
        assertEquals(
            "/data/adb/hyperfonts/baseline_xml/hyper_font_fallback.xml",
            HyperFontsCtlContract.BASELINE_XML_HYPER_FONT_FALLBACK,
        )
        assertEquals("system/product/fonts/MiSansVF.ttf", HyperFontsCtlContract.TARGET_MISANS_VF)
        assertEquals("system/product/fonts/MiSansKoreanVF.ttf", HyperFontsCtlContract.TARGET_MISANS_KR_VF)
        assertEquals("system/system_ext/etc/hyper_fonts.xml", HyperFontsCtlContract.TARGET_HYPER_FONTS_XML)
        assertEquals("system/system_ext/etc/hyper_font_fallback.xml", HyperFontsCtlContract.TARGET_HYPER_FONT_FALLBACK_XML)
    }

    @Test
    fun parsesFullPreflightReport() {
        val text = """
            theme_override=0
            theme_fonts_dir=0
            theme_webview_target=absent
            misans_overlay_target=/product/fonts/MiSansVF.ttf
            product_misansvf_sha256=$sha
            config_fingerprint=$sha
            baseline_config_fingerprint=$sha
            config_fingerprint_status=match
            baseline_xml_ready=1
            module_disabled=0
        """.trimIndent()
        val report = PreflightParser.parse(text)
        assertFalse(report.themeOverride)
        assertFalse(report.themeFontsDir)
        assertEquals("absent", report.themeWebviewTarget)
        assertEquals("/product/fonts/MiSansVF.ttf", report.misansOverlayTarget)
        assertEquals(sha, report.productMisansVfSha256)
        assertEquals(sha, report.configFingerprint)
        assertEquals(sha, report.baselineConfigFingerprint)
        assertEquals(ConfigFingerprintStatus.MATCH, report.configFingerprintStatus)
        assertTrue(report.baselineXmlReady)
        assertFalse(report.moduleDisabled)
        assertTrue(report.warnings.isEmpty())

        for (status in listOf("changed" to ConfigFingerprintStatus.CHANGED,
            "no_baseline" to ConfigFingerprintStatus.NO_BASELINE,
            "unknown" to ConfigFingerprintStatus.UNKNOWN)) {
            assertEquals(status.second, PreflightParser.parse(
                text.replace("config_fingerprint_status=match", "config_fingerprint_status=${status.first}"),
            ).configFingerprintStatus)
        }
    }

    @Test
    fun preflightParserFailsClosedOnMissingAndMalformedFields() {
        val empty = PreflightParser.parse("")
        assertTrue(empty.themeOverride)
        assertTrue(empty.moduleDisabled)
        assertFalse(empty.baselineXmlReady)
        assertFalse(empty.themeFontsDir)
        assertEquals(ConfigFingerprintStatus.UNKNOWN, empty.configFingerprintStatus)
        assertEquals(10, empty.warnings.size)

        val weird = PreflightParser.parse(
            listOf(
                "theme_override=yes",
                "theme_fonts_dir=2",
                "theme_webview_target=/data/system/theme/fonts/a.ttf",
                "misans_overlay_target=absent",
                "product_misansvf_sha256=unknown",
                "config_fingerprint=broken",
                "baseline_config_fingerprint=absent",
                "config_fingerprint_status=surprise",
                "baseline_xml_ready=maybe",
                "module_disabled=nope",
                "garbage-line",
                "theme_override=1",
            ),
        )
        assertTrue(weird.themeOverride)
        assertTrue(weird.moduleDisabled)
        assertFalse(weird.themeFontsDir)
        assertFalse(weird.baselineXmlReady)
        assertEquals(ConfigFingerprintStatus.UNKNOWN, weird.configFingerprintStatus)
        assertTrue(weird.warnings.any { it.contains("重复的 preflight 键") })
        assertTrue(weird.warnings.any { it.contains("忽略无法解析的 preflight 行") })
        assertTrue(weird.warnings.any { it.contains("config_fingerprint 不是合法") })
        assertTrue(weird.warnings.any { it.contains("未知的 config_fingerprint_status") })
    }

    @Test
    fun snapshotToPreflightCheckInputNeverFailsOpen() {
        val unknown = DeviceModuleSnapshot(
            rootGranted = true,
            ctlAvailable = true,
            ctlExecutable = true,
            status = CtlStatusParser.parse("module_disabled=0"),
            vfsRuleStatus = VfsRuleStatus.VFS_ENABLED,
        )
        assertFalse(unknown.status!!.moduleDisabled)
        assertEquals(
            PreflightCheckInput(
                rootGranted = true, ctlExecutable = true, moduleDisabled = false,
                themeOverrideActive = false, vfsRuleEnabled = true,
                configFingerprintChanged = false, baselineXmlReady = false,
                preflightAvailable = false,
            ),
            unknown.toPreflightCheckInput(),
        )
        // Missing preflight fails closed via preflightAvailable and baselineXmlReady,
        // without falsely reporting a theme override.
        assertFalse(unknown.toPreflightCheckInput().preflightAvailable)
        assertFalse(unknown.toPreflightCheckInput().themeOverrideActive)
        assertFalse(unknown.toPreflightCheckInput().baselineXmlReady)

        val basePreflight = PreflightParser.parse(
            "theme_override=0\ntheme_fonts_dir=0\nconfig_fingerprint_status=match\nbaseline_xml_ready=1\nmodule_disabled=0",
        )
        val healthy = unknown.copy(preflight = basePreflight)
        assertEquals(
            PreflightCheckInput(
                rootGranted = true, ctlExecutable = true, moduleDisabled = false,
                themeOverrideActive = false, vfsRuleEnabled = true,
                configFingerprintChanged = false, baselineXmlReady = true,
                preflightAvailable = true,
            ),
            healthy.toPreflightCheckInput(),
        )

        val changed = healthy.copy(
            preflight = basePreflight.copy(configFingerprintStatus = ConfigFingerprintStatus.CHANGED),
            vfsRuleStatus = VfsRuleStatus.nonVfs("overlay"),
        )
        assertTrue(changed.toPreflightCheckInput().configFingerprintChanged)
        assertFalse(changed.toPreflightCheckInput().vfsRuleEnabled)
        assertFalse(changed.toPreflightCheckInput().mountChannelCompatFallback)

        val compat = healthy.copy(vfsRuleStatus = VfsRuleStatus.overlayDisableUmount())
        assertTrue(compat.toPreflightCheckInput().vfsRuleEnabled)
        assertTrue(compat.toPreflightCheckInput().mountChannelCompatFallback)

        val unknownFingerprint = healthy.copy(
            preflight = basePreflight.copy(configFingerprintStatus = ConfigFingerprintStatus.UNKNOWN),
        )
        assertTrue(unknownFingerprint.toPreflightCheckInput().configFingerprintChanged)
    }

    @Test
    fun parsesFullStatusAndDistinguishesBaselineStates() {
        val text = """
            baseline=current_visible
            active=none
            pending=apply:single-20261225T120000Z
            last_verified=single-20261224T080000Z
            boot_promoted=clear:none
            module_disabled=0
            payload_present=1
            last_error=verify clear: module system tree still present
        """.trimIndent()
        val status = CtlStatusParser.parse(text)
        assertEquals(BaselineKind.CURRENT_VISIBLE, status.baseline)
        assertEquals("none", status.activeReleaseId)
        assertTrue(status.hasPending)
        assertEquals("apply", status.pending.action)
        assertEquals("single-20261225T120000Z", status.pending.releaseId)
        assertEquals("single-20261224T080000Z", status.lastVerifiedReleaseId)
        assertEquals("clear", status.bootPromoted.action)
        assertFalse(status.moduleDisabled)
        assertTrue(status.payloadPresent)
        assertTrue(status.hasError)
        assertEquals("verify clear: module system tree still present", status.lastError)
        assertTrue(status.warnings.isEmpty())

        val factory = CtlStatusParser.parse(
            text.replace("baseline=current_visible", "baseline=factory_baseline"),
        )
        assertEquals(BaselineKind.FACTORY_BASELINE, factory.baseline)
    }

    @Test
    fun parsesMissingAndMalformedStatusFieldsWithoutCrashing() {
        val empty = CtlStatusParser.parse("")
        assertEquals(BaselineKind.ABSENT, empty.baseline)
        assertEquals("none", empty.activeReleaseId)
        assertFalse(empty.hasPending)
        assertFalse(empty.payloadPresent)
        assertEquals("none", empty.lastError)
        assertEquals(8, empty.warnings.size)

        val weird = CtlStatusParser.parse(
            listOf(
                "baseline=surprise",
                "active=",
                "pending=apply",
                "last_verified=rel-ok",
                "boot_promoted=apply:bad id",
                "module_disabled=yes",
                "payload_present=2",
                "last_error=some failure",
                "garbage-line",
                "baseline=unknown",
            ),
        )
        assertEquals(BaselineKind.UNKNOWN, weird.baseline)
        assertEquals("none", weird.pending.action)
        assertEquals("none", weird.bootPromoted.action)
        assertFalse(weird.moduleDisabled)
        assertFalse(weird.payloadPresent)
        assertEquals("some failure", weird.lastError)
        assertTrue(weird.warnings.isNotEmpty())
    }

    @Test
    fun parsesHybridMountVfsRuleAndIsolatesOtherSectionsAndComments() {
        val config = """
            # default_mode = "vfs" (commented out, must be ignored)
            mount_mode = "overlay"

            [rules.other_module]
            default_mode = "vfs"

            [rules.hyperfonts]
            # default_mode = "overlay"
            default_mode = "vfs" # enable VFS for hyperfonts

            [rules.yet_another]
            default_mode = "ext4"
        """.trimIndent()
        val result = HybridMountRuleParser.parse(config)
        assertEquals(VfsRuleKind.VFS_ENABLED, result.kind)
        assertEquals("vfs", result.mode)

        val nonVfs = HybridMountRuleParser.parse(
            """
            [rules.other_module]
            default_mode = "vfs"
            [rules.hyperfonts]
            default_mode = "overlay"
            """.trimIndent(),
        )
        assertEquals(VfsRuleKind.NON_VFS, nonVfs.kind)
        assertEquals("overlay", nonVfs.mode)

        assertEquals(VfsRuleKind.CONFIG_MISSING, HybridMountRuleParser.parse(null).kind)
        assertEquals(VfsRuleKind.CONFIG_MISSING, HybridMountRuleParser.parse("  \n  ").kind)
        assertEquals(VfsRuleKind.RULE_MISSING, HybridMountRuleParser.parse("[rules.other]\ndefault_mode = \"vfs\"").kind)
        assertEquals(VfsRuleKind.UNKNOWN, HybridMountRuleParser.parse("[rules.hyperfonts]\nenable = true").kind)

        val realDeviceConfig = "[rules]\n\n[rules.hyperfonts]\ndefault_mode = \"vfs\""
        val realDeviceResult = HybridMountRuleParser.parse(realDeviceConfig)
        assertEquals(VfsRuleKind.VFS_ENABLED, realDeviceResult.kind)
        assertEquals("vfs", realDeviceResult.mode)
    }

    @Test
    fun vfsRuleStatusFactories() {
        assertEquals(VfsRuleKind.VFS_ENABLED, VfsRuleStatus.VFS_ENABLED.kind)
        assertEquals(VfsRuleKind.NON_VFS, VfsRuleStatus.nonVfs("ext4").kind)
        assertEquals("ext4", VfsRuleStatus.nonVfs("ext4").mode)
        assertEquals(VfsRuleKind.RULE_MISSING, VfsRuleStatus.RULE_MISSING.kind)
        assertEquals(VfsRuleKind.CONFIG_MISSING, VfsRuleStatus.CONFIG_MISSING.kind)
        assertEquals(VfsRuleKind.UNKNOWN, VfsRuleStatus.UNKNOWN.kind)
        assertNotNull(HyperFontsCtlContract.DEFAULT_CTL_PATH)
        assertEquals("/data/adb/modules/hyperfonts/module.prop", HyperFontsCtlContract.DEFAULT_MODULE_PROP_PATH)
        assertEquals("/data/adb/hybrid-mount/config.toml", HyperFontsCtlContract.DEFAULT_CONFIG_PATH)
        assertEquals("/data/adb/hybrid_mount/config.toml", HyperFontsCtlContract.LEGACY_CONFIG_PATH)

        assertTrue(VfsRuleStatus.VFS_ENABLED.isMountChannelReady)
        assertFalse(VfsRuleStatus.VFS_ENABLED.isCompatibilityFallback)
        assertFalse(VfsRuleStatus.VFS_ENABLED.disableUmount)
        assertFalse(VfsRuleStatus(VfsRuleKind.VFS_ENABLED, "vfs", disableUmount = true).isCompatibilityFallback)
        assertTrue(VfsRuleStatus(VfsRuleKind.VFS_ENABLED, "vfs", disableUmount = true).isMountChannelReady)

        val compat = VfsRuleStatus.overlayDisableUmount()
        assertEquals(VfsRuleKind.OVERLAY_DISABLE_UMOUNT, compat.kind)
        assertEquals("overlay", compat.mode)
        assertTrue(compat.disableUmount)
        assertTrue(compat.isMountChannelReady)
        assertTrue(compat.isCompatibilityFallback)
        assertEquals("custom", VfsRuleStatus.overlayDisableUmount("custom").mode)

        for (blocked in listOf(
            VfsRuleStatus.nonVfs("overlay"), VfsRuleStatus.RULE_MISSING,
            VfsRuleStatus.CONFIG_MISSING, VfsRuleStatus.UNKNOWN,
        )) {
            assertFalse("${blocked.kind} 不应视为就绪通道", blocked.isMountChannelReady)
            assertFalse("${blocked.kind} 不是兼容通道", blocked.isCompatibilityFallback)
            assertFalse(blocked.disableUmount)
        }
    }

    @Test
    fun parsesOverlayDisableUmountCompatibilityFallbackWithFailClosedPriority() {
        val vfsWithDisableUmount = HybridMountRuleParser.parse(
            """
            # disable_umount = true
            disable_umount = true # globally disables umount hiding
            default_mode = "overlay"
            [rules.other]
            default_mode = "ext4"
            [rules.hyperfonts]
            default_mode = "vfs" # explicit VFS wins
            """.trimIndent(),
        )
        assertEquals(VfsRuleKind.VFS_ENABLED, vfsWithDisableUmount.kind)
        assertEquals("vfs", vfsWithDisableUmount.mode)
        assertTrue(vfsWithDisableUmount.disableUmount)
        assertTrue(vfsWithDisableUmount.isMountChannelReady)
        assertFalse(vfsWithDisableUmount.isCompatibilityFallback)

        val explicitCompat = HybridMountRuleParser.parse(
            """
            disable_umount = true
            [rules.hyperfonts]
            default_mode = "overlay"
            """.trimIndent(),
        )
        assertEquals(VfsRuleKind.OVERLAY_DISABLE_UMOUNT, explicitCompat.kind)
        assertEquals("overlay", explicitCompat.mode)
        assertTrue(explicitCompat.disableUmount)
        assertTrue(explicitCompat.isMountChannelReady)
        assertTrue(explicitCompat.isCompatibilityFallback)

        val overlayWithoutDisableUmount = HybridMountRuleParser.parse(
            """
            disable_umount = false # not enough for fallback
            [rules.hyperfonts]
            default_mode = 'overlay'
            """.trimIndent(),
        )
        assertEquals(VfsRuleKind.NON_VFS, overlayWithoutDisableUmount.kind)
        assertEquals("overlay", overlayWithoutDisableUmount.mode)
        assertFalse(overlayWithoutDisableUmount.disableUmount)
        assertFalse(overlayWithoutDisableUmount.isMountChannelReady)

        val otherModeWithDisableUmount = HybridMountRuleParser.parse(
            """
            disable_umount = true
            [rules.hyperfonts]
            default_mode = "ext4"
            """.trimIndent(),
        )
        assertEquals(VfsRuleKind.NON_VFS, otherModeWithDisableUmount.kind)
        assertEquals("ext4", otherModeWithDisableUmount.mode)
        assertTrue(otherModeWithDisableUmount.disableUmount)
        assertFalse(otherModeWithDisableUmount.isMountChannelReady)

        val topLevelDefaultModeCompat = HybridMountRuleParser.parse(
            """
            disable_umount = true
            default_mode = "overlay" # legacy top-level mode
            [rules.other_module]
            default_mode = "vfs"
            """.trimIndent(),
        )
        assertEquals(VfsRuleKind.OVERLAY_DISABLE_UMOUNT, topLevelDefaultModeCompat.kind)
        assertTrue(topLevelDefaultModeCompat.isCompatibilityFallback)

        val topLevelMountModeCompat = HybridMountRuleParser.parse(
            "disable_umount = true\nmount_mode = 'overlay'\n[rules.other]\ndefault_mode = \"vfs\"",
        )
        assertEquals(VfsRuleKind.OVERLAY_DISABLE_UMOUNT, topLevelMountModeCompat.kind)
        assertEquals("overlay", topLevelMountModeCompat.mode)

        // Section-local disable_umount or non-boolean values must never authorize the fallback.
        val sectionLocalFlag = HybridMountRuleParser.parse(
            """
            default_mode = "overlay"
            disable_umount = "true"
            [rules.hyperfonts]
            disable_umount = true
            default_mode = "overlay"
            """.trimIndent(),
        )
        assertEquals(VfsRuleKind.NON_VFS, sectionLocalFlag.kind)
        assertFalse(sectionLocalFlag.disableUmount)
        assertFalse(sectionLocalFlag.isMountChannelReady)

        val topLevelOnlyUnknownMode = HybridMountRuleParser.parse(
            "disable_umount = true\ndefault_mode = \"ext4\"\n[rules.other]\ndefault_mode = \"vfs\"",
        )
        assertEquals(VfsRuleKind.RULE_MISSING, topLevelOnlyUnknownMode.kind)
        assertFalse(topLevelOnlyUnknownMode.isMountChannelReady)

        val sectionWithoutMode = HybridMountRuleParser.parse(
            "disable_umount = true\nmount_mode = \"overlay\"\n[rules.hyperfonts]\nenable = true",
        )
        assertEquals(VfsRuleKind.UNKNOWN, sectionWithoutMode.kind)
    }

    @Test
    fun parsesModulePropVersionMetadata() {
        val prop = """
            # HyperFonts module
            id=hyperfonts
            name=HyperFonts
            version=v0.1.0
            versionCode=4
            author=keno80

            description=Systemless font manager
        """.trimIndent()
        assertEquals(ModuleVersionInfo("v0.1.0", 4), ModulePropParser.parse(prop))
        assertEquals(ModuleVersionInfo("v0.2.0", null), ModulePropParser.parse("version=v0.2.0 # comment\nversionCode=abc"))
        assertEquals(ModuleVersionInfo(null, 5), ModulePropParser.parse("versionCode = 5\n# version=ignored"))
        assertNull(ModulePropParser.parse(null))
        assertNull(ModulePropParser.parse("  \n# id=hyperfonts\n"))
        assertNull(ModulePropParser.parse("id=hyperfonts\nversionCode=not-a-number"))
    }

    @Test
    fun parsesHyperOsSystemFontSettingsWithoutGuessing() {
        assertEquals(
            SystemFontSettings(50, 1),
            SystemFontSettingsParser.parse("50", "40", "1"),
        )
        assertEquals(
            SystemFontSettings(40, 2),
            SystemFontSettingsParser.parse("null", "40", "2"),
        )
        assertEquals(
            SystemFontSettings(60, null),
            SystemFontSettingsParser.parse("  ", "60", "null"),
        )
        assertEquals(
            SystemFontSettings(35, null),
            SystemFontSettingsParser.parse("invalid", "35", "unknown"),
        )
        assertEquals(
            SystemFontSettings(null, null),
            SystemFontSettingsParser.parse(null, null, null),
        )
        assertNull(SystemFontSettingsParser.parse("null", "bad", "").weightScale)
    }

    private fun assertRejected(block: () -> String) {
        try {
            val command = block()
            fail("expected IllegalArgumentException, got: $command")
        } catch (_: IllegalArgumentException) {
            // expected: fail closed before building any shell command
        }
    }
}
