package ir.musictag.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.net.ServerSocket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CancellationException
import kotlin.concurrent.thread

class CancellationTest {
    private fun res(name: String) = File(javaClass.classLoader!!.getResource(name)!!.toURI())
    private fun pcm(name: String): ShortArray {
        val sb = ByteBuffer.wrap(res(name).readBytes()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        return ShortArray(sb.remaining()).also { sb.get(it) }
    }

    /** Starts [block] in blockingCancellable, cancels after [afterMs], returns ms until it actually stopped. */
    private fun stopLatency(afterMs: Long, block: (CancelToken) -> Any?): Long = runBlocking(Dispatchers.Default) {
        val d = async { blockingCancellable(block) }
        delay(afterMs)
        val t0 = System.nanoTime()
        d.cancel()
        try { d.await(); fail("should have been cancelled") } catch (e: CancellationException) { }
        d.join()
        (System.nanoTime() - t0) / 1_000_000
    }

    @Test
    fun hangingHttpCallStopsQuickly() {
        val server = ServerSocket(0)
        val accepted = ArrayList<java.net.Socket>()
        thread(isDaemon = true) { try { while (true) accepted.add(server.accept()) } catch (_: Exception) {} }
        val ms = stopLatency(300) { Http.request("http://127.0.0.1:${server.localPort}/never", timeoutMs = 60_000) }
        println("hanging HTTP stopped after $ms ms")
        assertTrue(ms < 2000)
        server.close()
    }

    @Test
    fun fingerprintLoopsStopQuickly() {
        val rnd = java.util.Random(3)
        val hour = ShortArray(3600 * 11025) { (rnd.nextGaussian() * 2000).toInt().toShort() }
        val ms1 = stopLatency(200) { Chromaprint.rawFingerprint(hour) }
        val ms2 = stopLatency(200) { ShazamSignature.fingerprint(hour) }
        val ms3 = stopLatency(200) { val r = Resampler(44100); r.push(FloatArray(44100 * 900)); r.finish() }
        println("chromaprint stopped after $ms1 ms, shazam signature after $ms2 ms, resampler after $ms3 ms")
        assertTrue(ms1 < 1000 && ms2 < 1000 && ms3 < 1000)
    }

    @Test
    fun retrySleepsStopQuickly() {
        val ms = stopLatency(200) { CancelToken.sleep(60_000) }
        println("sleep stopped after $ms ms")
        assertTrue(ms < 500)
    }

    @Test
    fun fullPipelineStopsQuicklyMidRecognition() {
        val pcm16 = pcm("preview_16k.s16")
        val audio = object : AudioSource {
            override fun window16k(position: Double): ShortArray {
                val c = (pcm16.size * position).toInt(); val h = 7 * 16000
                return pcm16.copyOfRange(maxOf(0, c - h), minOf(pcm16.size, c + h))
            }
            override fun head11k(seconds: Int) = pcm("preview_11k_120s.s16")
        }
        for (after in listOf(150L, 600L, 1500L)) {
            val ms = stopLatency(after) {
                val info = Recognizer.identifyWithFallbacks(audio, SongHints("Gloria Gaynor - I Will Survive.mp3", null, null, 198), ServiceKeys())
                if (info != null) Recognizer.enrichAndFetchCover(info, SimpleCoverNormalizer)
                // If everything already finished, keep going so there is something to cancel.
                CancelToken.sleep(60_000)
            }
            println("pipeline cancelled at +$after ms stopped after $ms ms")
            assertTrue(ms < 2000)
        }
    }

    @Test
    fun catchAllBlocksDoNotSwallowCancellation() {
        val token = CancelToken().apply { cancel() }
        val noise = object : AudioSource {
            override fun window16k(position: Double) = ShortArray(14 * 16000)
            override fun head11k(seconds: Int) = ShortArray(seconds * 11025)
        }
        try {
            CancelToken.runWith(token) { Recognizer.identifyWithFallbacks(noise, SongHints("a - b.mp3", null, null, 100), ServiceKeys("k", "t", "h", "a", "s")) }
            fail("identifyWithFallbacks swallowed the cancellation")
        } catch (e: OperationCancelledException) { }
        try {
            CancelToken.runWith(token) { Recognizer.enrichAndFetchCover(TrackInfo(title = "I Will Survive", artist = "Gloria Gaynor"), SimpleCoverNormalizer) }
            fail("enrichAndFetchCover swallowed the cancellation")
        } catch (e: OperationCancelledException) { }
    }
}
