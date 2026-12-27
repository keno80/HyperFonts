package com.hyper.fonts.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class DiagnosticRuleTest {
    @Test
    fun preservesRelevantOriginalLinesOnly() {
        val lines = listOf(
            "disable_umount = true",
            "mount_mode = 'overlay'",
            "other_setting = 1",
            "[rules.other]",
            "default_mode = 'other'",
            "[ rules.hyperfonts ] # local",
            "  default_mode = 'vfs' # enabled",
            "[rules.hyperfonts.extra]",
            "default_mode = 'ignored'",
        )
        assertEquals(listOf(0, 1, 5, 6).joinToString("\n") { lines[it] }, diagnosticRuleLines(lines))
    }

    @Test
    fun noRuleDoesNotExposeOtherSections() {
        assertEquals("", diagnosticRuleLines(listOf("[rules.other]", "default_mode = 'vfs'")))
    }
}
