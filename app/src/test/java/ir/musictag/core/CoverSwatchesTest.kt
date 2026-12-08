package ir.musictag.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoverSwatchesTest {
    @Test
    fun darkCoverWithRedAccentGivesReadableColors() {
        val px = IntArray(1000) { i -> if (i % 10 == 0) 0xFFE02020.toInt() else 0xFF202840.toInt() }
        val s = CoverSwatches.from(px)
        assertTrue(s.background.isNotEmpty())
        assertTrue(s.accent.isNotEmpty())
        val c = CoverSwatches.colors(px)
        assertTrue(c.fromCover)
        assertTrue(CoverPalette.contrast(CoverPalette.WHITE, c.top) >= CoverPalette.MIN_TEXT_CONTRAST)
        assertTrue(CoverPalette.contrast(c.accent, c.top) >= CoverPalette.MIN_ACCENT_CONTRAST)
    }

    @Test
    fun emptyOrTransparentFallsBack() {
        assertEquals(CoverPalette.fallback, CoverSwatches.colors(IntArray(0)))
        assertFalse(CoverSwatches.colors(IntArray(10) { 0x00FFFFFF }).fromCover)
    }
}
