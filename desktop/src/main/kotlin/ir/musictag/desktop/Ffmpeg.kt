package ir.musictag.desktop

import ir.musictag.core.AudioSource
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit

object Ffmpeg {
    fun path(): String? {
        val resDir = System.getProperty("compose.application.resources.dir")
        if (!resDir.isNullOrBlank()) {
            val bundled = File(resDir, "ffmpeg")
            if (bundled.isFile) {
                bundled.setExecutable(true, false)
                if (bundled.canExecute()) return bundled.absolutePath
            }
        }
        System.getenv("FFMPEG")?.takeIf { File(it).isFile }?.let { return it }
        val path = System.getenv("PATH") ?: return "ffmpeg"
        for (dir in path.split(File.pathSeparator)) {
            val f = File(dir, "ffmpeg")
            if (f.isFile && f.canExecute()) return f.absolutePath
        }
        return null
    }

    fun requirePath(): String = path() ?: error(S.ffmpegMissing)

    fun available(): Boolean = path() != null

    fun durationSec(file: File): Double? = try {
        val pb = ProcessBuilder(
            requirePath(), "-v", "error", "-i", file.absolutePath,
            "-f", "null", "-",
        ).redirectOutput(ProcessBuilder.Redirect.PIPE).redirectError(ProcessBuilder.Redirect.PIPE)
        val p = pb.start()
        val err = p.errorStream.bufferedReader().readText()
        p.waitFor(30, TimeUnit.SECONDS)
        // Fallback: ffprobe-less parse of "Duration: HH:MM:SS.xx"
        val m = Regex("""Duration:\s*(\d+):(\d+):(\d+(?:\.\d+)?)""").find(err)
        if (m != null) {
            m.groupValues[1].toInt() * 3600 + m.groupValues[2].toInt() * 60 + m.groupValues[3].toDouble()
        } else null
    } catch (_: Exception) { null }
}

/** Decodes windows of a local file to 16 kHz / 11 025 Hz mono PCM with a bundled or PATH ffmpeg. */
class FfmpegAudioSource(private val file: File, private val ffmpeg: String, duration: Double? = null) : AudioSource {
    override val durationSec: Double? = duration ?: Ffmpeg.durationSec(file)

    override fun window16k(position: Double): ShortArray? {
        val dur = durationSec ?: return pcm16k(0.0, 14.0)
        val start = (position * dur - 7.0).coerceAtLeast(0.0)
        return pcm16k(start, 14.0)
    }

    override fun head11k(seconds: Int): ShortArray? = decode(11_025, 0.0, seconds.toDouble())

    override fun pcm16k(startSec: Double, seconds: Double): ShortArray? = decode(16_000, startSec, seconds)

    private fun decode(rate: Int, startSec: Double, seconds: Double): ShortArray? {
        if (seconds <= 0) return null
        ir.musictag.core.CancelToken.checkCurrent()
        val pb = ProcessBuilder(
            ffmpeg, "-v", "error",
            "-ss", startSec.toString(),
            "-t", seconds.toString(),
            "-i", file.absolutePath,
            "-ac", "1", "-ar", rate.toString(),
            "-f", "s16le", "-acodec", "pcm_s16le",
            "-",
        )
        val proc = pb.start()
        fun read(): ShortArray? {
            val bytes = proc.inputStream.readBytes()
            val err = proc.errorStream.bufferedReader().readText()
            val ok = proc.waitFor(120, TimeUnit.SECONDS) && proc.exitValue() == 0
            if (!ok || bytes.size < 2) {
                if (err.isNotBlank()) System.err.println("ffmpeg: $err")
                return null
            }
            val shorts = ShortArray(bytes.size / 2)
            ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(shorts)
            return shorts
        }
        return try {
            val token = ir.musictag.core.CancelToken.current()
            if (token != null) token.withHook({ proc.destroyForcibly() }) { read() } else read()
        } catch (e: ir.musictag.core.OperationCancelledException) {
            proc.destroyForcibly()
            throw e
        } finally {
            if (proc.isAlive) proc.destroyForcibly()
        }
    }
}
