package com.hyper.fonts.instancer

import com.hyper.fonts.data.FontLibraryStore
import com.hyper.fonts.sfnt.AxisEntry
import com.hyper.fonts.sfnt.DeployabilityStatus
import com.hyper.fonts.sfnt.FontContainerType
import com.hyper.fonts.sfnt.NameEntry
import com.hyper.fonts.sfnt.SyntheticFontBuilder
import com.hyper.fonts.sfnt.VariableAxis
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

private fun testAxis(
    tag: String,
    min: Float,
    default: Float,
    max: Float,
): VariableAxis = VariableAxis(tag, min, default, max, flags = 0, axisNameId = 0, displayName = null)

private fun variableTtf(): ByteArray = SyntheticFontBuilder.buildSingle(
    axes = listOf(AxisEntry("wght", 100f, 400f, 700f, nameId = 256)),
)

private fun staticTtf(): ByteArray = SyntheticFontBuilder.buildSingle()

class StaticInstanceNamingTest {
    @Test
    fun pinsSingleWghtAxisAndAlwaysAppendsWghtLabel() {
        val axes = listOf(testAxis("wght", 100f, 400f, 700f))
        val pinned = StaticInstanceNaming.resolvePinnedCoordinates(axes, mapOf("wght" to 450f)).getOrThrow()
        assertEquals(mapOf("wght" to 450f), pinned)

        val name = StaticInstanceNaming.suggestDisplayName(
            originalDisplayName = "MiSans VF.ttf",
            axes = axes,
            pinnedCoordinates = pinned,
            faceIndex = 0,
            faceCount = 1,
            outputContainer = FontContainerType.TTF,
        )
        assertEquals("MiSans VF-wght450.ttf", name)
    }

    @Test
    fun pinsMultipleAxesAndAppendsOnlyDeviatedNonWghtLabels() {
        val axes = listOf(
            testAxis("wght", 100f, 400f, 700f),
            testAxis("wdth", 50f, 100f, 150f),
            testAxis("opsz", 8f, 14f, 36f),
        )
        val pinned = StaticInstanceNaming.resolvePinnedCoordinates(
            axes,
            mapOf("wght" to 500f, "opsz" to 24f, "wdth" to 100.0005f),
        ).getOrThrow()
        assertEquals(listOf("wght", "wdth", "opsz"), pinned.keys.toList())
        assertEquals(500f, pinned["wght"])
        assertEquals(100.0005f, pinned["wdth"])
        assertEquals(24f, pinned["opsz"])

        val name = StaticInstanceNaming.suggestDisplayName(
            originalDisplayName = "MiSans VF.ttf",
            axes = axes,
            pinnedCoordinates = pinned,
            faceIndex = 0,
            faceCount = 1,
            outputContainer = FontContainerType.TTF,
        )
        assertEquals("MiSans VF-wght500-opsz24.ttf", name)

        val deviated = StaticInstanceNaming.suggestDisplayName(
            originalDisplayName = "MiSans VF",
            axes = axes,
            pinnedCoordinates = pinned + ("wdth" to 100.002f),
            faceIndex = 0,
            faceCount = 1,
            outputContainer = FontContainerType.TTF,
        )
        assertEquals("MiSans VF-wght500-wdth100.0-opsz24.ttf", deviated)
    }

    @Test
    fun appendsAllAxesInFvarOrderWhenWghtAxisIsAbsent() {
        val axes = listOf(
            testAxis("wdth", 50f, 100f, 150f),
            testAxis("opsz", 8f, 14f, 36f),
        )
        val pinned = StaticInstanceNaming.resolvePinnedCoordinates(axes, emptyMap()).getOrThrow()
        assertEquals(listOf("wdth", "opsz"), pinned.keys.toList())
        assertEquals(100f, pinned["wdth"])
        assertEquals(14f, pinned["opsz"])

        val name = StaticInstanceNaming.suggestDisplayName(
            originalDisplayName = "Display.otf",
            axes = axes,
            pinnedCoordinates = pinned,
            faceIndex = 0,
            faceCount = 1,
            outputContainer = FontContainerType.OTF,
        )
        assertEquals("Display-wdth100-opsz14.otf", name)
    }

    @Test
    fun appendsFaceIndexForMultiFaceTtcAndUsesContainerExtension() {
        val axes = listOf(testAxis("wght", 100f, 400f, 700f))
        val pinned = mapOf("wght" to 450f)
        assertEquals(
            "MiSans VF-f2-wght450.ttc",
            StaticInstanceNaming.suggestDisplayName(
                "MiSans VF.ttc", axes, pinned, 2, 3, FontContainerType.TTC,
            ),
        )
        assertEquals(
            "MiSans VF-f2-wght450.otf",
            StaticInstanceNaming.suggestDisplayName(
                "MiSans VF.ttc", axes, pinned, 2, 3, FontContainerType.OTF,
            ),
        )
        assertEquals(
            "MiSans VF-wght450.ttf",
            StaticInstanceNaming.suggestDisplayName(
                "MiSans VF.ttc", axes, pinned, 2, 1, FontContainerType.TTF,
            ),
        )
    }

    @Test
    fun sanitizesUnsafeDisplayNames() {
        val axes = listOf(testAxis("wght", 100f, 400f, 700f))
        val pinned = mapOf("wght" to 400f)
        val clean = StaticInstanceNaming.suggestDisplayName(
            "../../evil;name|`whoami`.TTF",
            axes, pinned, 0, 1, FontContainerType.TTF,
        )
        assertFalse(clean.contains('/'))
        assertFalse(clean.contains('\\'))
        assertFalse(clean.contains(';'))
        assertFalse(clean.contains('`'))
        assertEquals("evilnamewhoami-wght400.ttf", clean)

        assertEquals(
            "font-wght400.ttf",
            StaticInstanceNaming.suggestDisplayName(null, axes, pinned, 0, 1, FontContainerType.TTF),
        )
        assertEquals(
            "font-wght400.ttf",
            StaticInstanceNaming.suggestDisplayName(" ;|& ", axes, pinned, 0, 1, FontContainerType.TTF),
        )
    }

    @Test
    fun formatsPinnedAxesSummaryInCoordinateOrder() {
        assertEquals("", StaticInstanceNaming.formatPinnedAxesSummary(emptyMap()))
        assertEquals(
            "wght = 450",
            StaticInstanceNaming.formatPinnedAxesSummary(mapOf("wght" to 450f)),
        )
        val axes = listOf(
            testAxis("wght", 100f, 400f, 700f),
            testAxis("wdth", 50f, 100f, 150f),
            testAxis("opsz", 8f, 14f, 36f),
        )
        val pinned = StaticInstanceNaming.resolvePinnedCoordinates(
            axes,
            mapOf("wght" to 450.5f, "opsz" to 24f),
        ).getOrThrow()
        assertEquals(
            "wght = 450.5 · wdth = 100 · opsz = 24",
            StaticInstanceNaming.formatPinnedAxesSummary(pinned),
        )
    }

    @Test
    fun rejectsEmptyAxesOutOfRangeNaNAndUnknownTags() {
        val axes = listOf(testAxis("wght", 100f, 400f, 700f))
        assertTrue(StaticInstanceNaming.resolvePinnedCoordinates(emptyList(), emptyMap()).isFailure)
        assertTrue(StaticInstanceNaming.resolvePinnedCoordinates(axes, mapOf("wght" to 700.001f)).isFailure)
        assertTrue(StaticInstanceNaming.resolvePinnedCoordinates(axes, mapOf("wght" to 99.9f)).isFailure)
        assertTrue(StaticInstanceNaming.resolvePinnedCoordinates(axes, mapOf("wght" to Float.NaN)).isFailure)
        assertTrue(StaticInstanceNaming.resolvePinnedCoordinates(axes, mapOf("wght" to Float.POSITIVE_INFINITY)).isFailure)
        assertTrue(StaticInstanceNaming.resolvePinnedCoordinates(axes, mapOf("xxxx" to 400f)).isFailure)
        assertEquals(
            mapOf("wght" to 400f, "wdth" to 100f),
            StaticInstanceNaming.resolvePinnedCoordinates(
                listOf(testAxis("wght", 100f, 400f, 700f), testAxis("wdth", 50f, 100f, 150f)),
                emptyMap(),
            ).getOrThrow(),
        )
    }
}

private class FakeInstancerBackend : FontInstancerBackend {
    var invocationCount: Int = 0
    var lastInputFile: File? = null
    var lastOutputFile: File? = null
    var lastFaceIndex: Int = -1
    var lastCoordinates: Map<String, Float> = emptyMap()
    var forcedOutcome: NativeInstantiateOutcome? = null
    var outputBytes: ByteArray? = null

    override fun instantiate(
        inputFile: File,
        outputFile: File,
        faceIndex: Int,
        axisCoordinates: Map<String, Float>,
    ): NativeInstantiateOutcome {
        invocationCount++
        lastInputFile = inputFile
        lastOutputFile = outputFile
        lastFaceIndex = faceIndex
        lastCoordinates = axisCoordinates
        forcedOutcome?.let { return it }
        outputBytes?.let { outputFile.writeBytes(it) }
        return NativeInstantiateOutcome(true)
    }

    override fun engineInfo(): String = "Fake HarfBuzz"
}

class OnDeviceFontInstancerTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var source: File
    private lateinit var workDir: File
    private lateinit var libraryDir: File
    private lateinit var store: FontLibraryStore
    private lateinit var backend: FakeInstancerBackend
    private lateinit var instancer: OnDeviceFontInstancer

    private fun setUpWith(vararg sourceBytes: ByteArray) {
        source = tempFolder.newFile("MiSans VF.ttf").apply { writeBytes(sourceBytes.first()) }
        workDir = tempFolder.newFolder("work")
        libraryDir = tempFolder.newFolder("library")
        store = FontLibraryStore(libraryDir)
        backend = FakeInstancerBackend()
        instancer = OnDeviceFontInstancer(backend, store, workDir)
    }

    private fun request(
        axes: Map<String, Float> = mapOf("wght" to 450f),
        faceIndex: Int = 0,
        displayName: String = "MiSans VF.ttf",
        file: File = source,
    ): StaticInstanceRequest = StaticInstanceRequest(file, displayName, faceIndex, axes)

    private fun assertWorkDirClean() {
        assertEquals(0, workDir.listFiles()?.size ?: 0)
    }

    @Test
    fun staticifiesVariableTtfPassesValidationAndImportsToLibrary() {
        setUpWith(variableTtf())
        backend.outputBytes = staticTtf()

        val result = instancer.instantiateAndImport(request())

        assertTrue(result.errorMessage, result.success)
        assertNull(result.errorMessage)
        assertFalse(result.alreadyExisted)
        assertEquals(mapOf("wght" to 450f), result.pinnedCoordinates)
        assertEquals("MiSans VF-wght450.ttf", result.suggestedDisplayName)
        assertTrue(result.warnings.isEmpty())
        val record = result.record!!
        assertTrue(record.deployable)
        assertEquals(DeployabilityStatus.READY, record.deployabilityStatus)
        assertEquals(FontContainerType.TTF, record.containerType)
        assertEquals("MiSans VF-wght450.ttf", record.originalDisplayName)
        assertEquals(1, store.listFonts().size)
        assertNotNull(result.parsedOutput)
        assertFalse(result.parsedOutput!!.faces.single().tableTags.contains("fvar"))
        assertEquals(1, backend.invocationCount)
        assertEquals(source.canonicalPath, backend.lastInputFile!!.canonicalPath)
        assertEquals(0, backend.lastFaceIndex)
        assertEquals(mapOf("wght" to 450f), backend.lastCoordinates)
        assertWorkDirClean()
    }

    @Test
    fun deduplicatesRepeatedStaticInstancesBySha256() {
        setUpWith(variableTtf())
        backend.outputBytes = staticTtf()

        val first = instancer.instantiateAndImport(request())
        val second = instancer.instantiateAndImport(request())

        assertTrue(first.success)
        assertTrue(second.success)
        assertFalse(first.alreadyExisted)
        assertTrue(second.alreadyExisted)
        assertEquals(first.record!!.id, second.record!!.id)
        assertNotNull(second.parsedOutput)
        assertEquals(1, store.listFonts().size)
        assertWorkDirClean()
    }

    @Test
    fun staticifiesNonZeroFaceOfMultiFaceTtcAndNamesWithFaceIndex() {
        val staticFace = SyntheticFontBuilder.buildSingle(
            names = listOf(NameEntry(3, 1, 0x0409, 1, "Static Face")),
        )
        val variableFace = SyntheticFontBuilder.buildSingle(
            names = listOf(NameEntry(3, 1, 0x0409, 1, "MiSans VF")),
            axes = listOf(AxisEntry("wght", 100f, 400f, 700f, nameId = 256)),
        )
        setUpWith(SyntheticFontBuilder.buildTtc(staticFace, variableFace, staticFace))
        backend.outputBytes = staticTtf()

        val result = instancer.instantiateAndImport(request(faceIndex = 1))

        assertTrue(result.errorMessage, result.success)
        assertEquals(1, backend.lastFaceIndex)
        assertEquals("MiSans VF-f1-wght450.ttf", result.suggestedDisplayName)
        assertEquals(1, result.parsedOutput!!.faces.size)
        assertEquals(FontContainerType.TTF, result.parsedOutput.containerType)
        assertTrue(result.record!!.deployable)
        assertWorkDirClean()
    }

    @Test
    fun rejectsStaticSourceInvalidFaceIndexAndBadAxesWithoutCallingBackend() {
        setUpWith(variableTtf())
        backend.outputBytes = staticTtf()

        val staticSource = tempFolder.newFile("Static.ttf").apply { writeBytes(staticTtf()) }
        val staticResult = instancer.instantiateAndImport(request(file = staticSource))
        assertFalse(staticResult.success)
        assertTrue(staticResult.errorMessage!!.contains("不是可变字体"))

        val badIndex = instancer.instantiateAndImport(request(faceIndex = 3))
        assertFalse(badIndex.success)
        assertTrue(badIndex.errorMessage!!.contains("索引"))

        val outOfRange = instancer.instantiateAndImport(request(axes = mapOf("wght" to 800f)))
        assertFalse(outOfRange.success)
        assertTrue(outOfRange.errorMessage!!.contains("超出范围"))

        val unknownAxis = instancer.instantiateAndImport(request(axes = mapOf("xxxx" to 400f)))
        assertFalse(unknownAxis.success)
        assertTrue(unknownAxis.errorMessage!!.contains("不存在"))

        val nanAxis = instancer.instantiateAndImport(request(axes = mapOf("wght" to Float.NaN)))
        assertFalse(nanAxis.success)
        assertTrue(nanAxis.errorMessage!!.contains("有限数值"))

        val missing = tempFolder.newFile("Empty.ttf")
        val missingResult = instancer.instantiateAndImport(request(file = missing))
        assertFalse(missingResult.success)
        assertTrue(missingResult.errorMessage!!.contains("不存在或为空"))

        assertEquals(0, backend.invocationCount)
        assertTrue(store.listFonts().isEmpty())
        assertWorkDirClean()
    }

    @Test
    fun rejectsBackendFailureAndMissingOutputAndCleansTempDir() {
        setUpWith(variableTtf())
        backend.forcedOutcome = NativeInstantiateOutcome(false, "Native 静态化失败")
        val failed = instancer.instantiateAndImport(request())
        assertFalse(failed.success)
        assertTrue(failed.errorMessage!!.contains("Native 静态化失败"))
        assertNull(failed.record)
        assertWorkDirClean()
        assertTrue(store.listFonts().isEmpty())

        backend.forcedOutcome = NativeInstantiateOutcome(true)
        val missingOutput = instancer.instantiateAndImport(request())
        assertFalse(missingOutput.success)
        assertTrue(missingOutput.errorMessage!!.contains("未写出有效字体文件"))
        assertNull(missingOutput.record)
        assertEquals(2, backend.invocationCount)
        assertWorkDirClean()
        assertTrue(store.listFonts().isEmpty())
    }

    @Test
    fun rejectsPseudoStaticOutputContainingVariableTables() {
        setUpWith(variableTtf())
        backend.outputBytes = variableTtf()
        val withFvar = instancer.instantiateAndImport(request())
        assertFalse(withFvar.success)
        assertTrue(withFvar.errorMessage!!.contains("可变"))
        assertNull(withFvar.record)

        backend.outputBytes = SyntheticFontBuilder.buildSingle(extraTables = mapOf("gvar" to ByteArray(8)))
        val withGvar = instancer.instantiateAndImport(request())
        assertFalse(withGvar.success)
        assertTrue(withGvar.errorMessage!!.contains("gvar"))
        assertNull(withGvar.record)

        backend.outputBytes = SyntheticFontBuilder.buildSingle(extraTables = mapOf("HVAR" to ByteArray(8)))
        val withHvar = instancer.instantiateAndImport(request())
        assertFalse(withHvar.success)
        assertTrue(withHvar.errorMessage!!.contains("HVAR"))
        assertNull(withHvar.record)

        assertTrue(store.listFonts().isEmpty())
        assertWorkDirClean()
    }

    @Test
    fun rejectsCorruptedBytesAndMissingOrLostCmapCoverage() {
        setUpWith(variableTtf())
        backend.outputBytes = "not a font at all".toByteArray()
        val corrupted = instancer.instantiateAndImport(request())
        assertFalse(corrupted.success)
        assertTrue(corrupted.errorMessage!!.contains("解析失败"))

        backend.outputBytes = SyntheticFontBuilder.buildSingle(omitCmap = true)
        val noCmap = instancer.instantiateAndImport(request())
        assertFalse(noCmap.success)
        assertTrue(noCmap.errorMessage!!.contains("无效"))

        backend.outputBytes = SyntheticFontBuilder.buildSingle(
            cmapSubtables = listOf(3 to SyntheticFontBuilder.cmapFormat4(listOf(0x0021 to 0x0021))),
        )
        val lostSample = instancer.instantiateAndImport(request())
        assertFalse(lostSample.success)
        assertTrue(lostSample.errorMessage!!.contains("混排样例"))

        assertTrue(store.listFonts().isEmpty())
        assertWorkDirClean()
    }

    @Test
    fun warnsWhenSampleCoveragePartiallyDecreases() {
        setUpWith(variableTtf())
        backend.outputBytes = SyntheticFontBuilder.buildSingle(
            cmapSubtables = listOf(3 to SyntheticFontBuilder.cmapFormat4(listOf(0x0021 to 0x007E))),
        )

        val result = instancer.instantiateAndImport(request())

        assertTrue(result.errorMessage, result.success)
        assertNotNull(result.record)
        assertTrue(result.warnings.any { it.contains("混排样例覆盖由") })
        assertWorkDirClean()
    }

    @Test
    fun importsStaticOtfAsPreviewOnlyWithWarning() {
        setUpWith(variableTtf())
        backend.outputBytes = SyntheticFontBuilder.buildSingle(sfntVersionHex = "4f54544f")

        val result = instancer.instantiateAndImport(request())

        assertTrue(result.errorMessage, result.success)
        assertNotNull(result.record)
        assertEquals(DeployabilityStatus.PREVIEW_ONLY, result.record!!.deployabilityStatus)
        assertTrue(result.record.previewable)
        assertFalse(result.record.deployable)
        assertEquals(FontContainerType.OTF, result.parsedOutput!!.containerType)
        assertTrue(result.suggestedDisplayName!!.endsWith("-wght450.otf"))
        assertTrue(result.warnings.any { it.contains("仅支持预览") && it.contains("/product/fonts/MiSansVF.ttf") })
        assertWorkDirClean()
    }
}
