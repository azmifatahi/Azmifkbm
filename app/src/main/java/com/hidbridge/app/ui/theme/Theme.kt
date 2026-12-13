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
/**
 * Per-tab background gradients — every section gets its own atmosphere
 * (connection=navy, keyboard=violet, touchpad=teal, remote=slate-plum,
 * snippets=warm amber, IR=infrared red).
 */
fun backgroundBrush(dark: Boolean, tab: Int = 0): Brush {
    val colors = when (tab) {
        1 -> if (dark) listOf(Color(0xFF100E28), Color(0xFF1D1748), Color(0xFF100E28))
        else listOf(Color(0xFFF2F0FC), Color(0xFFE9E5FA), Color(0xFFF2F0FC))
        2 -> if (dark) listOf(Color(0xFF071A1E), Color(0xFF0E2E30), Color(0xFF071A1E))
        else listOf(Color(0xFFEAF7F6), Color(0xFFDDF1EE), Color(0xFFEAF7F6))
        3 -> if (dark) listOf(Color(0xFF151122), Color(0xFF2A1E3D), Color(0xFF151122))
        else listOf(Color(0xFFF4F0F8), Color(0xFFECE4F2), Color(0xFFF4F0F8))
        4 -> if (dark) listOf(Color(0xFF1E150D), Color(0xFF352513), Color(0xFF1E150D))
        else listOf(Color(0xFFFBF4EA), Color(0xFFF7EBDA), Color(0xFFFBF4EA))
        5 -> if (dark) listOf(Color(0xFF1C0A0C), Color(0xFF38121A), Color(0xFF1C0A0C))
        else listOf(Color(0xFFFBEEEF), Color(0xFFF8E1E3), Color(0xFFFBEEEF))
        else -> if (dark) {
            listOf(Color(0xFF0B1020), Color(0xFF131A38), Color(0xFF0B1020))
        } else {
            listOf(Color(0xFFF3F6FB), Color(0xFFE8EEFB), Color(0xFFF3F6FB))
        }
    }
    return Brush.verticalGradient(colors)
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
