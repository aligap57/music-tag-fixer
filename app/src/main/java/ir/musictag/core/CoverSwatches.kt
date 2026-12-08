package ir.musictag.core

import kotlin.math.max
import kotlin.math.min

/**
 * Picks background / accent candidates from raw cover pixels (ARGB ints) for [CoverPalette.derive], without
 * androidx.palette: colours are bucketed (4 bits per channel), then the most common dark-or-muted buckets become
 * background candidates and the most common saturated buckets become accent candidates. Used by the macOS app;
 * pure maths so it is unit-tested on the JVM.
 */
object CoverSwatches {
    data class Swatches(val background: List<Int?>, val accent: List<Int?>)

    fun from(pixels: IntArray): Swatches {
        if (pixels.isEmpty()) return Swatches(emptyList(), emptyList())
        val counts = HashMap<Int, IntArray>() // bucket -> [count, rSum, gSum, bSum]
        for (p in pixels) {
            if ((p ushr 24) < 128) continue
            val r = (p shr 16) and 0xFF; val g = (p shr 8) and 0xFF; val b = p and 0xFF
            val key = ((r shr 4) shl 8) or ((g shr 4) shl 4) or (b shr 4)
            val a = counts.getOrPut(key) { IntArray(4) }
            a[0]++; a[1] += r; a[2] += g; a[3] += b
        }
        if (counts.isEmpty()) return Swatches(emptyList(), emptyList())
        val avg = counts.values.map { a -> a[0] to rgb(a[1] / a[0], a[2] / a[0], a[3] / a[0]) }
            .sortedByDescending { it.first }
        val total = avg.sumOf { it.first }.toDouble()
        val bg = avg.filter { (_, c) -> lightness(c) < 0.55 }.map { it.second }.take(3)
            .ifEmpty { avg.take(2).map { it.second } }
        val accent = avg.filter { (n, c) -> CoverPalette.saturation(c) >= 0.35 && n / total >= 0.004 && lightness(c) in 0.25..0.85 }
            .sortedByDescending { (n, c) -> n * (0.5 + CoverPalette.saturation(c)) }
            .map { it.second }.take(3)
        return Swatches(bg, accent)
    }

    fun colors(pixels: IntArray): CoverPalette.Colors {
        val s = from(pixels)
        return CoverPalette.derive(s.background, s.accent)
    }

    fun rgb(r: Int, g: Int, b: Int): Int = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    fun lightness(c: Int): Double {
        val r = ((c shr 16) and 0xFF) / 255.0; val g = ((c shr 8) and 0xFF) / 255.0; val b = (c and 0xFF) / 255.0
        return (max(r, max(g, b)) + min(r, min(g, b))) / 2
    }
}
