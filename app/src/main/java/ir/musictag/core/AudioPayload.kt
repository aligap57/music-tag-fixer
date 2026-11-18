package ir.musictag.core

import java.io.File
import java.io.RandomAccessFile
import java.util.zip.CRC32

/**
 * A fingerprint of just the audio bytes (not the tags): lets a tag write be checked against the original so a
 * write that changed, cut or moved audio is caught before the song file is replaced.
 */
object AudioPayload {
    data class Fp(val size: Long, val crc: Long)

    /** Audio-only fingerprint of [file], or null if the format has none. mp3: first frame to the end (ID3v1 excluded); m4a: all mdat payloads; flac: after the metadata blocks; AAC: from the first frame. */
    fun of(file: File, info: AudioFormat.Info = AudioFormat.detect(file)): Fp? = RandomAccessFile(file, "r").use { raf ->
        when (info.kind) {
            AudioKind.MP3 -> {
                var end = raf.length()
                if (end - info.audioStart >= 128) {
                    raf.seek(end - 128)
                    val t = ByteArray(3); raf.readFully(t)
                    if (t[0] == 'T'.code.toByte() && t[1] == 'A'.code.toByte() && t[2] == 'G'.code.toByte()) end -= 128
                }
                crc(raf, info.audioStart, end)
            }
            AudioKind.AAC_ADTS -> crc(raf, info.audioStart, raf.length())
            AudioKind.MP4 -> mdat(raf, info.audioStart)
            AudioKind.FLAC -> flac(raf, info.audioStart)
            else -> null
        }
    }

    /** Size and CRC32 of every byte of [input] (used to confirm a file was written completely). */
    fun whole(input: java.io.InputStream): Fp {
        val c = CRC32()
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            c.update(buf, 0, n)
            total += n
        }
        return Fp(total, c.value)
    }

    fun whole(file: File): Fp = file.inputStream().use { whole(it) }

    private fun crc(raf: RandomAccessFile, from: Long, to: Long): Fp {
        val c = CRC32()
        feed(raf, from, to, c)
        return Fp(maxOf(0, to - from), c.value)
    }

    private fun feed(raf: RandomAccessFile, from: Long, to: Long, c: CRC32) {
        raf.seek(from)
        val buf = ByteArray(64 * 1024)
        var left = to - from
        while (left > 0) {
            val n = raf.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
            if (n <= 0) break
            c.update(buf, 0, n)
            left -= n
        }
    }

    private fun mdat(raf: RandomAccessFile, start: Long): Fp? {
        val len = raf.length()
        var pos = start
        var total = 0L
        val c = CRC32()
        var found = false
        while (pos + 8 <= len) {
            raf.seek(pos)
            var size = raf.readInt().toLong() and 0xFFFFFFFFL
            val type = ByteArray(4); raf.readFully(type)
            var hdr = 8L
            if (size == 1L) { size = raf.readLong(); hdr = 16 } else if (size == 0L) size = len - pos
            if (size < hdr) return null
            if (pos + size > len) size = len - pos
            if (String(type, Charsets.ISO_8859_1) == "mdat") {
                found = true
                feed(raf, pos + hdr, pos + size, c)
                total += size - hdr
            }
            pos += size
        }
        return if (found) Fp(total, c.value) else null
    }

    private fun flac(raf: RandomAccessFile, start: Long): Fp? {
        val len = raf.length()
        var pos = start + 4
        while (pos + 4 <= len) {
            raf.seek(pos)
            val h = raf.readInt()
            val last = (h ushr 31) != 0
            val size = (h and 0xFFFFFF).toLong()
            pos += 4 + size
            if (last) return if (pos <= len) crc(raf, pos, len) else null
        }
        return null
    }
}
