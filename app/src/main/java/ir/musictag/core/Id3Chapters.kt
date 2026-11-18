package ir.musictag.core

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile

/**
 * ID3v2 chapter frames (CHAP + CTOC, ID3v2 Chapter Frame Addendum) written at byte level:
 * jaudiotagger's CHAP body drops the embedded TIT2 sub-frame, so it cannot store chapter titles.
 */
object Id3Chapters {
    data class Chapter(val startMs: Long, val endMs: Long, val title: String)

    private class Tag(val version: Int, val frames: List<Pair<String, ByteArray>>, val tagEnd: Long)

    private fun syncsafe(b: ByteArray, o: Int) =
        ((b[o].toInt() and 0x7F) shl 21) or ((b[o + 1].toInt() and 0x7F) shl 14) or ((b[o + 2].toInt() and 0x7F) shl 7) or (b[o + 3].toInt() and 0x7F)
    private fun be32(b: ByteArray, o: Int) =
        ((b[o].toInt() and 0xFF) shl 24) or ((b[o + 1].toInt() and 0xFF) shl 16) or ((b[o + 2].toInt() and 0xFF) shl 8) or (b[o + 3].toInt() and 0xFF)
    private fun putSyncsafe(out: ByteArrayOutputStream, v: Int) {
        out.write((v shr 21) and 0x7F); out.write((v shr 14) and 0x7F); out.write((v shr 7) and 0x7F); out.write(v and 0x7F)
    }
    private fun put32(out: ByteArrayOutputStream, v: Long) {
        out.write(((v shr 24) and 0xFF).toInt()); out.write(((v shr 16) and 0xFF).toInt()); out.write(((v shr 8) and 0xFF).toInt()); out.write((v and 0xFF).toInt())
    }

    /** Raw frames (id, frame bytes incl. header) of the ID3v2.3/2.4 tag at the start of [file], or null. */
    private fun readTag(file: File): Tag? {
        RandomAccessFile(file, "r").use { f ->
            if (f.length() < 10) return null
            val h = ByteArray(10); f.readFully(h)
            if (h[0] != 'I'.code.toByte() || h[1] != 'D'.code.toByte() || h[2] != '3'.code.toByte()) return null
            val ver = h[3].toInt()
            if (ver != 3 && ver != 4) return null
            val flags = h[5].toInt() and 0xFF
            if (flags and 0x80 != 0) return null // unsynchronised tags are not handled
            val size = syncsafe(h, 6)
            val body = ByteArray(size); f.readFully(body)
            var p = 0
            if (flags and 0x40 != 0) p = if (ver == 3) 4 + be32(body, 0) else syncsafe(body, 0)
            val frames = ArrayList<Pair<String, ByteArray>>()
            while (p + 10 <= size) {
                if (body[p].toInt() == 0) break
                val id = String(body, p, 4, Charsets.ISO_8859_1)
                val len = if (ver == 4) syncsafe(body, p + 4) else be32(body, p + 4)
                if (len < 0 || p + 10 + len > size) break
                frames.add(id to body.copyOfRange(p, p + 10 + len))
                p += 10 + len
            }
            val footer = if (ver == 4 && flags and 0x10 != 0) 10 else 0
            return Tag(ver, frames, 10L + size + footer)
        }
    }

    private fun text(enc: Int, b: ByteArray, from: Int, to: Int): String {
        if (from >= to) return ""
        val cs = when (enc) { 0 -> Charsets.ISO_8859_1; 1 -> Charsets.UTF_16; 2 -> Charsets.UTF_16BE; else -> Charsets.UTF_8 }
        return String(b, from, to - from, cs).trimEnd('\u0000')
    }

    /**
     * True if the file's chapters have the exact layout this app's full scan writes (1.5+): a top-level ordered
     * CTOC with element id "toc" whose children are "chp0", "chp1", ... (used to recognise older full scans).
     */
    fun hasOurLayout(file: File): Boolean {
        val tag = runCatching { readTag(file) }.getOrNull() ?: return false
        val toc = tag.frames.firstOrNull { it.first == "CTOC" }?.second ?: return false
        if (toc.size < 16 || String(toc, 10, 4, Charsets.ISO_8859_1) != "toc\u0000" || toc[14].toInt() != 0x03) return false
        val n = toc[15].toInt() and 0xFF
        val chaps = tag.frames.filter { it.first == "CHAP" }
        return n > 0 && chaps.size == n && chaps.withIndex().all { (i, f) ->
            val id = "chp$i\u0000".toByteArray(Charsets.ISO_8859_1)
            f.second.size > 10 + id.size && f.second.copyOfRange(10, 10 + id.size).contentEquals(id)
        }
    }

    fun read(file: File): List<Chapter> {
        val tag = readTag(file) ?: return emptyList()
        val out = ArrayList<Chapter>()
        for ((id, fr) in tag.frames) {
            if (id != "CHAP") continue
            var p = 10
            while (p < fr.size && fr[p].toInt() != 0) p++
            p++
            if (p + 16 > fr.size) continue
            val start = be32(fr, p).toLong() and 0xFFFFFFFFL
            val end = be32(fr, p + 4).toLong() and 0xFFFFFFFFL
            p += 16
            var title = ""
            while (p + 10 <= fr.size) {
                val sid = String(fr, p, 4, Charsets.ISO_8859_1)
                val len = if (tag.version == 4) syncsafe(fr, p + 4) else be32(fr, p + 4)
                if (len <= 0 || p + 10 + len > fr.size) break
                if (sid == "TIT2") title = text(fr[p + 10].toInt(), fr, p + 11, p + 10 + len)
                p += 10 + len
            }
            out.add(Chapter(start, end, title))
        }
        return out.sortedBy { it.startMs }
    }

    private fun frame(version: Int, id: String, body: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(id.toByteArray(Charsets.ISO_8859_1))
        if (version == 4) putSyncsafe(out, body.size) else put32(out, body.size.toLong())
        out.write(0); out.write(0)
        out.write(body)
        return out.toByteArray()
    }

    private fun tit2(version: Int, title: String): ByteArray {
        val ascii = title.all { it.code < 128 }
        val body = ByteArrayOutputStream()
        if (ascii) { body.write(0); body.write(title.toByteArray(Charsets.ISO_8859_1)); body.write(0) }
        else { body.write(1); body.write(title.toByteArray(Charsets.UTF_16)); body.write(0); body.write(0) } // UTF_16 adds a BOM
        return frame(version, "TIT2", body.toByteArray())
    }

    /** Replaces all CHAP/CTOC frames of the mp3 [file] with [chapters] (rewrites the file). */
    fun write(file: File, chapters: List<Chapter>) {
        WriteGuard.check(file)
        val tag = readTag(file) ?: throw IllegalStateException("no ID3v2.3/2.4 tag")
        val v = tag.version
        val frames = ByteArrayOutputStream()
        for ((id, fr) in tag.frames) if (id != "CHAP" && id != "CTOC") frames.write(fr)
        if (chapters.isNotEmpty()) {
            val list = chapters.take(255)
            val toc = ByteArrayOutputStream()
            toc.write("toc".toByteArray()); toc.write(0)
            toc.write(0x03) // top-level, ordered
            toc.write(list.size)
            list.indices.forEach { toc.write("chp$it".toByteArray()); toc.write(0) }
            toc.write(tit2(v, "Tracklist"))
            frames.write(frame(v, "CTOC", toc.toByteArray()))
            list.forEachIndexed { i, c ->
                val b = ByteArrayOutputStream()
                b.write("chp$i".toByteArray()); b.write(0)
                put32(b, c.startMs); put32(b, c.endMs)
                put32(b, 0xFFFFFFFFL); put32(b, 0xFFFFFFFFL)
                b.write(tit2(v, c.title))
                frames.write(frame(v, "CHAP", b.toByteArray()))
            }
        }
        val padding = 1024
        val header = ByteArrayOutputStream()
        header.write("ID3".toByteArray()); header.write(v); header.write(0); header.write(0)
        putSyncsafe(header, frames.size() + padding)
        val tmp = File(file.parentFile, file.name + ".chap.tmp")
        try {
            tmp.outputStream().use { out ->
                out.write(header.toByteArray()); out.write(frames.toByteArray()); out.write(ByteArray(padding))
                RandomAccessFile(file, "r").use { src ->
                    val ch = src.channel
                    var pos = tag.tagEnd
                    val oc = out.channel
                    while (pos < ch.size()) { CancelToken.checkCurrent(); pos += ch.transferTo(pos, 8L shl 20, oc) }
                }
            }
            if (!file.delete() || !tmp.renameTo(file)) throw java.io.IOException("could not replace ${file.name}")
        } finally { tmp.delete() }
    }
}
