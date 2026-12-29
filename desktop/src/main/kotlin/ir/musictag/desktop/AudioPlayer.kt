package ir.musictag.desktop

import java.io.File
import java.io.InputStream
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine

/**
 * Plays mp3 / m4a / flac on the JVM: the bundled ffmpeg decodes to 44.1 kHz stereo 16-bit PCM on a pipe, the
 * [Equalizer] and volume are applied in-process, and the samples go to a javax.sound [SourceDataLine]. Seeking
 * restarts ffmpeg with `-ss`. Without an audio device (CI, Xvfb) or with MTF_AUDIO_SINK=null a real-time paced
 * null sink is used, so position, end-of-track and the queue still behave the same.
 */
class AudioPlayer(private val ffmpegPath: () -> String?) {
    companion object {
        const val RATE = 44_100
        const val FRAME_BYTES = 4
    }

    interface Listener {
        fun onEnded()
        fun onError(message: String)
    }

    var listener: Listener? = null
    val equalizer = Equalizer()
    @Volatile var volume = 1f
    /** Extra gain for the sleep-timer fade (1 = none). */
    @Volatile var fade = 1f

    @Volatile var file: File? = null; private set
    @Volatile var playing = false; private set
    @Volatile var durationMs = 0L

    private val lock = Object()
    private var sink: Sink? = null
    private var worker: Thread? = null
    private var proc: Process? = null
    @Volatile private var generation = 0
    @Volatile private var segmentStartMs = 0L
    @Volatile private var baseFrames = 0L
    @Volatile private var pausedPosMs = 0L
    @Volatile private var ended = false

    val sinkName: String get() = sink?.name ?: "none"

    fun positionMs(): Long {
        val s = sink ?: return pausedPosMs
        if (!playing) return pausedPosMs
        val played = (s.playedFrames() - baseFrames).coerceAtLeast(0)
        val pos = segmentStartMs + played * 1000 / RATE
        return if (durationMs > 0) pos.coerceAtMost(durationMs) else pos
    }

    fun load(f: File, durationMs: Long, startMs: Long = 0, play: Boolean = true) {
        stopWorker()
        file = f
        this.durationMs = durationMs
        pausedPosMs = startMs
        ended = false
        if (play) startAt(startMs) else playing = false
    }

    fun onRenamed(old: File, renamed: File, current: Boolean) {
        synchronized(lock) {
            val f = file ?: return
            if (f.absolutePath == old.absolutePath || (current && f.name == old.name)) file = renamed
        }
    }

    fun play() {
        if (playing || file == null) return
        if (ended) { pausedPosMs = 0; ended = false }
        startAt(pausedPosMs)
    }

    fun pause() {
        if (!playing) return
        pausedPosMs = positionMs()
        stopWorker()
    }

    fun toggle() = if (playing) pause() else play()

    fun seek(ms: Long) {
        val target = ms.coerceIn(0, if (durationMs > 0) durationMs else Long.MAX_VALUE)
        ended = false
        if (playing) startAt(target) else pausedPosMs = target
    }

    fun stop() {
        stopWorker()
        pausedPosMs = 0
        file = null
    }

    fun close() {
        stopWorker()
        synchronized(lock) { sink?.close(); sink = null }
    }

    private fun ensureSink(): Sink = synchronized(lock) {
        sink ?: openSink().also { sink = it }
    }

    private fun openSink(): Sink {
        if (System.getenv("MTF_AUDIO_SINK") == "null" || System.getProperty("mtf.audio.sink") == "null") return NullSink()
        return try { JavaSoundSink() } catch (e: Throwable) {
            System.err.println("No audio device ($e); using the null sink")
            NullSink()
        }
    }

    private fun stopWorker() {
        generation++
        playing = false
        proc?.destroyForcibly()
        proc = null
        worker?.let { w -> if (w !== Thread.currentThread()) { w.interrupt(); runCatching { w.join(1500) } } }
        worker = null
        sink?.let { runCatching { it.stopAndFlush() } }
    }

    private fun startAt(ms: Long) {
        stopWorker()
        val f = file ?: return
        val ff = ffmpegPath() ?: run { listener?.onError(S.ffmpegMissing); return }
        val s = ensureSink()
        val gen = generation
        segmentStartMs = ms
        baseFrames = s.playedFrames()
        pausedPosMs = ms
        playing = true
        val p = try {
            ProcessBuilder(
                ff, "-nostdin", "-v", "error", "-ss", "%.3f".format(java.util.Locale.ROOT, ms / 1000.0), "-i", f.absolutePath,
                "-vn", "-f", "s16le", "-acodec", "pcm_s16le", "-ac", "2", "-ar", RATE.toString(), "-",
            ).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        } catch (e: Exception) {
            playing = false
            listener?.onError(errorText(e))
            return
        }
        proc = p
        s.start()
        worker = Thread({ pump(p.inputStream, s, gen) }, "mtf-audio").apply { isDaemon = true; start() }
    }

    private fun pump(input: InputStream, s: Sink, gen: Int) {
        val buf = ByteArray(4096)
        var carry = 0
        var any = false
        try {
            while (gen == generation) {
                val n = input.read(buf, carry, buf.size - carry)
                if (n < 0) break
                val total = carry + n
                val usable = total - total % FRAME_BYTES
                if (usable > 0) {
                    equalizer.process(buf, usable, volume * fade)
                    s.write(buf, 0, usable) { gen == generation }
                    any = true
                }
                carry = total - usable
                if (carry > 0) System.arraycopy(buf, usable, buf, 0, carry)
            }
            if (gen != generation) return
            s.drain { gen == generation }
            if (gen != generation) return
            playing = false
            ended = true
            pausedPosMs = if (durationMs > 0) durationMs else positionMs()
            if (!any) listener?.onError(S.playFailed) else listener?.onEnded()
        } catch (_: InterruptedException) {
        } catch (e: Exception) {
            if (gen == generation) {
                playing = false
                listener?.onError(errorText(e))
            }
        }
    }

    interface Sink {
        val name: String
        fun start()
        fun write(b: ByteArray, off: Int, len: Int, alive: () -> Boolean)
        fun drain(alive: () -> Boolean)
        fun stopAndFlush()
        fun playedFrames(): Long
        fun close()
    }

    private class JavaSoundSink : Sink {
        private val format = AudioFormat(RATE.toFloat(), 16, 2, true, false)
        private val line: SourceDataLine = AudioSystem.getSourceDataLine(format).apply { open(format, RATE * FRAME_BYTES / 4) }
        override val name = "javax.sound"
        override fun start() = line.start()
        override fun write(b: ByteArray, off: Int, len: Int, alive: () -> Boolean) {
            var o = off; var left = len
            while (left > 0 && alive()) {
                val w = line.write(b, o, left)
                o += w; left -= w
            }
        }
        override fun drain(alive: () -> Boolean) {
            while (alive() && line.available() < line.bufferSize) Thread.sleep(20)
        }
        override fun stopAndFlush() { line.stop(); line.flush() }
        override fun playedFrames(): Long = line.longFramePosition
        override fun close() { runCatching { line.close() } }
    }

    /** No device: consumes PCM in real time (so the UI clock, lyrics and queue advance as with speakers). */
    class NullSink : Sink {
        override val name = "null"
        private var written = 0L
        @Volatile private var startedAtNs = 0L
        @Volatile private var framesAtStart = 0L
        @Volatile private var running = false
        private var playedBefore = 0L

        override fun start() {
            playedBefore = playedFrames()
            written = playedBefore
            framesAtStart = playedBefore
            startedAtNs = System.nanoTime()
            running = true
        }

        override fun write(b: ByteArray, off: Int, len: Int, alive: () -> Boolean) {
            written += len / FRAME_BYTES
            // Keep at most ~150 ms ahead of the clock, like a sound card buffer.
            while (alive() && running) {
                val aheadMs = (written - playedFrames()) * 1000 / RATE
                if (aheadMs <= 150) break
                Thread.sleep(minOf(50L, aheadMs - 150 + 1))
            }
        }

        override fun drain(alive: () -> Boolean) {
            while (alive() && running && playedFrames() < written) Thread.sleep(20)
        }

        override fun stopAndFlush() {
            playedBefore = playedFrames()
            running = false
        }

        override fun playedFrames(): Long {
            if (!running) return playedBefore
            val elapsed = (System.nanoTime() - startedAtNs) * RATE / 1_000_000_000L
            return minOf(framesAtStart + elapsed, maxOf(written, framesAtStart))
        }

        override fun close() { running = false }
    }
}
