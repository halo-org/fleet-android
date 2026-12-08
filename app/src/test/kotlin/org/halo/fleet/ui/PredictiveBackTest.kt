package org.halo.fleet.ui

import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextField
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.navigation3.runtime.NavBackStack
import org.halo.fleet.api.ConnectionState
import org.halo.fleet.api.Connectivity
import org.halo.fleet.api.SubscriptionStatus
import org.halo.fleet.sync.AgentList
import org.halo.fleet.sync.AgentListState
import org.halo.fleet.ui.agents.LocalClock
import org.halo.fleet.ui.agents.Section
import org.halo.fleet.ui.back.BackPreviewHandler
import org.halo.fleet.ui.back.ViewBackHandler
import org.halo.fleet.ui.back.ViewBackState
import org.halo.fleet.ui.back.backPreview
import org.halo.fleet.ui.back.rememberBackPreviewState
import org.halo.fleet.ui.back.rememberViewBackState
import org.halo.fleet.ui.back.viewBack
import org.halo.fleet.ui.theme.FleetTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Going back with the gesture, which lifts the screen it would close off
 * what it reveals, toward the right when it started at the left edge and in
 * place from the right, and only dims a view that back switches in place.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class PredictiveBackTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val list = AgentListState(AgentList().apply { page(SampleAgents.all) }.snapshot, complete = true, status = SubscriptionStatus.Live)
    private val agent = Destination.Agent(SampleAgents.READY)
    private val backStack = NavBackStack<Destination>(Destination.AgentList, agent)
    private lateinit var back: OnBackPressedDispatcher
    private val density get() = compose.density.density

    @Before
    fun animate() = animations(1f)

    /** Sets the animator duration scale, which the system's remove-animations setting turns to 0. */
    private fun animations(scale: Float) {
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, scale)
    }

    private fun show(content: @Composable () -> Unit = { Navigation() }) {
        compose.setContent {
            back = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            CompositionLocalProvider(LocalClock provides SampleAgents.clock) {
                FleetTheme(lightColorScheme(), content)
            }
        }
        compose.waitForIdle()
    }

    @Composable
    private fun Navigation(screen: @Composable () -> Unit = { Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) }) {
        AgentNavigation(
            backStack = backStack,
            list = list,
            roleTitles = SampleAgents.roleTitles,
            connection = ConnectionState(Connectivity.Stage.Live, null),
            section = Section.Ready,
            onChooseSection = {},
            onLoadSettled = {},
            onRetryConnection = {},
            agentScreen = { key, _ ->
                Box(Modifier.testTag(if (key == agent) SCREEN else key.id)) { screen() }
            },
        )
    }

    private fun bounds(tag: String = SCREEN): Rect = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    /** Starts a gesture from [edge] and moves it to [progress], the finger [dragY] pixels lower than it started. */
    private fun swipe(edge: Int, progress: Float, dragY: Float = 0f) {
        val x = if (edge == BackEventCompat.EDGE_LEFT) 0f else 1000f
        compose.runOnIdle { back.dispatchOnBackStarted(BackEventCompat(x, 800f, 0f, edge)) }
        compose.waitForIdle()
        compose.runOnIdle { back.dispatchOnBackProgressed(BackEventCompat(x, 800f + dragY, progress, edge)) }
        compose.waitForIdle()
    }

    /** How far the screen has moved sideways and up or down, beyond shrinking about its middle. */
    private fun shift(rest: Rect, now: Rect) = now.center - rest.center

    @Test
    fun `a gesture from the left lifts the screen to 90 percent and toward the right`() {
        show()
        val rest = bounds()
        swipe(BackEventCompat.EDGE_LEFT, progress = 1f)
        val now = bounds()
        assertEquals(0.9f, now.width / rest.width, 0.005f)
        assertEquals(0.9f, now.height / rest.height, 0.005f)
        assertEquals(rest.width / 20 - 8 * density, shift(rest, now).x, 1f)
        // A margin stays between the screen and the window's right edge.
        assertEquals(8 * density, rest.right - now.right, 1f)
        assertEquals(listOf(Destination.AgentList, agent), backStack.toList())
    }

    @Test
    fun `a gesture from the right lifts the screen in place`() {
        show()
        val rest = bounds()
        swipe(BackEventCompat.EDGE_RIGHT, progress = 1f)
        val now = bounds()
        assertEquals(0.9f, now.width / rest.width, 0.005f)
        assertEquals(0f, shift(rest, now).x, 1f)
    }

    @Test
    fun `back from a button with a preview, which has no edge or touch, lifts the screen toward the right`() {
        show()
        val rest = bounds()
        compose.runOnIdle { back.dispatchOnBackStarted(BackEventCompat(Float.NaN, Float.NaN, 0f, BackEventCompat.EDGE_NONE)) }
        compose.runOnIdle { back.dispatchOnBackProgressed(BackEventCompat(Float.NaN, Float.NaN, 1f, BackEventCompat.EDGE_NONE)) }
        compose.waitForIdle()
        val now = bounds()
        assertEquals(0.9f, now.width / rest.width, 0.005f)
        assertEquals(rest.width / 20 - 8 * density, shift(rest, now).x, 1f)
        assertEquals(0f, shift(rest, now).y, 1f)
        compose.runOnIdle { back.onBackPressed() }
        compose.waitForIdle()
        assertEquals(listOf<Destination>(Destination.AgentList), backStack.toList())
    }

    @Test
    fun `the screen follows the finger down`() {
        show()
        val rest = bounds()
        swipe(BackEventCompat.EDGE_LEFT, progress = 1f, dragY = rest.height)
        assertEquals(rest.height / 20 - 8 * density, shift(rest, bounds()).y, 1f)
    }

    @Test
    fun `cancelling the gesture puts the screen back`() {
        show()
        val rest = bounds()
        swipe(BackEventCompat.EDGE_LEFT, progress = 0.5f)
        assertTrue(bounds().width < rest.width)
        compose.runOnIdle { back.dispatchOnBackCancelled() }
        compose.waitForIdle()
        assertEquals(rest, bounds())
        assertEquals(listOf(Destination.AgentList, agent), backStack.toList())
    }

    @Test
    fun `committing the gesture closes the screen`() {
        show()
        swipe(BackEventCompat.EDGE_LEFT, progress = 0.5f)
        compose.runOnIdle { back.onBackPressed() }
        compose.waitForIdle()
        assertEquals(listOf<Destination>(Destination.AgentList), backStack.toList())
        compose.onNodeWithTag(SCREEN).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-xhdpi")
    fun `beside the list the gesture lifts the screen's pane alone`() {
        show()
        val rest = bounds()
        val row = compose.onNodeWithText("Release checklist for 2.4").fetchSemanticsNode().boundsInRoot
        swipe(BackEventCompat.EDGE_LEFT, progress = 1f)
        val now = bounds()
        assertEquals(0.9f, now.width / rest.width, 0.005f)
        assertEquals(rest.width / 20 - 8 * density, shift(rest, now).x, 1f)
        assertEquals(row, compose.onNodeWithText("Release checklist for 2.4").fetchSemanticsNode().boundsInRoot)

        compose.runOnIdle { back.dispatchOnBackCancelled() }
        compose.waitForIdle()
        assertEquals(rest, bounds())

        swipe(BackEventCompat.EDGE_RIGHT, progress = 0.5f)
        assertTrue(bounds().width < rest.width)
        assertEquals(0f, shift(rest, bounds()).x, 1f)
        compose.runOnIdle { back.onBackPressed() }
        compose.waitForIdle()
        assertEquals(listOf<Destination>(Destination.AgentList), backStack.toList())
        assertEquals(row, compose.onNodeWithText("Release checklist for 2.4").fetchSemanticsNode().boundsInRoot)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-xhdpi")
    fun `beside the list the screen below shows set back to the left in the pane and settles into place as back plays out`() {
        val child = Destination.Agent(SampleAgents.STALLED)
        backStack.add(child)
        show()
        val rest = bounds(child.id)
        compose.mainClock.autoAdvance = false
        swipe(BackEventCompat.EDGE_LEFT, progress = 0.4f)
        repeat(2) { compose.mainClock.advanceTimeByFrame() }
        val leaving = bounds(child.id)
        val below = bounds()
        // The pane clips the screen below on the left, so its right edge shows where it is drawn.
        assertEquals("the screen below shrinks with the one leaving, 96 dp to the left", rest.center.x + leaving.width / 2 - 96 * density, below.right, 1f)

        compose.runOnIdle { back.onBackPressed() }
        compose.mainClock.advanceTimeByFrame()
        assertEquals(leaving.width, bounds(child.id).width, 0.02f * rest.width)
        assertEquals(below.width, bounds().width, 0.02f * rest.width)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals(listOf(Destination.AgentList, agent), backStack.toList())
        assertEquals(rest, bounds())
        compose.onNodeWithTag(child.id).assertDoesNotExist()
    }

    @Test
    fun `back without a gesture plays out as a released gesture does`() {
        show()
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { backStack.removeLastOrNull() }
        repeat(4) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
        }
        val list = compose.onNodeWithText("Release checklist for 2.4").fetchSemanticsNode().boundsInRoot
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        val settled = compose.onNodeWithText("Release checklist for 2.4").fetchSemanticsNode().boundsInRoot
        assertTrue("the list starts toward the start, $list then $settled", list.left < settled.left)
        assertEquals("at full size", settled.width, list.width, 1f)
        compose.onNodeWithTag(SCREEN).assertDoesNotExist()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `a focused field keeps focus and the keyboard as back moves its screen, and hides its handle meanwhile`() {
        val field = SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText)
        show {
            Navigation {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
                    TextField(rememberTextFieldState("Hello"), Modifier.align(Alignment.BottomCenter).fillMaxWidth())
                }
            }
        }
        compose.onNode(field).performTouchInput { click() }
        compose.waitForIdle()
        compose.onAllNodes(isPopup()).assertCountEquals(1)
        val keyboard = mutableListOf<Boolean>()
        val imm = compose.activity.getSystemService(InputMethodManager::class.java)
        shadowOf(imm).setSoftInputVisibilityHandler { keyboard += it }

        // The handle is a window of its own, which cannot follow the screen as it moves: it would blink in and out.
        fun assertFieldStill(frame: String) {
            compose.onNode(field).assertIsFocused()
            assertEquals("no handle at $frame", 0, compose.onAllNodes(isPopup()).fetchSemanticsNodes().size)
        }
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { back.dispatchOnBackStarted(BackEventCompat(0f, 800f, 0f, BackEventCompat.EDGE_LEFT)) }
        for (step in 1..20) {
            compose.runOnIdle { back.dispatchOnBackProgressed(BackEventCompat(step * 10f, 800f, step / 40f, BackEventCompat.EDGE_LEFT)) }
            compose.mainClock.advanceTimeByFrame()
            assertFieldStill("progress ${step / 40f}")
        }
        compose.runOnIdle { back.dispatchOnBackCancelled() }
        repeat(20) {
            compose.mainClock.advanceTimeByFrame()
            assertFieldStill("frame $it of springing back")
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNode(field).assertIsFocused()
        assertEquals("the keyboard is neither shown nor hidden", emptyList<Boolean>(), keyboard)
    }

    @Test
    fun `with animations removed the gesture leaves the screen still and goes back on release`() {
        animations(0f)
        show()
        val rest = bounds()
        swipe(BackEventCompat.EDGE_LEFT, progress = 0.8f)
        assertEquals(rest, bounds())
        compose.runOnIdle { back.onBackPressed() }
        compose.waitForIdle()
        assertEquals(listOf<Destination>(Destination.AgentList), backStack.toList())
    }

    /** A surface that back closes in place, such as the detail pane beside the list. */
    @Composable
    private fun Closable(onBack: () -> Unit) {
        val state = rememberBackPreviewState(replaces = true)
        BackPreviewHandler(state, onBack = onBack)
        Box(Modifier.fillMaxSize().backPreview { state.preview }.testTag(SCREEN))
    }

    @Test
    fun `a surface closed in place previews the gesture, goes back as it commits and plays out`() {
        var closed = 0
        show { Closable { closed++ } }
        val rest = bounds()
        compose.mainClock.autoAdvance = false
        swipe(BackEventCompat.EDGE_RIGHT, progress = 1f)
        compose.mainClock.advanceTimeByFrame()
        assertEquals(0.9f, bounds().width / rest.width, 0.005f)
        assertEquals(0f, shift(rest, bounds()).x, 1f)

        compose.runOnIdle { back.onBackPressed() }
        assertEquals(1, closed)
        compose.mainClock.advanceTimeByFrame()
        assertTrue("it plays out", bounds().width < rest.width)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals(1, closed)
        assertEquals(rest, bounds())
    }

    @Test
    fun `a cancelled gesture springs a surface back without going back`() {
        var closed = false
        show { Closable { closed = true } }
        val rest = bounds()
        swipe(BackEventCompat.EDGE_LEFT, progress = 0.6f)
        assertTrue(bounds().width < rest.width)
        compose.runOnIdle { back.dispatchOnBackCancelled() }
        compose.waitForIdle()
        assertFalse(closed)
        assertEquals(rest, bounds())
    }

    @Test
    fun `back without a gesture goes back at once`() {
        var closed = false
        show { Closable { closed = true } }
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { back.onBackPressed() }
        assertTrue(closed)
    }

    private lateinit var view: ViewBackState

    /** A view that back switches in place, such as Trace returning to chat. */
    @Composable
    private fun SwitchedView(onBack: () -> Unit) {
        view = rememberViewBackState()
        ViewBackHandler(view, onBack = onBack)
        Box(Modifier.fillMaxSize().viewBack(view).testTag(SCREEN))
    }

    @Test
    fun `a gesture between views dims the view in place, and cancelling brightens it`() {
        var switched = false
        show { SwitchedView { switched = true } }
        val rest = bounds()

        swipe(BackEventCompat.EDGE_LEFT, progress = 0.5f)
        assertEquals("no shrink or shift", rest, bounds())
        assertTrue("dims, ${view.alpha}", view.alpha in 0.6f..0.95f)
        compose.runOnIdle { back.dispatchOnBackProgressed(BackEventCompat(0f, 800f, 1f, BackEventCompat.EDGE_LEFT)) }
        compose.waitForIdle()
        assertEquals(0.6f, view.alpha, 0.001f)

        compose.runOnIdle { back.dispatchOnBackCancelled() }
        compose.waitForIdle()
        assertEquals(1f, view.alpha)
        assertFalse(switched)
    }

    @Test
    fun `a committed gesture between views switches at once, leaving the next view undimmed`() {
        var switched = false
        show { SwitchedView { switched = true } }
        compose.mainClock.autoAdvance = false
        swipe(BackEventCompat.EDGE_RIGHT, progress = 1f)
        assertTrue(view.alpha < 1f)

        compose.runOnIdle { back.onBackPressed() }
        assertTrue(switched)
        assertEquals(1f, view.alpha)
    }

    @Test
    fun `with animations removed a gesture between views leaves the view as it is`() {
        animations(0f)
        var switched = false
        show { SwitchedView { switched = true } }
        swipe(BackEventCompat.EDGE_LEFT, progress = 0.8f)
        assertEquals(1f, view.alpha)
        compose.runOnIdle { back.onBackPressed() }
        assertTrue(switched)
    }
}

private const val SCREEN = "screen"
