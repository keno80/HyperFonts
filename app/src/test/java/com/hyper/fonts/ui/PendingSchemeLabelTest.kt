package com.hyper.fonts.ui

import com.hyper.fonts.ctl.BaselineKind
import com.hyper.fonts.ctl.CtlActionState
import com.hyper.fonts.ctl.CtlStatus
import com.hyper.fonts.ctl.DeviceModuleSnapshot
import com.hyper.fonts.ctl.VfsRuleStatus
import com.hyper.fonts.data.ImportedFontRecord
import com.hyper.fonts.data.SchemeLabelStore
import com.hyper.fonts.sfnt.DeployabilityStatus
import com.hyper.fonts.sfnt.FontContainerType
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PendingSchemeLabelTest {
    private fun sha(seed: String): String = buildString {
        seed.forEach { append(it.code.toString(16).padStart(2, '0')) }
    }.padEnd(64, '0').take(64)

    private fun font(
        id: String,
        sha: String,
        originalDisplayName: String = "$id.ttf",
        familyName: String? = id,
    ) = ImportedFontRecord(
        id = id,
        sha256 = sha,
        fileName = originalDisplayName,
        originalDisplayName = originalDisplayName,
        familyName = familyName,
        chineseFamilyName = null,
        subfamilyName = null,
        containerType = FontContainerType.TTF,
        deployabilityStatus = DeployabilityStatus.READY,
        fileSizeBytes = 1024L,
        importedAtMillis = 0L,
        previewable = true,
        deployable = true,
    )

    private fun snapshot(
        pending: CtlActionState = CtlActionState("apply", "scheme-1"),
        warnings: List<String> = emptyList(),
        rootGranted: Boolean = true,
        pendingFontSha256: String? = null,
    ) = DeviceModuleSnapshot(
        rootGranted = rootGranted,
        ctlAvailable = true,
        ctlExecutable = true,
        status = CtlStatus(
            baseline = BaselineKind.FACTORY_BASELINE,
            activeReleaseId = "none",
            pending = pending,
            lastVerifiedReleaseId = "none",
            bootPromoted = CtlActionState("none", "none"),
            moduleDisabled = false,
            payloadPresent = true,
            lastError = "none",
            warnings = warnings,
        ),
        vfsRuleStatus = VfsRuleStatus.VFS_ENABLED,
        pendingFontSha256 = pendingFontSha256,
    )

    private fun tempStoreFile(): File {
        val dir = File(System.getProperty("java.io.tmpdir"), "hyperfonts-label-test-${System.nanoTime()}")
        assertTrue(dir.mkdirs())
        return File(dir, "hyperfonts/scheme_labels.tsv")
    }

    @Test
    fun schemeLabelStorePersistsSanitizedLabelsAcrossInstances() {
        val file = tempStoreFile()
        val store = SchemeLabelStore(file)
        assertTrue(store.loadAll().isEmpty())

        store.record("../evil", "should be ignored")
        store.record("scheme-1", "蕾拉\n\tm\r\n · wght250")
        store.record("scheme-2", "MiSans VF")
        assertEquals(
            mapOf("scheme-2" to "MiSans VF", "scheme-1" to "蕾拉m · wght250"),
            store.loadAll(),
        )
        assertFalse(File(file.parentFile, file.name + ".tmp").exists())
        assertEquals(store.loadAll(), SchemeLabelStore(file).loadAll())
        file.parentFile?.parentFile?.deleteRecursively()
    }

    @Test
    fun schemeLabelStoreKeepsOnly32MostRecentEntries() {
        val file = tempStoreFile()
        val store = SchemeLabelStore(file)
        repeat(40) { index -> store.record("scheme-$index", "字体$index") }
        val labels = store.loadAll()
        assertEquals(32, labels.size)
        (0..7).forEach { assertNull(labels["scheme-$it"]) }
        (8..39).forEach { assertEquals("字体$it", labels["scheme-$it"]) }

        // Re-recording an existing id moves it to the most recent position.
        val updated = store.record("scheme-8", "字体8-更新")
        assertEquals(32, updated.size)
        assertEquals("字体8-更新", updated["scheme-8"])
        assertEquals("字体8-更新", SchemeLabelStore(file).loadAll()["scheme-8"])
        file.parentFile?.parentFile?.deleteRecursively()
    }

    @Test
    fun resolvesPendingFontByShaFirstIncludingDerivedSuffix() {
        val primary = sha("primary")
        val record = font(
            id = "derived",
            sha = primary.uppercase(),
            originalDisplayName = "蕾拉m-wght250.ttf",
            familyName = "蕾拉m",
        )
        val other = font(id = "other", sha = sha("other"))
        val snap = snapshot(pendingFontSha256 = primary)
        assertEquals(
            "蕾拉m · wght250",
            resolvePendingFontName(snap, listOf(other, record), mapOf("scheme-1" to "旧标签")),
        )
    }

    @Test
    fun fallsBackToReleaseLabelWhenLocalFontDeleted() {
        val snap = snapshot(pendingFontSha256 = sha("deleted"))
        assertEquals(
            "已删除的字体",
            resolvePendingFontName(snap, emptyList(), mapOf("scheme-1" to "已删除的字体")),
        )
        // Manifest unreadable (e.g. after app restart) still uses the persisted label.
        assertEquals(
            "已删除的字体",
            resolvePendingFontName(snapshot(), emptyList(), mapOf("scheme-1" to "已删除的字体")),
        )
    }

    @Test
    fun returnsNullWhenNoMatchOrNotApplicable() {
        val snap = snapshot(pendingFontSha256 = sha("unknown"))
        assertNull(resolvePendingFontName(snap, listOf(font("a", sha("a"))), emptyMap()))
        assertNull(resolvePendingFontName(snap, emptyList(), mapOf("scheme-1" to "  ")))
        assertNull(resolvePendingFontName(snapshot(pendingFontSha256 = "bad"), emptyList(), emptyMap()))
        assertNull(resolvePendingFontName(snapshot(pending = CtlActionState("clear", "scheme-1")), emptyList(), mapOf("scheme-1" to "x")))
        assertNull(resolvePendingFontName(snapshot(pending = CtlActionState("none", "none")), emptyList(), mapOf("none" to "x")))
        assertNull(resolvePendingFontName(snapshot(warnings = listOf("pending 格式异常")), emptyList(), mapOf("scheme-1" to "x")))
        assertNull(resolvePendingFontName(snapshot(rootGranted = false), emptyList(), mapOf("scheme-1" to "x")))
    }

    @Test
    fun pendingSchemeSummaryCoversAllBranches() {
        assertEquals("未获取", pendingSchemeSummary(null, null))
        assertEquals("未获取", pendingSchemeSummary(snapshot(rootGranted = false), "字体A"))
        assertEquals("无法判断", pendingSchemeSummary(snapshot(warnings = listOf("pending 包含非法 release id")), "字体A"))
        assertEquals("恢复系统默认", pendingSchemeSummary(snapshot(pending = CtlActionState("clear", "none")), "字体A"))
        assertEquals("字体A（重启后生效）", pendingSchemeSummary(snapshot(), "字体A"))
        assertEquals("新字体方案", pendingSchemeSummary(snapshot(), null))
        assertEquals("无", pendingSchemeSummary(snapshot(pending = CtlActionState("none", "none")), null))
        assertEquals("无法判断", pendingSchemeSummary(snapshot(pending = CtlActionState("other", "scheme-1")), "字体A"))
    }
}
