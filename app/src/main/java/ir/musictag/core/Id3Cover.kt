package ir.musictag.core

import java.io.InputStream

/** Looks at the pictures in an ID3v2 tag without loading them: how many, how big, how many pixels. */
object Id3Cover {
    data class Pic(val bytes: Int, val width: Int, val height: Int, val mime: String?, val progressive: Boolean) {
        val fits get() = CoverPolicy.fits(width, height, bytes, mime, progressive)
    }

    /** Pictures of the tag at the start of [input]; null if there is no readable ID3v2.3/2.4 tag. */
    fun inspect(input: InputStream): List<Pic>? {
        val h = readFully(input, 10) ?: return null
        if (h[0] != 'I'.code.toByte() || h[1] != 'D'.code.toByte() || h[2] != '3'.code.toByte()) return null
        val ver = h[3].toInt()
        if (ver != 3 && ver != 4) return null
        val flags = h[5].toInt() and 0xFF
        if ((flags and 0x80) != 0) return null // unsynchronised tag: sizes cannot be trusted
        val tagSize = (h[6].toInt() shl 21) or (h[7].toInt() shl 14) or (h[8].toInt() shl 7) or h[9].toInt()
        var pos = 0L
        if ((flags and 0x40) != 0) {
            val e = readFully(input, 4) ?: return null
            val size = if (ver == 4) ((e[0].toInt() shl 21) or (e[1].toInt() shl 14) or (e[2].toInt() shl 7) or e[3].toInt()) - 4
            else ((e[0].toInt() and 0xFF) shl 24) or ((e[1].toInt() and 0xFF) shl 16) or ((e[2].toInt() and 0xFF) shl 8) or (e[3].toInt() and 0xFF)
            if (size < 0 || skip(input, size.toLong()) != size.toLong()) return null
            pos += 4 + size
        }
        val pics = ArrayList<Pic>()
        while (pos + 10 <= tagSize) {
            val f = readFully(input, 10) ?: break
            if (f[0].toInt() == 0) break
            val id = String(f, 0, 4, Charsets.ISO_8859_1)
            val size = if (ver == 4) (f[4].toInt() shl 21) or (f[5].toInt() shl 14) or (f[6].toInt() shl 7) or f[7].toInt()
            else ((f[4].toInt() and 0xFF) shl 24) or ((f[5].toInt() and 0xFF) shl 16) or ((f[6].toInt() and 0xFF) shl 8) or (f[7].toInt() and 0xFF)
            if (size < 0 || pos + 10 + size > tagSize) break
            pos += 10 + size.toLong()
            if (id == "APIC") {
                val head = readFully(input, minOf(size, 96 * 1024)) ?: break
                skip(input, (size - head.size).toLong())
                pics.add(parseApic(head, size))
            } else if (skip(input, size.toLong()) != size.toLong()) break
        }
        return pics
    }

    private fun parseApic(b: ByteArray, total: Int): Pic {
        if (b.isEmpty()) return Pic(total, 0, 0, null, false)
        val enc = b[0].toInt()
        var i = 1
        while (i < b.size && b[i].toInt() != 0) i++ // mime
        i += 2 // its terminator and the picture type
        // description, terminated by one zero byte (two for UTF-16)
        if (enc == 1 || enc == 2) { while (i + 1 < b.size && !(b[i].toInt() == 0 && b[i + 1].toInt() == 0)) i += 2; i += 2 }
        else { while (i < b.size && b[i].toInt() != 0) i++; i += 1 }
        if (i >= b.size) return Pic(total, 0, 0, null, false)
        val info = ImageInfo.of(b.copyOfRange(i, b.size))
        return Pic(total - i, info.width, info.height, info.mime, info.progressive)
    }

    /** True when any picture is too big for [CoverPolicy], or there is more than one. */
    fun needsShrink(pics: List<Pic>) = pics.size > 1 || pics.any { !it.fits }

    private fun readFully(input: InputStream, n: Int): ByteArray? {
        val buf = ByteArray(n)
        var got = 0
        while (got < n) { val r = input.read(buf, got, n - got); if (r <= 0) return null; got += r }
        return buf
    }

    private fun skip(input: InputStream, n: Long): Long {
        var left = n
        while (left > 0) {
            val s = input.skip(left)
            if (s > 0) left -= s else { if (input.read() < 0) break; left-- }
        }
        return n - left
    }
}
