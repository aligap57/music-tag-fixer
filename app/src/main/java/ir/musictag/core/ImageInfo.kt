package ir.musictag.core

/** Size and kind of an embedded picture, read from its header bytes only (no decoding). */
object ImageInfo {
    data class Info(val width: Int, val height: Int, val mime: String?, val progressive: Boolean)

    fun of(d: ByteArray): Info {
        try {
            if (d.size > 33 && d[0] == 0x89.toByte() && d[1] == 'P'.code.toByte() && d[2] == 'N'.code.toByte()) {
                fun be(o: Int) = ((d[o].toInt() and 0xFF) shl 24) or ((d[o + 1].toInt() and 0xFF) shl 16) or ((d[o + 2].toInt() and 0xFF) shl 8) or (d[o + 3].toInt() and 0xFF)
                return Info(be(16), be(20), "image/png", d[28].toInt() != 0) // byte 28: interlace
            }
            if (d.size > 4 && d[0] == 0xFF.toByte() && d[1] == 0xD8.toByte()) {
                var i = 2
                while (i + 9 < d.size) {
                    if (d[i] != 0xFF.toByte()) { i++; continue }
                    val marker = d[i + 1].toInt() and 0xFF
                    if (marker == 0xFF) { i++; continue }
                    val len = ((d[i + 2].toInt() and 0xFF) shl 8) or (d[i + 3].toInt() and 0xFF)
                    if (marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
                        val h = ((d[i + 5].toInt() and 0xFF) shl 8) or (d[i + 6].toInt() and 0xFF)
                        val w = ((d[i + 7].toInt() and 0xFF) shl 8) or (d[i + 8].toInt() and 0xFF)
                        return Info(w, h, "image/jpeg", marker == 0xC2 || marker == 0xC6 || marker == 0xCA || marker == 0xCE)
                    }
                    if (len < 2) break
                    i += 2 + len
                }
                return Info(0, 0, "image/jpeg", false)
            }
        } catch (_: Exception) { }
        return Info(0, 0, null, false)
    }
}
