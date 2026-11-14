package ir.musictag.core

import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class LongFileTest {
    private val rate = 16000
    @After fun cleanup() { Recognizer.shazamOverride = null; ShazamRateLimiter.reset(null) }

    /** [minutes] of music (the 16 kHz preview clip tiled), loud everywhere. */
    private fun longAudio(minutes: Int): PcmAudioSource {
        val f = File(javaClass.classLoader!!.getResource("preview_16k.s16")!!.toURI())
        val b = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val clip = ShortArray(b.remaining()).also { b.get(it) }
        val out = ShortArray(minutes * 60 * rate)
        var i = 0
        while (i < out.size) { val n = minOf(clip.size, out.size - i); System.arraycopy(clip, 0, out, i, n); i += n }
        return PcmAudioSource(out)
    }

    private fun fastLimiter(block: () -> Unit) { RateLimiterTest.fake { _ -> block() } }

    @Test fun twoSamplesThenProbablyMixWithoutFallbacks() = fastLimiter {
        val audio = longAudio(20)
        var shazam = 0
        Recognizer.shazamOverride = { shazam++; null }
        val report = RecognitionReport()
        val hints = SongHints("Some DJ - Live Set 2024.mp3", null, null, 1200)
        // Keys present: the fallbacks would be tried for a normal song; none may run here (no network in this test).
        val keys = ServiceKeys(acoustIdKey = "x", auddToken = "y")
        val r = Recognizer.identifyWithFallbacks(audio, hints, keys, report, longFile = true)
        assertNull(r)
        assertEquals(2, shazam)
        assertEquals(2, report.shazamSamples)
        assertTrue(report.probablyMix)
        assertEquals(listOf("shazam"), report.tried.toList())
    }

    @Test fun longFileSamplesAt30And60Percent() = fastLimiter {
        val starts = ArrayList<Double>()
        val report = RecognitionReport()
        val info = ShazamSampler.identify(longAudio(20), null, report, send = { null }, longFile = true)
        assertNull(info)
        assertEquals(2, report.shazamSamples)
        // Second request: stop on the first match.
        var n = 0
        val hit = ShazamSampler.identify(longAudio(20), null, RecognitionReport(), send = { n++; TrackInfo(title = "T", artist = "A", source = "shazam") }, longFile = true)
        assertNotNull(hit); assertEquals(1, n)
        val s = hit!!.sampleStartSec!!
        assertTrue("start $s", s in 330.0..390.0) // around 30 % of 1200 s
        starts.add(s)
    }

    @Test fun networkErrorIsNotAMix() = fastLimiter {
        Recognizer.shazamOverride = { throw java.io.IOException("timeout") }
        val report = RecognitionReport()
        try {
            Recognizer.identifyWithFallbacks(longAudio(15), SongHints("x.mp3", null, null, 900), ServiceKeys(), report, longFile = true)
            fail("expected a network error")
        } catch (e: ServiceNetworkException) { }
        assertFalse(report.probablyMix)
    }

    @Test fun hugeDurationMismatchRule() {
        assertTrue(MatchCheck.hugeDurationMismatch(240, 3600))      // 4-min track in a 1-h mix
        assertTrue(MatchCheck.hugeDurationMismatch(300, 780))       // 13 min vs 5: 2.6x and 8 min
        assertFalse(MatchCheck.hugeDurationMismatch(400, 780))      // < 2x
        assertFalse(MatchCheck.hugeDurationMismatch(200, 540))      // 2.7x but only 5.7 min longer
        assertFalse(MatchCheck.hugeDurationMismatch(null, 3600))
    }

    @Test fun longFileWithShortMatchGoesStraightToReview() {
        var confirms = 0; var texts = 0
        val first = TrackInfo(title = "Children", artist = "Robert Miles", source = "shazam")
        val out = Verifier.verify(first, SongHints("Robert Miles - Children.mp3", null, null, 3600), 3600,
            enrich = { it.catalogDurationSec = 240 }, confirm = { confirms++; null }, textSearch = { texts++; null }, longFile = true)
        assertTrue(out.needsReview); assertEquals(0, confirms); assertEquals(0, texts)
        assertEquals(listOf(first), out.candidates)
        // Normal-length song: unchanged 1.9 behaviour (fits the name, written).
        val normal = Verifier.verify(first.copy(), SongHints("Robert Miles - Children.mp3", null, null, 250), 250,
            enrich = { it.catalogDurationSec = 240 }, confirm = { confirms++; null }, textSearch = { null })
        assertFalse(normal.needsReview); assertEquals(0, confirms)
        // Long file whose match has a similar length (e.g. an extended 12-min track): normal check.
        val ext = Verifier.verify(first.copy(), SongHints("Robert Miles - Children.mp3", null, null, 760), 760,
            enrich = { it.catalogDurationSec = 740 }, confirm = { null }, textSearch = { null }, longFile = true)
        assertFalse(ext.needsReview)
    }

    @Test fun normalLengthSamplingUnchanged() {
        assertEquals(listOf(0.5, 0.3, 0.7, 0.15, 0.85), ShazamSampler.positions(1200.0))
        assertEquals(listOf(0.3, 0.6), ShazamSampler.LONG_FILE_POSITIONS.take(ShazamSampler.LONG_FILE_MAX_SAMPLES))
    }
}
