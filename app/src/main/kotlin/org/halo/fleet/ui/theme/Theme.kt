package org.halo.fleet.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

/**
 * Material 3 Expressive with Material You colors from the wallpaper,
 * following the system's dark setting.
 */
@Composable
fun FleetTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val context = LocalContext.current
    val colorScheme = remember(context, darkTheme) {
        if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    }
    FleetTheme(colorScheme, content)
}

@Composable
fun FleetTheme(colorScheme: ColorScheme, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colorScheme, motionScheme = MotionScheme.expressive(), content = content)
}

/**
 * Fleet Web's own colors as a Material scheme: near-neutral surfaces from
 * its light #fafaf9 and charcoal #19191c, with its indigo accent. For where
 * there is no wallpaper to take colors from, such as previews and
 * screenshots.
 */
fun fleetColorScheme(dark: Boolean): ColorScheme = if (dark) FleetDark else FleetLight

private val FleetLight = lightColorScheme(
    primary = Color(0xFF5D60A6),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE2E2F6),
    onPrimaryContainer = Color(0xFF2F3170),
    inversePrimary = Color(0xFFBFC1F2),
    secondary = Color(0xFF5E5E6E),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE3E3EC),
    onSecondaryContainer = Color(0xFF1F1F2B),
    tertiary = Color(0xFF2F7D63),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFCDEBDD),
    onTertiaryContainer = Color(0xFF0F3D2E),
    background = Color(0xFFFAFAF9),
    onBackground = Color(0xFF1F1F23),
    surface = Color(0xFFFAFAF9),
    onSurface = Color(0xFF1F1F23),
    surfaceVariant = Color(0xFFE5E5E2),
    onSurfaceVariant = Color(0xFF5C5C64),
    surfaceTint = Color(0xFF5D60A6),
    inverseSurface = Color(0xFF2F2F33),
    inverseOnSurface = Color(0xFFF2F2F0),
    error = Color(0xFFAD3939),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF9DCDA),
    onErrorContainer = Color(0xFF5C1414),
    outline = Color(0xFF7A7A82),
    outlineVariant = Color(0xFFD5D5D2),
    surfaceBright = Color(0xFFFAFAF9),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF4F4F2),
    surfaceContainer = Color(0xFFEFEFED),
    surfaceContainerHigh = Color(0xFFE9E9E7),
    surfaceContainerHighest = Color(0xFFE3E3E1),
    surfaceDim = Color(0xFFDADAD8),
)

private val FleetDark = darkColorScheme(
    primary = Color(0xFFBDBFF0),
    onPrimary = Color(0xFF26285E),
    primaryContainer = Color(0xFF3D3F7A),
    onPrimaryContainer = Color(0xFFE1E1FF),
    inversePrimary = Color(0xFF5D60A6),
    secondary = Color(0xFFC6C6D2),
    onSecondary = Color(0xFF2E2E38),
    secondaryContainer = Color(0xFF3A3A44),
    onSecondaryContainer = Color(0xFFE3E3EE),
    tertiary = Color(0xFF6FBB9F),
    onTertiary = Color(0xFF00382A),
    tertiaryContainer = Color(0xFF1F4F40),
    onTertiaryContainer = Color(0xFFBDEBD8),
    background = Color(0xFF19191C),
    onBackground = Color(0xFFECECEF),
    surface = Color(0xFF19191C),
    onSurface = Color(0xFFECECEF),
    surfaceVariant = Color(0xFF2E2E32),
    onSurfaceVariant = Color(0xFFA6A6AE),
    surfaceTint = Color(0xFFBDBFF0),
    inverseSurface = Color(0xFFE4E4E7),
    inverseOnSurface = Color(0xFF2F2F33),
    error = Color(0xFFF08C8C),
    onError = Color(0xFF5C1111),
    errorContainer = Color(0xFF7A2626),
    onErrorContainer = Color(0xFFFFDAD6),
    outline = Color(0xFF85858C),
    outlineVariant = Color(0xFF3C3C41),
    surfaceBright = Color(0xFF38383C),
    surfaceContainerLowest = Color(0xFF131315),
    surfaceContainerLow = Color(0xFF1F1F22),
    surfaceContainer = Color(0xFF232326),
    surfaceContainerHigh = Color(0xFF2B2B2F),
    surfaceContainerHighest = Color(0xFF343438),
    surfaceDim = Color(0xFF19191C),
)
