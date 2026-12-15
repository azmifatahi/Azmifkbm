package com.hidbridge.app.ui.theme

import kotlin.math.pow

/** Opaque, contrast-tested colors; decorative Sudanese accents never carry body text. */
object Palette {
    const val Nile = 0xFF075E68L
    const val NileBright = 0xFF72E0D5L
    const val NilePale = 0xFFD8EFEBL
    const val NileDeep = 0xFF164C4AL
    const val Green = 0xFF146044L
    const val GreenBright = 0xFF86E4A9L
    const val GreenPale = 0xFFDDF0E0L
    const val GreenDeep = 0xFF214B3AL
    const val Red = 0xFFA32D37L
    const val RedBright = 0xFFFF9BA2L
    const val Sand = 0xFF895019L
    const val SandBright = 0xFFF1BE78L
    const val LightBackground = 0xFFF8F3E9L
    const val LightSurface = 0xFFFFFFFFL
    const val LightSurfaceVariant = 0xFFE7EEE8L
    const val LightText = 0xFF172722L
    const val LightMuted = 0xFF3D574EL
    const val LightOutline = 0xFF61786EL
    const val LightOutlineVariant = 0xFFA7BBB0L
    const val DarkBackground = 0xFF101A1DL
    const val DarkSurface = 0xFF18282BL
    const val DarkSurfaceVariant = 0xFF263D3CL
    const val DarkText = 0xFFF4F5EEL
    const val DarkMuted = 0xFFD1E2DAL
    const val DarkOutline = 0xFF78988EL
    const val DarkOutlineVariant = 0xFF46645DL

    fun contrastRatio(foreground: Long, background: Long): Double {
        val a = luminance(foreground)
        val b = luminance(background)
        return (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)
    }

    private fun luminance(argb: Long): Double {
        fun channel(shift: Int): Double {
            val value = ((argb shr shift) and 0xFF) / 255.0
            return if (value <= 0.04045) value / 12.92 else ((value + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
    }
}
