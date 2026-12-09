package org.halo.fleet.ui

import android.provider.Settings
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.navigation3.runtime.NavBackStack
import org.halo.fleet.api.ConnectionState
import org.halo.fleet.api.Connectivity
import org.halo.fleet.api.SubscriptionStatus
import org.halo.fleet.sync.AgentList
import org.halo.fleet.sync.AgentListState
import org.halo.fleet.ui.agents.LocalClock
import org.halo.fleet.ui.agents.Section
import org.halo.fleet.ui.theme.FleetTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/**
 * An agent opened a few frames after back closed one, while the closed
 * screen still plays out: the latest move wins. Another agent comes in
 * over the leaving screen with its whole opening transition and stays,
 * and the same agent opened again returns to its place from where back
 * had taken it. On a phone and beside the list, after a gesture or a
 * button, at [delay] frames after back.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OpenDuringBackTest(private val window: String, private val gesture: Boolean, private val delay: Int) {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val list = AgentListState(AgentList().apply { page(SampleAgents.all) }.snapshot, complete = true, status = SubscriptionStatus.Live)
    private val agentA = Destination.Agent(SampleAgents.READY)
    private val agentB = Destination.Agent("100000000000000000000000000000000012")
    private val backStack = NavBackStack<Destination>(Destination.AgentList)
    private lateinit var back: OnBackPressedDispatcher
    private val screensComposed = mutableListOf<String>()
    private val phone get() = window == PHONE

    @Before
    fun show() {
        RuntimeEnvironment.setQualifiers(window)
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        compose.setContent {
            back = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            CompositionLocalProvider(LocalClock provides SampleAgents.clock) {
                FleetTheme(lightColorScheme()) {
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
                            DisposableEffect(key) {
                                screensComposed += key.id
                                onDispose {}
                            }
                            Box(Modifier.fillMaxSize().background(if (key == agentA) Color.Red else Color.Blue).testTag(key.id))
                        },
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
    }

    /** How a frame shows the screens: where [agent]'s screen is, and how much the window's middle shows of it. */
    private data class Frame(val stack: List<Destination>, val bounds: Rect?, val shows: Float)

    private fun frame(agent: Destination.Agent): Frame {
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        val bounds = compose.onAllNodes(hasTestTag(agent.id), useUnmergedTree = true).fetchSemanticsNodes()
            .singleOrNull()?.boundsInRoot?.takeUnless { it.isEmpty }
        return Frame(backStack.toList(), bounds, shows(agent))
    }

    /**
     * How much of [agent]'s colour shows at a point in the screen's part of
     * the window, from -1, all the other agent's, through 0, neither, to 1.
     */
    private fun shows(agent: Destination.Agent): Float {
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        val pixel = bitmap.getPixel((bitmap.width * 0.8f).toInt(), bitmap.height / 2)
        val red = (pixel shr 16) and 0xff
        val blue = pixel and 0xff
        val blueness = (blue - red) / 255f
        return if (agent == agentB) blueness else -blueness
    }

    private fun settle(agent: Destination.Agent) = List(60) { frame(agent) }

    private fun open(agent: Destination.Agent) {
        compose.runOnIdle { backStack.show(agent) }
    }

    /** Opens A, lets it settle and goes back, then waits [delay] frames, giving where A rests. */
    private fun openAThenBack(): Rect {
        open(agentA)
        val rest = settle(agentA).last().bounds!!
        if (gesture) {
            compose.runOnIdle { back.dispatchOnBackStarted(BackEventCompat(0f, 800f, 0f, BackEventCompat.EDGE_LEFT)) }
            frame(agentA)
            for (step in 1..4) {
                compose.runOnIdle { back.dispatchOnBackProgressed(BackEventCompat(0f, 800f, 0.5f * step / 4, BackEventCompat.EDGE_LEFT)) }
                frame(agentA)
            }
        }
        compose.runOnIdle { back.onBackPressed() }
        assertEquals("back goes as it commits", listOf<Destination>(Destination.AgentList), backStack.toList())
        repeat(delay) { frame(agentA) }
        return rest
    }

    @Test
    fun `another agent opened as back plays out comes in over it in full and stays`() {
        openAThenBack()
        open(agentB)
        val frames = List(45) { frame(agentB) }
        val rest = frames.last().bounds!!
        frames.forEachIndexed { index, it -> assertEquals("B stays open at frame $index", listOf(Destination.AgentList, agentB), it.stack) }
        val shownFrom = frames.indexOfFirst { it.bounds != null }
        assertTrue("B shows at once, at frame $shownFrom", shownFrom in 0..2)
        assertTrue("B stays shown", frames.drop(shownFrom).all { it.bounds != null })

        // Nothing comes over B once it starts to show: it only ever shows more, until it is all that shows.
        frames.zipWithNext().forEachIndexed { index, (before, after) ->
            assertTrue("B shows less at frame ${index + 1}, ${before.shows} then ${after.shows}", after.shows >= before.shows - 0.05f)
        }
        assertEquals("B is all that shows", 1f, frames.last().shows, 0.02f)

        // It opens as it would from the list, from the start, rather than appearing in place.
        val first = frames[shownFrom]
        assertTrue("B fades in rather than appearing, ${first.shows}", first.shows < 0.5f)
        val steepest = frames.zipWithNext().maxOf { (before, after) -> after.shows - before.shows }
        assertTrue("B fades in over several frames, at most $steepest a frame", steepest < 0.6f)
        val moving = frames.count { it.bounds != null && it.bounds != rest }
        assertTrue("B moves into place over several frames, $moving", moving >= 5)
        if (phone) {
            // Opened over the list, it comes along the shared axis: from the end side, at full size.
            assertTrue("B starts toward the end, ${first.bounds} for $rest", first.bounds!!.left > rest.left + 0.01f * rest.width)
            assertEquals("B starts at full size", rest.height, first.bounds.height, 1f)
        } else {
            // Beside the list, it replaces the placeholder, and fades through: growing as it comes.
            assertTrue("B starts smaller, ${first.bounds} for $rest", first.bounds!!.width < 0.99f * rest.width)
        }
        assertEquals("A has gone", listOf(agentA.id, agentB.id), screensComposed)
    }

    @Test
    fun `the agent opened again as back plays out returns to its place from where back took it`() {
        val rest = openAThenBack()
        val before = frame(agentA)
        open(agentA)
        val frames = List(45) { frame(agentA) }
        frames.forEachIndexed { index, it -> assertEquals("A stays open at frame $index", listOf(Destination.AgentList, agentA), it.stack) }
        assertTrue("A stays on screen", frames.all { it.bounds != null })
        assertEquals("it is the same screen, not loaded again", listOf(agentA.id), screensComposed)

        // It sets off back from where back had taken it, rather than appearing in place.
        fun away(bounds: Rect) = abs(bounds.center.x - rest.center.x) + abs(bounds.height - rest.height)
        val start = frames.first().bounds!!
        assertTrue("A starts from where it was, $start after ${before.bounds}", away(start) >= 0.5f * away(before.bounds!!))

        // It comes back the way it went, without jumping, and only ever shows more until it is all that shows.
        frames.zipWithNext().forEachIndexed { index, (earlier, later) ->
            val was = earlier.bounds!!
            val now = later.bounds!!
            assertTrue("A jumps in frame ${index + 1}, $was to $now", abs(now.center.x - was.center.x) <= 0.05f * rest.width)
            assertTrue("A grows at once in frame ${index + 1}, $was to $now", abs(now.height - was.height) <= 0.04f * rest.height)
            assertTrue("A moves away from its place in frame ${index + 1}, $was to $now", away(now) <= away(was) + 1f)
            assertTrue("A shows less at frame ${index + 1}, ${earlier.shows} then ${later.shows}", later.shows >= earlier.shows - 0.05f)
        }
        assertEquals("A is back in place", rest, frames.last().bounds)
        assertEquals("A is all that shows", 1f, frames.last().shows, 0.02f)
    }

    companion object {
        private const val PHONE = "w411dp-h891dp-xxhdpi"
        private const val TABLET = "w1280dp-h800dp-xhdpi"

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}, gesture {1}, after {2} frames")
        fun cases(): List<Array<Any>> = listOf(PHONE, TABLET).flatMap { window ->
            listOf(true, false).flatMap { gesture -> listOf(0, 1, 4, 10).map { delay -> arrayOf(window, gesture, delay) } }
        }
    }
}
