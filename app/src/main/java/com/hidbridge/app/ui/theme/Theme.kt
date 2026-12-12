package com.hidbridge.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

// ---------------------------------------------------------------------------
// Two brand colors — used consistently across both themes:
//   1) Blue  (primary / actions / focus)
//   2) Mint  (success / connected / highlights)
// ---------------------------------------------------------------------------
val AccentBlue = Color(0xFF4F8CFF)      // light-mode primary
val AccentBlueDark = Color(0xFF7FA9FF)  // dark-mode primary (brighter on dark)
val AccentMint = Color(0xFF7CF7C1)      // shared accent (both themes)

val GlassLight = Color(0xE6FFFFFF)      //90% white — readable over gradient
val GlassDark = Color(0xE6141B33)       //90% navy — readable over gradient
val GlassBorderLight = Color(0x594F8CFF)
val GlassBorderDark = Color(0x4D7FA9FF)

private val LightColors = lightColorScheme(
    primary = AccentBlue,
    onPrimary = Color.White,
    secondary = AccentMint,
    onSecondary = Color(0xFF04240F),
    tertiary = AccentBlue,
    background = Color(0xFFF3F6FB),
    onBackground = Color(0xFF101528),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF101528),
    surfaceVariant = Color(0xFFE8EDF9),
    onSurfaceVariant = Color(0xFF3D4866),
    outline = Color(0xFF9AA5C4),
    error = Color(0xFFD32F2F)
)

private val DarkColors = darkColorScheme(
    primary = AccentBlueDark,
    onPrimary = Color(0xFF08101F),
    secondary = AccentMint,
    onSecondary = Color(0xFF04240F),
    tertiary = AccentBlueDark,
    background = Color(0xFF0B1020),
    onBackground = Color(0xFFEAF0FF),
    surface = Color(0xFF151C36),
    onSurface = Color(0xFFEAF0FF),
    surfaceVariant = Color(0xFF212B4E),
    onSurfaceVariant = Color(0xFFBFCBF0),   // bright enough to read on navy
    outline = Color(0xFF5A6794),            // visible borders in dark mode
    error = Color(0xFFFF8A80)
)

/** Ambient gradient backgrounds (light & dark) — same two-color identity. */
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
