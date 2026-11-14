package ir.musictag.desktop

import ir.musictag.core.ShazamSignature
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.sin

class FfmpegSmokeTest {
    @Test
    fun decodesSineMp3To16kPcm() {
        val ffmpeg = Ffmpeg.path()
        assumeTrue("ffmpeg needed", ffmpeg != null)
        val dir = File(System.getProperty("java.io.tmpdir"), "mtf-smoke").apply { mkdirs() }
        val wav = File(dir, "sine.wav")
        val mp3 = File(dir, "sine.mp3")
        // 3 s 440 Hz stereo 44.1 kHz wav, then mp3
        val seconds = 3
        val rate = 44100
        val samples = seconds * rate
        val bytes = ByteArray(samples * 4)
        var i = 0
        var s = 0
        while (s < samples) {
            val v = (sin(2 * Math.PI * 440 * s / rate) * 20000).toInt().toShort()
            bytes[i++] = (v.toInt() and 0xFF).toByte()
            bytes[i++] = (v.toInt() shr 8).toByte()
            bytes[i++] = (v.toInt() and 0xFF).toByte()
            bytes[i++] = (v.toInt() shr 8).toByte()
            s++
        }
        // Write a raw pcm and let ffmpeg wrap it.
        val raw = File(dir, "sine.s16le")
        raw.writeBytes(bytes)
        val wrap = ProcessBuilder(
            ffmpeg, "-v", "error", "-y",
            "-f", "s16le", "-ar", "44100", "-ac", "2", "-i", raw.path,
            mp3.path,
        ).inheritIO().start()
        assertTrue("ffmpeg encode failed", wrap.waitFor() == 0 && mp3.length() > 0)

        val audio = FfmpegAudioSource(mp3, ffmpeg!!)
        val pcm = audio.pcm16k(0.0, 3.0)
        checkNotNull(pcm)
        // 16 kHz * 3 s, allow a small encoder pad
        assertTrue("pcm size ${pcm.size}", abs(pcm.size - 16_000 * 3) < 4_000)
        val rms = kotlin.math.sqrt(pcm.map { it.toDouble() * it } .average())
        assertTrue("expected audible sine, rms=$rms", rms > 100)
        val fp = ShazamSignature.fingerprint(pcm)
        assertTrue("fingerprint should encode", fp.encode().isNotEmpty())
    }
}
