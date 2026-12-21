@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package ir.musictag.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin

/**
 * Port of Android 1.51 «رنگ برنامه»: 12 presets + custom HSV/hex colour, deep v2connect-style tones in dark/AMOLED
 * themes, and brushed metallic silver borders. Saved in settings.properties as "accent" = preset id or "custom:#RRGGBB".
 */
object DesktopAccent {
    const val VIOLET = "violet"
    const val CUSTOM_PREFIX = "custom:"

    data class Preset(val id: String, val seed: Int, val label: () -> String)

    val PRESETS: List<Preset> = listOf(
        Preset(VIOLET, 0xFF7C5CFF.toInt()) { S.accentViolet },
        Preset("blue", 0xFF1986E3.toInt()) { S.accentBlue },
        Preset("teal", 0xFF009688.toInt()) { S.accentTeal },
        Preset("green", 0xFF2E9E4F.toInt()) { S.accentGreen },
        Preset("lime", 0xFF8BC34A.toInt()) { S.accentLime },
        Preset("amber", 0xFFFFB300.toInt()) { S.accentAmber },
        Preset("orange", 0xFFF57C00.toInt()) { S.accentOrange },
        Preset("red", 0xFFE53935.toInt()) { S.accentRed },
        Preset("pink", 0xFFEC407A.toInt()) { S.accentPink },
        Preset("magenta", 0xFFC02AA8.toInt()) { S.accentMagenta },
        Preset("indigo", 0xFF3F51B5.toInt()) { S.accentIndigo },
        Preset("grey", 0xFF8A8D98.toInt()) { S.accentGrey },
    )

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

    fun isValid(saved: String?): Boolean {
        val s = saved?.trim() ?: return false
        if (PRESETS.any { it.id == s }) return true
        return s.startsWith(CUSTOM_PREFIX) && parseHex(s.removePrefix(CUSTOM_PREFIX)) != null
    }

    fun normalize(saved: String?): String = saved?.trim()?.let { if (isValid(it)) it else null } ?: VIOLET

    fun seedOf(saved: String?): Int {
        val s = normalize(saved)
        if (s.startsWith(CUSTOM_PREFIX)) return parseHex(s.removePrefix(CUSTOM_PREFIX)) ?: PRESETS[0].seed
        return PRESETS.firstOrNull { it.id == s }?.seed ?: PRESETS[0].seed
    }

    fun hsvToArgb(h: Float, s: Float, v: Float): Int {
        val hh = ((h % 360f) + 360f) % 360f
        val ss = s.coerceIn(0f, 1f); val vv = v.coerceIn(0f, 1f)
        val c = vv * ss
        val x = c * (1f - abs((hh / 60f) % 2f - 1f))
        val m = vv - c
        val (r1, g1, b1) = when {
            hh < 60f -> Triple(c, x, 0f)
            hh < 120f -> Triple(x, c, 0f)
            hh < 180f -> Triple(0f, c, x)
            hh < 240f -> Triple(0f, x, c)
            hh < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        val r = ((r1 + m) * 255f).toInt().coerceIn(0, 255)
        val g = ((g1 + m) * 255f).toInt().coerceIn(0, 255)
        val b = ((b1 + m) * 255f).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    fun argbToHsv(argb: Int): Triple<Float, Float, Float> {
        val r = ((argb shr 16) and 0xFF) / 255f
        val g = ((argb shr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        val max = maxOf(r, g, b); val min = minOf(r, g, b)
        val d = max - min
        val h = when {
            d == 0f -> 0f
            max == r -> 60f * (((g - b) / d) % 6f)
            max == g -> 60f * (((b - r) / d) + 2f)
            else -> 60f * (((r - g) / d) + 4f)
        }.let { if (it < 0f) it + 360f else it }
        val s = if (max == 0f) 0f else d / max
        return Triple(h, s, max)
    }

    // ---------------- CIELAB tonal palettes ----------------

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

    data class Tones(
        val deep: Boolean,
        val gradTop: Int, val gradMid: Int, val gradBottom: Int,
        val accentText: Int,
        val highlight: Int,
        val chipFill: Int,
    )

    val LocalAccentTones = staticCompositionLocalOf {
        Tones(false, 0xFF5B3FD6.toInt(), 0xFF5B3FD6.toInt(), 0xFF5B3FD6.toInt(), 0xFF5B3FD6.toInt(), 0xFF9EAAB8.toInt(), 0xFFECE7FF.toInt())
    }

    private fun seedHueChroma(seed: Int): Pair<Double, Double> {
        val c = chromaOf(seed)
        return hueOf(seed) to (if (c < 12) c * 0.8 else c.coerceIn(30.0, 64.0))
    }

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

    fun lightTones(seed: Int): Tones {
        val r = roles(seed, dark = false)
        return Tones(false, r.primary, r.primary, r.primary, r.primary, 0xFFB8BCC2.toInt(), r.primaryContainer)
    }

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

    fun apply(base: ColorScheme, dark: Boolean, saved: String?): ColorScheme {
        val s = normalize(saved)
        if (s == VIOLET && !dark) return base
        return runCatching {
            val r = roles(seedOf(s), dark)
            base.copy(
                primary = Color(r.primary), onPrimary = Color(r.onPrimary),
                primaryContainer = Color(r.primaryContainer), onPrimaryContainer = Color(r.onPrimaryContainer),
                secondary = Color(r.secondary), onSecondary = Color(r.onSecondary),
                secondaryContainer = Color(r.secondaryContainer), onSecondaryContainer = Color(r.onSecondaryContainer),
                tertiary = Color(r.tertiary), onTertiary = Color(r.onTertiary),
                tertiaryContainer = Color(r.tertiaryContainer), onTertiaryContainer = Color(r.onTertiaryContainer),
                inversePrimary = Color(r.inversePrimary),
            )
        }.getOrDefault(base)
    }

    fun tonesFor(dark: Boolean, saved: String?): Tones = runCatching {
        if (!dark && normalize(saved) == VIOLET) {
            return lightTones(PRESETS[0].seed).copy(
                gradTop = 0xFF5B3FD6.toInt(), gradMid = 0xFF5B3FD6.toInt(),
                gradBottom = 0xFF5B3FD6.toInt(), accentText = 0xFF5B3FD6.toInt(),
            )
        }
        val seed = seedOf(saved)
        if (dark) deepTones(seed) else lightTones(seed)
    }.getOrDefault(deepTones(PRESETS[0].seed))
}

// ---------------- Brushed metallic silver borders & deep v2connect controls ----------------

val MetallicSilverBrush: Brush = Brush.linearGradient(
    0.00f to Color(0xFFE6E9ED),
    0.30f to Color(0xFF9AA1AA),
    0.62f to Color(0xFF5E646C),
    0.82f to Color(0xFFC9CED4),
    1.00f to Color(0xFF7C828A),
    start = Offset.Zero,
    end = Offset.Infinite,
)

fun Modifier.metallicBorder(shape: Shape, width: Dp = 1.25.dp): Modifier =
    this.border(BorderStroke(width, MetallicSilverBrush), shape)

@Composable
fun Modifier.darkMetallicBorder(shape: Shape, width: Dp = 1.25.dp): Modifier =
    if (DesktopAccent.LocalAccentTones.current.deep) metallicBorder(shape, width) else this

@Composable
fun Button(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = ButtonDefaults.shape,
    colors: ButtonColors? = null,
    elevation: ButtonElevation? = ButtonDefaults.buttonElevation(),
    border: BorderStroke? = null,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val tones = DesktopAccent.LocalAccentTones.current
    if (!tones.deep || colors != null) {
        androidx.compose.material3.Button(onClick, modifier, enabled, shape, colors ?: ButtonDefaults.buttonColors(), elevation, border, contentPadding, interactionSource, content)
        return
    }
    val fill = Brush.verticalGradient(0.0f to Color(tones.gradTop), 0.5f to Color(tones.gradMid), 1.0f to Color(tones.gradBottom))
    val disabledFill = Brush.verticalGradient(listOf(Color(0xFF1A1A1C), Color(0xFF141416)))
    androidx.compose.material3.Button(
        onClick = onClick,
        modifier = modifier.background(if (enabled) fill else disabledFill, shape).metallicBorder(shape),
        enabled = enabled, shape = shape,
        colors = ButtonDefaults.buttonColors(
            containerColor = Color.Transparent, contentColor = Color.White,
            disabledContainerColor = Color.Transparent, disabledContentColor = Color(0xFF8A8A8E),
        ),
        elevation = null, border = null, contentPadding = contentPadding, interactionSource = interactionSource, content = content,
    )
}

@Composable
private fun SecondaryDarkButton(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    shape: Shape,
    contentPadding: PaddingValues,
    interactionSource: MutableInteractionSource?,
    content: @Composable RowScope.() -> Unit,
) {
    androidx.compose.material3.Button(
        onClick = onClick,
        modifier = modifier.metallicBorder(shape),
        enabled = enabled, shape = shape,
        colors = ButtonDefaults.buttonColors(
            containerColor = Color(0xFF131313), contentColor = Color.White,
            disabledContainerColor = Color(0xFF0C0C0C), disabledContentColor = Color(0xFF7A7A7E),
        ),
        elevation = null, border = null, contentPadding = contentPadding, interactionSource = interactionSource, content = content,
    )
}

@Composable
fun FilledTonalButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = ButtonDefaults.filledTonalShape,
    colors: ButtonColors? = null,
    elevation: ButtonElevation? = ButtonDefaults.filledTonalButtonElevation(),
    border: BorderStroke? = null,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val tones = DesktopAccent.LocalAccentTones.current
    if (!tones.deep || colors != null) {
        androidx.compose.material3.FilledTonalButton(onClick, modifier, enabled, shape, colors ?: ButtonDefaults.filledTonalButtonColors(), elevation, border, contentPadding, interactionSource, content)
        return
    }
    SecondaryDarkButton(onClick, modifier, enabled, shape, contentPadding, interactionSource, content)
}

@Composable
fun OutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = ButtonDefaults.outlinedShape,
    colors: ButtonColors? = null,
    elevation: ButtonElevation? = null,
    border: BorderStroke? = ButtonDefaults.outlinedButtonBorder(enabled),
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val tones = DesktopAccent.LocalAccentTones.current
    if (!tones.deep || colors != null) {
        androidx.compose.material3.OutlinedButton(onClick, modifier, enabled, shape, colors ?: ButtonDefaults.outlinedButtonColors(), elevation, border, contentPadding, interactionSource, content)
        return
    }
    SecondaryDarkButton(onClick, modifier, enabled, shape, contentPadding, interactionSource, content)
}

@Composable
fun FilterChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    shape: Shape = FilterChipDefaults.shape,
    colors: SelectableChipColors? = null,
    elevation: SelectableChipElevation? = FilterChipDefaults.filterChipElevation(),
    border: BorderStroke? = null,
    interactionSource: MutableInteractionSource? = null,
) {
    val tones = DesktopAccent.LocalAccentTones.current
    if (!tones.deep || colors != null) {
        androidx.compose.material3.FilterChip(selected, onClick, label, modifier, enabled, leadingIcon, trailingIcon, shape,
            colors ?: FilterChipDefaults.filterChipColors(), elevation, border ?: FilterChipDefaults.filterChipBorder(enabled, selected), interactionSource)
        return
    }
    val chipColors = FilterChipDefaults.filterChipColors(
        containerColor = Color(0xFF131313), labelColor = Color(0xFFD0D0D6), iconColor = Color(0xFFD0D0D6),
        selectedContainerColor = Color(tones.chipFill), selectedLabelColor = Color.White, selectedLeadingIconColor = Color.White,
    )
    val chipBorder = border ?: if (selected) BorderStroke(1.25.dp, Color(tones.accentText)) else BorderStroke(1.dp, MetallicSilverBrush)
    androidx.compose.material3.FilterChip(selected, onClick, label, modifier, enabled, leadingIcon, trailingIcon, shape, chipColors, elevation, chipBorder, interactionSource)
}

// ---------------- Settings UI: App colour picker ----------------

@Composable
fun AccentColorSection(model: AppModel) {
    val saved = DesktopAccent.normalize(model.accent)
    val isCustom = saved.startsWith(DesktopAccent.CUSTOM_PREFIX)
    var showCustom by remember { mutableStateOf(false) }

    Text(S.appColor, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 8.dp))
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.padding(vertical = 8.dp),
    ) {
        DesktopAccent.PRESETS.forEach { preset ->
            val sel = saved == preset.id
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(54.dp)) {
                Box(
                    Modifier.size(34.dp).clip(CircleShape).background(Color(preset.seed))
                        .then(if (sel) Modifier.border(2.5.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier.border(1.dp, Color.White.copy(alpha = 0.25f), CircleShape))
                        .clickable { model.updateAccent(preset.id) },
                    contentAlignment = Alignment.Center,
                ) {
                    if (sel) Icon(Icons.Filled.Check, preset.label(), tint = Color.White, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.height(3.dp))
                Text(preset.label(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        FilterChip(
            selected = isCustom,
            onClick = { showCustom = true },
            label = { Text(if (isCustom) "${S.accentCustom} (${DesktopAccent.hexOf(DesktopAccent.seedOf(saved))})" else S.accentCustom) },
            leadingIcon = if (isCustom) {
                { Box(Modifier.size(14.dp).clip(CircleShape).background(Color(DesktopAccent.seedOf(saved)))) }
            } else null,
        )
    }

    if (showCustom) {
        CustomAccentDialog(
            initialArgb = DesktopAccent.seedOf(saved),
            onDismiss = { showCustom = false },
            onApply = { argb ->
                model.updateAccent(DesktopAccent.customValue(argb))
                showCustom = false
            },
        )
    }
}

@Composable
private fun CustomAccentDialog(initialArgb: Int, onDismiss: () -> Unit, onApply: (Int) -> Unit) {
    val init = remember(initialArgb) { DesktopAccent.argbToHsv(initialArgb) }
    var h by remember { mutableStateOf(init.first) }
    var s by remember { mutableStateOf(init.second) }
    var v by remember { mutableStateOf(init.third) }
    val curArgb = DesktopAccent.hsvToArgb(h, s, v)
    var hexText by remember { mutableStateOf(DesktopAccent.hexOf(initialArgb)) }
    val parsed = DesktopAccent.parseHex(hexText)

    fun syncFromHsv() { hexText = DesktopAccent.hexOf(DesktopAccent.hsvToArgb(h, s, v)) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(S.accentCustomTitle) },
        text = {
            Column(Modifier.widthIn(min = 340.dp, max = 420.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)).background(Color(curArgb)).metallicBorder(RoundedCornerShape(12.dp)))
                    Column {
                        Text(S.accentPreview, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(DesktopAccent.hexOf(curArgb), style = MaterialTheme.typography.titleMedium, fontFamily = FontFamily.Monospace)
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text("${S.accentHue}: ${h.toInt()}°", style = MaterialTheme.typography.bodySmall)
                Slider(h, { h = it; syncFromHsv() }, valueRange = 0f..360f)
                Text("${S.accentSat}: ${(s * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                Slider(s, { s = it; syncFromHsv() }, valueRange = 0f..1f)
                Text("${S.accentVal}: ${(v * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                Slider(v, { v = it; syncFromHsv() }, valueRange = 0.15f..1f)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = hexText,
                    onValueChange = { txt ->
                        hexText = txt
                        DesktopAccent.parseHex(txt)?.let { p ->
                            val (nh, ns, nv) = DesktopAccent.argbToHsv(p)
                            h = nh; s = ns; v = nv
                        }
                    },
                    label = { Text(S.accentHex) },
                    singleLine = true,
                    isError = parsed == null,
                    supportingText = if (parsed == null) ({ Text(S.accentHexBad) }) else null,
                    textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr, fontFamily = FontFamily.Monospace),
                    modifier = Modifier.fillMaxWidth().trackTextFocus(),
                )
            }
        },
        confirmButton = {
            Button(enabled = parsed != null, onClick = { onApply(parsed ?: curArgb) }) { Text(S.save) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(S.cancel) }
        },
    )
}
