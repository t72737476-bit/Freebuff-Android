package app.rofscit.freebuff.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** Palet resmi Freebuff (dark saja). */
object FbColors {
    val Bg = Color(0xFF141615)
    val Surface = Color(0xFF202327)
    val SurfaceRaised = Color(0xFF262B30)
    val Muted = Color(0xFFACB3BF)
    val Border = Color(0xFF536175)
    val Accent = Color(0xFF9EFC62)
    val AccentDim = Color(0xFF65A83E)
    val OnAccent = Color(0xFF0E1A08)
    val Text = Color(0xFFF2F5F2)
    val Danger = Color(0xFFFF7A72)
}

private val FbColorScheme = darkColorScheme(
    primary = FbColors.Accent,
    onPrimary = FbColors.OnAccent,
    primaryContainer = FbColors.SurfaceRaised,
    onPrimaryContainer = FbColors.Text,
    secondary = FbColors.Muted,
    onSecondary = FbColors.Bg,
    background = FbColors.Bg,
    onBackground = FbColors.Text,
    surface = FbColors.Surface,
    onSurface = FbColors.Text,
    surfaceVariant = FbColors.SurfaceRaised,
    onSurfaceVariant = FbColors.Muted,
    outline = FbColors.Border,
    outlineVariant = FbColors.Border.copy(alpha = 0.5f),
    error = FbColors.Danger,
    onError = FbColors.Bg,
)

private val FbTypography = Typography(
    headlineMedium = TextStyle(
        fontFamily = FontFamily.Default, fontWeight = FontWeight.Bold, fontSize = 28.sp,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.Default, fontWeight = FontWeight.Bold, fontSize = 22.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.Default, fontWeight = FontWeight.SemiBold, fontSize = 17.sp,
    ),
    bodyLarge = TextStyle(fontFamily = FontFamily.Default, fontSize = 16.sp, lineHeight = 23.sp),
    bodyMedium = TextStyle(fontFamily = FontFamily.Default, fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontFamily = FontFamily.Default, fontSize = 12.sp, lineHeight = 16.sp),
    labelLarge = TextStyle(
        fontFamily = FontFamily.Default, fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
    ),
    labelSmall = TextStyle(fontFamily = FontFamily.Default, fontSize = 11.sp),
)

@Composable
fun FreebuffTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = FbColorScheme, typography = FbTypography, content = content)
}
