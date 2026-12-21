package fr.mel.tilde.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// Same palette as NEXUS (graphite dark by default, warm light, one orange accent).
private val Accent = Color(0xFFFF6B1A)
private val OnAccent = Color(0xFF000000)

private val Dark = darkColorScheme(
    background = Color(0xFF15181D),
    surface = Color(0xFF1C2027),
    onBackground = Color(0xFFF3EDE4),
    onSurface = Color(0xFFF3EDE4),
    outline = Color(0xFF2F3540),
    primary = Accent,
    onPrimary = OnAccent,
)

private val Light = lightColorScheme(
    background = Color(0xFFFAF7F2),
    surface = Color(0xFFFFFFFF),
    onBackground = Color(0xFF1C1917),
    onSurface = Color(0xFF1C1917),
    outline = Color(0xFFE5DED3),
    primary = Accent,
    onPrimary = OnAccent,
)

val Gold = Color(0xFFF5C04A)

// Serif for titles and the level (literary tone), sans for reading. System fonts: no bundled assets.
private val Display = FontFamily.Serif
private val Body = FontFamily.SansSerif

private val TildeTypography = Typography(
    displayLarge = TextStyle(fontFamily = Display, fontWeight = FontWeight.Medium, fontSize = 104.sp, lineHeight = 104.sp, letterSpacing = (-2).sp),
    displaySmall = TextStyle(fontFamily = Display, fontWeight = FontWeight.Medium, fontSize = 40.sp, lineHeight = 44.sp, letterSpacing = (-0.5).sp),
    headlineSmall = TextStyle(fontFamily = Display, fontWeight = FontWeight.Medium, fontSize = 26.sp, lineHeight = 32.sp),
    titleMedium = TextStyle(fontFamily = Display, fontWeight = FontWeight.Medium, fontSize = 20.sp, lineHeight = 26.sp),
    titleSmall = TextStyle(fontFamily = Body, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 21.sp),
    bodyLarge = TextStyle(fontFamily = Body, fontSize = 17.sp, lineHeight = 26.sp),
    bodyMedium = TextStyle(fontFamily = Body, fontSize = 15.sp, lineHeight = 22.sp),
    bodySmall = TextStyle(fontFamily = Body, fontSize = 13.sp, lineHeight = 19.sp),
    labelMedium = TextStyle(fontFamily = Body, fontWeight = FontWeight.Medium, fontSize = 13.sp, letterSpacing = 0.2.sp),
    labelLarge = TextStyle(fontFamily = Body, fontWeight = FontWeight.SemiBold, fontSize = 15.sp),
)

@Composable
fun TildeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) Dark else Light,
        typography = TildeTypography,
        content = content,
    )
}
