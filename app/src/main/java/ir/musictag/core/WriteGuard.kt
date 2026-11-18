package ir.musictag.core

import java.io.File
import java.io.IOException

/** A file whose real format does not match its extension; nothing was written. */
class FormatMismatchException(val ext: String, val detected: AudioKind, val expected: AudioKind?) :
    IOException("نوع واقعی فایل ${detected.label} است ولی پسوندش .$ext است؛ برای اینکه خراب نشود، دست نزدم. پسوند را درست کنید.")

/** Raised when the file written by the tag writer differs from the original in its audio bytes. */
class AudioChangedException(message: String) : IOException(message)

/**
 * Called before every tag write. jaudiotagger chooses its writer from the extension; for an M4A or AAC stream saved
 * as ".mp3" the MP3 writer treats the first bytes as junk and cuts them off. So the real content must match.
 */
object WriteGuard {
    /** Throws [FormatMismatchException] unless [file]'s content is what its extension says. */
    fun check(file: File, ext: String = file.extension) {
        val expected = AudioFormat.expectedKind(ext) ?: throw FormatMismatchException(ext, AudioKind.UNKNOWN, null)
        val info = AudioFormat.detect(file)
        if (info.kind != expected) throw FormatMismatchException(ext, info.kind, expected)
    }

    /** True when [ext] and the content agree. */
    fun matches(file: File, ext: String = file.extension): Boolean = try { check(file, ext); true } catch (_: FormatMismatchException) { false }

    /** After a write: same format, same audio bytes as [original]. */
    fun checkWritten(original: File, written: File, ext: String) {
        val before = AudioFormat.detect(original)
        val after = AudioFormat.detect(written)
        val expected = AudioFormat.expectedKind(ext)
        if (expected != null && after.kind != expected) throw FormatMismatchException(ext, after.kind, expected)
        if (before.kind != after.kind) throw AudioChangedException("format changed ${before.kind} -> ${after.kind}")
        val a = AudioPayload.of(original, before)
        val b = AudioPayload.of(written, after)
        if (a != null && b != null && a != b) throw AudioChangedException("audio bytes differ ($a vs $b)")
        if (a != null && b == null) throw AudioChangedException("cannot read audio of the written file")
    }
}
