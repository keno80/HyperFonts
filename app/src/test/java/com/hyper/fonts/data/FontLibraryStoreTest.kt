package com.hyper.fonts.data

import com.hyper.fonts.sfnt.DeployabilityStatus
import com.hyper.fonts.sfnt.FontContainerType
import com.hyper.fonts.sfnt.SyntheticFontBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FontLibraryStoreTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun importsTtfAndStoresFileWithIndex() {
        val base = tempFolder.newFolder("library")
        val store = FontLibraryStore(base)
        val source = tempFolder.newFile("MyFont.ttf").apply {
            writeBytes(SyntheticFontBuilder.buildSingle())
        }

        val result = store.importFile(source, "MyFont.ttf")
        assertTrue(result.success)
        assertNull(result.errorMessage)
        assertFalse(result.alreadyExisted)
        val record = result.record!!
        assertEquals(record.sha256, record.id)
        assertEquals("MyFont.ttf", record.originalDisplayName)
        assertEquals("Synthetic Sans", record.familyName)
        assertEquals("合成黑体", record.chineseFamilyName)
        assertEquals(FontContainerType.TTF, record.containerType)
        assertEquals(DeployabilityStatus.READY, record.deployabilityStatus)
        assertTrue(record.deployable)
        assertNotNull(result.parsed)

        val stored = store.fontFileFor(record)
        assertTrue(stored.isFile)
        assertEquals("${record.sha256.take(16)}.ttf", stored.name)
        assertEquals(1, store.listFonts().size)
        assertEquals(record.sha256, store.inspectFont(record).sha256)
        assertTrue(File(base, "fonts/index.tsv").isFile)
    }

    @Test
    fun deduplicatesBySha256() {
        val base = tempFolder.newFolder("dedup")
        val store = FontLibraryStore(base)
        val bytes = SyntheticFontBuilder.buildSingle()
        val first = tempFolder.newFile("first.ttf").apply { writeBytes(bytes) }
        val second = tempFolder.newFile("second.ttf").apply { writeBytes(bytes) }

        val r1 = store.importFile(first, "First.ttf")
        val r2 = store.importFile(second, "Second.ttf")
        assertTrue(r1.success)
        assertTrue(r2.success)
        assertTrue(r2.alreadyExisted)
        assertEquals(r1.record!!.id, r2.record!!.id)
        assertEquals(1, store.listFonts().size)
        val files = File(base, "fonts").listFiles { f -> f.isFile && f.name.endsWith(".ttf") }
        assertEquals(1, files?.size ?: 0)
    }

    @Test
    fun rejectsInvalidMagicWithoutLeavingResidue() {
        val base = tempFolder.newFolder("invalid")
        val store = FontLibraryStore(base)
        val bad = tempFolder.newFile("bad.ttf").apply { writeBytes("not a font at all".toByteArray()) }

        val result = store.importFile(bad, "bad.ttf")
        assertFalse(result.success)
        assertTrue(result.errorMessage!!.contains("SFNT"))
        assertNull(result.record)
        assertTrue(store.listFonts().isEmpty())
        assertNoTempOrFontFiles(base)
    }

    @Test
    fun rejectsBrokenSfntAndCleansTemporaryFiles() {
        val base = tempFolder.newFolder("broken")
        val store = FontLibraryStore(base)
        val valid = SyntheticFontBuilder.buildSingle()
        val broken = tempFolder.newFile("broken.ttf").apply {
            writeBytes(valid.copyOfRange(0, 24))
        }

        val result = store.importFile(broken, "broken.ttf")
        assertFalse(result.success)
        assertNull(result.record)
        assertTrue(store.listFonts().isEmpty())
        assertNoTempOrFontFiles(base)
    }

    @Test
    fun reloadsIndexOnNewStoreInstanceInImportOrder() {
        val base = tempFolder.newFolder("reload")

        val firstBytes = SyntheticFontBuilder.buildSingle(
            names = listOf(
                com.hyper.fonts.sfnt.NameEntry(3, 1, 0x0409, 1, "First Family"),
                com.hyper.fonts.sfnt.NameEntry(3, 1, 0x0409, 2, "Regular"),
            ),
        )
        val secondBytes = SyntheticFontBuilder.buildSingle(
            names = listOf(
                com.hyper.fonts.sfnt.NameEntry(3, 1, 0x0409, 1, "Second Family"),
                com.hyper.fonts.sfnt.NameEntry(3, 1, 0x0409, 2, "Regular"),
            ),
        )
        val first = tempFolder.newFile("a.ttf").apply { writeBytes(firstBytes) }
        val second = tempFolder.newFile("b.ttf").apply { writeBytes(secondBytes) }
        val store = FontLibraryStore(base)
        assertTrue(store.importFile(first, "a.ttf").success)
        Thread.sleep(5)
        assertTrue(store.importFile(second, "b.ttf").success)

        val reloaded = FontLibraryStore(base)
        val records = reloaded.listFonts()
        assertEquals(2, records.size)
        assertEquals("Second Family", records[0].familyName)
        assertEquals("First Family", records[1].familyName)
        assertTrue(records[0].importedAtMillis >= records[1].importedAtMillis)
    }

    @Test
    fun deleteFontRemovesFileAndIndexEntry() {
        val base = tempFolder.newFolder("delete")
        val store = FontLibraryStore(base)
        val source = tempFolder.newFile("font.ttf").apply { writeBytes(SyntheticFontBuilder.buildSingle()) }
        val record = store.importFile(source, "font.ttf").record!!
        val stored = store.fontFileFor(record)
        assertTrue(stored.isFile)

        assertTrue(store.deleteFont(record.id))
        assertFalse(stored.exists())
        assertTrue(store.listFonts().isEmpty())
        assertFalse(store.deleteFont(record.id))
    }

    @Test
    fun listFontsIgnoresRecordsWhosePhysicalFileIsMissing() {
        val base = tempFolder.newFolder("missing")
        val store = FontLibraryStore(base)
        val source = tempFolder.newFile("font.ttf").apply { writeBytes(SyntheticFontBuilder.buildSingle()) }
        val record = store.importFile(source, "font.ttf").record!!
        assertTrue(store.fontFileFor(record).delete())
        assertTrue(store.listFonts().isEmpty())
    }

    @Test
    fun importsPreviewOnlyOtfAndTtc() {
        val base = tempFolder.newFolder("preview")
        val store = FontLibraryStore(base)
        val otf = tempFolder.newFile("a.otf").apply {
            writeBytes(SyntheticFontBuilder.buildSingle(sfntVersionHex = "4f54544f"))
        }
        val ttc = tempFolder.newFile("b.ttc").apply {
            writeBytes(
                SyntheticFontBuilder.buildTtc(
                    SyntheticFontBuilder.buildSingle(),
                    SyntheticFontBuilder.buildSingle(),
                ),
            )
        }
        val r1 = store.importFile(otf, "a.otf")
        val r2 = store.importFile(ttc, "b.ttc")
        assertTrue(r1.success)
        assertTrue(r2.success)
        val otfRecord = r1.record!!
        val ttcRecord = r2.record!!
        assertEquals(DeployabilityStatus.PREVIEW_ONLY, otfRecord.deployabilityStatus)
        assertTrue(otfRecord.previewable)
        assertFalse(otfRecord.deployable)
        assertEquals(FontContainerType.TTC, ttcRecord.containerType)
        assertEquals("otf", store.fontFileFor(otfRecord).extension)
        assertEquals("ttc", store.fontFileFor(ttcRecord).extension)
        assertEquals(2, store.listFonts().size)
    }

    private fun assertNoTempOrFontFiles(base: File) {
        val fontsDir = File(base, "fonts")
        val leftovers = fontsDir.listFiles { file -> file.isFile && file.name != "index.tsv" }
        assertEquals(0, leftovers?.size ?: 0)
        val tmpLeftovers = File(fontsDir, ".tmp").listFiles()
        assertEquals(0, tmpLeftovers?.size ?: 0)
    }
}
