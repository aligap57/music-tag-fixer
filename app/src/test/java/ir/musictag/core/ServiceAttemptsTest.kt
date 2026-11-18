package ir.musictag.core

import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class ServiceAttemptsTest {
    private val rate = 16000
    @After fun cleanup() { Recognizer.shazamOverride = null; ShazamRateLimiter.reset(null) }

    private fun music(seconds: Int): ShortArray {
        val f = File(javaClass.classLoader!!.getResource("preview_16k.s16")!!.toURI())
        val b = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val clip = ShortArray(b.remaining()).also { b.get(it) }
        val out = ShortArray(seconds * rate)
        var i = 0
        while (i < out.size) { val n = minOf(clip.size, out.size - i); System.arraycopy(clip, 0, out, i, n); i += n }
        return out
    }

    /** A file whose decoder fails everywhere (what some VBR mp3 / m4a do on the phone). */
    private object DeadAudio : AudioSource {
        override fun window16k(position: Double): ShortArray? = null
        override fun head11k(seconds: Int): ShortArray? = null
        override val durationSec: Double = 200.0
        override fun pcm16k(startSec: Double, seconds: Double): ShortArray? = null
    }

    /** Seeking to the middle fails, but the start decodes. */
    private class MidFileBroken(private val pcm: ShortArray) : AudioSource {
        private val inner = PcmAudioSource(pcm)
        override fun window16k(position: Double): ShortArray? = if (position == 0.0) inner.window16k(0.0) else null
        override fun head11k(seconds: Int): ShortArray? = null
        override val durationSec: Double = pcm.size.toDouble() / 16000
        override fun pcm16k(startSec: Double, seconds: Double): ShortArray? = if (startSec <= 0.0) inner.pcm16k(0.0, seconds) else null
    }

    private fun run(audio: AudioSource, keys: ServiceKeys, long: Boolean = false, hints: SongHints = SongHints("", null, null, 200)): Pair<TrackInfo?, RecognitionReport> {
        val report = RecognitionReport()
        var r: TrackInfo? = null
        RateLimiterTest.fake { _ ->
            // A service error (or network error) is rethrown at the end when nothing matched; the report still has it.
            try { r = Recognizer.identifyWithFallbacks(audio, hints, keys, report, longFile = long) } catch (_: Exception) {}
        }
        return r to report
    }

    private fun outcome(report: RecognitionReport, id: String) = report.attempts.firstOrNull { it.id == id }

    @Test fun auddIsNeverSilentlySkippedWhenNoSample() {
        Recognizer.shazamOverride = { null }
        val (r, report) = run(DeadAudio, ServiceKeys(auddToken = "tok", acrHost = "h", acrAccessKey = "k", acrSecret = "s"))
        assertNull(r)
        val a = outcome(report, "audd")!!
        assertEquals(AttemptOutcome.SKIPPED, a.outcome); assertEquals("no_sample", a.reason)
        val c = outcome(report, "acrcloud")!!
        assertEquals(AttemptOutcome.SKIPPED, c.outcome); assertEquals("no_sample", c.reason)
        // Skipped services are not counted as "tried".
        assertFalse("audd" in report.tried)
    }

    @Test fun sampleFallsBackToOtherPositions() {
        val audio = MidFileBroken(music(200))
        val wav = FallbackSample.wav(audio, SongHints("", null, null, 200), RecognitionReport())
        assertNotNull(wav)
        assertTrue(wav!!.size > 44 + rate * 2) // at least 1 s of audio
    }

    @Test fun sampleReusesWindowAlreadyDecodedForShazam() {
        val report = RecognitionReport()
        report.keepFallbackPcm(music(14))
        val wav = FallbackSample.wav(DeadAudio, SongHints("", null, null, 200), report)
        assertNotNull(wav)
        assertEquals(44 + 12 * rate * 2, wav!!.size)
    }

    @Test fun noSampleAtAllReturnsNull() {
        assertNull(FallbackSample.wav(DeadAudio, SongHints("", null, null, 200), RecognitionReport()))
    }

    @Test fun missingKeysAreListedAsSkipped() {
        Recognizer.shazamOverride = { null }
        val (r, report) = run(PcmAudioSource(music(120)), ServiceKeys())
        assertNull(r)
        assertEquals("no_key", outcome(report, "acoustid")!!.reason)
        assertEquals("no_key", outcome(report, "audd")!!.reason)
        assertEquals("no_key", outcome(report, "acrcloud")!!.reason)
        assertEquals(AttemptOutcome.NO_MATCH, outcome(report, "shazam")!!.outcome)
        assertEquals(AttemptOutcome.NO_MATCH, outcome(report, "text")!!.outcome)
    }

    @Test fun incompleteAcrKeyIsReported() {
        Recognizer.shazamOverride = { null }
        val (_, report) = run(PcmAudioSource(music(120)), ServiceKeys(acrHost = "host"))
        assertEquals("incomplete_key", outcome(report, "acrcloud")!!.reason)
    }

    @Test fun auddIsCalledWhenSampleExists() {
        Recognizer.shazamOverride = { null }
        // Bogus token: AudD answers error 900 (or the network is down) -> ERROR; never SKIPPED / silently null.
        val (_, report) = run(PcmAudioSource(music(120)), ServiceKeys(auddToken = " bogus-token "))
        val a = outcome(report, "audd")!!
        assertTrue("got ${a.outcome}", a.outcome == AttemptOutcome.ERROR || a.outcome == AttemptOutcome.NO_MATCH)
        assertTrue("audd" in report.tried)
    }

    @Test fun longFileListsSkippedServices() {
        Recognizer.shazamOverride = { null }
        val (_, report) = run(PcmAudioSource(music(120)), ServiceKeys(auddToken = "t"), long = true)
        assertTrue(report.probablyMix)
        assertEquals("long_file", outcome(report, "audd")!!.reason)
        assertEquals(AttemptOutcome.SKIPPED, outcome(report, "text")!!.outcome)
    }
}
