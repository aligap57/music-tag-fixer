package ir.musictag.core

import java.io.File
import java.io.InputStream

enum class AudioKind(val label: String) {
    MP3("MP3"), MP4("M4A/MP4"), FLAC("FLAC"), OGG("OGG"), WAV("WAV"), AAC_ADTS("AAC"), UNKNOWN("?")
}

/**
 * Finds out what a file really is from its bytes, never from its name. Tag writers pick their code by the
 * extension, and an AAC / M4A stream saved as ".mp3" gets its first bytes cut off by the MP3 writer.
 */
object AudioFormat {
    /** [tagLen]: stacked ID3v2 tags at the start. [audioStart]: offset of the first frame / box / block. [gap]: junk bytes between the tags and the audio. */
    data class Info(val kind: AudioKind, val tagLen: Long, val audioStart: Long, val gap: Long, val chain: Int = 0)

    /** How much of the file after the tags is searched for the first frame. */
    const val WINDOW = 256 * 1024
    private const val FIRST_READ = 32 * 1024
    private const val MIN_CHAIN = 6

    fun expectedKind(ext: String): AudioKind? = when (ext.lowercase()) {
        "mp3" -> AudioKind.MP3
        "m4a", "mp4" -> AudioKind.MP4
        "flac" -> AudioKind.FLAC
        else -> null
    }

    fun detect(file: File): Info = file.inputStream().use { detect(it, file.length()) }

    /** Reads only the id3 headers and the first [WINDOW] bytes after them; [totalLen] < 0 when unknown. */
    fun detect(input: InputStream, totalLen: Long = -1): Info {
        var tagLen = 0L
        var guard = 0
        while (guard++ < 8) {
            val h = readUpTo(input, 10)
            if (h.size == 10 && h[0] == 'I'.code.toByte() && h[1] == 'D'.code.toByte() && h[2] == '3'.code.toByte() &&
                (h[3].toInt() and 0xFF) in 2..4 && h[6] >= 0 && h[7] >= 0 && h[8] >= 0 && h[9] >= 0) {
                val size = (h[6].toInt() shl 21) or (h[7].toInt() shl 14) or (h[8].toInt() shl 7) or h[9].toInt()
                val footer = if (h[3].toInt() == 4 && (h[5].toInt() and 0x10) != 0) 10 else 0
                val skip = size.toLong() + footer
                if (totalLen >= 0 && tagLen + 10 + skip > totalLen) return Info(AudioKind.UNKNOWN, tagLen, tagLen, 0)
                if (skipFully(input, skip) != skip) return Info(AudioKind.UNKNOWN, tagLen, tagLen, 0)
                tagLen += 10 + skip
            } else {
                // Most files show their first frames within the first 32 KB: read more only if they do not.
                val first = h + readUpTo(input, FIRST_READ - h.size)
                val r = detectWindow(first, tagLen, totalLen)
                if (r.kind != AudioKind.UNKNOWN || first.size < FIRST_READ) return r
                return detectWindow(first + readUpTo(input, WINDOW - first.size), tagLen, totalLen)
            }
        }
        return Info(AudioKind.UNKNOWN, tagLen, tagLen, 0)
    }

    /** [w] are the bytes right after the tags. */
    fun detectWindow(w: ByteArray, tagLen: Long, totalLen: Long = -1): Info {
        fun ascii(o: Int, s: String) = w.size >= o + s.length && s.indices.all { w[o + it] == s[it].code.toByte() }
        val boxTypes = listOf("ftyp", "moov", "mdat", "free", "skip", "wide", "styp", "moof")
        if (w.size >= 12 && boxTypes.any { ascii(4, it) }) {
            val size = u32(w, 0)
            if (size == 0L || size == 1L || size >= 8) return Info(AudioKind.MP4, tagLen, tagLen, 0)
        }
        if (ascii(0, "fLaC")) return Info(AudioKind.FLAC, tagLen, tagLen, 0)
        if (ascii(0, "OggS")) return Info(AudioKind.OGG, tagLen, tagLen, 0)
        if (ascii(0, "RIFF") && ascii(8, "WAVE")) return Info(AudioKind.WAV, tagLen, tagLen, 0)
        val reach = if (totalLen >= 0) totalLen - tagLen else -1L
        val mp3 = firstChain(w, reach, 0x0C, ::mp3FrameLen)
        if (mp3 != null) return Info(AudioKind.MP3, tagLen, tagLen + mp3.first, mp3.first.toLong(), mp3.second)
        val adts = firstChain(w, reach, 0x3C, ::adtsFrameLen)
        if (adts != null) return Info(AudioKind.AAC_ADTS, tagLen, tagLen + adts.first, adts.first.toLong(), adts.second)
        return Info(AudioKind.UNKNOWN, tagLen, tagLen, 0)
    }

    /** First offset where [MIN_CHAIN] frames follow each other (or the file ends after at least two); offset to chain length. */
    private fun firstChain(w: ByteArray, reach: Long, srMask: Int, lenAt: (ByteArray, Int) -> Int): Pair<Int, Int>? {
        var i = 0
        while (i < w.size - 4) {
            if (w[i] == 0xFF.toByte() && lenAt(w, i) > 0) {
                var p = i
                var n = 0
                val key = frameKey(w, p, srMask)
                while (p + 4 < w.size) {
                    val l = lenAt(w, p)
                    if (l <= 0 || frameKey(w, p, srMask) != key) break
                    n++
                    p += l
                }
                val atEnd = reach >= 0 && p.toLong() >= reach - 400 // the stream runs to the end of the file
                val windowEnd = p + 4 >= w.size && reach > w.size // frames continue past the window
                if (n >= MIN_CHAIN || (n >= 2 && atEnd) || (n >= 2 && windowEnd)) return i to n
            }
            i++
        }
        return null
    }

    private fun frameKey(w: ByteArray, o: Int, srMask: Int): Int = ((w[o + 1].toInt() and 0xFE) shl 8) or (w[o + 2].toInt() and srMask)

    private val br1 = arrayOf(
        intArrayOf(0, 32, 64, 96, 128, 160, 192, 224, 256, 288, 320, 352, 384, 416, 448),
        intArrayOf(0, 32, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 384),
        intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320),
    )
    private val br2 = arrayOf(
        intArrayOf(0, 32, 48, 56, 64, 80, 96, 112, 128, 144, 160, 176, 192, 224, 256),
        intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160),
        intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160),
    )
    private val sr1 = intArrayOf(44100, 48000, 32000)

    /** Length of the MPEG audio frame starting at [o], or 0 when the 4 bytes are no valid header. */
    fun mp3FrameLen(w: ByteArray, o: Int): Int {
        if (o + 4 > w.size) return 0
        val b1 = w[o + 1].toInt() and 0xFF
        val b2 = w[o + 2].toInt() and 0xFF
        if (w[o] != 0xFF.toByte() || (b1 and 0xE0) != 0xE0) return 0
        val ver = (b1 shr 3) and 3 // 0 = 2.5, 2 = 2, 3 = 1
        val layer = (b1 shr 1) and 3 // 1 = III, 2 = II, 3 = I
        if (ver == 1 || layer == 0) return 0
        val bi = (b2 shr 4) and 15
        val si = (b2 shr 2) and 3
        if (bi == 0 || bi == 15 || si == 3) return 0
        val pad = (b2 shr 1) and 1
        val v1 = ver == 3
        val kbps = (if (v1) br1[3 - layer] else br2[if (layer == 3) 0 else 1])[bi]
        val sr = sr1[si] / (if (ver == 3) 1 else if (ver == 2) 2 else 4)
        return when (layer) {
            3 -> (12 * kbps * 1000 / sr + pad) * 4
            2 -> 144 * kbps * 1000 / sr + pad
            else -> (if (v1) 144 else 72) * kbps * 1000 / sr + pad
        }
    }

    /** Length of the ADTS frame at [o] (sync 0xFFF, layer 00), or 0. */
    fun adtsFrameLen(w: ByteArray, o: Int): Int {
        if (o + 7 > w.size) return 0
        val b1 = w[o + 1].toInt() and 0xFF
        val b2 = w[o + 2].toInt() and 0xFF
        if (w[o] != 0xFF.toByte() || (b1 and 0xF6) != 0xF0) return 0
        if (((b2 shr 2) and 15) >= 13) return 0
        val len = ((w[o + 3].toInt() and 3) shl 11) or ((w[o + 4].toInt() and 0xFF) shl 3) or ((w[o + 5].toInt() and 0xFF) shr 5)
        return if (len >= 7) len else 0
    }

    private fun u32(w: ByteArray, o: Int): Long =
        ((w[o].toLong() and 0xFF) shl 24) or ((w[o + 1].toLong() and 0xFF) shl 16) or ((w[o + 2].toLong() and 0xFF) shl 8) or (w[o + 3].toLong() and 0xFF)

    private fun readUpTo(input: InputStream, n: Int): ByteArray {
        val buf = ByteArray(n)
        var got = 0
        while (got < n) {
            val r = input.read(buf, got, n - got)
            if (r <= 0) break
            got += r
        }
        return if (got == n) buf else buf.copyOf(got)
    }

    private fun skipFully(input: InputStream, n: Long): Long {
        var left = n
        while (left > 0) {
            val s = input.skip(left)
            if (s > 0) left -= s
            else {
                if (input.read() < 0) break
                left--
            }
        }
        return n - left
    }
}
