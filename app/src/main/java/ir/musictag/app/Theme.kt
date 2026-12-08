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
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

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
fun AppTheme(mode: ThemeMode, accent: String = AccentColor.VIOLET, content: @Composable () -> Unit) {
    val base = schemeFor(mode, isSystemInDarkTheme())
    val dark0 = base !== WhiteColors
    val ctx = androidx.compose.ui.platform.LocalContext.current
    // 1.51: only the accent roles change; backgrounds / surfaces stay the theme's neutral ones.
    val colors = remember(base, accent, dark0) { AccentColor.apply(ctx, base, dark0, accent) }
    val tones = remember(accent, dark0) { AccentColor.tonesFor(ctx, dark0, accent) }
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
        androidx.compose.runtime.CompositionLocalProvider(AccentColor.LocalAccentTones provides tones) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { content() }
        }
    }
}
