package ir.musictag.core

/**
 * Separable box blur on packed ARGB pixels. Two or three passes approximate a Gaussian
 * and are used to pre-blur album art on API 26–30 where RenderEffect is unavailable.
 */
object BoxBlur {
    fun blur(pix: IntArray, w: Int, h: Int, radius: Int, passes: Int = 2) {
        if (w <= 0 || h <= 0 || radius < 1 || pix.size < w * h) return
        repeat(passes) {
            blurHorizontal(pix, w, h, radius)
            blurVertical(pix, w, h, radius)
        }
    }

    private fun blurHorizontal(pix: IntArray, w: Int, h: Int, r: Int) {
        val out = IntArray(w * h)
        val div = r * 2 + 1
        for (y in 0 until h) {
            val row = y * w
            var sa = 0
            var sr = 0
            var sg = 0
            var sb = 0
            for (k in -r..r) {
                val p = pix[row + k.coerceIn(0, w - 1)]
                sa += p ushr 24
                sr += (p ushr 16) and 0xFF
                sg += (p ushr 8) and 0xFF
                sb += p and 0xFF
            }
            for (x in 0 until w) {
                out[row + x] = ((sa / div) shl 24) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
                val add = pix[row + (x + r + 1).coerceIn(0, w - 1)]
                val sub = pix[row + (x - r).coerceIn(0, w - 1)]
                sa += (add ushr 24) - (sub ushr 24)
                sr += ((add ushr 16) and 0xFF) - ((sub ushr 16) and 0xFF)
                sg += ((add ushr 8) and 0xFF) - ((sub ushr 8) and 0xFF)
                sb += (add and 0xFF) - (sub and 0xFF)
            }
        }
        System.arraycopy(out, 0, pix, 0, w * h)
    }

    private fun blurVertical(pix: IntArray, w: Int, h: Int, r: Int) {
        val out = IntArray(w * h)
        val div = r * 2 + 1
        for (x in 0 until w) {
            var sa = 0
            var sr = 0
            var sg = 0
            var sb = 0
            for (k in -r..r) {
                val p = pix[k.coerceIn(0, h - 1) * w + x]
                sa += p ushr 24
                sr += (p ushr 16) and 0xFF
                sg += (p ushr 8) and 0xFF
                sb += p and 0xFF
            }
            for (y in 0 until h) {
                out[y * w + x] = ((sa / div) shl 24) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
                val add = pix[(y + r + 1).coerceIn(0, h - 1) * w + x]
                val sub = pix[(y - r).coerceIn(0, h - 1) * w + x]
                sa += (add ushr 24) - (sub ushr 24)
                sr += ((add ushr 16) and 0xFF) - ((sub ushr 16) and 0xFF)
                sg += ((add ushr 8) and 0xFF) - ((sub ushr 8) and 0xFF)
                sb += (add and 0xFF) - (sub and 0xFF)
            }
        }
        System.arraycopy(out, 0, pix, 0, w * h)
    }
}
