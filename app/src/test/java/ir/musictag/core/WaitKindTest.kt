package ir.musictag.core

import org.junit.Assert.*
import org.junit.Test

class WaitKindTest {
    private val T0 = RateLimiterTest.T0

    @Test fun manualGapWaitIsPacingNotLimit() = RateLimiterTest.fake { now ->
        // The user's case: 2 per 25 s, 20 s gap.
        ShazamRateLimiter.setManual(ShazamRateLimiter.Manual(2, 25_000, 20_000))
        val kinds = ArrayList<ShazamRateLimiter.WaitKind>()
        repeat(4) {
            ShazamRateLimiter.acquire { ms -> if (ms > 0) kinds.add(ShazamRateLimiter.currentWaitKind()) }
            ShazamRateLimiter.onSuccess()
        }
        assertTrue(kinds.isNotEmpty())                                   // waits > 3 s are announced …
        assertTrue(kinds.all { it == ShazamRateLimiter.WaitKind.PACING }) // … but as planned pacing, not a 429
        assertEquals(4 to 0, ShazamRateLimiter.stats())
        assertTrue(now[0] - T0 >= 3 * 20_000)
    }

    @Test fun real429IsRateLimitedAndCounted() = RateLimiterTest.fake { _ ->
        ShazamRateLimiter.setManual(ShazamRateLimiter.Manual(2, 25_000, 20_000))
        val kinds = ArrayList<ShazamRateLimiter.WaitKind>()
        var n = 0
        ShazamRateLimiter.call(2, { ms -> if (ms > 0) kinds.add(ShazamRateLimiter.currentWaitKind()) }) {
            n++; if (n == 1) throw ShazamException("Shazam HTTP 429", 429) else "ok"
        }
        assertEquals(ShazamRateLimiter.WaitKind.RATE_LIMITED, kinds.first())
        assertEquals(2 to 1, ShazamRateLimiter.stats())
        assertEquals(ShazamRateLimiter.WaitKind.PACING, ShazamRateLimiter.currentWaitKind()) // block over
    }

    @Test fun transientErrorIsNotLimit() = RateLimiterTest.fake { _ ->
        var n = 0
        val kinds = ArrayList<ShazamRateLimiter.WaitKind>()
        ShazamRateLimiter.call(2, { ms -> if (ms > 0) kinds.add(ShazamRateLimiter.currentWaitKind()) }) {
            n++; if (n == 1) throw ShazamException("Shazam HTTP 503", 503) else "ok"
        }
        assertEquals(ShazamRateLimiter.WaitKind.TRANSIENT, kinds.first())
        assertEquals(2 to 0, ShazamRateLimiter.stats())
    }

    @Test fun statsForgetAfterTenMinutes() = RateLimiterTest.fake { now ->
        repeat(3) { ShazamRateLimiter.acquire(); ShazamRateLimiter.onSuccess() }
        assertEquals(3, ShazamRateLimiter.stats().first)
        now[0] += 11 * 60_000L
        assertEquals(0 to 0, ShazamRateLimiter.stats())
    }

    /** Every Shazam HTTP call in the app sources goes through the limiter (no bypass). */
    @Test fun noShazamCallBypassesTheLimiter() {
        val root = java.io.File("src/main/java").takeIf { it.exists() } ?: java.io.File("app/src/main/java")
        val offenders = root.walkTopDown().filter { it.extension == "kt" }.flatMap { f ->
            f.readLines().mapIndexedNotNull { i, line ->
                val l = line.trim()
                if ((l.contains("client.recognize(") || l.contains("ShazamClient().recognize(")) &&
                    !l.contains("ShazamRateLimiter") && f.name != "ShazamClient.kt") "${f.name}:${i + 1}: $l" else null
            }
        }.toList()
        // Allowed: the two send functions handed to the limiter (Pipeline.shazamSend, full scan's send lambda).
        val allowed = offenders.filter { it.startsWith("Pipeline.kt") || it.startsWith("BatchManager.kt") }
        assertEquals("unexpected direct Shazam calls: $offenders", offenders.size, allowed.size)
        assertTrue(offenders.size <= 2)
    }
}
