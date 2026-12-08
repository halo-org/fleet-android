package org.halo.fleet.ui.usage

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.halo.fleet.usage.OTHER_SLOT
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin

/**
 * Six series colors and a quiet one for Other. Every series is also named,
 * so color is never the only label.
 */
@Immutable
class SeriesColors(private val slots: List<Color>, val other: Color) {
    fun of(slot: Int): Color = if (slot == OTHER_SLOT) other else slots[slot]

    companion object {
        /**
         * The series colors beside a theme's [primary] color. A dynamic
         * scheme's accents share one or two hues, too few to tell six
         * series apart, so the hues are fixed, close to Fleet Web's, and
         * harmonized as Material harmonizes static colors: each turns
         * toward [primary] by half the difference, here at most 10°, so
         * they stay apart whatever the wallpaper. Their lightness suits
         * [dark] or light surfaces, with at least 3:1 contrast against the
         * chart's card.
         */
        fun harmonized(primary: Color, dark: Boolean, other: Color): SeriesColors {
            val toward = Oklch.of(primary)
            val specs = if (dark) DarkSlots else LightSlots
            return SeriesColors(specs.map { it.harmonize(toward).toColor() }, other)
        }
    }
}

/** A color by its OKLCH lightness, chroma and hue in degrees, where equal steps look about equal. */
internal data class Oklch(val lightness: Double, val chroma: Double, val hue: Double) {
    /** This color's hue turned toward [primary]'s by half the difference, at most [MAX_TURN]; a gray primary leaves it. */
    fun harmonize(primary: Oklch): Oklch {
        if (primary.chroma < GRAY_CHROMA) return this
        val difference = ((primary.hue - hue + 540) % 360) - 180
        return copy(hue = (hue + (difference / 2).coerceIn(-MAX_TURN, MAX_TURN) + 360) % 360)
    }

    /** The sRGB color, with chroma reduced as far as it must be to be shown. */
    fun toColor(): Color {
        var c = chroma
        while (true) {
            val radians = Math.toRadians(hue)
            val rgb = oklabToLinearSrgb(lightness, c * cos(radians), c * sin(radians))
            if (c <= 0.0 || rgb.all { it in -GAMUT_SLACK..1 + GAMUT_SLACK }) {
                val (r, g, b) = rgb.map { encode(it.coerceIn(0.0, 1.0)).toFloat() }
                return Color(r, g, b)
            }
            c -= 0.002
        }
    }

    companion object {
        fun of(color: Color): Oklch {
            val (l, a, b) = linearSrgbToOklab(decode(color.red), decode(color.green), decode(color.blue))
            return Oklch(l, hypot(a, b), (Math.toDegrees(atan2(b, a)) + 360) % 360)
        }

        private const val MAX_TURN = 10.0
        private const val GRAY_CHROMA = 0.02
        private const val GAMUT_SLACK = 1e-4
    }
}

private val LightSlots = listOf(
    Oklch(0.54, 0.13, 280.0),
    Oklch(0.56, 0.09, 188.0),
    Oklch(0.62, 0.13, 66.0),
    Oklch(0.58, 0.15, 0.0),
    Oklch(0.60, 0.12, 242.0),
    Oklch(0.60, 0.13, 136.0),
)

private val DarkSlots = listOf(
    Oklch(0.70, 0.12, 282.0),
    Oklch(0.76, 0.105, 188.0),
    Oklch(0.81, 0.12, 70.0),
    Oklch(0.74, 0.125, 358.0),
    Oklch(0.84, 0.09, 238.0),
    Oklch(0.80, 0.13, 134.0),
)

private fun decode(channel: Float): Double =
    if (channel <= 0.04045f) channel / 12.92 else ((channel + 0.055) / 1.055).pow(2.4)

private fun encode(linear: Double): Double =
    if (linear <= 0.0031308) linear * 12.92 else 1.055 * linear.pow(1 / 2.4) - 0.055

private fun linearSrgbToOklab(r: Double, g: Double, b: Double): List<Double> {
    val l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
    val m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
    val s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
    return listOf(
        0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s,
        1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s,
        0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s,
    )
}

private fun oklabToLinearSrgb(lightness: Double, a: Double, b: Double): List<Double> {
    val l = (lightness + 0.3963377774 * a + 0.2158037573 * b).pow(3)
    val m = (lightness - 0.1055613458 * a - 0.0638541728 * b).pow(3)
    val s = (lightness - 0.0894841775 * a - 1.2914855480 * b).pow(3)
    return listOf(
        4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
        -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
        -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s,
    )
}

/**
 * The series colors for the theme: harmonized with its primary color,
 * for its light or dark surfaces, with Other in its neutral outline color.
 */
@Composable
fun seriesColors(): SeriesColors {
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.surface.luminance() < 0.5f
    // Other is neutral, in the outline color Material gives the 3:1 contrast that a part of a chart needs too.
    return remember(scheme.primary, scheme.outline, dark) { SeriesColors.harmonized(scheme.primary, dark, other = scheme.outline) }
}

/** A small square in a series' color, beside its name. */
@Composable
fun Swatch(color: Color, modifier: Modifier = Modifier, size: Dp = 10.dp) {
    Box(modifier.size(size).background(color, RoundedCornerShape(size / 4)))
}
