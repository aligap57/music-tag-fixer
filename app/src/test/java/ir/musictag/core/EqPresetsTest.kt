package ir.musictag.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EqPresetsTest {
    @Test fun fiveBandDeviceMapsDirectly() {
        val rock = EqPresets.byId("rock")!!
        assertEquals(listOf(500, 300, -100, 300, 500), EqPresets.toDeviceLevels(rock.gainsDb, listOf(60, 230, 910, 3600, 14000), -1500, 1500))
    }

    @Test fun clampsAndInterpolates() {
        assertEquals(listOf(300), EqPresets.toDeviceLevels(listOf(6f, 0f, 0f, 0f, 0f), listOf(30), -300, 300))
        val mid = EqPresets.interpolate(listOf(0f, 4f, 0f, 0f, 0f), 120)
        assert(mid > 0f && mid < 4f)
    }

    @Test fun matchAndCodec() {
        assertEquals("flat", EqPresets.match(listOf(0f, 0f, 0f, 0f, 0f), 0)?.id)
        assertNull(EqPresets.match(listOf(1f, 0f, 0f, 0f, 0f), 0))
        assertEquals(listOf(1.5f, -2f, 0f, 3f, 4f), EqPresets.decode(EqPresets.encode(listOf(1.5f, -2f, 0f, 3f, 4f))))
        assertEquals(List(5) { 0f }, EqPresets.decode("garbage"))
    }
}
