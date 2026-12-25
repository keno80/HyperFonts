package com.hyper.fonts

import org.junit.Assert.assertEquals
import org.junit.Test

class SanityUnitTest {
    @Test
    fun applicationIdIsStable() {
        assertEquals("com.hyper.fonts", BuildConfig.APPLICATION_ID)
    }
}
