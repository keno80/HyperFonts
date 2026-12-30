package com.hyper.fonts.instancer

import com.hyper.fonts.data.FontLibraryStore
import com.hyper.fonts.sfnt.AxisEntry
import com.hyper.fonts.sfnt.DeployabilityStatus
import com.hyper.fonts.sfnt.FontContainerType
import com.hyper.fonts.sfnt.MetricsRewriter
import com.hyper.fonts.sfnt.SyntheticFontBuilder
import com.hyper.fonts.sfnt.VerticalMetricsRewrite
import com.hyper.fonts.sfnt.VerticalMetricsRewriter
import com.hyper.fonts.sfnt.metricsTtf
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

private class FakeMetricsRewriter(
    private val transform: (ByteArray) -> ByteArray = { it },
) : MetricsRewriter {
    var invocationCount = 0
    var lastShiftEmPercent = 0f

    override fun rewrite(source: File, target: File, shiftEmPercent: Float): VerticalMetricsRewrite {
        invocationCount++
        lastShiftEmPercent = shiftEmPercent
        val rewrite = VerticalMetricsRewriter.rewrite(source, target, shiftEmPercent)
        val original = target.readBytes()
        val replaced = transform(original)
        if (!replaced.contentEquals(original)) target.writeBytes(replaced)
        return rewrite
    }
}

private fun calibratedExpectation(axes: List<AxisEntry> = emptyList()): ByteArray = metricsTtf(
    hheaAscender = 757,
    hheaDescender = -243,
    hheaLineGap = 40,
    typoAscender = 717,
    typoDescender = -283,
    typoLineGap = 30,
    winAscent = 857,
    winDescent = 343,
    axes = axes,
)

class OnDeviceMetricsCalibratorTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var workDir: File
    private lateinit var libraryDir: File
    private lateinit var store: FontLibraryStore

    private fun setUp() {
        workDir = tempFolder.newFolder("work")
        libraryDir = tempFolder.newFolder("library")
        store = FontLibraryStore(libraryDir)
    }

    private fun calibrator(rewriter: MetricsRewriter = VerticalMetricsRewriter): OnDeviceMetricsCalibrator =
        OnDeviceMetricsCalibrator(store, workDir, rewriter)

    private fun sourceFile(bytes: ByteArray, name: String = "MiSans.ttf"): File =
        tempFolder.newFile(name).apply { writeBytes(bytes) }

    private fun assertWorkDirClean() {
        assertEquals(0, workDir.listFiles()?.size ?: 0)
    }

    @Test
    fun calibratesStaticTtfAndImportsWithSuggestedDisplayName() {
        setUp()
        val sourceBytes = metricsTtf(extraTables = mapOf("glyf" to byteArrayOf(1, 2, 3, 4)))
        val source = sourceFile(sourceBytes)

        val result = calibrator().calibrateAndImport(
            MetricsCalibrationRequest(source, "MiSans.ttf", 4.3f),
        )

        assertTrue(result.errorMessage, result.success)
        assertNull(result.errorMessage)
        assertFalse(result.alreadyExisted)
        assertEquals("MiSans-基线+4.3%.ttf", result.suggestedDisplayName)
        assertEquals(43, result.appliedDeltaUpm)
        assertEquals(800, result.beforeMetrics!!.hheaAscender)
        assertEquals(757, result.afterMetrics!!.hheaAscender)
        assertEquals(-243, result.afterMetrics.hheaDescender)
        assertEquals(1000, result.afterMetrics.hheaLineHeight)
        assertEquals(result.afterMetrics, result.parsedOutput!!.faces.single().verticalMetrics)
        assertEquals(DeployabilityStatus.READY, result.record!!.deployabilityStatus)
        assertEquals(FontContainerType.TTF, result.record.containerType)
        assertEquals("MiSans-基线+4.3%.ttf", result.record.originalDisplayName)
        assertTrue(result.warnings.isEmpty())
        assertNotNull(result.record)
        assertTrue(VerticalMetricsRewriter.verifyChecksums(store.fontFileFor(result.record)))
        assertEquals(1, store.listFonts().size)
        assertArrayEquals(sourceBytes, source.readBytes())
        assertWorkDirClean()
    }

    @Test
    fun calibratesThirdPartyTtfWithNonconformantUnrelatedTableChecksum() {
        setUp()
        // Real-world third-party TTFs may carry invalid directory checksums in unrelated tables.
        val sourceBytes = corruptDirectoryChecksum(metricsTtf(), "name")
        assertFalse(VerticalMetricsRewriter.verifyChecksums(sourceBytes))
        assertFalse(VerticalMetricsRewriter.verifyPatchedChecksums(sourceBytes))
        val source = sourceFile(sourceBytes, "ThirdParty.ttf")

        val result = calibrator().calibrateAndImport(
            MetricsCalibrationRequest(source, "ThirdParty.ttf", 4.3f),
        )

        assertTrue(result.errorMessage, result.success)
        assertNull(result.errorMessage)
        assertFalse(result.alreadyExisted)
        assertEquals("ThirdParty-基线+4.3%.ttf", result.suggestedDisplayName)
        assertEquals(43, result.appliedDeltaUpm)
        assertEquals(800, result.beforeMetrics!!.hheaAscender)
        assertEquals(757, result.afterMetrics!!.hheaAscender)
        val output = store.fontFileFor(result.record!!).readBytes()
        assertFalse(VerticalMetricsRewriter.verifyChecksums(output))
        assertTrue(VerticalMetricsRewriter.verifyPatchedChecksums(output))
        assertTrue(VerticalMetricsRewriter.verifyPatchedChecksums(store.fontFileFor(result.record)))
        assertEquals(0xB1B0AFBAu.toLong(), SyntheticFontBuilder.tableChecksum(output, 0, output.size))
        val headOffset = directoryOffset(output, "head")
        assertEquals(
            SyntheticFontBuilder.tableChecksum(output, headOffset, directoryLength(output, "head"), headOffset + 8),
            directoryChecksum(output, "head"),
        )
        for (tag in listOf("hhea", "OS/2")) {
            assertEquals(
                SyntheticFontBuilder.tableChecksum(output, directoryOffset(output, tag), directoryLength(output, tag)),
                directoryChecksum(output, tag),
            )
        }
        assertArrayEquals(sourceBytes, source.readBytes())
        assertWorkDirClean()
    }

    private fun corruptDirectoryChecksum(data: ByteArray, tag: String): ByteArray =
        data.copyOf().also { bytes ->
            val pos = directoryPos(bytes, tag)
            bytes[pos + 4] = (bytes[pos + 4].toInt() xor 0xFF).toByte()
        }

    private fun directoryPos(data: ByteArray, tag: String): Int {
        val numTables = ((data[4].toInt() and 0xFF) shl 8) or (data[5].toInt() and 0xFF)
        for (i in 0 until numTables) {
            val pos = 12 + 16 * i
            if (String(data, pos, 4, Charsets.ISO_8859_1) == tag) return pos
        }
        throw AssertionError("table not found: $tag")
    }

    private fun directoryChecksum(data: ByteArray, tag: String): Long {
        val pos = directoryPos(data, tag)
        return ((data[pos + 4].toLong() and 0xFF) shl 24) or
            ((data[pos + 5].toLong() and 0xFF) shl 16) or
            ((data[pos + 6].toLong() and 0xFF) shl 8) or (data[pos + 7].toLong() and 0xFF)
    }

    private fun directoryOffset(data: ByteArray, tag: String): Int {
        val pos = directoryPos(data, tag)
        return (((data[pos + 8].toLong() and 0xFF) shl 24) or
            ((data[pos + 9].toLong() and 0xFF) shl 16) or
            ((data[pos + 10].toLong() and 0xFF) shl 8) or
            (data[pos + 11].toLong() and 0xFF)).toInt()
    }

    private fun directoryLength(data: ByteArray, tag: String): Int {
        val pos = directoryPos(data, tag)
        return (((data[pos + 12].toLong() and 0xFF) shl 24) or
            ((data[pos + 13].toLong() and 0xFF) shl 16) or
            ((data[pos + 14].toLong() and 0xFF) shl 8) or
            (data[pos + 15].toLong() and 0xFF)).toInt()
    }

    @Test
    fun calibratesVariableTtfPreservingFvarAndDeduplicatesRepeatedImport() {
        setUp()
        val axes = listOf(
            AxisEntry("wght", 100f, 400f, 900f, nameId = 256),
            AxisEntry("wdth", 75f, 100f, 125f, nameId = 257),
        )
        val source = sourceFile(metricsTtf(axes = axes), "MiSans VF.ttf")
        val calibrator = calibrator()
        val request = MetricsCalibrationRequest(source, "MiSans VF.ttf", 2.0f)

        val first = calibrator.calibrateAndImport(request)
        val duplicate = calibrator.calibrateAndImport(request)
        val opposite = calibrator.calibrateAndImport(
            MetricsCalibrationRequest(source, "MiSans VF-基线+2.0%.ttf", -2.0f),
        )

        assertTrue(first.errorMessage, first.success)
        assertTrue(duplicate.errorMessage, duplicate.success)
        assertTrue(opposite.errorMessage, opposite.success)
        assertFalse(first.alreadyExisted)
        assertTrue(duplicate.alreadyExisted)
        assertEquals(first.record!!.id, duplicate.record!!.id)
        assertFalse(opposite.alreadyExisted)
        assertEquals("MiSans VF-基线+2.0%.ttf", first.suggestedDisplayName)
        assertEquals("MiSans VF-基线+2.0%.ttf", duplicate.suggestedDisplayName)
        assertEquals("MiSans VF-基线-2.0%.ttf", opposite.suggestedDisplayName)
        assertEquals(20, first.appliedDeltaUpm)
        assertEquals(-20, opposite.appliedDeltaUpm)
        assertEquals(2, store.listFonts().size)
        for (result in listOf(first, opposite)) {
            val face = result.parsedOutput!!.faces.single()
            assertTrue(face.isVariable)
            assertEquals(axes.size, face.axes.size)
            assertEquals("wght", face.axes[0].tag)
            assertEquals(900f, face.axes[0].maxValue, 0.001f)
            assertEquals(125f, face.axes[1].maxValue, 0.001f)
            assertTrue(VerticalMetricsRewriter.verifyChecksums(store.fontFileFor(result.record!!)))
        }
        assertWorkDirClean()
    }

    @Test
    fun suggestDisplayNameNormalizesExistingSuffixAndSanitizesInput() {
        assertEquals("MiSans-基线-2.0%.ttf", OnDeviceMetricsCalibrator.suggestDisplayName("MiSans-基线+4.3%.ttf", -2.0f))
        assertEquals("MiSans-基线+4.3%.ttf", OnDeviceMetricsCalibrator.suggestDisplayName("MiSans_基线-2.0%.ttf", 4.3f))
        assertEquals("MiSans-基线+1.0%.ttf", OnDeviceMetricsCalibrator.suggestDisplayName("MiSans.ttf", 1.0f))
        assertEquals("MiSans-基线+1.0%.ttf", OnDeviceMetricsCalibrator.suggestDisplayName("MiSans.OTF", 1.0f))
        assertEquals("font-基线+1.0%.ttf", OnDeviceMetricsCalibrator.suggestDisplayName(null, 1.0f))
        val clean = OnDeviceMetricsCalibrator.suggestDisplayName("../../evil;name|`id`.ttf", 1.0f)
        assertFalse(clean.contains('/'))
        assertFalse(clean.contains(';'))
        assertEquals("evilnameid-基线+1.0%.ttf", clean)
    }

    @Test
    fun warnsWhenWinMetricsAreSaturated() {
        setUp()
        val source = sourceFile(metricsTtf(winAscent = 10, winDescent = 65520))
        val result = calibrator().calibrateAndImport(MetricsCalibrationRequest(source, "MiSans.ttf", 4.3f))
        assertTrue(result.errorMessage, result.success)
        assertEquals(0, result.afterMetrics!!.os2WinAscent)
        assertEquals(65535, result.afterMetrics.os2WinDescent)
        assertTrue(result.warnings.any { it.contains("usWinAscent") && it.contains("饱和裁剪") })
        assertTrue(result.warnings.any { it.contains("usWinDescent") && it.contains("饱和裁剪") })
        assertWorkDirClean()
    }

    @Test
    fun rejectsInvalidSourcesAndOutOfRangeShiftWithoutImporting() {
        setUp()
        val calibrator = calibrator()
        val missing = File(tempFolder.root, "missing.ttf")
        val missingResult = calibrator.calibrateAndImport(MetricsCalibrationRequest(missing, "missing.ttf", 4.3f))
        assertFalse(missingResult.success)
        assertTrue(missingResult.errorMessage!!.contains("不存在或为空"))

        val otf = sourceFile(metricsTtf(sfntVersionHex = "4f54544f"), "font.otf")
        val otfResult = calibrator.calibrateAndImport(MetricsCalibrationRequest(otf, "font.otf", 4.3f))
        assertFalse(otfResult.success)
        assertTrue(otfResult.errorMessage!!.contains("TrueType"))

        val ttc = sourceFile(SyntheticFontBuilder.buildTtc(metricsTtf(), metricsTtf()), "font.ttc")
        val ttcResult = calibrator.calibrateAndImport(MetricsCalibrationRequest(ttc, "font.ttc", 4.3f))
        assertFalse(ttcResult.success)
        assertTrue(ttcResult.errorMessage!!.contains("TrueType"))

        val valid = sourceFile(metricsTtf())
        for (shift in listOf(0f, 20f, -20f, Float.NaN)) {
            val bad = calibrator.calibrateAndImport(MetricsCalibrationRequest(valid, "MiSans.ttf", shift))
            assertFalse(bad.success)
            assertTrue(bad.errorMessage!!.contains("校准失败"))
        }
        val zeroDelta = calibrator.calibrateAndImport(MetricsCalibrationRequest(valid, "MiSans.ttf", 0.001f))
        assertFalse(zeroDelta.success)
        assertTrue(zeroDelta.errorMessage!!.contains("0 UPM"))

        assertTrue(store.listFonts().isEmpty())
        assertWorkDirClean()
    }

    @Test
    fun rejectsBadChecksumsInvalidCmapLostSampleCoverageMutatedFvarAndWrongMetrics() {
        setUp()
        val axes = listOf(AxisEntry("wght", 100f, 400f, 900f, nameId = 256))
        val source = sourceFile(metricsTtf(axes = axes), "MiSans VF.ttf")

        val badChecksum = calibrator(FakeMetricsRewriter { bytes ->
            bytes.copyOf().also { it[it.lastIndex] = (it[it.lastIndex].toInt() xor 0xFF).toByte() }
        }).calibrateAndImport(MetricsCalibrationRequest(source, "MiSans VF.ttf", 4.3f))
        assertFalse(badChecksum.success)
        assertTrue(badChecksum.errorMessage!!.contains("校验和"))

        val noCmap = calibrator(FakeMetricsRewriter {
            SyntheticFontBuilder.buildSingle(omitCmap = true, extraTables = mapOf(
                "head" to SyntheticFontBuilder.headTable(1000),
                "hhea" to SyntheticFontBuilder.hheaTable(757, -243, 40),
            ))
        }).calibrateAndImport(MetricsCalibrationRequest(source, "MiSans VF.ttf", 4.3f))
        assertFalse(noCmap.success)
        assertTrue(noCmap.errorMessage!!.contains("无效"))

        val lostSample = calibrator(FakeMetricsRewriter {
            metricsTtf(
                hheaAscender = 757,
                hheaDescender = -243,
                typoAscender = 717,
                typoDescender = -283,
                winAscent = 857,
                winDescent = 343,
                axes = axes,
                cmapSubtables = listOf(3 to SyntheticFontBuilder.cmapFormat4(listOf(0x0021 to 0x007E))),
            )
        }).calibrateAndImport(MetricsCalibrationRequest(source, "MiSans VF.ttf", 4.3f))
        assertFalse(lostSample.success)
        assertTrue(lostSample.errorMessage!!.contains("cmap 覆盖减少"))

        val mutatedFvar = calibrator(FakeMetricsRewriter {
            calibratedExpectation(axes = listOf(AxisEntry("wght", 100f, 400f, 800f, nameId = 256)))
        }).calibrateAndImport(MetricsCalibrationRequest(source, "MiSans VF.ttf", 4.3f))
        assertFalse(mutatedFvar.success)
        assertTrue(mutatedFvar.errorMessage!!.contains("fvar"))

        val passthrough = FakeMetricsRewriter()
        val wrongMetrics = object : MetricsRewriter by passthrough {
            // Leaves the source metrics untouched while reporting a successful rewrite.
            override fun rewrite(source: File, target: File, shiftEmPercent: Float): VerticalMetricsRewrite {
                val rewrite = passthrough.rewrite(source, target, shiftEmPercent)
                source.copyTo(target, overwrite = true)
                return rewrite
            }
        }
        val wrongResult = OnDeviceMetricsCalibrator(store, workDir, wrongMetrics)
            .calibrateAndImport(MetricsCalibrationRequest(source, "MiSans VF.ttf", 4.3f))
        assertFalse(wrongResult.success)
        assertTrue(wrongResult.errorMessage!!.contains("hhea"))

        assertTrue(store.listFonts().isEmpty())
        assertWorkDirClean()
    }
}
