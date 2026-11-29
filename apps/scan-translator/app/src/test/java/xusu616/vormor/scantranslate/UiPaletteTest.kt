package xusu616.vormor.scantranslate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow
import xusu616.vormor.scantranslate.config.UiThemeMode

class UiPaletteTest {
    @Test fun explicitModesOverrideSystemWhileFollowSystemUsesIt() {
        assertTrue(UiThemeMode.SYSTEM.usesDarkPalette(true))
        assertEquals(false, UiThemeMode.SYSTEM.usesDarkPalette(false))
        assertEquals(false, UiThemeMode.LIGHT.usesDarkPalette(true))
        assertTrue(UiThemeMode.DARK.usesDarkPalette(false))
    }

    @Test fun darkPaletteHasReadableTextAndLightMonochromeIcons() {
        val dark = UiPalette.dark
        assertTrue(contrast(dark.ink, dark.surface) >= 7)
        assertTrue(contrast(dark.muted, dark.surface) >= 4.5)
        assertTrue(contrast(dark.accent, dark.surface) >= 4.5)
        assertTrue(contrast(0xffffffff.toInt(), dark.primary) >= 4.5)
    }

    @Test fun changingThemeMapsKnownSurfacesAndLeavesCameraBlackAlone() {
        val light = UiPalette.light
        val dark = UiPalette.dark
        assertEquals(dark.background, light.mapColor(light.background, dark))
        assertEquals(dark.surface, light.mapColor(light.surface, dark))
        assertEquals(dark.secondary, light.mapColor(light.secondary, dark))
        assertEquals(dark.errorSurface, light.mapColor(light.errorSurface, dark))
        assertEquals(0xff000000.toInt(), light.mapColor(0xff000000.toInt(), dark))
    }

    @Test fun accentTextChangesWhileWhitePrimaryLabelsStayWhite() {
        val light = UiPalette.light
        val dark = UiPalette.dark
        // Light accent and primary background happen to be equal; their roles differ on dark.
        assertEquals(dark.accent, light.mapTextColor(light.accent, dark))
        assertEquals(dark.primary, light.mapColor(light.primary, dark))
        assertEquals(0xffffffff.toInt(), light.mapTextColor(0xffffffff.toInt(), dark))
        assertEquals(light.accent, dark.mapTextColor(dark.accent, light))
    }

    private fun contrast(first: Int, second: Int): Double {
        val brighter = maxOf(luminance(first), luminance(second))
        val darker = minOf(luminance(first), luminance(second))
        return (brighter + 0.05) / (darker + 0.05)
    }

    private fun luminance(color: Int): Double {
        fun channel(shift: Int): Double {
            val value = (color shr shift and 255) / 255.0
            return if (value <= 0.04045) value / 12.92 else ((value + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
    }
}
