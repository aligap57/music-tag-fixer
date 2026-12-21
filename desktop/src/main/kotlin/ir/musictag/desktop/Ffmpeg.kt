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
                if (!bundled.canExecute()) bundled.setExecutable(true, false)
                if (bundled.canExecute()) return bundled.absolutePath
                // jpackage drops the executable bit and the app may run from the read-only dmg:
                // use an executable private copy instead.
                privateCopy(bundled)?.let { return it }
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

    private fun privateCopy(src: File): String? = try {
        val home = System.getProperty("user.home")
        val dir = if (System.getProperty("os.name").orEmpty().lowercase().contains("mac"))
            File(home, "Library/Application Support/Music Tag Fixer/bin")
        else File(home, ".config/music-tag-fixer/bin")
        dir.mkdirs()
        val dest = File(dir, "ffmpeg")
        if (!(dest.isFile && dest.length() == src.length() && dest.canExecute())) {
            val tmp = File(dir, "ffmpeg.tmp")
            // Plain stream copy: no extended attributes (quarantine) are carried over; the code signature
            // lives inside the binary, so it stays valid.
            src.inputStream().use { input -> tmp.outputStream().use { input.copyTo(it) } }
            tmp.setExecutable(true, false)
            if (!tmp.renameTo(dest)) {
                dest.delete()
                check(tmp.renameTo(dest)) { "could not place $dest" }
            }
        }
        dest.takeIf { it.canExecute() }?.absolutePath
    } catch (e: Exception) {
        System.err.println("ffmpeg private copy failed: $e")
        null
    }

    fun requirePath(): String = path() ?: error(S.ffmpegMissing)

    fun available(): Boolean = path() != null

    @Volatile private var checkedOk: String? = null

    /**
     * Runs `ffmpeg -version` once. Returns null when ffmpeg works, otherwise an English message for the UI.
     * On macOS a bundled binary that is quarantined or killed by Gatekeeper gets one retry after removing the
     * quarantine flag (the user already chose to open the app).
     */
    fun selfCheck(): String? {
        val p = path() ?: return S.ffmpegMissing
        if (checkedOk == p) return null
        var problem = tryRun(p)
        if (problem != null && isMac()) {
            runCatching {
                ProcessBuilder("/usr/bin/xattr", "-d", "com.apple.quarantine", p)
                    .redirectErrorStream(true).start().waitFor(10, TimeUnit.SECONDS)
            }
            problem = tryRun(p) ?: return null.also { checkedOk = p }
        }
        if (problem == null) checkedOk = p
        return problem?.let { S.ffmpegBroken.format(p, it) }
    }

    private fun isMac() = System.getProperty("os.name").orEmpty().lowercase().contains("mac")

    private fun tryRun(p: String): String? = try {
        val proc = ProcessBuilder(p, "-hide_banner", "-version").redirectErrorStream(true).start()
        val out = proc.inputStream.bufferedReader().readText()
        if (!proc.waitFor(20, TimeUnit.SECONDS)) {
            proc.destroyForcibly(); "timed out"
        } else when (val code = proc.exitValue()) {
            0 -> null
            137, 9 -> "killed by macOS (exit $code)"
            else -> "exit $code ${out.take(200).trim()}"
        }
    } catch (e: Exception) {
        e.message ?: e.javaClass.simpleName
    }

    fun durationSec(file: File): Double? = try {
        // Header-only probe: exits immediately after printing "Duration: HH:MM:SS.xx" to stderr without decoding audio.
        val pb = ProcessBuilder(
            requirePath(), "-nostdin", "-hide_banner", "-i", file.absolutePath,
        ).redirectOutput(ProcessBuilder.Redirect.PIPE).redirectError(ProcessBuilder.Redirect.PIPE)
        val p = pb.start()
        val err = p.errorStream.bufferedReader().readText()
        p.waitFor(10, TimeUnit.SECONDS)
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
            ffmpeg, "-nostdin", "-v", "error",
            "-ss", startSec.toString(),
            "-t", seconds.toString(),
            "-i", file.absolutePath,
            "-vn", "-sn", "-dn",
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
