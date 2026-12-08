package org.halo.fleet.ui.usage

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.halo.fleet.ui.theme.fleetColorScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

class SeriesColorsTest {
    private val gray = Color(0xFF808080)

    /** The six colors beside a primary color of every hue. */
    private fun palettes(dark: Boolean): List<List<Color>> = (0 until 360).map { hue ->
        val primary = Oklch(if (dark) 0.8 else 0.5, 0.12, hue.toDouble()).toColor()
        val colors = SeriesColors.harmonized(primary, dark, gray)
        (0 until 6).map(colors::of)
    }

    private fun distance(a: Color, b: Color): Double {
        val x = Oklch.of(a)
        val y = Oklch.of(b)
        val dh = Math.toRadians(x.hue - y.hue)
        // The distance in OKLab, from lightness, chroma and the hue between them.
        val ab = x.chroma * x.chroma + y.chroma * y.chroma - 2 * x.chroma * y.chroma * kotlin.math.cos(dh)
        return sqrt((x.lightness - y.lightness).let { it * it } + ab)
    }

    private fun contrast(a: Color, b: Color): Float {
        val (x, y) = a.luminance() to b.luminance()
        return (max(x, y) + 0.05f) / (min(x, y) + 0.05f)
    }

    @Test
    fun seriesStayApartBesideEveryPrimaryHue() {
        for (dark in listOf(false, true)) {
            val closest = palettes(dark).minOf { colors ->
                colors.indices.minOf { i -> (i + 1 until colors.size).minOfOrNull { j -> distance(colors[i], colors[j]) } ?: Double.MAX_VALUE }
            }
            assertTrue("dark=$dark: $closest", closest >= 0.07)
        }
    }

    @Test
    fun seriesStandOutFromTheCardBesideEveryPrimaryHue() {
        val lightCards = listOf(Color.White, Color(0xFFF3EDF7), Color(0xFFEFEFED))
        val darkCards = listOf(Color(0xFF1D1B20), Color(0xFF2B2930), Color(0xFF36343B))
        for ((dark, cards) in listOf(false to lightCards, true to darkCards)) {
            val least = palettes(dark).minOf { colors -> colors.minOf { color -> cards.minOf { contrast(color, it) } } }
            assertTrue("dark=$dark: $least", least >= 3f)
        }
    }

    @Test
    fun aHueTurnsAtMostTenDegreesTowardThePrimary() {
        val teal = Oklch(0.56, 0.09, 188.0)
        assertEquals(198.0, teal.harmonize(Oklch(0.5, 0.1, 300.0)).hue, 0.001)
        assertEquals(185.0, teal.harmonize(Oklch(0.5, 0.1, 182.0)).hue, 0.001)
        // A gray primary has no hue to turn toward.
        assertEquals(188.0, teal.harmonize(Oklch(0.5, 0.0, 300.0)).hue, 0.001)
    }

    @Test
    fun otherStandsOutFromTheCardInTheAppsOwnColors() {
        val light = fleetColorScheme(dark = false)
        val dark = fleetColorScheme(dark = true)
        assertTrue(listOf(Color.White, light.surfaceContainerLow).all { contrast(light.outline, it) >= 3f })
        assertTrue(listOf(dark.surfaceContainerLow, dark.surfaceContainerHigh).all { contrast(dark.outline, it) >= 3f })
    }

    @Test
    fun otherIsTheThemesNeutral() {
        assertEquals(gray, SeriesColors.harmonized(Color.Blue, dark = false, other = gray).of(org.halo.fleet.usage.OTHER_SLOT))
    }
}
