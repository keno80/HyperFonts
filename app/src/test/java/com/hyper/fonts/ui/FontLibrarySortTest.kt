package com.hyper.fonts.ui

import com.hyper.fonts.data.ImportedFontRecord
import com.hyper.fonts.sfnt.DeployabilityStatus
import com.hyper.fonts.sfnt.FontContainerType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class FontLibrarySortTest {
    private fun font(id: String, sha256: String = shaOf(id)) = ImportedFontRecord(
        id = id,
        sha256 = sha256,
        fileName = "$id.ttf",
        originalDisplayName = "$id.ttf",
        familyName = id,
        chineseFamilyName = null,
        subfamilyName = null,
        containerType = FontContainerType.TTF,
        deployabilityStatus = DeployabilityStatus.READY,
        fileSizeBytes = 1024L,
        importedAtMillis = 0L,
        previewable = true,
        deployable = true,
    )

    private fun shaOf(seed: String) = seed.padEnd(64, '0').take(64)

    @Test
    fun movesActiveFontToTopAndKeepsRemainingOrderStable() {
        val a = font("a")
        val b = font("b")
        val c = font("c")
        val d = font("d")
        val fonts = listOf(a, b, c, d)

        assertEquals(
            listOf("c", "a", "b", "d"),
            sortFontsWithActiveFirst(fonts, shaOf("c"), "release-1").map { it.id },
        )
    }

    @Test
    fun preservesRelativeOrderOfMultipleActiveMatches() {
        val fonts = listOf(font("a"), font("b", shaOf("b").uppercase()), font("c"), font("d", shaOf("b")))

        assertEquals(
            listOf("b", "d", "a", "c"),
            sortFontsWithActiveFirst(fonts, shaOf("b"), "none").map { it.id },
        )
    }

    @Test
    fun emptyListReturnsEmpty() {
        assertEquals(emptyList<ImportedFontRecord>(), sortFontsWithActiveFirst(emptyList(), shaOf("a"), "release-1"))
    }

    @Test
    fun noMatchReturnsOriginalList() {
        val fonts = listOf(font("a"), font("b"), font("c"))
        assertSame(fonts, sortFontsWithActiveFirst(fonts, shaOf("missing"), "release-1"))
        assertSame(fonts, sortFontsWithActiveFirst(fonts, null, "release-1"))
        assertSame(fonts, sortFontsWithActiveFirst(fonts, "not-a-sha256", "release-1"))
        assertSame(fonts, sortFontsWithActiveFirst(fonts, shaOf("a"), ""))
    }

    @Test
    fun nullActiveReleaseIdStillMatchesCurrentDeviceFont() {
        val fonts = listOf(font("a"), font("b"))

        assertEquals(
            listOf("b", "a"),
            sortFontsWithActiveFirst(fonts, shaOf("b"), null).map { it.id },
        )
    }
}
