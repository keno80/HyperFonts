package com.hyper.fonts.ui

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MutedSummaryColorTest {
    @Test
    fun scalesExistingAlphaForMiuixLightAndDarkSummaryColors() {
        val light = Color(0x99000000) // alpha 0.600
        val dark = Color(0x80FFFFFF) // alpha 0.502

        val lightMuted = mutedSummaryColor(light)
        val darkMuted = mutedSummaryColor(dark)

        assertTrue(lightMuted.alpha < light.alpha)
        assertTrue(darkMuted.alpha < dark.alpha)
        assertEquals(light.red, lightMuted.red, 0f)
        assertEquals(light.green, lightMuted.green, 0f)
        assertEquals(light.blue, lightMuted.blue, 0f)
        assertEquals(dark.red, darkMuted.red, 0f)
        assertEquals(dark.green, darkMuted.green, 0f)
        assertEquals(dark.blue, darkMuted.blue, 0f)
        assertEquals(0.372f, lightMuted.alpha, 0.002f)
        assertEquals(0.32f, darkMuted.alpha, 0.002f)
    }

    @Test
    fun scalesOpaqueColorAndKeepsReadableFloor() {
        val opaque = Color(0xFF333333)
        val muted = mutedSummaryColor(opaque)
        assertEquals(0.62f, muted.alpha, 0.002f)
        assertEquals(0.32f, mutedSummaryColor(Color(0x01000000)).alpha, 0.002f)
    }
}
