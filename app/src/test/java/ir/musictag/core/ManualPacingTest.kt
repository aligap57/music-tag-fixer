package ir.musictag.core

import org.junit.Assert.*
import org.junit.Test

class ManualPacingTest {
    private val T0 = RateLimiterTest.T0
    private fun ok() { ShazamRateLimiter.acquire(); ShazamRateLimiter.onSuccess() }

    @Test fun usesExactlyTheUserValues() = RateLimiterTest.fake { now ->
        ShazamRateLimiter.setManual(ShazamRateLimiter.Manual(3, 20_000, 2_000))
        val times = (0 until 7).map { ok(); now[0] - T0 }
        assertEquals(listOf(0L, 2_000, 4_000, 20_000, 22_000, 24_000, 40_000), times)
        assertEquals(9.0, ShazamRateLimiter.effectivePerMinute(), 0.01)
    }

    @Test fun evenSpacingByGap() = RateLimiterTest.fake { now ->
        // 10 per 60 s with a 6 s gap: one request every 6 s, ~10/min.
        ShazamRateLimiter.setManual(ShazamRateLimiter.Manual(10, 60_000, 6_000))
        val times = (0 until 12).map { ok(); now[0] - T0 }
        assertEquals((0 until 12).map { it * 6_000L }, times)
        assertEquals(10.0, ShazamRateLimiter.Manual(10, 60_000, 6_000).perMinute, 0.01)
        assertEquals(30.0, ShazamRateLimiter.perMinute(10, 20_000, 0), 0.01)
    }

    @Test fun neverLearnsFromSuccessOr429() = RateLimiterTest.fake { now ->
        val m = ShazamRateLimiter.Manual(5, 34_000, 1_200)
        ShazamRateLimiter.setManual(m)
        repeat(100) { ok() }
        assertEquals(34_000L, ShazamRateLimiter.state().windowMs); assertEquals(5, ShazamRateLimiter.state().burst)
        repeat(5) { ok() }
        ShazamRateLimiter.acquire()
        val w1 = ShazamRateLimiter.onRateLimited()
        assertEquals(34_000L, w1)                                        // pauses one window
        assertEquals(68_000L, ShazamRateLimiter.onRateLimited())         // repeated 429: longer pause
        repeat(6) { ShazamRateLimiter.onRateLimited() }
        assertTrue(ShazamRateLimiter.onRateLimited() <= ShazamRateLimiter.MAX_BLOCK_MS) // capped
        assertEquals(m, ShazamRateLimiter.manual)
        assertEquals(34_000L, ShazamRateLimiter.state().windowMs); assertEquals(5, ShazamRateLimiter.state().burst)
        // After the block, the user's pacing continues.
        val t = now[0]; ok(); assertTrue(now[0] - t <= ShazamRateLimiter.MAX_BLOCK_MS)
        ShazamRateLimiter.onSuccess()
        // Back to Automatic: the learned state was not touched by manual 429s.
        ShazamRateLimiter.setManual(null)
        assertEquals(34_000L, ShazamRateLimiter.state().windowMs)
    }

    @Test fun clampsRanges() {
        val c = ShazamRateLimiter.Manual(50, 500_000, 99_000).clamped()
        assertEquals(10, c.burst); assertEquals(120_000L, c.windowMs); assertEquals(30_000L, c.minGapMs)
        val d = ShazamRateLimiter.Manual(0, 1_000, -5).clamped()
        assertEquals(1, d.burst); assertEquals(10_000L, d.windowMs); assertEquals(0L, d.minGapMs)
    }

    @Test fun retriesAfter429WithUserValues() = RateLimiterTest.fake { now ->
        ShazamRateLimiter.setManual(ShazamRateLimiter.Manual(2, 10_000, 0))
        var n = 0
        val r = ShazamRateLimiter.call(2, {}) { n++; if (n == 1) throw ShazamException("limit", 429) else "ok" }
        assertEquals("ok", r); assertEquals(2, n)
        assertTrue(now[0] - T0 >= 10_000)
        assertEquals(10_000L, ShazamRateLimiter.state().windowMs)
    }

    /**
     * The min-gap is idle time after a song finishes, not time since the request started.
     * A 6 s request+decode used to eat into a 20 s setting so the countdown started at 14 s
     * (or at 4 s for a 10 s setting). Real start-to-start spacing stays >= the setting.
     */
    @Test fun gapCountdownStartsAtConfiguredValueAfterProcessing() = RateLimiterTest.fake { now ->
        for (gap in listOf(20_000L, 10_000L)) {
            ShazamRateLimiter.reset(RateLimiterTest.DEFAULT)
            now[0] = T0
            ShazamRateLimiter.setManual(ShazamRateLimiter.Manual(5, 120_000, gap))
            ShazamRateLimiter.acquire()
            now[0] += 6_000 // request / sample / enrich still running
            assertEquals("old start-based remaining", gap - 6_000, ShazamRateLimiter.waitMs())
            ShazamRateLimiter.onSuccess()
            ShazamRateLimiter.release() // song finished processing
            assertEquals("countdown after ${gap} ms setting", gap, ShazamRateLimiter.waitMs())
            val announced = ArrayList<Long>()
            val startWait = now[0]
            ShazamRateLimiter.awaitGap { if (it > 0) announced.add(it) }
            assertEquals(gap, now[0] - startWait)
            assertEquals(gap, announced.first())
            val sendAt = now[0]
            ShazamRateLimiter.acquire()
            assertEquals(sendAt, now[0])
            assertTrue("start-to-start >= gap", now[0] - T0 >= gap)
        }
    }

    @Test fun rateLimitedBackoffIsShownInsteadOfJustTheGap() = RateLimiterTest.fake { now ->
        ShazamRateLimiter.setManual(ShazamRateLimiter.Manual(5, 30_000, 10_000))
        ShazamRateLimiter.acquire()
        now[0] += 6_000
        val block = ShazamRateLimiter.onRateLimited()
        ShazamRateLimiter.release()
        assertEquals(30_000L, block)
        assertEquals(30_000L, ShazamRateLimiter.waitMs())
        assertEquals(ShazamRateLimiter.WaitKind.RATE_LIMITED, ShazamRateLimiter.currentWaitKind())
    }
}
