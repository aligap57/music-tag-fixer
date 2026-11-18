package ir.musictag.desktop

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp

val PurpleBg = Color(0xFF000000)
val PurpleSurface = Color(0xFF121212)
val PurpleCard = Color(0xFF1C1B1F)
val Accent = Color(0xFFD0BCFF)
val AccentDim = Color(0xFF4A4458)
val OnAccent = Color(0xFF381E72)
val TextMain = Color(0xFFE6E1E5)
val TextMuted = Color(0xFFCAC4D0)
val Success = Color(0xFFA6D7A8)
val Warning = Color(0xFFFFD54F)
val Danger = Color(0xFFF2B8B5)

val Vazirmatn: FontFamily = FontFamily(
    Font("fonts/vazirmatn_regular.ttf", FontWeight.Normal),
    Font("fonts/vazirmatn_medium.ttf", FontWeight.Medium),
    Font("fonts/vazirmatn_bold.ttf", FontWeight.Bold),
)

private val DarkColors: ColorScheme = darkColorScheme(
    primary = Accent,
    onPrimary = OnAccent,
    primaryContainer = AccentDim,
    onPrimaryContainer = Accent,
    background = PurpleBg,
    onBackground = TextMain,
    surface = PurpleSurface,
    onSurface = TextMain,
    surfaceVariant = PurpleCard,
    onSurfaceVariant = TextMuted,
    secondary = Warning,
    error = Danger,
    onError = Color(0xFF601410),
)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val typography = Typography(
        displayLarge = TextStyle(fontFamily = Vazirmatn, fontWeight = FontWeight.Bold, fontSize = 28.sp, color = TextMain),
        titleLarge = TextStyle(fontFamily = Vazirmatn, fontWeight = FontWeight.Bold, fontSize = 20.sp, color = TextMain),
        titleMedium = TextStyle(fontFamily = Vazirmatn, fontWeight = FontWeight.Medium, fontSize = 16.sp, color = TextMain),
        titleSmall = TextStyle(fontFamily = Vazirmatn, fontWeight = FontWeight.Medium, fontSize = 14.sp, color = TextMain),
        bodyLarge = TextStyle(fontFamily = Vazirmatn, fontWeight = FontWeight.Normal, fontSize = 15.sp, color = TextMain),
        bodyMedium = TextStyle(fontFamily = Vazirmatn, fontWeight = FontWeight.Normal, fontSize = 13.sp, color = TextMuted),
        bodySmall = TextStyle(fontFamily = Vazirmatn, fontWeight = FontWeight.Normal, fontSize = 12.sp, color = TextMuted),
        labelLarge = TextStyle(fontFamily = Vazirmatn, fontWeight = FontWeight.Medium, fontSize = 14.sp, color = TextMain),
        labelMedium = TextStyle(fontFamily = Vazirmatn, fontWeight = FontWeight.Medium, fontSize = 12.sp, color = TextMuted),
    )
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        MaterialTheme(colorScheme = DarkColors, typography = typography, content = content)
    }
}
