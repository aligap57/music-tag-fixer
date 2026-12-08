package ir.musictag.app

import android.content.Context
import android.os.Build
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 1.51 «رنگ برنامه»: the user picks the accent colour of the controls (buttons, chips, selected states, switches,
 * checkboxes, accent text, nav indicator). Backgrounds / surfaces stay the neutral ones of the theme.
 *
 * Saved value (SharedPreferences "settings" / "accent"): "violet" (default) | preset id | "custom:#RRGGBB" | "wallpaper".
 * Anything invalid falls back to violet; nothing here throws.
 */
object AccentColor {
    const val VIOLET = "violet"
    const val WALLPAPER = "wallpaper"
    const val CUSTOM_PREFIX = "custom:"

    data class Preset(val id: String, val seed: Int, val nameRes: Int)

    /** Seed = the preset's colour as the user sees it in the swatch (a mid tone). */
    val PRESETS: List<Preset> = listOf(
        Preset(VIOLET, 0xFF7C5CFF.toInt(), R.string.accent_violet),
        Preset("blue", 0xFF1986E3.toInt(), R.string.accent_blue),
        Preset("teal", 0xFF009688.toInt(), R.string.accent_teal),
        Preset("green", 0xFF2E9E4F.toInt(), R.string.accent_green),
        Preset("lime", 0xFF8BC34A.toInt(), R.string.accent_lime),
        Preset("amber", 0xFFFFB300.toInt(), R.string.accent_amber),
        Preset("orange", 0xFFF57C00.toInt(), R.string.accent_orange),
        Preset("red", 0xFFE53935.toInt(), R.string.accent_red),
        Preset("pink", 0xFFEC407A.toInt(), R.string.accent_pink),
        Preset("magenta", 0xFFC02AA8.toInt(), R.string.accent_magenta),
        Preset("indigo", 0xFF3F51B5.toInt(), R.string.accent_indigo),
        Preset("grey", 0xFF8A8D98.toInt(), R.string.accent_grey),
    )

    fun isWallpaperSupported(): Boolean = Build.VERSION.SDK_INT >= 31

    /** "#RGB" / "#RRGGBB" / "RRGGBB" -> 0xFFRRGGBB, or null. Manual parsing (no regex). */
    fun parseHex(text: String?): Int? {
        var s = text?.trim() ?: return null
        if (s.startsWith("#")) s = s.substring(1)
        if (s.length == 3 && s.all { it.isHex() }) s = s.map { "$it$it" }.joinToString("")
        if (s.length != 6 || !s.all { it.isHex() }) return null
        return (0xFF000000L or s.toLong(16)).toInt()
    }

    private fun Char.isHex() = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'

    fun hexOf(argb: Int): String = "#%06X".format(argb and 0xFFFFFF)

    fun customValue(argb: Int) = CUSTOM_PREFIX + hexOf(argb)

    /** True when [saved] is a value this version understands (on this Android version). */
    fun isValid(saved: String?): Boolean {
        val s = saved?.trim() ?: return false
        if (s == WALLPAPER) return isWallpaperSupported()
        if (PRESETS.any { it.id == s }) return true
        return s.startsWith(CUSTOM_PREFIX) && parseHex(s.removePrefix(CUSTOM_PREFIX)) != null
    }

    /** Normalised saved value; invalid / unknown / wallpaper on Android < 12 -> violet. */
    fun normalize(saved: String?): String = saved?.trim()?.let { if (isValid(it)) it else null } ?: VIOLET

    /** The seed colour of a saved value (wallpaper: the system's accent_color if readable, else violet). */
    fun seedOf(ctx: Context?, saved: String?): Int {
        val s = normalize(saved)
        if (s == WALLPAPER) return wallpaperSeed(ctx) ?: PRESETS[0].seed
        if (s.startsWith(CUSTOM_PREFIX)) return parseHex(s.removePrefix(CUSTOM_PREFIX)) ?: PRESETS[0].seed
        return PRESETS.firstOrNull { it.id == s }?.seed ?: PRESETS[0].seed
    }

    private fun wallpaperSeed(ctx: Context?): Int? {
        if (ctx == null || !isWallpaperSupported()) return null
        return runCatching {
            // system_accent1_500 is the Material You primary tone.
            val id = android.content.res.Resources.getSystem().getIdentifier("system_accent1_500", "color", "android")
            if (id != 0) ctx.getColor(id) or 0xFF000000.toInt() else dynamicDarkColorScheme(ctx).primary.let {
                (it.toArgb())
            }
        }.getOrNull()
    }

    // ---------------- tonal palettes (CIELAB L* = Material tone) ----------------

    private class Lab(val l: Double, val a: Double, val b: Double)

    private fun srgbToLinear(c: Double) = if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    private fun linearToSrgb(c: Double) = if (c <= 0.0031308) c * 12.92 else 1.055 * c.pow(1 / 2.4) - 0.055

    private fun labOf(argb: Int): Lab {
        val r = srgbToLinear(((argb shr 16) and 0xFF) / 255.0)
        val g = srgbToLinear(((argb shr 8) and 0xFF) / 255.0)
        val b = srgbToLinear((argb and 0xFF) / 255.0)
        fun f(t: Double) = if (t > 0.008856) cbrt(t) else 7.787 * t + 16.0 / 116
        val x = f((0.4124564 * r + 0.3575761 * g + 0.1804375 * b) / 0.95047)
        val y = f(0.2126729 * r + 0.7151522 * g + 0.0721750 * b)
        val z = f((0.0193339 * r + 0.1191920 * g + 0.9503041 * b) / 1.08883)
        return Lab(116 * y - 16, 500 * (x - y), 200 * (y - z))
    }

    /** Lab -> ARGB, or null when outside sRGB. */
    private fun argbOf(l: Double, a: Double, b: Double): Int? {
        val fy = (l + 16) / 116; val fx = fy + a / 500; val fz = fy - b / 200
        fun fi(t: Double) = if (t.pow(3) > 0.008856) t.pow(3) else (t - 16.0 / 116) / 7.787
        val x = fi(fx) * 0.95047; val y = fi(fy); val z = fi(fz) * 1.08883
        val r = 3.2404542 * x - 1.5371385 * y - 0.4985314 * z
        val g = -0.9692660 * x + 1.8760108 * y + 0.0415560 * z
        val bb = 0.0556434 * x - 0.2040259 * y + 1.0572252 * z
        val eps = 0.0005
        if (r < -eps || g < -eps || bb < -eps || r > 1 + eps || g > 1 + eps || bb > 1 + eps) return null
        fun c(v: Double) = (linearToSrgb(v.coerceIn(0.0, 1.0)) * 255).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (c(r) shl 16) or (c(g) shl 8) or c(bb)
    }

    /** Colour with the seed's hue, [chroma] and Material tone [tone] (0..100); chroma is reduced until it fits sRGB. */
    fun tone(hueDeg: Double, chroma: Double, tone: Double): Int {
        val h = Math.toRadians(hueDeg)
        var c = chroma
        while (c > 0) {
            argbOf(tone, c * cos(h), c * sin(h))?.let { return it }
            c -= 1.0
        }
        return argbOf(tone, 0.0, 0.0) ?: if (tone > 50) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
    }

    fun hueOf(argb: Int): Double { val l = labOf(argb); return (Math.toDegrees(atan2(l.b, l.a)) + 360) % 360 }
    fun chromaOf(argb: Int): Double { val l = labOf(argb); return hypot(l.a, l.b) }

    private fun rotate(h: Double, d: Double) = (h + d + 360) % 360

    fun contrast(a: Int, b: Int): Double {
        fun lum(c: Int): Double {
            val r = srgbToLinear(((c shr 16) and 0xFF) / 255.0); val g = srgbToLinear(((c shr 8) and 0xFF) / 255.0)
            val bl = srgbToLinear((c and 0xFF) / 255.0)
            return 0.2126 * r + 0.7152 * g + 0.0722 * bl
        }
        val la = lum(a); val lb = lum(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    data class Roles(
        val primary: Int, val onPrimary: Int, val primaryContainer: Int, val onPrimaryContainer: Int,
        val secondary: Int, val onSecondary: Int, val secondaryContainer: Int, val onSecondaryContainer: Int,
        val tertiary: Int, val onTertiary: Int, val tertiaryContainer: Int, val onTertiaryContainer: Int,
        val inversePrimary: Int,
    )


    /** Extra tones of the accent for the deep "v2connect" look (dark / AMOLED). ARGB ints. */
    data class Tones(
        val deep: Boolean,
        /** Filled-button gradient: top (tone ~40), middle (~20), bottom (~17). */
        val gradTop: Int, val gradMid: Int, val gradBottom: Int,
        /** Accent text on dark surfaces / chip stroke (tone ~66). */
        val accentText: Int,
        /** Light neutral highlight, slightly tinted toward the seed. */
        val highlight: Int,
        /** Selected chip / nav indicator fill (tone ~20, reduced chroma). */
        val chipFill: Int,
    )

    val LocalAccentTones = androidx.compose.runtime.staticCompositionLocalOf {
        Tones(false, 0xFF5B3FD6.toInt(), 0xFF5B3FD6.toInt(), 0xFF5B3FD6.toInt(), 0xFF5B3FD6.toInt(), 0xFF9EAAB8.toInt(), 0xFFECE7FF.toInt())
    }

    private fun seedHueChroma(seed: Int): Pair<Double, Double> {
        val c = chromaOf(seed)
        return hueOf(seed) to (if (c < 12) c * 0.8 else c.coerceIn(30.0, 64.0))
    }

    /** Deep tonal recipe (dark themes): fills tone 17–25 reduced chroma, gradient top ~41, accent text ~66. */
    fun deepTones(seed: Int): Tones {
        val (h, c) = seedHueChroma(seed)
        val fillC = (c * 0.55).coerceAtMost(22.0)
        val topC = (c * 0.85).coerceAtMost(36.0)
        return Tones(
            deep = true,
            gradTop = tone(h, topC, 41.0), gradMid = tone(h, fillC, 20.0), gradBottom = tone(h, fillC, 17.0),
            accentText = tone(h, c.coerceAtMost(46.0), 67.0),
            highlight = tone(h, 8.0, 70.0),
            chipFill = tone(h, fillC, 20.0),
        )
    }

    /** Light-theme tones for the same controls (standard M3-like, no deep look). */
    fun lightTones(seed: Int): Tones {
        val r = roles(seed, dark = false)
        return Tones(false, r.primary, r.primary, r.primary, r.primary, 0xFFB8BCC2.toInt(), r.primaryContainer)
    }

    /** Accent roles for a seed. Light: standard M3 tones. Dark: the deep recipe (deep fills, light accent text). */
    fun roles(seed: Int, dark: Boolean): Roles {
        val (hue, chroma) = seedHueChroma(seed)
        val secChroma = (chroma / 3).coerceAtMost(16.0)
        val terHue = rotate(hue, 60.0)
        val terChroma = (chroma / 2).coerceAtMost(24.0)
        fun t(h: Double, c: Double, tone: Double) = tone(h, c, tone)
        if (!dark) {
            var p = t(hue, chroma, 40.0)
            var g = 0
            while (contrast(p, 0xFFFFFFFF.toInt()) < 4.5 && g++ < 25) p = t(hue, chroma, 39.0 - g)
            return Roles(
                primary = p, onPrimary = 0xFFFFFFFF.toInt(),
                primaryContainer = t(hue, chroma, 90.0), onPrimaryContainer = t(hue, chroma, 10.0),
                secondary = t(hue, secChroma, 40.0), onSecondary = 0xFFFFFFFF.toInt(),
                secondaryContainer = t(hue, secChroma, 90.0), onSecondaryContainer = t(hue, secChroma, 10.0),
                tertiary = t(terHue, terChroma, 40.0), onTertiary = 0xFFFFFFFF.toInt(),
                tertiaryContainer = t(terHue, terChroma, 90.0), onTertiaryContainer = t(terHue, terChroma, 10.0),
                inversePrimary = t(hue, chroma, 80.0),
            )
        }
        val d = deepTones(seed)
        // primary = light accent (text buttons, "Select all", checkboxes, seek bar, switches' checked state)
        var p = d.accentText
        var g = 0
        while (contrast(p, 0xFF000000.toInt()) < 7.0 && g++ < 20) p = t(hue, chroma.coerceAtMost(46.0), 68.0 + g)
        return Roles(
            primary = p, onPrimary = t(hue, chroma * 0.5, 14.0),
            primaryContainer = d.chipFill, onPrimaryContainer = t(hue, chroma.coerceAtMost(40.0), 90.0),
            secondary = p, onSecondary = t(hue, secChroma, 14.0),
            secondaryContainer = d.chipFill, onSecondaryContainer = t(hue, secChroma + 8, 88.0),
            tertiary = t(terHue, terChroma, 72.0), onTertiary = t(terHue, terChroma, 16.0),
            tertiaryContainer = t(terHue, terChroma * 0.6, 22.0), onTertiaryContainer = t(terHue, terChroma, 90.0),
            inversePrimary = t(hue, chroma, 40.0),
        )
    }

    /** [base] (the theme's scheme) with its accent roles replaced. Violet + light = unchanged base; violet + dark = deep violet. */
    fun apply(ctx: Context?, base: ColorScheme, dark: Boolean, saved: String?): ColorScheme {
        val s = normalize(saved)
        if (s == VIOLET && !dark) return base
        return runCatching {
            if (s == WALLPAPER && ctx != null && isWallpaperSupported()) {
                val seed = wallpaperSeed(ctx)
                if (seed != null) return@runCatching withRoles(base, roles(seed, dark))
                val d = if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
                return@runCatching base.copy(
                    primary = d.primary, onPrimary = d.onPrimary, primaryContainer = d.primaryContainer, onPrimaryContainer = d.onPrimaryContainer,
                    secondary = d.secondary, onSecondary = d.onSecondary, secondaryContainer = d.secondaryContainer, onSecondaryContainer = d.onSecondaryContainer,
                    tertiary = d.tertiary, onTertiary = d.onTertiary, tertiaryContainer = d.tertiaryContainer, onTertiaryContainer = d.onTertiaryContainer,
                    inversePrimary = d.inversePrimary,
                )
            }
            withRoles(base, roles(seedOf(ctx, s), dark))
        }.getOrDefault(base)
    }

    private fun withRoles(base: ColorScheme, r: Roles) = base.copy(
        primary = Color(r.primary), onPrimary = Color(r.onPrimary),
        primaryContainer = Color(r.primaryContainer), onPrimaryContainer = Color(r.onPrimaryContainer),
        secondary = Color(r.secondary), onSecondary = Color(r.onSecondary),
        secondaryContainer = Color(r.secondaryContainer), onSecondaryContainer = Color(r.onSecondaryContainer),
        tertiary = Color(r.tertiary), onTertiary = Color(r.onTertiary),
        tertiaryContainer = Color(r.tertiaryContainer), onTertiaryContainer = Color(r.onTertiaryContainer),
        inversePrimary = Color(r.inversePrimary),
    )

    /** Tones for the controls of the current theme. */
    fun tonesFor(ctx: Context?, dark: Boolean, saved: String?): Tones = runCatching {
        if (!dark && normalize(saved) == VIOLET) return lightTones(PRESETS[0].seed).copy(gradTop = 0xFF5B3FD6.toInt(), gradMid = 0xFF5B3FD6.toInt(), gradBottom = 0xFF5B3FD6.toInt(), accentText = 0xFF5B3FD6.toInt())
        val seed = seedOf(ctx, saved)
        if (dark) deepTones(seed) else lightTones(seed)
    }.getOrDefault(deepTones(PRESETS[0].seed))

    /** Accent used by the home-screen widget (dark widget background): a light tone of the accent, with its dark on-colour. */
    fun widgetAccent(ctx: Context, saved: String?): Pair<Int, Int> = runCatching {
        val s = normalize(saved)
        if (s == VIOLET) return 0xFFB9A8FF.toInt() to 0xFF1C1145.toInt()
        val r = roles(seedOf(ctx, s), dark = true)
        r.primary to r.onPrimary
    }.getOrDefault(0xFFB9A8FF.toInt() to 0xFF1C1145.toInt())
}
