package com.hyper.fonts.ui

import com.hyper.fonts.data.ImportedFontRecord
import com.hyper.fonts.sfnt.DeployabilityStatus
import com.hyper.fonts.sfnt.FontContainerType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PostAdjustCleanupTest {
    private fun font(
        id: String,
        sha256: String = shaOf(id),
        originalDisplayName: String = "$id.ttf",
        familyName: String? = id,
    ) = ImportedFontRecord(
        id = id,
        sha256 = sha256,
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

    private fun shaOf(seed: String): String = buildString {
        seed.forEach { append(it.code.toString(16).padStart(2, '0')) }
    }.padEnd(64, '0').take(64)

    private val source = font("source", originalDisplayName = "蕾拉m.ttf", familyName = "蕾拉m")
    private val staticGenerated = font(
        "static",
        originalDisplayName = "MiSans VF-wght250.ttf",
        familyName = "MiSans VF",
    )
    private val calibratedGenerated = font(
        "calibrated",
        originalDisplayName = "蕾拉m-基线+4.3%.ttf",
        familyName = "蕾拉m",
    )

    @Test
    fun failureNeverPromptsEvenWhenGeneratedRecordPresent() {
        assertNull(
            buildPostAdjustDeletePrompt(source, staticGenerated, false, null, null),
        )
    }

    @Test
    fun missingGeneratedRecordNeverPrompts() {
        assertNull(
            buildPostAdjustDeletePrompt(source, null, true, null, null),
        )
    }

    @Test
    fun sameGeneratedIdNeverPrompts() {
        val sameId = source.copy(originalDisplayName = "蕾拉m-基线+4.3%.ttf")
        assertNull(
            buildPostAdjustDeletePrompt(source, sameId, true, shaOf("source"), "release-1"),
        )
    }

    @Test
    fun staticInstantiateSuccessBuildsPromptWithoutDeviceUsageHint() {
        val prompt = buildPostAdjustDeletePrompt(
            source = source,
            generated = staticGenerated,
            success = true,
            currentDeviceFontSha256 = shaOf("device"),
            activeReleaseId = "release-1",
        )

        assertTrue(prompt != null)
        assertEquals(source, prompt!!.source)
        assertEquals(staticGenerated, prompt.generated)
        assertFalse(prompt.sourceIsCurrentDeviceFont)
        val text = prompt.summaryText()
        assertTrue(text.contains(detailTitleOf(staticGenerated)))
        assertTrue(text.contains(detailTitleOf(source)))
        assertTrue(text.contains("不影响已生效或待生效方案"))
        assertFalse(text.contains("当前正在系统中使用"))
        assertFalse(text.contains("不影响系统当前显示"))
    }

    @Test
    fun calibrationSuccessBuildsPromptWithoutDeviceUsageHint() {
        val prompt = buildPostAdjustDeletePrompt(
            source = source,
            generated = calibratedGenerated,
            success = true,
            currentDeviceFontSha256 = null,
            activeReleaseId = null,
        )

        assertTrue(prompt != null)
        assertFalse(prompt!!.sourceIsCurrentDeviceFont)
        val text = prompt.summaryText()
        assertTrue(text.contains(detailTitleOf(calibratedGenerated)))
        assertTrue(text.contains(detailTitleOf(source)))
        assertFalse(text.contains("当前正在系统中使用"))
    }

    @Test
    fun sourceMatchingCurrentDeviceFontAddsUsageHint() {
        val deviceSha = shaOf("source")
        val prompt = buildPostAdjustDeletePrompt(
            source = source,
            generated = calibratedGenerated,
            success = true,
            currentDeviceFontSha256 = deviceSha,
            activeReleaseId = "release-1",
        )

        assertTrue(prompt != null)
        assertTrue(prompt!!.sourceIsCurrentDeviceFont)
        val text = prompt.summaryText()
        assertTrue(text.contains(detailTitleOf(calibratedGenerated)))
        assertTrue(text.contains(detailTitleOf(source)))
        assertTrue(text.contains("当前正在系统中使用"))
        assertTrue(text.contains("不影响系统当前显示"))
    }
}
