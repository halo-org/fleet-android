package org.halo.fleet.ui

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import org.halo.fleet.api.SignInCheck
import org.halo.fleet.ui.home.HomeScreen
import org.halo.fleet.ui.signin.SignInProblem
import org.halo.fleet.ui.signin.SignInScreen
import org.halo.fleet.ui.signin.SignInStatus
import org.halo.fleet.ui.theme.FleetTheme
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

/**
 * Renders each screen in every appearance. Robolectric has no wallpaper, so
 * the light and dark dynamic schemes come from AOSP's default palette, and a
 * fixed green scheme stands in for a wallpaper-derived one.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenshotTest(private val appearance: Appearance) {

    enum class Appearance(
        val qualifiers: String,
        val night: Boolean = false,
        val fontScale: Float = 1f,
        val colorScheme: ColorScheme? = null,
    ) {
        PhoneLight(RobolectricDeviceQualifiers.Pixel7),
        PhoneDark(RobolectricDeviceQualifiers.Pixel7, night = true),
        PhoneWallpaper(RobolectricDeviceQualifiers.Pixel7, colorScheme = greenScheme),
        PhoneLargeFont(RobolectricDeviceQualifiers.Pixel7, fontScale = 2f),
        TabletLight(RobolectricDeviceQualifiers.MediumTablet),
        TabletDark(RobolectricDeviceQualifiers.MediumTablet, night = true),
    }

    @Before
    fun configure() {
        RuntimeEnvironment.setQualifiers(appearance.qualifiers)
        if (appearance.night) RuntimeEnvironment.setQualifiers("+night")
        RuntimeEnvironment.setFontScale(appearance.fontScale)
    }

    @Test
    fun signInEmpty() = capture("sign_in_empty") {
        SignInScreen(TextFieldState(), TextFieldState(), SignInStatus.Editing, onSignIn = {})
    }

    @Test
    fun signInError() = capture("sign_in_error") {
        SignInScreen(
            TextFieldState("https://fleet.example.com/api"),
            TextFieldState("0123456789abcdef0123456789abcdef"),
            SignInStatus.Failed(SignInProblem.Refused("fleet.example.com", SignInCheck.TokenRejected)),
            onSignIn = {},
        )
    }

    @Test
    fun signInCleartextWarning() = capture("sign_in_http_warning") {
        SignInScreen(TextFieldState("http://192.168.1.20:1337"), TextFieldState(), SignInStatus.Editing, onSignIn = {})
    }

    @Test
    fun home() = capture("home") {
        HomeScreen(serverLabel = "fleet.example.com", onSignOut = {})
    }

    private fun capture(screen: String, content: @Composable () -> Unit) {
        captureRoboImage("src/test/screenshots/${screen}_${appearance.fileSuffix}.png") {
            val scheme = appearance.colorScheme
            if (scheme == null) FleetTheme(content = content) else FleetTheme(scheme, content)
        }
    }

    private val Appearance.fileSuffix: String
        get() = name.replace(Regex("(?<=.)([A-Z])"), "_$1").lowercase()

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun appearances() = Appearance.entries.map { arrayOf(it) }
    }
}

private val greenScheme = lightColorScheme(
    primary = Color(0xFF4C662B),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFCDEDA3),
    onPrimaryContainer = Color(0xFF354E16),
    secondary = Color(0xFF586249),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDCE7C8),
    onSecondaryContainer = Color(0xFF404A33),
    tertiary = Color(0xFF386663),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFBCECE7),
    onTertiaryContainer = Color(0xFF1F4E4B),
    background = Color(0xFFF9FAEF),
    onBackground = Color(0xFF1A1C16),
    surface = Color(0xFFF9FAEF),
    onSurface = Color(0xFF1A1C16),
    surfaceVariant = Color(0xFFE1E4D5),
    onSurfaceVariant = Color(0xFF44483D),
    outline = Color(0xFF75796C),
    outlineVariant = Color(0xFFC5C8BA),
    inverseSurface = Color(0xFF2F312A),
    inverseOnSurface = Color(0xFFF1F2E6),
    inversePrimary = Color(0xFFB1D18A),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF3F4E9),
    surfaceContainer = Color(0xFFEEEFE3),
    surfaceContainerHigh = Color(0xFFE8E9DE),
    surfaceContainerHighest = Color(0xFFE2E3D8),
    surfaceDim = Color(0xFFDADBD0),
    surfaceBright = Color(0xFFF9FAEF),
)
