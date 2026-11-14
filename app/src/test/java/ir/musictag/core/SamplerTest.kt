package ir.musictag.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder

class SamplerTest {
    private val rate = 16000
    private fun res(name: String) = File(javaClass.classLoader!!.getResource(name)!!.toURI())
    private fun s16(f: File): ShortArray {
        val sb = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        return ShortArray(sb.remaining()).also { sb.get(it) }
    }
    /** [totalSec] of very quiet noise (~-66 dBFS) with [clip] inserted at [atSec]. */
    private fun quietAround(clip: ShortArray, totalSec: Int, atSec: Double): ShortArray {
        val rnd = java.util.Random(7)
        val out = ShortArray(totalSec * rate) { (rnd.nextGaussian() * 16).toInt().toShort() }
        System.arraycopy(clip, 0, out, (atSec * rate).toInt(), clip.size)
        return out
    }
    private val client = ShazamClient()
    private fun send(fp: ShazamSignature.Fingerprint) = ShazamClient.parse(client.recognize(fp))

    @Test
    fun positionsScaleWithDuration() {
        assertEquals(listOf(0.5, 0.3, 0.7), ShazamSampler.positions(180.0))
        assertEquals(listOf(0.5, 0.3, 0.7, 0.15, 0.85), ShazamSampler.positions(588.0))
    }

    @Test
    fun loudestWindowIsFoundOffline() {
        val clip = s16(res("preview_16k.s16")).copyOfRange(80 * rate, 110 * rate)
        val pcm = quietAround(clip, 600, 302.0) // naive centered 10 s (295–305) would be 70 % silence
        val scan = PcmAudioSource(pcm).pcm16k(285.0, 30.0)
        val pick = ShazamSampler.loudest(scan, 285.0)!!
        println("pick t=${pick.startSec}s ${pick.db} dB")
        assertTrue(pick.startSec >= 302.0 && pick.startSec <= 305.0)
        assertTrue(pick.db > -40)
        val quiet = ShazamSampler.loudest(PcmAudioSource(pcm).pcm16k(0.0, 30.0), 0.0)!!
        assertTrue("quiet ${quiet.db}", quiet.db < ShazamSampler.QUIET_DB)
    }

    @Test
    fun quietLongFileLiveShazamFindsTheSong() {
        val clip = s16(res("preview_16k.s16")).copyOfRange(80 * rate, 110 * rate) // 30 s of the song
        val audio = PcmAudioSource(quietAround(clip, 600, 302.0))
        val report = RecognitionReport()
        val info = ShazamSampler.identify(audio, null, report, { println("  $it") }, send = ::send)
        println("quiet-wrapped sample -> ${info?.artist} - ${info?.title}; sent=${report.shazamSamples} quietSkipped=${report.quietSkipped}")
        assertNotNull(info)
        assertEquals(1, report.shazamSamples) // middle position already lands on the music
        val audio2 = PcmAudioSource(quietAround(clip, 600, 175.0)) // only the 30 % position hears it
        val r2 = RecognitionReport()
        val info2 = ShazamSampler.identify(audio2, null, r2, { println("  $it") }, send = ::send)
        println("off-center -> ${info2?.artist} - ${info2?.title}; sent=${r2.shazamSamples} quietSkipped=${r2.quietSkipped}")
        assertNotNull(info2)
        assertEquals(1, r2.shazamSamples); assertEquals(1, r2.quietSkipped)
        // Between the standard positions (at 40 %): every standard window is quiet, the extra scan finds it.
        val r3 = RecognitionReport()
        val info3 = ShazamSampler.identify(PcmAudioSource(quietAround(clip, 600, 235.0)), null, r3, { println("  $it") }, send = ::send)
        println("between positions -> ${info3?.artist} - ${info3?.title}; sent=${r3.shazamSamples} quietSkipped=${r3.quietSkipped}")
        assertNotNull(info3); assertEquals(5, r3.quietSkipped); assertEquals(1, r3.shazamSamples)
    }

    @Test
    fun metallicaToLiveIsToDieLive() {
        assumeTrue("ffmpeg needed", File("/usr/bin/ffmpeg").exists())
        val q = URLEncoder.encode("metallica to live is to die", "UTF-8")
        val js = org.json.JSONObject(Http.request("https://itunes.apple.com/search?term=$q&entity=song&limit=5").text)
        val r = (0 until js.getJSONArray("results").length()).map { js.getJSONArray("results").getJSONObject(it) }
            .first { it.optString("trackName") == "To Live Is to Die" && it.optString("artistName") == "Metallica" }
        val m4a = File.createTempFile("met", ".m4a"); m4a.writeBytes(Http.request(r.getString("previewUrl"), maxBytes = 5 shl 20).body)
        val raw = File.createTempFile("met", ".s16")
        assertEquals(0, ProcessBuilder("ffmpeg", "-loglevel", "error", "-y", "-i", m4a.path, "-ac", "1", "-ar", "16000", "-f", "s16le", raw.path).start().waitFor())
        val clip = s16(raw)
        println("Metallica preview: ${clip.size / rate} s, track ${r.optLong("trackTimeMillis") / 1000} s")
        // Real track length 9:48; place the preview at 40 % inside near-silence of the same length.
        val audio = PcmAudioSource(quietAround(clip, 588, 0.4 * 588 - 5))
        val report = RecognitionReport()
        val info = ShazamSampler.identify(audio, null, report, { println("  $it") }, send = ::send)
        println("Metallica -> ${info?.artist} - ${info?.title}; sent=${report.shazamSamples} quietSkipped=${report.quietSkipped}")
        assertNotNull(info)
        assertTrue(info!!.title!!.contains("To Live Is To Die", ignoreCase = true))
        m4a.delete(); raw.delete()
    }

    @Test
    fun networkErrorStopsImmediately() {
        val clip = s16(res("preview_16k.s16"))
        var calls = 0
        try {
            ShazamSampler.identify(PcmAudioSource(quietAround(clip, 600, 100.0)), null) { calls++; throw java.net.UnknownHostException("amp.shazam.com") }
            fail("expected network error")
        } catch (e: ServiceNetworkException) {
            assertEquals("Shazam", e.service); assertTrue(e.cause is java.net.UnknownHostException)
        }
        assertEquals(1, calls)
        // A no-match on every sample is "no match", not an error.
        calls = 0
        val rep = RecognitionReport()
        val none = ShazamSampler.identify(PcmAudioSource(clip), null, rep) { calls++; null }
        assertEquals(null, none); println("no-match calls=$calls"); assertEquals(rep.shazamSamples, calls); assertTrue(calls >= 2)
    }

    @Test
    fun rateLimitWaitsThenReportsNetworkError() {
        val clip = s16(res("preview_16k.s16"))
        RateLimiterTest.fake {
            var calls = 0
            val waits = ArrayList<Long>()
            try {
                ShazamSampler.identify(PcmAudioSource(clip), null, onWait = { waits.add(it) }) { calls++; throw ShazamException("Shazam HTTP 429", 429) }
                fail()
            } catch (e: ServiceNetworkException) { }
            assertEquals(ShazamSampler.maxRateLimitRetries + 1, calls)
            assertTrue("waits $waits", waits.any { it >= 30_000 })
            calls = 0
            val ok = ShazamSampler.identify(PcmAudioSource(clip), null) {
                calls++; if (calls == 1) throw ShazamException("Shazam HTTP 429", 429) else TrackInfo(title = "T", artist = "A")
            }
            assertEquals("T", ok?.title)
        }
    }

    @Test
    fun soundFoldersAreRecognized() {
        val r = ir.musictag.app.MusicRepository
        assertTrue(r.isSoundPath("/storage/emulated/0/Ringtones/To Live Is to Die.mp3"))
        assertTrue(r.isSoundPath("/storage/emulated/0/Notifications/ding.mp3"))
        assertTrue(r.isSoundPath("/storage/emulated/0/Alarms/a.m4a"))
        assertTrue(r.isSoundPath("/storage/emulated/0/Recordings/Call/x.m4a"))
        assertTrue(!r.isSoundPath("/storage/emulated/0/Music/Metallica/To Live Is to Die.mp3"))
        assertTrue(!r.isSoundPath(null))
    }
}
