package org.halo.fleet.ui.actions

import android.graphics.Bitmap
import android.graphics.Color
import android.provider.Settings
import android.view.WindowManager
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import org.halo.fleet.sync.Inbox
import org.halo.fleet.ui.SampleAgents
import org.halo.fleet.ui.agents.LocalClock
import org.halo.fleet.ui.theme.FleetTheme
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A menu's groups keep their rounded shadows while the menu fades in and
 * while a page turns, as they have once it settles. A translucent layer
 * cuts off whatever is drawn outside its bounds, which cut the shadows off
 * square at the groups' edges for the frames of a fade.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class MenuShadowTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val clock get() = compose.mainClock

    private val menu = StatusMenu(
        inbox = Inbox.PENDING, until = null, pinned = false, rename = true, pin = true,
        restore = false, settle = true, snooze = true, stopBackground = false, delete = true,
    )

    @Before
    fun animate() {
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    }

    @Test
    fun `the shadows are round as the menu opens and as its page turns`() {
        var expanded by mutableStateOf(false)
        compose.setContent {
            CompositionLocalProvider(LocalClock provides SampleAgents.clock) {
                FleetTheme(lightColorScheme()) {
                    Box(Modifier.fillMaxSize()) {
                        Box(Modifier.align(Alignment.TopEnd).absoluteOffset(y = 40.dp)) {
                            StatusMenuPopup(menu, expanded = expanded, focusFirst = false, onDismiss = {}, onAction = {})
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        clock.autoAdvance = false
        expanded = true
        val first = firstFrameShowing(LAST_ITEM)
        settle()
        assertShadowAtCorner(first, frame(LAST_ITEM), "opening")

        compose.onNode(hasText("Snooze") and hasClickAction()).performClick()
        // By then the old page, taller than the new one, has gone, and the new one is still fading in.
        clock.advanceTimeBy(TURNING_MILLIS)
        compose.waitForIdle()
        val turning = frame(LAST_SNOOZE_ITEM)
        settle()
        assertShadowAtCorner(turning, frame(LAST_SNOOZE_ITEM), "turning to Snooze")
    }

    /** The screen and where the item [text] is on it. */
    private class Frame(val screen: Bitmap, val item: Rect)

    private fun frame(text: String): Frame {
        val screen = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        val window = (WindowInspector.getGlobalWindowViews().last().layoutParams as WindowManager.LayoutParams)
        val item = compose.onNodeWithText(text).fetchSemanticsNode().boundsInWindow.translate(window.x.toFloat(), window.y.toFloat())
        return Frame(screen, item)
    }

    /** Advances frame by frame to the first in which the item [text] is drawn at all. */
    private fun firstFrameShowing(text: String): Frame {
        repeat(MAX_FRAMES) {
            clock.advanceTimeByFrame()
            compose.waitForIdle()
            if (compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()) {
                val frame = frame(text)
                if (darkness(frame.screen, frame.item.deflate(frame.item.height / 4)) > 0f) return frame
            }
        }
        throw AssertionError("$text never showed")
    }

    private fun settle() {
        clock.advanceTimeBy(SETTLE_MILLIS)
        compose.waitForIdle()
    }

    /**
     * Compares the shadow just outside the bottom end corner of the group
     * around the item in [frame] with the [settled] menu's: an L of room
     * below the group and beside it, outside the group's bounds.
     */
    private fun assertShadowAtCorner(frame: Frame, settled: Frame, what: String) {
        val shown = darkness(frame.screen, cornerRoom(frame.item, frame.item.width / settled.item.width))
        val expected = darkness(settled.screen, cornerRoom(settled.item, 1f))
        assertTrue("settled, the group has a shadow at its corner", expected > 1f)
        assertTrue("$what, the shadow at the corner is $shown against $expected settled", shown > expected * MIN_SHARE)
    }

    /** The room outside the corner of the group around [item], drawn at [scale]. */
    private fun cornerRoom(item: Rect, scale: Float): List<Rect> {
        val px = compose.density.density * scale
        val inset = GROUP_INSET.value * px
        val right = item.right + inset
        val bottom = item.bottom + inset
        val reach = ROOM.value * px
        val along = ALONG.value * px
        return listOf(Rect(right - along, bottom, right, bottom + reach), Rect(right, bottom - along, right + reach, bottom + reach))
    }

    private fun darkness(screen: Bitmap, region: Rect): Float = darkness(screen, listOf(region))

    /** How much darker than the screen's background [regions] are, on average, from 0 to 255. */
    private fun darkness(screen: Bitmap, regions: List<Rect>): Float {
        val background = luminance(screen.getPixel(BACKGROUND_SAMPLE, screen.height - BACKGROUND_SAMPLE))
        var total = 0f
        var count = 0
        for (region in regions) {
            for (y in region.top.toInt() until region.bottom.toInt()) {
                for (x in region.left.toInt() until region.right.toInt()) {
                    total += (background - luminance(screen.getPixel(x, y))).coerceAtLeast(0f)
                    count++
                }
            }
        }
        return if (count == 0) 0f else total / count
    }

    private fun luminance(pixel: Int) = (Color.red(pixel) + Color.green(pixel) + Color.blue(pixel)) / 3f

    private companion object {
        const val LAST_ITEM = "Delete agent…"
        const val LAST_SNOOZE_ITEM = "Choose a time…"
        const val MAX_FRAMES = 20
        const val TURNING_MILLIS = 100L
        const val SETTLE_MILLIS = 1_000L
        const val BACKGROUND_SAMPLE = 5

        /** How far a group's edges are outside its items' highlights. */
        val GROUP_INSET = 4.dp

        /** How far past the group's edges the corner is sampled, within the menu's room for shadows. */
        val ROOM = 3.dp

        /** How far along the group's edges from its corner the corner is sampled. */
        val ALONG = 16.dp

        /** The least share of the settled shadow a fading one has, more than none at all. */
        const val MIN_SHARE = 0.1f
    }
}
