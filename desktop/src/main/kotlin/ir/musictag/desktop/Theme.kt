package ir.musictag.desktop

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import ir.musictag.app.AmoledColors
import ir.musictag.app.AppShapes
import ir.musictag.app.DarkColors
import ir.musictag.app.WhiteColors

enum class ThemeMode(val pref: String) {
    SYSTEM("system"), AMOLED("amoled"), DARK("dark"), LIGHT("light");

    companion object {
        fun fromPref(v: String?): ThemeMode = entries.firstOrNull { it.pref == v } ?: AMOLED
    }
}

/** Status colours that work on all three schemes. */
data class StatusColors(val success: Color, val warning: Color, val danger: Color)

val LocalStatusColors = staticCompositionLocalOf { StatusColors(Color(0xFF7BD88F), Color(0xFFFFC857), Color(0xFFFF8A80)) }

val Vazirmatn: FontFamily = FontFamily(
    Font("fonts/vazirmatn_regular.ttf", FontWeight.Normal),
    Font("fonts/vazirmatn_medium.ttf", FontWeight.Medium),
    Font("fonts/vazirmatn_bold.ttf", FontWeight.Bold),
)

/** Same Vazirmatn type scale as Android 1.48+ (desktop sizes are the Material 3 defaults). */
val AppTypography: Typography = Typography().let { t ->
    fun TextStyle.v(weight: FontWeight? = null) = copy(fontFamily = Vazirmatn, fontWeight = weight ?: fontWeight)
    Typography(
        displayLarge = t.displayLarge.v(), displayMedium = t.displayMedium.v(), displaySmall = t.displaySmall.v(),
        headlineLarge = t.headlineLarge.v(FontWeight.Bold), headlineMedium = t.headlineMedium.v(FontWeight.Bold),
        headlineSmall = t.headlineSmall.v(FontWeight.Bold),
        titleLarge = t.titleLarge.v(FontWeight.Bold).copy(fontSize = 21.sp), titleMedium = t.titleMedium.v(FontWeight.Medium),
        titleSmall = t.titleSmall.v(FontWeight.Medium),
        bodyLarge = t.bodyLarge.v(), bodyMedium = t.bodyMedium.v(), bodySmall = t.bodySmall.v(),
        labelLarge = t.labelLarge.v(FontWeight.Medium), labelMedium = t.labelMedium.v(FontWeight.Medium),
        labelSmall = t.labelSmall.v(FontWeight.Medium),
    )
}

fun schemeFor(mode: ThemeMode, systemDark: Boolean): ColorScheme = when (mode) {
    ThemeMode.SYSTEM -> if (systemDark) AmoledColors else WhiteColors
    ThemeMode.LIGHT -> WhiteColors
    ThemeMode.DARK -> DarkColors
    ThemeMode.AMOLED -> AmoledColors
}

@Composable
fun AppTheme(mode: ThemeMode, lang: Lang, accent: String = DesktopAccent.VIOLET, content: @Composable () -> Unit) {
    val base = schemeFor(mode, isSystemInDarkTheme())
    val light = base === WhiteColors
    val colors = DesktopAccent.apply(base, dark = !light, saved = accent)
    val tones = DesktopAccent.tonesFor(dark = !light, saved = accent)
    val status = if (light) StatusColors(Color(0xFF1B7F3B), Color(0xFF9A6200), Color(0xFFB3261E))
    else StatusColors(Color(0xFF7BD88F), Color(0xFFFFC857), Color(0xFFFF8A80))
    val dir = if (lang == Lang.FA) LayoutDirection.Rtl else LayoutDirection.Ltr
    CompositionLocalProvider(
        LocalLayoutDirection provides dir,
        LocalStatusColors provides status,
        DesktopAccent.LocalAccentTones provides tones,
    ) {
        MaterialTheme(colorScheme = colors, typography = AppTypography, shapes = AppShapes, content = content)
    }
}
