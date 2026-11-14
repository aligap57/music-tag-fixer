package ir.musictag.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class MaxSamplesTest {
    private val rate = 16000

    /** [seconds] of music (the 16 kHz preview clip tiled), loud everywhere. */
    private fun loudAudio(seconds: Int): PcmAudioSource {
        val f = File(javaClass.classLoader!!.getResource("preview_16k.s16")!!.toURI())
        val b = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val clip = ShortArray(b.remaining()).also { b.get(it) }
        val out = ShortArray(seconds * rate)
        var i = 0
        while (i < out.size) { val n = minOf(clip.size, out.size - i); System.arraycopy(clip, 0, out, i, n); i += n }
        return PcmAudioSource(out)
    }

    private data class Run(val calls: Int, val samples: Int, val logs: List<String>, val info: TrackInfo?)

    private fun runIdentify(seconds: Int, cap: Int?, longFile: Boolean = false, send: () -> TrackInfo? = { null }): Run {
        val logs = ArrayList<String>()
        val report = RecognitionReport()
        var calls = 0
        val info = ShazamSampler.identify(
            loudAudio(seconds), null, report, { logs.add(it) }, longFile = longFile,
            send = { calls++; send() }, maxSamples = cap,
        )
        return Run(calls, report.shazamSamples, logs, info)
    }

    private fun <T> fast(block: () -> T): T = RateLimiterTest.fake { _ -> block() }

    @Test fun effectiveCapAutoAndLongFile() {
        assertEquals(null, ShazamSampler.effectiveSampleCap(null, longFile = false))
        assertEquals(1, ShazamSampler.effectiveSampleCap(1, longFile = false))
        assertEquals(7, ShazamSampler.effectiveSampleCap(7, longFile = false))
        assertEquals(7, ShazamSampler.effectiveSampleCap(99, longFile = false))
        assertEquals(2, ShazamSampler.effectiveSampleCap(null, longFile = true))
        assertEquals(1, ShazamSampler.effectiveSampleCap(1, longFile = true))
        assertEquals(2, ShazamSampler.effectiveSampleCap(7, longFile = true))
    }

    @Test fun autoOnShortTrackSendsThreeNormalsAndTwo12s() = fast {
        // < 4 min: 3 positions (use 3 min so the windows do not overlap and collapse).
        // All loud, then two 12 s retries = 5.
        val r = runIdentify(180, cap = null)
        assertNull(r.info)
        assertEquals(5, r.calls)
        assertEquals(5, r.samples)
        assertEquals(3, r.logs.count { it.startsWith("shazam @") && "quiet" !in it && "no match" in it })
        assertEquals(2, r.logs.count { "12s" in it })
        assertFalse(r.logs.any { "sample cap" in it })
    }

    @Test fun autoOnLongTrackSendsFiveNormalsAndTwo12s() = fast {
        // > 4 min: 5 positions + two 12 s = 7, the Auto ceiling mentioned in Settings.
        val r = runIdentify(300, cap = null)
        assertEquals(7, r.calls)
        assertEquals(7, r.samples)
        assertEquals(2, r.logs.count { "12s" in it })
        assertFalse(r.logs.any { "sample cap" in it })
    }

    @Test fun cap1SendsOnlyOneRequestAndLogs() = fast {
        val r = runIdentify(300, cap = 1)
        assertEquals(1, r.calls)
        assertEquals(1, r.samples)
        assertTrue(r.logs.any { "sample cap 1 reached after 1 request" in it })
        assertFalse(r.logs.any { "12s" in it })
    }

    @Test fun cap2StopsBefore12s() = fast {
        val r = runIdentify(300, cap = 2)
        assertEquals(2, r.calls)
        assertEquals(2, r.samples)
        assertEquals(0, r.logs.count { "12s" in it })
        assertTrue(r.logs.any { "sample cap 2 reached after 2 request" in it })
    }

    @Test fun leftoverBudgetGoesTo12sAfterNormals() = fast {
        // Short track (3 min): 3 well-separated normal positions, cap 4 → one 12 s retry, not two.
        val r = runIdentify(180, cap = 4)
        assertEquals(4, r.calls)
        assertEquals(4, r.samples)
        assertEquals(3, r.logs.count { it.startsWith("shazam @") && "quiet" !in it && "no match" in it })
        assertEquals(1, r.logs.count { "12s" in it })
        assertTrue(r.logs.any { "sample cap 4 reached after 4 request" in it })
    }

    @Test fun cap7MatchesAutoOnLongTrack() = fast {
        val r = runIdentify(300, cap = 7)
        assertEquals(7, r.calls)
        assertEquals(2, r.logs.count { "12s" in it })
        // No leftover work, so no "cap reached / stopping" line is required.
    }

    @Test fun firstMatchStopsEvenWithHigherCap() = fast {
        var n = 0
        val r = runIdentify(300, cap = 3) {
            n++
            if (n == 2) TrackInfo(title = "T", artist = "A", source = "shazam") else null
        }
        assertEquals("T", r.info?.title)
        assertEquals(2, r.calls)
        assertFalse(r.logs.any { "sample cap" in it })
    }

    @Test fun rateLimitRetriesOfSameSampleDoNotCount() = fast {
        var http = 0
        val logs = ArrayList<String>()
        val report = RecognitionReport()
        val info = ShazamSampler.identify(loudAudio(60), null, report, { logs.add(it) },
            send = {
                http++
                if (http == 1) throw ShazamException("Shazam HTTP 429", 429) else null
            }, maxSamples = 1)
        assertNull(info)
        // One 429 then a no-match on the same sample (not a second position).
        assertEquals(2, http)
        assertEquals(1, report.shazamSamples)
        assertTrue(logs.any { "sample cap 1 reached after 1 request" in it })
    }

    @Test fun longFileUsesMinOfCapAndTwo() = fast {
        val auto = runIdentify(20 * 60, cap = null, longFile = true)
        assertEquals(2, auto.calls)
        assertFalse(auto.logs.any { "sample cap" in it })

        val seven = runIdentify(20 * 60, cap = 7, longFile = true)
        assertEquals(2, seven.calls)
        assertFalse(seven.logs.any { "sample cap" in it })

        val one = runIdentify(20 * 60, cap = 1, longFile = true)
        assertEquals(1, one.calls)
        assertEquals(1, one.samples)
        assertTrue(one.logs.any { "sample cap 1 reached after 1 request" in it })
    }
}
