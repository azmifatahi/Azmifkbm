package com.hidbridge.app.ui.theme

import org.junit.Assert.assertTrue
import org.junit.Test

class PaletteTest {
    @Test fun lightTextAndActionsHaveAtLeastWcagAaContrast() {
        readable(Palette.LightText, Palette.LightSurface)
        readable(Palette.LightText, Palette.LightBackground)
        readable(Palette.LightMuted, Palette.LightSurface)
        readable(Palette.LightMuted, Palette.LightSurfaceVariant)
        readable(Palette.LightMuted, Palette.LightBackground)
        readable(Palette.Nile, Palette.LightSurface)
        readable(Palette.Nile, Palette.LightBackground)
        readable(Palette.Nile, Palette.LightSurfaceVariant)
        readable(Palette.Green, Palette.LightSurface)
        readable(Palette.Red, Palette.LightSurface)
        readable(0xFFFFFFFF, Palette.Nile)
        readable(0xFFFFFFFF, Palette.Green)
        readable(0xFFFFFFFF, Palette.Red)
    }

    @Test fun darkTextAndActionsHaveAtLeastWcagAaContrast() {
        readable(Palette.DarkText, Palette.DarkSurface)
        readable(Palette.DarkText, Palette.DarkBackground)
        readable(Palette.DarkMuted, Palette.DarkSurface)
        readable(Palette.DarkMuted, Palette.DarkSurfaceVariant)
        readable(Palette.DarkMuted, Palette.DarkBackground)
        readable(Palette.NileBright, Palette.DarkSurface)
        readable(Palette.NileBright, Palette.DarkBackground)
        readable(Palette.GreenBright, Palette.DarkSurface)
        readable(Palette.RedBright, Palette.DarkSurface)
        readable(0xFF062B2C, Palette.NileBright)
    }

    @Test fun containersAndInteractiveOutlinesRemainVisible() {
        readable(0xFF073B40, Palette.NilePale)
        readable(0xFF123D2B, Palette.GreenPale)
        readable(0xFF59320B, 0xFFF5E2C3)
        readable(0xFFD8FAF4, Palette.NileDeep)
        readable(0xFFDDF9E8, Palette.GreenDeep)
        readable(0xFFFFE3B8, 0xFF54391F)
        readable(Palette.LightOutline, Palette.LightSurface)
        readable(Palette.DarkOutline, Palette.DarkSurface)
    }

    private fun readable(foreground: Long, background: Long) {
        val ratio = Palette.contrastRatio(foreground, background)
        assertTrue("$foreground on $background has contrast $ratio", ratio >= 4.5)
    }
}
