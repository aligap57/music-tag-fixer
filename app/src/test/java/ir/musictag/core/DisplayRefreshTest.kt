package ir.musictag.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DisplayRefreshTest {

    @Test
    fun pickHighest_prefersSameResolutionAndMaxHz() {
        val modes = listOf(
            DisplayModeChoice(id = 1, width = 1080, height = 2400, refreshHz = 60f),
            DisplayModeChoice(id = 2, width = 1080, height = 2400, refreshHz = 120f),
            DisplayModeChoice(id = 3, width = 1080, height = 2400, refreshHz = 90f),
            DisplayModeChoice(id = 4, width = 720, height = 1600, refreshHz = 144f),
        )
        val picked = DisplayRefresh.pickHighest(modes, 1080, 2400)
        assertEquals(2, picked?.id)
        assertEquals(120f, picked?.refreshHz)
    }

    @Test
    fun pickHighest_fallsBackWhenResolutionDoesNotMatch() {
        val modes = listOf(
            DisplayModeChoice(id = 1, width = 720, height = 1600, refreshHz = 90f),
            DisplayModeChoice(id = 2, width = 720, height = 1600, refreshHz = 120f),
        )
        val picked = DisplayRefresh.pickHighest(modes, 1080, 2400)
        assertEquals(2, picked?.id)
    }

    @Test
    fun pickHighest_emptyIsNull() {
        assertNull(DisplayRefresh.pickHighest(emptyList(), 1080, 2400))
    }
}
