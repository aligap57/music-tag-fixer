package ir.musictag.core

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Now Playing colours from the album cover: a dark gradient background and an accent that always keeps
 * readable contrast with white text / the background. Pure ARGB maths so it is unit-tested without Android;
 * the app feeds it androidx.palette swatches.
 */
object CoverPalette {
    data class Colors(val top: Int, val bottom: Int, val accent: Int, val onAccent: Int, val fromCover: Boolean)

    const val DEFAULT_ACCENT = 0xFFB4A2FF.toInt()
    const val DEFAULT_TOP = 0xFF1A1630.toInt()
    const val BLACK = 0xFF000000.toInt()
    const val WHITE = 0xFFFFFFFF.toInt()
    /** White text on the background needs at least this (WCAG AA for normal text). */
    const val MIN_TEXT_CONTRAST = 4.5
    /** Accent (buttons, slider) against the background. */
    const val MIN_ACCENT_CONTRAST = 3.0

    val fallback = Colors(DEFAULT_TOP, BLACK, DEFAULT_ACCENT, 0xFF1B1235.toInt(), false)

    /**
     * [background] candidates in order of preference (dark muted, dominant, muted...), [accent] candidates
     * (vibrant, light vibrant, dominant...). Nulls are skipped. Greys are not used as accent.
     */
    fun derive(background: List<Int?>, accent: List<Int?>): Colors {
        val bgSeed = background.firstOrNull { it != null } ?: return fallback
        var top = bgSeed
        // Darken until white text is readable on it.
        var guard = 0
        while (contrast(WHITE, top) < MIN_TEXT_CONTRAST + 2.5 && guard++ < 40) top = mix(top, BLACK, 0.12)
        val bottom = mix(top, BLACK, 0.75)
        val candidates = (accent + background).filterNotNull().filter { saturation(it) >= 0.25 }
        var acc: Int? = null
        for (c in candidates) {
            var x = c; var g = 0
            while (contrast(x, top) < MIN_ACCENT_CONTRAST && g++ < 30) x = mix(x, WHITE, 0.12)
            if (contrast(x, top) >= MIN_ACCENT_CONTRAST && saturation(x) >= 0.15) { acc = x; break }
        }
        val a = acc ?: DEFAULT_ACCENT
        val onA = if (contrast(BLACK, a) >= contrast(WHITE, a)) 0xFF101014.toInt() else WHITE
        return Colors(top or 0xFF000000.toInt(), bottom or 0xFF000000.toInt(), a or 0xFF000000.toInt(), onA, true)
    }

    fun luminance(c: Int): Double {
        fun ch(v: Int): Double { val s = v / 255.0; return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * ch((c shr 16) and 0xFF) + 0.7152 * ch((c shr 8) and 0xFF) + 0.0722 * ch(c and 0xFF)
    }

    fun contrast(a: Int, b: Int): Double {
        val la = luminance(a); val lb = luminance(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    fun mix(a: Int, b: Int, t: Double): Int {
        fun m(x: Int, y: Int) = (x + (y - x) * t).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (m((a shr 16) and 0xFF, (b shr 16) and 0xFF) shl 16) or
            (m((a shr 8) and 0xFF, (b shr 8) and 0xFF) shl 8) or m(a and 0xFF, b and 0xFF)
    }

    fun saturation(c: Int): Double {
        val r = ((c shr 16) and 0xFF) / 255.0; val g = ((c shr 8) and 0xFF) / 255.0; val b = (c and 0xFF) / 255.0
        val mx = max(r, max(g, b)); val mn = min(r, min(g, b))
        if (mx == 0.0) return 0.0
        return (mx - mn) / mx
    }
}
