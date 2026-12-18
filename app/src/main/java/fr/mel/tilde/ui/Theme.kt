package fr.mel.tilde.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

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

@Composable
fun TildeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) Dark else Light,
        content = content,
    )
}
