package ir.musictag.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class EqCurveTest {
    private val flat = List(5) { 0f }

    @Test fun bassBoostDoesNotLowerMidsOrHighs() {
        for (hz in listOf(1000f, 3600f, 8000f, 14000f)) {
            assertEquals(0f, EqCurve.gainAt(flat, 1000, hz), 0.01f)
        }
        assertEquals(9f, EqCurve.gainAt(flat, 1000, 40f), 0.01f)
        assertEquals(0f, EqCurve.preampDb(flat, 1000), 0f)
    }

    @Test fun boostingOneBandLeavesOthersAndNoNegativePreamp() {
        val g = listOf(10f, 0f, 0f, 0f, 0f)
        assertEquals(10f, EqCurve.gainAt(g, 0, 60f), 0.01f)
        assertEquals(0f, EqCurve.gainAt(g, 0, 910f), 0.01f)
        assertEquals(0f, EqCurve.gainAt(g, 0, 14000f), 0.01f)
        assertEquals(0f, EqCurve.preampDb(listOf(12f, 12f, 12f, 12f, 12f), 1000), 0f)
        for (hz in EqCurve.centers(12)) assertTrue(EqCurve.gainAt(g, 0, hz) >= -0.01f)
    }

    @Test fun presetsKeepTheirReferenceGains() {
        for (p in EqPresets.ALL) EqPresets.REFERENCE_HZ.forEachIndexed { i, hz ->
            val expect = (p.gainsDb[i] + EqCurve.bassDb(p.bassBoost) * EqCurve.bassWeight(hz.toFloat())).coerceIn(-15f, 15f)
            assertEquals(p.id, expect, EqCurve.gainAt(p.gainsDb, p.bassBoost, hz.toFloat()), 0.05f)
        }
    }

    @Test fun centersAreLogSpacedAndBounded() {
        val c = EqCurve.centers(10)
        assertEquals(30f, c.first(), 0.5f); assertEquals(18000f, c.last(), 5f)
        for (i in 1 until c.size) assertTrue(c[i] > c[i - 1])
        assertTrue(EqCurve.isFlat(flat, 0))
    }

    @Test fun softLimiterTransparentBelowThresholdAndNeverClips() {
        assertEquals(0.5, EqCurve.softLimit(0.5), 0.0)
        assertEquals(-0.8, EqCurve.softLimit(-0.8), 0.0)
        for (x in listOf(0.9, 1.5, 4.0, 100.0)) {
            val y = EqCurve.softLimit(x)
            assertTrue(y < 1.0 && y > 0.85); assertTrue(abs(EqCurve.softLimit(-x) + y) < 1e-12)
        }
    }
}
