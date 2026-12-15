package com.hidbridge.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// Nile, green and warm desert accents are shared by every screen.
val AccentBlue = Color(Palette.Nile)
val AccentBlueDark = Color(Palette.NileBright)
val AccentMint = Color(Palette.GreenBright)
val GlassLight = Color(Palette.LightSurface)
val GlassDark = Color(Palette.DarkSurface)
val GlassBorderLight = Color(Palette.LightOutlineVariant)
val GlassBorderDark = Color(Palette.DarkOutlineVariant)

private val LightColors = lightColorScheme(
    primary = Color(Palette.Nile), onPrimary = Color.White,
    primaryContainer = Color(Palette.NilePale), onPrimaryContainer = Color(0xFF073B40),
    secondary = Color(Palette.Green), onSecondary = Color.White,
    secondaryContainer = Color(Palette.GreenPale), onSecondaryContainer = Color(0xFF123D2B),
    tertiary = Color(Palette.Sand), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFF5E2C3), onTertiaryContainer = Color(0xFF59320B),
    background = Color(Palette.LightBackground), onBackground = Color(Palette.LightText),
    surface = Color(Palette.LightSurface), onSurface = Color(Palette.LightText),
    surfaceVariant = Color(Palette.LightSurfaceVariant), onSurfaceVariant = Color(Palette.LightMuted),
    outline = Color(Palette.LightOutline), outlineVariant = Color(Palette.LightOutlineVariant),
    error = Color(Palette.Red), onError = Color.White,
    errorContainer = Color(0xFFF8DDE0), onErrorContainer = Color(0xFF761A26)
)

private val DarkColors = darkColorScheme(
    primary = Color(Palette.NileBright), onPrimary = Color(0xFF062B2C),
    primaryContainer = Color(Palette.NileDeep), onPrimaryContainer = Color(0xFFD8FAF4),
    secondary = Color(Palette.GreenBright), onSecondary = Color(0xFF092C1B),
    secondaryContainer = Color(Palette.GreenDeep), onSecondaryContainer = Color(0xFFDDF9E8),
    tertiary = Color(Palette.SandBright), onTertiary = Color(0xFF3B2108),
    tertiaryContainer = Color(0xFF54391F), onTertiaryContainer = Color(0xFFFFE3B8),
    background = Color(Palette.DarkBackground), onBackground = Color(Palette.DarkText),
    surface = Color(Palette.DarkSurface), onSurface = Color(Palette.DarkText),
    surfaceVariant = Color(Palette.DarkSurfaceVariant), onSurfaceVariant = Color(Palette.DarkMuted),
    outline = Color(Palette.DarkOutline), outlineVariant = Color(Palette.DarkOutlineVariant),
    error = Color(Palette.RedBright), onError = Color(0xFF3A0B13),
    errorContainer = Color(0xFF582C35), onErrorContainer = Color(0xFFFFDCE0)
)

private val AppTypography = Typography().run {
    copy(
        titleLarge = titleLarge.copy(fontWeight = FontWeight.Bold),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold),
        titleSmall = titleSmall.copy(fontWeight = FontWeight.SemiBold),
        bodyLarge = bodyLarge.copy(fontFamily = FontFamily.SansSerif),
        bodyMedium = bodyMedium.copy(fontFamily = FontFamily.SansSerif),
        bodySmall = bodySmall.copy(fontSize = 13.sp),
        labelLarge = labelLarge.copy(fontWeight = FontWeight.SemiBold),
        labelMedium = labelMedium.copy(fontWeight = FontWeight.Medium),
        labelSmall = labelSmall.copy(fontSize = 12.sp)
    )
}

/** The background is deliberately quiet; high-contrast opaque cards carry the content. */
fun backgroundBrush(dark: Boolean, tab: Int = 0): Brush = if (dark) {
    Brush.verticalGradient(listOf(Color(Palette.DarkBackground), Color(0xFF142426), Color(Palette.DarkBackground)))
} else {
    Brush.verticalGradient(listOf(Color(Palette.LightBackground), Color(0xFFF0F2E8), Color(Palette.LightBackground)))
}

@Composable
fun HidBridgeContent(
    dark: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(colorScheme = if (dark) DarkColors else LightColors, typography = AppTypography, content = content)
}
