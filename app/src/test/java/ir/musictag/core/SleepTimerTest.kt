package ir.musictag.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SleepTimerTest {
    @Test fun deadlines() {
        assertEquals(15 * 60_000L, SleepTimer.deadline(0, 15))
        assertEquals(SleepTimer.MAX_CUSTOM * 60_000L, SleepTimer.deadline(0, 100_000))
        assertEquals(60_000L, SleepTimer.deadline(0, 0))
    }

    @Test fun remaining() {
        val m = SleepTimer.Mode.Minutes(30)
        assertEquals(1000L, SleepTimer.remainingMs(m, 9_000, 10_000, 0, 0))
        assertEquals(0L, SleepTimer.remainingMs(m, 11_000, 10_000, 0, 0))
        assertEquals(5_000L, SleepTimer.remainingMs(SleepTimer.Mode.EndOfTrack, 0, 0, 195_000, 200_000))
        assertEquals(Long.MAX_VALUE, SleepTimer.remainingMs(SleepTimer.Mode.EndOfTrack, 0, 0, 1, 0))
    }

    @Test fun fade() {
        assertEquals(1f, SleepTimer.volumeAt(60_000), 0f)
        assertEquals(1f, SleepTimer.volumeAt(30_000), 0f)
        assertEquals(0.25f, SleepTimer.volumeAt(15_000), 0.001f)
        assertEquals(0f, SleepTimer.volumeAt(0), 0f)
        var prev = 1f
        for (r in 30_000L downTo 0L step 1000) { val v = SleepTimer.volumeAt(r); assertTrue(v <= prev); prev = v }
        assertEquals(1f, SleepTimer.volumeAt(10, 0), 0f)
    }

    @Test fun endOfTrackFade() {
        assertEquals(8_000L, SleepTimer.fadeFor(SleepTimer.Mode.EndOfTrack, 240_000))
        assertEquals(5_000L, SleepTimer.fadeFor(SleepTimer.Mode.EndOfTrack, 20_000))
        assertEquals(SleepTimer.FADE_MS, SleepTimer.fadeFor(SleepTimer.Mode.Minutes(15), 240_000))
    }

    @Test fun labels() {
        assertEquals("15:00", SleepTimer.label(15 * 60_000L))
        assertEquals("1:30:00", SleepTimer.label(90 * 60_000L))
        assertEquals("0:01", SleepTimer.label(1))
        assertTrue(SleepTimer.shouldStop(0)); assertTrue(!SleepTimer.shouldStop(1))
    }
}
