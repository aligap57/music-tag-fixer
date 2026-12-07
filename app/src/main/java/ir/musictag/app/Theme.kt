package ir.musictag.app

import android.app.Activity
import android.graphics.drawable.ColorDrawable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Surface
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

// 1.48 palettes. One refined violet accent family with a cool cyan secondary; no Material You tint.
// Body text meets WCAG AAA on every scheme; onSurfaceVariant stays at least AA.
internal val WhiteColors = lightColorScheme(
    primary = Color(0xFF5B3FD6), onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFECE7FF), onPrimaryContainer = Color(0xFF1C0F55),
    secondary = Color(0xFF00658F), onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDDF1FF), onSecondaryContainer = Color(0xFF00283A),
    tertiary = Color(0xFF9C2B7A), onTertiary = Color(0xFFFFFFFF),
    background = Color(0xFFFFFFFF), onBackground = Color(0xFF121216),
    surface = Color(0xFFFFFFFF), onSurface = Color(0xFF121216),
    surfaceVariant = Color(0xFFF1F0F5), onSurfaceVariant = Color(0xFF45444C),
    surfaceContainerLowest = Color(0xFFFFFFFF), surfaceContainerLow = Color(0xFFF9F8FC),
    surfaceContainer = Color(0xFFF5F4F9), surfaceContainerHigh = Color(0xFFEFEEF4),
    surfaceContainerHighest = Color(0xFFE9E8EF),
    outline = Color(0xFF77767F), outlineVariant = Color(0xFFD7D5DE),
    inverseSurface = Color(0xFF121216), inverseOnSurface = Color(0xFFF4F3F8),
    inversePrimary = Color(0xFFC6B8FF),
    error = Color(0xFFB3261E), onError = Color(0xFFFFFFFF),
    scrim = Color(0xFF000000),
)

internal val DarkColors = darkColorScheme(
    primary = Color(0xFFC3B5FF), onPrimary = Color(0xFF24145E),
    primaryContainer = Color(0xFF3A2D78), onPrimaryContainer = Color(0xFFEDE8FF),
    secondary = Color(0xFF7FD0FF), onSecondary = Color(0xFF00344B),
    secondaryContainer = Color(0xFF0E3F57), onSecondaryContainer = Color(0xFFD6EFFF),
    tertiary = Color(0xFFFFADE0), onTertiary = Color(0xFF5A0F45),
    background = Color(0xFF131317), onBackground = Color(0xFFF1F0F5),
    surface = Color(0xFF131317), onSurface = Color(0xFFF1F0F5),
    surfaceVariant = Color(0xFF26252C), onSurfaceVariant = Color(0xFFCAC8D2),
    surfaceContainerLowest = Color(0xFF0E0E11), surfaceContainerLow = Color(0xFF18181D),
    surfaceContainer = Color(0xFF1C1C22), surfaceContainerHigh = Color(0xFF24242A),
    surfaceContainerHighest = Color(0xFF2E2E35),
    outline = Color(0xFF928F9B), outlineVariant = Color(0xFF3F3E46),
    inverseSurface = Color(0xFFF1F0F5), inverseOnSurface = Color(0xFF131317),
    inversePrimary = Color(0xFF5B3FD6),
    error = Color(0xFFFFB4AB), onError = Color(0xFF690005),
    scrim = Color(0xFF000000),
)

/** True black backgrounds (pixels off on OLED), dark-grey raised surfaces (#0E0E10 / #161618). */
internal val AmoledColors = darkColorScheme(
    primary = Color(0xFFB9A8FF), onPrimary = Color(0xFF1C1145),
    primaryContainer = Color(0xFF2A2152), onPrimaryContainer = Color(0xFFEDE8FF),
    secondary = Color(0xFF6FD3FF), onSecondary = Color(0xFF00293B),
    secondaryContainer = Color(0xFF0B2B3B), onSecondaryContainer = Color(0xFFD3EFFF),
    tertiary = Color(0xFFFF9BD8), onTertiary = Color(0xFF4D0A3A),
    background = Color(0xFF000000), onBackground = Color(0xFFF4F4F6),
    surface = Color(0xFF000000), onSurface = Color(0xFFF4F4F6),
    surfaceVariant = Color(0xFF161618), onSurfaceVariant = Color(0xFFC9C8CF),
    surfaceContainerLowest = Color(0xFF000000), surfaceContainerLow = Color(0xFF0A0A0B),
    surfaceContainer = Color(0xFF0E0E10), surfaceContainerHigh = Color(0xFF161618),
    surfaceContainerHighest = Color(0xFF1E1E21),
    surfaceTint = Color(0xFF000000),
    outline = Color(0xFF8E8C96), outlineVariant = Color(0xFF2A2A2E),
    inverseSurface = Color(0xFFF4F4F6), inverseOnSurface = Color(0xFF101012),
    inversePrimary = Color(0xFF5B3FD6),
    error = Color(0xFFFFB4AB), onError = Color(0xFF690005),
    scrim = Color(0xFF000000),
)

/** Vazirmatn for every text style (Persian and Latin), with slightly tighter, modern headings. */
internal val AppTypography: Typography = Typography().let { t ->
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

internal val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp), small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp), extraLarge = RoundedCornerShape(28.dp),
)

/** Consistent icon sizes across screens. */
object IconSize {
    val Small = 18.dp
    val Medium = 24.dp
    val Large = 32.dp
}

fun schemeFor(mode: ThemeMode, systemDark: Boolean) = when (mode) {
    ThemeMode.AUTO -> if (systemDark) AmoledColors else WhiteColors
    ThemeMode.LIGHT -> WhiteColors
    ThemeMode.DARK -> DarkColors
    ThemeMode.AMOLED -> AmoledColors
}

@Composable
fun AppTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val colors = schemeFor(mode, isSystemInDarkTheme())
    val dark = colors !== WhiteColors
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val bar = colors.surfaceContainer.toArgb()
            window.statusBarColor = colors.background.toArgb()
            window.navigationBarColor = bar
            window.setBackgroundDrawable(ColorDrawable(colors.background.toArgb()))
            val insets = WindowCompat.getInsetsController(window, view)
            insets.isAppearanceLightStatusBars = !dark
            insets.isAppearanceLightNavigationBars = !dark
        }
    }
    MaterialTheme(colorScheme = colors, typography = AppTypography, shapes = AppShapes) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { content() }
    }
}
