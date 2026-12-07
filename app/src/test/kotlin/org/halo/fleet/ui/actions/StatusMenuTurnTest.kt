package org.halo.fleet.ui.actions

import android.graphics.Rect
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect as BoundsRect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.core.view.drawToBitmap
import org.halo.fleet.sync.Inbox
import org.halo.fleet.ui.SampleAgents
import org.halo.fleet.ui.agents.LocalClock
import org.halo.fleet.ui.theme.FleetTheme
import org.junit.Assert.assertEquals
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
 * Turning the status menu between its main page and the snooze choices:
 * the new page fades in each time, and the menu stays where it opened.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class StatusMenuTurnTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val clock get() = compose.mainClock

    private val idle = StatusMenu(
        inbox = Inbox.PENDING, until = null, pinned = false, rename = true, pin = true,
        restore = false, settle = true, snooze = true, stopBackground = false, delete = true,
    )

    /** A menu much taller than its snooze choices. */
    private val snoozed = StatusMenu(
        inbox = Inbox.SNOOZED, until = SampleAgents.clock.millis() + 3_600_000, pinned = false, rename = true, pin = true,
        restore = true, settle = true, snooze = true, stopBackground = true, delete = true, trace = false,
    )

    @Before
    fun animate() {
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    }

    @Test
    fun `each turn fades the new page in`() {
        openFromTopEnd(idle)

        // Snooze, back, Snooze and back: the item and the back row are both labelled Snooze.
        for (incoming in listOf("For an hour", "Settle", "For an hour", "Settle")) {
            turn("Snooze")
            repeat(FADING_FRAMES) { clock.advanceTimeByFrame() }
            val fading = alpha(incoming)
            assertTrue("$incoming is fading in, at $fading", fading < 0.9f)
            clock.advanceTimeBy(SETTLE_MILLIS)
            assertEquals("$incoming has faded in", 1f, alpha(incoming), 0.01f)
        }
    }

    @Test
    fun `a turn moves along a shared axis, long enough to see`() {
        openFromTopEnd(idle)
        clock.advanceTimeBy(SETTLE_MILLIS)
        val settle = compose.onNodeWithText("Settle").fetchSemanticsNode().boundsInWindow

        turn("Snooze")
        clock.advanceTimeBy(VISIBLE_MILLIS)
        // Into Snooze the new page comes in from the end, and is still on its way.
        val hour = compose.onNodeWithText("For an hour").fetchSemanticsNode().boundsInWindow
        clock.advanceTimeBy(SETTLE_MILLIS)
        val settledHour = compose.onNodeWithText("For an hour").fetchSemanticsNode().boundsInWindow
        assertTrue("For an hour comes from the end", hour.left > settledHour.left)

        // Back out of it, the main page comes in from the start.
        turn("Snooze")
        clock.advanceTimeBy(VISIBLE_MILLIS)
        assertTrue("Settle is still fading in", alpha("Settle") < 0.9f)
        assertTrue("Settle comes from the start", compose.onNodeWithText("Settle").fetchSemanticsNode().boundsInWindow.left < settle.left)
    }

    @Test
    fun `the menu's window keeps its size and place as the page turns`() {
        openFromTopEnd(idle)
        val main = window()

        turn("Snooze")
        clock.advanceTimeBy(SETTLE_MILLIS)
        assertEquals(main, window())

        turn("Snooze")
        clock.advanceTimeBy(SETTLE_MILLIS)
        assertEquals(main, window())
    }

    @Test
    fun `the top bar's menu keeps its top end corner on the snooze page`() {
        openFromTopEnd(idle)
        val main = onScreen(compose.onNodeWithText("Rename…"))

        turn("Snooze")
        clock.advanceTimeBy(SETTLE_MILLIS)
        val snooze = onScreen(compose.onNode(hasText("Snooze") and hasClickAction()))

        assertEquals(main.top, snooze.top, 0.5f)
        assertEquals(main.right, snooze.right, 0.5f)
    }

    @Test
    fun `a row's menu that opened above the press keeps its bottom edge and stays on screen`() {
        // Pressed low on a phone, where the main page has no room below the press but the snooze choices would.
        open(snoozed) { menu -> Box(Modifier.align(AbsoluteAlignment.TopLeft).absoluteOffset(x = 120.dp, y = 560.dp).testTag(PRESS)) { menu() } }
        val press = compose.onNodeWithTag(PRESS).fetchSemanticsNode().positionInWindow
        val mainTop = onScreen(compose.onNodeWithText("Rename…")).top
        val mainBottom = onScreen(compose.onNodeWithText("Delete agent…")).bottom
        assertTrue("the menu opened above the press", mainBottom <= press.y)
        assertTrue("the menu fits on screen", mainTop >= safeArea().top)

        turn("Snooze")
        clock.advanceTimeBy(SETTLE_MILLIS)
        val snooze = onScreen(compose.onNodeWithText("Choose a time…"))

        assertEquals(mainBottom, snooze.bottom, 0.5f)
        val safe = safeArea()
        val top = onScreen(compose.onNode(hasText("Snooze") and hasClickAction()))
        assertTrue("the snooze choices stay on screen", top.top >= safe.top && snooze.bottom <= safe.bottom)
    }

    @Test
    fun `a touch beside the shorter snooze page closes the menu`() {
        var closed = 0
        open(snoozed, onDismiss = { closed++ }) { menu -> Box(Modifier.align(AbsoluteAlignment.TopLeft).absoluteOffset(x = 120.dp, y = 560.dp)) { menu() } }
        turn("Snooze")
        clock.advanceTimeBy(SETTLE_MILLIS)

        // The menu opened above the press, so the snooze choices sit at the bottom of its window.
        compose.onNode(isPopup()).performTouchInput { click(Offset(centerX, 40f)) }
        compose.waitForIdle()

        assertEquals(1, closed)
    }

    private fun openFromTopEnd(menu: StatusMenu) = open(menu) { content -> Box(Modifier.align(Alignment.TopEnd).absoluteOffset(y = 40.dp)) { content() } }

    /** Shows [menu] open in a full-screen box, anchored where [anchor] puts it. */
    private fun open(menu: StatusMenu, onDismiss: () -> Unit = {}, anchor: @Composable BoxScope.(menu: @Composable () -> Unit) -> Unit) {
        compose.setContent {
            CompositionLocalProvider(LocalClock provides SampleAgents.clock) {
                FleetTheme(lightColorScheme()) {
                    Box(Modifier.fillMaxSize()) {
                        anchor { StatusMenuPopup(menu, expanded = true, focusFirst = false, onDismiss = onDismiss, onAction = {}) }
                    }
                }
            }
        }
        compose.waitForIdle()
        clock.autoAdvance = false
        clock.advanceTimeBy(SETTLE_MILLIS)
    }

    /** Taps the item [row], which turns the page. */
    private fun turn(row: String) {
        compose.onNode(hasText(row) and hasClickAction()).performClick()
        compose.waitForIdle()
    }

    private fun popup(): View = WindowInspector.getGlobalWindowViews().last()

    /** The menu window's place and size. */
    private fun window(): Rect = (popup().layoutParams as WindowManager.LayoutParams).let { Rect(it.x, it.y, it.x + it.width, it.y + it.height) }

    /** Where the node shown by [interaction] is on screen. */
    private fun onScreen(interaction: SemanticsNodeInteraction): BoundsRect {
        val window = window()
        return interaction.fetchSemanticsNode().boundsInWindow.translate(window.left.toFloat(), window.top.toFloat())
    }

    /** How opaque the page is at the start of the item [text]. */
    private fun alpha(text: String): Float {
        val bounds = compose.onNodeWithText(text).fetchSemanticsNode().boundsInWindow
        return popup().drawToBitmap().getColor(bounds.left.toInt() + 2, bounds.center.y.toInt()).alpha()
    }

    private fun safeArea(): Rect = Rect().also { compose.activity.window.decorView.getWindowVisibleDisplayFrame(it) }

    private companion object {
        /** A few frames into a page's fade. */
        const val FADING_FRAMES = 3

        /** Long enough for a turn too quick to see to have ended. */
        const val VISIBLE_MILLIS = 100L
        const val SETTLE_MILLIS = 1_000L
        const val PRESS = "press"
    }
}
