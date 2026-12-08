package org.halo.fleet.ui.usage

import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import org.halo.fleet.ui.theme.FleetTheme
import org.halo.fleet.ui.theme.fleetColorScheme
import org.halo.fleet.usage.Period
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Usage's loading indicators, which never rest, at a known moment on a
 * clock the test moves, so the images do not depend on the tests run
 * before them.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = RobolectricDeviceQualifiers.Pixel7)
class UsageMotionScreenshotTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun stillBars() {
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
    }

    /** The first read, once slow: the caption, and loading as every page says it. */
    @Test
    fun loading() = capture("usage_loading_phone_light") {
        UsageScreen(SampleUsage.state(null, period = Period.Month, slow = true), SampleUsage.actions)
    }

    /** A read for a pull: its indicator under the top bar, and the page as it was. */
    @Test
    fun refreshing() = capture("usage_refreshing_phone_light") {
        UsageScreen(SampleUsage.state(SampleUsage.view(SampleUsage.data(Period.Week)), refreshing = true), SampleUsage.actions)
    }

    private fun capture(screen: String, content: @Composable () -> Unit) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            FleetTheme(fleetColorScheme(dark = false)) { Surface(content = content) }
        }
        repeat(60) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
        }
        compose.onRoot().captureRoboImage("src/test/screenshots/$screen.png")
    }
}
