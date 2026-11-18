package ir.musictag.core

import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile

/**
 * How big an embedded cover may be. Players decode the whole picture (width x height x 4 bytes) for every track, and
 * car head units and Bluetooth (AVRCP) receive it too: a 1200 px cover is about 5.7 MB of memory per track, a 600 px
 * baseline JPEG about 1.4 MB.
 */
object CoverPolicy {
    const val MAX_SIDE = 600
    const val MAX_BYTES = 150 * 1024

    fun fits(width: Int, height: Int, bytes: Int, mime: String?, progressive: Boolean = false): Boolean =
        width in 1..MAX_SIDE && height in 1..MAX_SIDE && bytes <= MAX_BYTES && !progressive && (mime == "image/jpeg" || mime == "image/png")

    fun fits(data: ByteArray): Boolean = ImageInfo.of(data).let { fits(it.width, it.height, data.size, it.mime, it.progressive) }
}

/**
 * Decides what the "repair all" tool does with a file, from its bytes only. The one damage the old versions could
 * do: an M4A / AAC stream saved under a ".mp3" name had its first bytes cut off when the MP3 tag writer ran.
 */
object FileRepair {
    enum class Verdict {
        /** Content matches the extension, nothing to do. */
        HEALTHY,
        /** Right content, but the cover is larger than [CoverPolicy] allows (set by the caller after [Id3Cover.inspect]): shrink it. */
        BIG_COVER,
        /** Real format differs from the extension, but the file is whole: left alone (and never written). */
        MISMATCH_INTACT,
        /** ID3 tag + the rest of an AAC (ADTS) stream: the stream can be kept as a clean playable file. */
        RECOVERABLE_ADTS,
        /** Tag followed by data that is no audio stream at all: needs a marker check before calling it damaged. */
        NEEDS_MARKER_CHECK,
        /** Not audio we know and not written by this app: left alone. */
        UNKNOWN,
    }

    data class Plan(val verdict: Verdict, val kind: AudioKind, val info: AudioFormat.Info)

    fun classify(input: InputStream, totalLen: Long, ext: String): Plan = classify(AudioFormat.detect(input, totalLen), ext)

    fun classify(file: File, ext: String = file.extension): Plan = classify(AudioFormat.detect(file), ext)

    fun classify(info: AudioFormat.Info, ext: String): Plan {
        val expected = AudioFormat.expectedKind(ext)
        val v = when {
            expected == null -> Verdict.UNKNOWN
            info.kind == expected -> Verdict.HEALTHY
            info.kind == AudioKind.AAC_ADTS && ext.equals("mp3", true) && info.tagLen > 0 && info.gap > 0 -> Verdict.RECOVERABLE_ADTS
            info.kind == AudioKind.UNKNOWN ->
                if (ext.equals("mp3", true) && info.tagLen > 0) Verdict.NEEDS_MARKER_CHECK else Verdict.UNKNOWN
            else -> Verdict.MISMATCH_INTACT
        }
        return Plan(v, info.kind, info)
    }

    private val MARKER = FixMarker.KEY

    /** True when the first [tagLen] bytes of [file] contain our MUSICTAGFIXER marker (Latin-1 or UTF-16 text). */
    fun hasMarker(file: File, tagLen: Long): Boolean {
        val n = minOf(tagLen, 12L * 1024 * 1024, file.length()).toInt()
        if (n <= 0) return false
        val buf = ByteArray(n)
        RandomAccessFile(file, "r").use { it.readFully(buf) }
        val ascii = MARKER.toByteArray(Charsets.ISO_8859_1)
        val le = MARKER.toByteArray(Charsets.UTF_16LE)
        val be = MARKER.toByteArray(Charsets.UTF_16BE)
        return indexOf(buf, ascii) >= 0 || indexOf(buf, le) >= 0 || indexOf(buf, be) >= 0
    }

    private fun indexOf(h: ByteArray, n: ByteArray): Int {
        outer@ for (i in 0..h.size - n.size) {
            for (j in n.indices) if (h[i + j] != n[j]) continue@outer
            return i
        }
        return -1
    }

    /**
     * Writes [dst] = the ID3 tag of [src] followed by its AAC stream from the first complete frame on (the cut-off
     * partial frame in between is dropped). Throws if [src] is not that shape or the result does not check out.
     */
    fun rebuildAdts(src: File, dst: File) {
        val info = AudioFormat.detect(src)
        if (info.kind != AudioKind.AAC_ADTS) throw IllegalArgumentException("not an AAC stream: ${info.kind}")
        RandomAccessFile(src, "r").use { s ->
            dst.outputStream().buffered().use { out ->
                copyRange(s, 0, info.tagLen, out)
                copyRange(s, info.audioStart, s.length(), out)
            }
        }
        val check = AudioFormat.detect(dst)
        if (check.kind != AudioKind.AAC_ADTS || check.gap != 0L || check.tagLen != info.tagLen) {
            dst.delete()
            throw IllegalStateException("rebuilt file did not verify")
        }
        val a = AudioPayload.of(src, info)
        val b = AudioPayload.of(dst, check)
        if (a == null || a != b) { dst.delete(); throw IllegalStateException("rebuilt audio does not match") }
    }

    private fun copyRange(raf: RandomAccessFile, from: Long, to: Long, out: java.io.OutputStream) {
        raf.seek(from)
        val buf = ByteArray(64 * 1024)
        var left = to - from
        while (left > 0) {
            val n = raf.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
            if (n <= 0) break
            out.write(buf, 0, n)
            left -= n
        }
    }
}
