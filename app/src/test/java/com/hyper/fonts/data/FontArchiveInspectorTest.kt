package com.hyper.fonts.data

import com.hyper.fonts.sfnt.FontContainerType
import com.hyper.fonts.sfnt.SyntheticFontBuilder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class FontArchiveInspectorTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val ttf = SyntheticFontBuilder.buildSingle()
    private val otf = SyntheticFontBuilder.buildSingle(sfntVersionHex = "4F54544F")
    private val ttc = SyntheticFontBuilder.buildTtc(SyntheticFontBuilder.buildSingle())

    @Test
    fun isZipMagic_detectsLocalFileHeaderOnly() {
        assertTrue(FontArchiveInspector.isZipMagic(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00)))
        assertFalse(FontArchiveInspector.isZipMagic(byteArrayOf(0x50, 0x4B, 0x03, 0x04).copyOf(3)))
        assertFalse(FontArchiveInspector.isZipMagic(ttf.copyOf(4)))
        assertFalse(FontArchiveInspector.isZipMagic(byteArrayOf(0x50, 0x4B, 0x05, 0x06)))
    }

    @Test
    fun listFontEntries_filtersHiddenNonFontsAndFakeSfntAndSortsNaturally() {
        val zip = tempFolder.newFile("fonts.zip")
        writeZip(zip, listOf(
            "fonts/B.ttf" to ttf,
            "fonts/A.otf" to otf,
            "C.ttc" to ttc,
            "Font10.ttf" to ttf,
            "Font2.ttf" to ttf,
            "UpperCase.TTF" to ttf,
            "fonts/UpperCase.TTF" to ttf,
            "README.txt" to "hello".toByteArray(),
            "__MACOSX/._hidden.ttf" to ttf,
            "__MACOSX/Visible.ttf" to ttf,
            "fonts/._AppleDouble.ttf" to ttf,
            "fonts/fake.ttf" to "NOT_A_FONT".toByteArray(),
            "fonts/empty.otf" to ByteArray(0),
            "fonts/" to ByteArray(0),
        ))

        val entries = FontArchiveInspector.listFontEntries(zip)
        assertEquals(
            listOf("A.otf", "B.ttf", "C.ttc", "Font2.ttf", "Font10.ttf", "UpperCase.TTF", "UpperCase.TTF"),
            entries.map { it.displayFileName },
        )
        assertEquals(FontContainerType.OTF, entries[0].containerType)
        assertEquals("fonts", entries[0].folderHint)
        assertEquals(otf.size.toLong(), entries[0].sizeBytes)
        assertNull(entries[2].folderHint)
        assertEquals(FontContainerType.TTC, entries[2].containerType)
        assertEquals(ttc.size.toLong(), entries[2].sizeBytes)
        assertEquals("fonts/UpperCase.TTF", entries.last().entryName)
    }

    @Test
    fun listFontEntries_capsAt200Entries() {
        val zip = tempFolder.newFile("many.zip")
        val entries = (1..205).map { "Font%03d.ttf".format(it) to ttf }
        writeZip(zip, entries)
        val listed = FontArchiveInspector.listFontEntries(zip)
        assertEquals(FontArchiveInspector.MAX_LISTED_ENTRIES, listed.size)
        assertEquals("Font001.ttf", listed.first().displayFileName)
        assertEquals("Font200.ttf", listed.last().displayFileName)
    }

    @Test
    fun listFontEntries_skipsEntryWithDeclaredOversize() {
        val zip = tempFolder.newFile("oversize-declared.zip")
        writeZip(zip, listOf("huge.ttf" to ttf, "normal.ttf" to ttf))
        patchCentralDirectoryUncompressedSize(zip, "huge.ttf", FontArchiveInspector.MAX_ENTRY_BYTES + 1L)

        val listed = FontArchiveInspector.listFontEntries(zip)
        assertEquals(listOf("normal.ttf"), listed.map { it.displayFileName })
    }

    @Test
    fun extractEntryToTempFile_extractsOnlySelectedFont() {
        val zip = tempFolder.newFile("two.zip")
        val other = SyntheticFontBuilder.buildSingle(sfntVersionHex = "4F54544F")
        writeZip(zip, listOf("Alpha.ttf" to ttf, "Beta.otf" to other))
        val tmpDir = tempFolder.newFolder("extracted")

        val extracted = FontArchiveInspector.extractEntryToTempFile(zip, "Beta.otf", tmpDir)
        assertArrayEquals(other, extracted.readBytes())
        assertEquals(1, tmpDir.listFiles()?.size)
        assertEquals(extracted.name, tmpDir.listFiles()?.first()?.name)
        assertFalse(extracted.name.contains("Beta"))
    }

    @Test
    fun extractEntryToTempFile_handlesZipSlipEntryWithoutEscapingTmpDir() {
        val zip = tempFolder.newFile("slip.zip")
        writeZip(zip, listOf("../../evil.ttf" to ttf))
        val tmpDir = tempFolder.newFolder("safe")
        val listed = FontArchiveInspector.listFontEntries(zip)
        assertEquals(1, listed.size)
        assertEquals("evil.ttf", listed.first().displayFileName)
        assertEquals("../..", listed.first().folderHint)

        val extracted = FontArchiveInspector.extractEntryToTempFile(zip, "../../evil.ttf", tmpDir)
        assertTrue(extracted.canonicalPath.startsWith(tmpDir.canonicalPath + File.separator))
        assertArrayEquals(ttf, extracted.readBytes())
        assertFalse(File(tempFolder.root, "evil.ttf").exists())
    }

    @Test
    fun extractEntryToTempFile_abortsOnStreamOverLimitAndCleansUp() {
        val zip = tempFolder.newFile("bomb.zip")
        writeZip(zip, listOf("big.ttf" to ttf))
        val tmpDir = tempFolder.newFolder("limited")
        try {
            FontArchiveInspector.extractEntryToTempFile(zip, "big.ttf", tmpDir, maxBytes = 64L)
            fail("expected size-limit exception")
        } catch (e: IllegalStateException) {
            assertTrue(e.message.orEmpty().contains("大小限制"))
        }
        assertEquals(0, tmpDir.listFiles()?.size ?: 0)
    }

    @Test
    fun extractEntryToTempFile_rejectsMissingAndNonSfntEntries() {
        val zip = tempFolder.newFile("missing.zip")
        writeZip(zip, listOf("fake.ttf" to "not a font".toByteArray()))
        val tmpDir = tempFolder.newFolder("clean")
        try {
            FontArchiveInspector.extractEntryToTempFile(zip, "absent.ttf", tmpDir)
            fail("expected missing entry failure")
        } catch (_: IllegalArgumentException) {
        }
        try {
            FontArchiveInspector.extractEntryToTempFile(zip, "fake.ttf", tmpDir)
            fail("expected non-SFNT failure")
        } catch (e: IllegalArgumentException) {
            assertNotNull(e.message)
        }
        assertEquals(0, tmpDir.listFiles()?.size ?: 0)
    }

    private fun writeZip(zip: File, entries: List<Pair<String, ByteArray>>) {
        ZipOutputStream(zip.outputStream()).use { out ->
            entries.forEach { (name, bytes) ->
                val entry = ZipEntry(name)
                entry.method = ZipEntry.DEFLATED
                out.putNextEntry(entry)
                out.write(bytes)
                out.closeEntry()
            }
        }
    }

    private fun patchCentralDirectoryUncompressedSize(zip: File, entryName: String, newSize: Long) {
        val data = zip.readBytes()
        var eocd = -1
        for (i in data.size - 22 downTo maxOf(0, data.size - 65557)) {
            if (data[i] == 0x50.toByte() && data[i + 1] == 0x4B.toByte() &&
                data[i + 2] == 0x05.toByte() && data[i + 3] == 0x06.toByte()
            ) {
                eocd = i
                break
            }
        }
        require(eocd >= 0) { "EOCD not found" }
        val cdSize = readU32(data, eocd + 12).toInt()
        val cdOffset = readU32(data, eocd + 16).toInt()
        var pos = cdOffset
        val end = cdOffset + cdSize
        while (pos + 46 <= end) {
            require(data[pos] == 0x50.toByte() && data[pos + 1] == 0x4B.toByte() &&
                data[pos + 2] == 0x01.toByte() && data[pos + 3] == 0x02.toByte())
            val nameLen = readU16(data, pos + 28)
            val extraLen = readU16(data, pos + 30)
            val commentLen = readU16(data, pos + 32)
            val name = String(data, pos + 46, nameLen, Charsets.UTF_8)
            if (name == entryName) {
                writeU32(data, pos + 24, newSize)
                zip.writeBytes(data)
                return
            }
            pos += 46 + nameLen + extraLen + commentLen
        }
        error("entry not found in central directory: $entryName")
    }

    private fun readU16(data: ByteArray, pos: Int): Int =
        (data[pos].toInt() and 0xFF) or ((data[pos + 1].toInt() and 0xFF) shl 8)

    private fun readU32(data: ByteArray, pos: Int): Long =
        (data[pos].toLong() and 0xFF) or ((data[pos + 1].toLong() and 0xFF) shl 8) or
            ((data[pos + 2].toLong() and 0xFF) shl 16) or ((data[pos + 3].toLong() and 0xFF) shl 24)

    private fun writeU32(data: ByteArray, pos: Int, value: Long) {
        data[pos] = (value and 0xFF).toByte()
        data[pos + 1] = ((value ushr 8) and 0xFF).toByte()
        data[pos + 2] = ((value ushr 16) and 0xFF).toByte()
        data[pos + 3] = ((value ushr 24) and 0xFF).toByte()
    }
}
