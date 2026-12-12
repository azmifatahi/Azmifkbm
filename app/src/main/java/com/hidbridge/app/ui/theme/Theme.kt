package com.hidbridge.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

val AccentBlue = Color(0xFF4F8CFF)
val AccentMint = Color(0xFF7CF7C1)
val AccentViolet = Color(0xFF9B7BFF)
val GlassLight = Color(0xCCFFFFFF)
val GlassDark = Color(0x66141B33)

private val LightColors = lightColorScheme(
    primary = AccentBlue,
    onPrimary = Color.White,
    secondary = AccentMint,
    onSecondary = Color(0xFF04240F),
    tertiary = AccentViolet,
    background = Color(0xFFF3F6FB),
    onBackground = Color(0xFF101528),
    surface = Color(0xF7FFFFFF),
    onSurface = Color(0xFF101528),
    surfaceVariant = Color(0x99FFFFFF),
    onSurfaceVariant = Color(0xFF44506E),
    outline = Color(0x3344506E)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF7FA9FF),
    onPrimary = Color(0xFF0B1020),
    secondary = AccentMint,
    onSecondary = Color(0xFF04240F),
    tertiary = Color(0xFFB79BFF),
    background = Color(0xFF0B1020),
    onBackground = Color(0xFFEAF0FF),
    surface = Color(0xE6141B33),
    onSurface = Color(0xFFEAF0FF),
    surfaceVariant = Color(0x331E2745),
    onSurfaceVariant = Color(0xFF9FB0D8),
    outline = Color(0x559FB0D8)
)

/** Ambient gradient backgrounds (light & dark). */
fun backgroundBrush(dark: Boolean): Brush =
    if (dark) {
        Brush.verticalGradient(
            listOf(Color(0xFF0B1020), Color(0xFF131A38), Color(0xFF0B1020))
        )
    } else {
        Brush.verticalGradient(
            listOf(Color(0xFFF3F6FB), Color(0xFFE8EEFB), Color(0xFFF3F6FB))
        )
    }

@Composable
fun HidBridgeContent(
    dark: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (dark) DarkColors else LightColors,
        content = content
    )
}
