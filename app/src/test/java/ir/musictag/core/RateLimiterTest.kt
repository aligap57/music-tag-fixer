package ir.musictag.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RateLimiterTest {
    companion object {
        const val T0 = 1_000_000_000L
        val DEFAULT = ShazamRateLimiter.State(5, 34_000, 31_000, T0)

        /** Runs [block] with a fake clock (sleeping just advances it) and a fresh limiter. */
        fun <T> fake(state: ShazamRateLimiter.State = DEFAULT, block: (LongArray) -> T): T {
            val now = longArrayOf(T0)
            val oldClock = ShazamRateLimiter.clock; val oldSleep = ShazamRateLimiter.sleeper; val oldStore = ShazamRateLimiter.store
            ShazamRateLimiter.clock = { now[0] }
            ShazamRateLimiter.sleeper = { now[0] += it }
            ShazamRateLimiter.store = null
            ShazamRateLimiter.reset(state)
            try { return block(now) } finally {
                ShazamRateLimiter.clock = oldClock; ShazamRateLimiter.sleeper = oldSleep; ShazamRateLimiter.store = oldStore
                ShazamRateLimiter.reset(null)
            }
        }
        private fun ok() { ShazamRateLimiter.acquire(); ShazamRateLimiter.onSuccess() }
    }

    @Test
    fun slidingWindowAllowsBurstPerWindow() = fake { now ->
        val times = (0 until 11).map { ok(); now[0] - T0 }
        println("send times (ms): $times")
        assertEquals(listOf(0L, 1200, 2400, 3600, 4800), times.take(5))   // burst of 5, 1.2 s apart
        assertEquals(34_000L, times[5])                                    // 6th waits for the window
        assertEquals(68_000L, times[10])
        for (t in times) assertTrue(times.count { it >= t && it < t + 34_000 } <= 5)
        assertEquals(8.82, ShazamRateLimiter.state().perMinute, 0.01)
    }

    @Test
    fun speedsUpButNotBelowTheWindowThatFailed() {
        fake { _ ->
            repeat(14) { ok() }; assertEquals(34_000L, ShazamRateLimiter.state().windowMs)
            ok(); assertEquals(33_000L, ShazamRateLimiter.state().windowMs)       // −1 s per 15 successes
            repeat(200) { ok() }; assertEquals(31_000L, ShazamRateLimiter.state().windowMs)  // floor (failed at ~30 s)
        }
        fake(DEFAULT.copy(floorAtMs = T0 - 2 * 3_600_000L)) { _ ->                 // floor forgotten after 90 min
            repeat(100) { ok() }; assertEquals(30_000L, ShazamRateLimiter.state().windowMs)
        }
    }

    @Test
    fun windowTooShortBacksOffOnceAndRecoversQuickly() = fake(DEFAULT.copy(windowMs = 31_000, floorWindowMs = 20_000)) { now ->
        repeat(5) { ok() }
        ShazamRateLimiter.acquire()                           // 6th in the window is refused by Shazam
        val w1 = ShazamRateLimiter.onRateLimited()
        val s = ShazamRateLimiter.state()
        println("after 429: $s wait=$w1 (${"%.1f".format(s.perMinute)}/min)")
        assertEquals(46_500L, s.windowMs)                     // 31 s × 1.5
        assertEquals(32_000L, s.floorWindowMs)
        assertEquals(5, s.burst)
        assertEquals(46_500L, w1)
        val t = now[0]; ShazamRateLimiter.acquire(); assertTrue(now[0] - t >= 46_500)
        // Same run: only the block grows (capped at 3 min), the window does not.
        assertEquals(93_000L, ShazamRateLimiter.onRateLimited())
        assertEquals(ShazamRateLimiter.MAX_BLOCK_MS, ShazamRateLimiter.onRateLimited())
        assertEquals(ShazamRateLimiter.MAX_BLOCK_MS, ShazamRateLimiter.onRateLimited())
        assertEquals(46_500L, ShazamRateLimiter.state().windowMs)
        ShazamRateLimiter.onSuccess()
        repeat(9) { ok() }
        assertEquals(34_000L, ShazamRateLimiter.state().windowMs)   // back to the default after 10 successes
        repeat(400) { ok() }
        assertEquals(32_000L, ShazamRateLimiter.state().windowMs)   // then slowly to just above the failing window
    }

    @Test
    fun learnedWindowIsCapped() = fake { _ ->
        repeat(20) {
            repeat(5) { ok() }
            ShazamRateLimiter.acquire()
            val w = ShazamRateLimiter.onRateLimited()
            assertTrue(w <= ShazamRateLimiter.MAX_BLOCK_MS)
        }
        assertTrue(ShazamRateLimiter.state().windowMs <= ShazamRateLimiter.MAX_WINDOW_MS)
        assertTrue(ShazamRateLimiter.state().floorWindowMs <= ShazamRateLimiter.DEFAULT_WINDOW_MS)   // floor never pins above default
    }

    @Test
    fun smallerBurstNeedsConfirmationAndIsRestored() = fake { now ->
        repeat(3) { ok() }
        ShazamRateLimiter.acquire(); ShazamRateLimiter.onRateLimited()
        assertEquals(5, ShazamRateLimiter.state().burst)              // one refusal: not trusted yet
        now[0] += 120_000                                              // the earlier requests are out of the look-back
        repeat(3) { ok() }
        ShazamRateLimiter.acquire(); ShazamRateLimiter.onRateLimited()
        assertEquals(3, ShazamRateLimiter.state().burst)              // same pattern twice: learned
        assertEquals(34_000L, ShazamRateLimiter.state().windowMs)
        now[0] += 61 * 60_000L
        assertEquals(5, ShazamRateLimiter.state().burst)              // restored after an hour
    }

    @Test
    fun error403And503DoNotSlowLearning() = fake { now ->
        val waits = ArrayList<Long>()
        var calls = 0
        val t = now[0]
        val r = ShazamRateLimiter.call(5, { if (it > 0) waits.add(it) }) {
            calls++; if (calls <= 3) throw ShazamException("Shazam HTTP 403", if (calls == 2) 503 else 403) else "ok"
        }
        assertEquals("ok", r)
        assertEquals(listOf(5_000L, 10_000L, 20_000L), waits.filter { it in setOf(5_000L, 10_000L, 20_000L) }.distinct())
        assertTrue(now[0] - t in 35_000L..40_000L)
        val s = ShazamRateLimiter.state()
        assertEquals(DEFAULT.windowMs, s.windowMs); assertEquals(5, s.burst); assertEquals(DEFAULT.floorWindowMs, s.floorWindowMs)
    }

    @Test
    fun badSessionRecoversToAtLeast8PerMinute() = fake(ShazamRateLimiter.State(5, 34_000, 30_000, T0)) { now ->
        // Bad session: bursts refused, 403s from a flaky VPN, repeated 429s.
        val script = ArrayDeque(listOf(200, 200, 200, 200, 200, 429, 429, 403, 200, 503, 429, 200, 200, 429, 429, 429, 403, 403,
            200, 200, 200, 200, 200, 429))
        var calls = 0
        while (script.isNotEmpty()) {
            runCatching { ShazamRateLimiter.call(0, {}) { calls++; val c = script.removeFirst(); if (c != 200) throw ShazamException("HTTP $c", c) } }
        }
        val bad = ShazamRateLimiter.state()
        println("after bad session: $bad (${"%.1f".format(bad.perMinute)}/min)")
        assertTrue(bad.windowMs <= ShazamRateLimiter.MAX_WINDOW_MS)
        // Shazam is fine again: how many requests until the limiter is back at >= 8/min?
        var n = 0
        while (ShazamRateLimiter.state().perMinute < 8.0) { ok(); n++; assertTrue("not recovered after $n requests", n <= 20) }
        println("recovered to ${"%.1f".format(ShazamRateLimiter.state().perMinute)}/min after $n requests")
        // Measured throughput over the next 40 requests.
        val t = now[0]; repeat(40) { ok() }
        val perMin = 40 * 60_000.0 / (now[0] - t)
        println("throughput after recovery: ${"%.1f".format(perMin)}/min")
        assertTrue(perMin >= 8.0)
        // "Next app start" with that slow state persisted: clamped back to the default.
    }

    @Test
    fun slowPersistedStateIsClampedOnStartAndResetClearsIt() = fake { now ->
        var saved: ShazamRateLimiter.State? = null
        var cleared = false
        ShazamRateLimiter.store = object : ShazamRateLimiter.Store {
            override fun load() = saved
            override fun save(s: ShazamRateLimiter.State) { saved = s }
            override fun clear() { cleared = true; saved = null }
        }
        repeat(5) { ok() }
        ShazamRateLimiter.acquire()
        ShazamRateLimiter.onRateLimited()
        assertEquals(51_000L, saved!!.windowMs)
        ShazamRateLimiter.reset(null)                          // "next app start": loads from the store
        assertEquals(34_000L, ShazamRateLimiter.state().windowMs)   // slower than default -> default
        saved = ShazamRateLimiter.State(3, 31_000, 30_000, now[0], now[0])
        ShazamRateLimiter.reset(null)
        assertEquals(31_000L, ShazamRateLimiter.state().windowMs)   // faster learning is kept
        assertEquals(5, ShazamRateLimiter.state().burst)            // lowered burst is not
        ShazamRateLimiter.resetToDefaults()
        assertTrue(cleared)
        assertEquals(34_000L, ShazamRateLimiter.state().windowMs)
        assertEquals(8.82, ShazamRateLimiter.state().perMinute, 0.01)
    }

    @Test
    fun stopInterruptsAWait() {
        ShazamRateLimiter.reset(ShazamRateLimiter.State(1, 600_000, 600_000, System.currentTimeMillis()))
        try {
            val ms = runBlocking(Dispatchers.Default) {
                val d = async { blockingCancellable { ShazamRateLimiter.acquire(); ShazamRateLimiter.acquire() } }
                delay(400); val t0 = System.nanoTime(); d.cancel(); runCatching { d.await() }; (System.nanoTime() - t0) / 1_000_000
            }
            println("stop during limiter wait took $ms ms"); assertTrue(ms < 1500)
        } finally { ShazamRateLimiter.reset(null) }
    }
}
