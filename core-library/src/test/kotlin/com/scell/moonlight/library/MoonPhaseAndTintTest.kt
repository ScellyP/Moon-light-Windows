package com.scell.moonlight.library

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class MoonPhaseAndTintTest {
    @Test
    fun moonPhaseComputesValidFractionAndSvgPath() {
        val info = MoonPhase.now(1700000000000L)
        assertTrue(info.fraction in 0.0..1.0)
        assertTrue(info.name.isNotBlank())
        assertEquals("", MoonPhase.litPath(0.0, 12.0, 12.0, 10.0))
        assertTrue(MoonPhase.litPath(0.5, 12.0, 12.0, 10.0).contains("A 10.0"))
    }

    @Test
    fun coverTintExtractsDominantRgbAndBuildsPalette() {
        val greenPixel = (0xFF shl 24) or (29 shl 16) or (185 shl 8) or 84
        val pixels = IntArray(32 * 32) { greenPixel }
        val rgb = CoverTint.dominantRgb(pixels)
        assertNotNull(rgb)
        assertEquals(29.0, rgb[0], 1e-6)
        assertEquals(185.0, rgb[1], 1e-6)
        assertEquals(84.0, rgb[2], 1e-6)
        val palette = CoverTint.computeTint(rgb[0], rgb[1], rgb[2])
        assertTrue(palette.bgArgb != palette.textArgb)
        assertTrue(palette.accentArgb != 0)
    }
}
