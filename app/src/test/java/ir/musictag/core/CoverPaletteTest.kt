package ir.musictag.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoverPaletteTest {
    private val W = CoverPalette.WHITE

    @Test fun noSwatchesFallsBack() {
        val c = CoverPalette.derive(emptyList(), listOf(null))
        assertEquals(CoverPalette.fallback, c)
        assertFalse(c.fromCover)
    }

    @Test fun brightCoverIsDarkenedForWhiteText() {
        val c = CoverPalette.derive(listOf(0xFFFFEB3B.toInt()), listOf(0xFFFFEB3B.toInt()))
        assertTrue(CoverPalette.contrast(W, c.top) >= CoverPalette.MIN_TEXT_CONTRAST)
        assertTrue(CoverPalette.contrast(W, c.bottom) >= CoverPalette.MIN_TEXT_CONTRAST)
        assertTrue(CoverPalette.contrast(c.accent, c.top) >= CoverPalette.MIN_ACCENT_CONTRAST)
    }

    @Test fun darkAccentIsLightened() {
        val c = CoverPalette.derive(listOf(0xFF101030.toInt()), listOf(0xFF1A237E.toInt()))
        assertTrue(CoverPalette.contrast(c.accent, c.top) >= CoverPalette.MIN_ACCENT_CONTRAST)
        assertTrue(c.fromCover)
    }

    @Test fun greyCoverUsesDefaultAccent() {
        val c = CoverPalette.derive(listOf(0xFF808080.toInt()), listOf(0xFF777777.toInt(), 0xFF999999.toInt()))
        assertEquals(CoverPalette.DEFAULT_ACCENT, c.accent)
        assertTrue(CoverPalette.contrast(W, c.top) >= CoverPalette.MIN_TEXT_CONTRAST)
    }

    @Test fun onAccentReadable() {
        for (a in listOf(0xFFFF5252.toInt(), 0xFF00E676.toInt(), 0xFF2979FF.toInt(), 0xFFFFD740.toInt())) {
            val c = CoverPalette.derive(listOf(a), listOf(a))
            assertTrue(CoverPalette.contrast(c.onAccent, c.accent) >= 3.0)
        }
    }

    @Test fun contrastMaths() {
        assertEquals(21.0, CoverPalette.contrast(W, CoverPalette.BLACK), 0.01)
        assertEquals(1.0, CoverPalette.contrast(W, W), 0.0001)
    }
}
