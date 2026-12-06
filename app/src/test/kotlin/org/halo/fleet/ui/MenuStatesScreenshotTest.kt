package org.halo.fleet.ui

import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import org.halo.fleet.R
import org.halo.fleet.ui.ScreenshotTest.Appearance
import org.halo.fleet.ui.theme.FleetTheme
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

/**
 * A grouped menu's items hovered by a mouse, pressed and focused from a
 * keyboard, first, middle and last in a group and alone in one, on light
 * and dark phones. Each highlight fills the item's own rounded shape inside
 * its group.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MenuStatesScreenshotTest(private val appearance: Appearance) {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var inputMode: InputModeManager

    @Before
    fun configure() {
        assumeTrue(appearance == Appearance.PhoneLight || appearance == Appearance.PhoneDark)
        RuntimeEnvironment.setQualifiers(appearance.qualifiers)
        if (appearance.night) RuntimeEnvironment.setQualifiers("+night")
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        compose.setContent {
            inputMode = LocalInputModeManager.current
            FleetTheme(appearance.colorScheme) {
                Surface {
                    Column(Modifier.testTag(MENU).padding(16.dp).width(240.dp)) {
                        MenuGroup(0, 2) {
                            MenuItem(FIRST, {}, 0, 3, icon = R.drawable.ic_snooze)
                            MenuItem(MIDDLE, {}, 1, 3, icon = R.drawable.ic_schedule)
                            MenuItem(LAST, {}, 2, 3, icon = R.drawable.ic_calendar)
                        }
                        MenuGroup(1, 2) {
                            MenuItem(ONLY, {}, 0, 1, icon = R.drawable.ic_delete, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun hoverFirst() = hover(FIRST, "first")

    @Test
    fun hoverMiddle() = hover(MIDDLE, "middle")

    @Test
    fun hoverLast() = hover(LAST, "last")

    @Test
    fun hoverOnly() = hover(ONLY, "only")

    /** Every item pressed at once, by a finger each. */
    @Test
    fun pressed() {
        val items = listOf(FIRST, MIDDLE, LAST, ONLY)
        items.forEachIndexed { pointer, text ->
            compose.onNodeWithText(text).performTouchInput { down(pointer, center) }
        }
        capture("pressed")
    }

    @Test
    fun focusedFirst() = focus(FIRST, "first")

    @Test
    fun focusedLast() = focus(LAST, "last")

    @Test
    fun focusedOnly() = focus(ONLY, "only")

    private fun hover(text: String, position: String) {
        compose.onNodeWithText(text).performMouseInput { moveTo(center) }
        capture("hover_$position")
    }

    /** Focus in keyboard mode, where items take it and show it. */
    private fun focus(text: String, position: String) {
        compose.runOnIdle { check(inputMode.requestInputMode(InputMode.Keyboard)) }
        compose.onNodeWithText(text).requestFocus().assertIsFocused()
        capture("focused_$position")
    }

    private fun capture(state: String) {
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNodeWithTag(MENU).captureRoboImage("src/test/screenshots/menu_${state}_${appearance.fileSuffix}.png")
    }

    private val Appearance.fileSuffix: String
        get() = name.replace(Regex("(?<=.)([A-Z])"), "_$1").lowercase()

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun appearances() = Appearance.entries.map { arrayOf(it) }

        private const val MENU = "menu"
        private const val FIRST = "For an hour"
        private const val MIDDLE = "For three hours"
        private const val LAST = "Choose a time…"
        private const val ONLY = "Delete agent…"
    }
}
