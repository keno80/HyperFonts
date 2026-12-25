package com.hyper.fonts.ctl

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
        assertEquals("/data/adb/hybrid-mount/config.toml", HyperFontsCtlContract.DEFAULT_CONFIG_PATH)
        assertEquals("/data/adb/hybrid_mount/config.toml", HyperFontsCtlContract.LEGACY_CONFIG_PATH)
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
