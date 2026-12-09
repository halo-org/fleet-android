package org.halo.fleet.ui

import android.provider.Settings
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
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
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Opening an agent again just after back closed it: back goes the moment it
 * commits, the list takes touches while the closed screen plays out over
 * it, and the agent opens at once, the same screen where it is the one
 * closing, returning to its place without waiting for the play-out.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class ReopenAfterBackTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val list = AgentListState(AgentList().apply { page(SampleAgents.all) }.snapshot, complete = true, status = SubscriptionStatus.Live)
    private val agentA = Destination.Agent(SampleAgents.READY)
    private val rowA = hasText("Summarize customer feedback from the last three sprint reviews")
    private val agentB = Destination.Agent("100000000000000000000000000000000012")
    private val rowB = hasText("Weekly metrics report")
    private val backStack = NavBackStack<Destination>(Destination.AgentList)
    private lateinit var back: OnBackPressedDispatcher

    /** Each agent screen composed, which a screen that loads afresh adds to again. */
    private val screensComposed = mutableListOf<String>()

    /** Touches the agent screens took. */
    private val screenTaps = mutableListOf<String>()

    @Before
    fun show() {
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
                            // A screen that takes touches all over, as a conversation does.
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .background(MaterialTheme.colorScheme.surface)
                                    .clickable { screenTaps += key.id }
                                    .testTag(key.id),
                            )
                        },
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
    }

    private fun bounds(matcher: SemanticsMatcher): Rect? =
        compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().singleOrNull()?.boundsInRoot?.takeUnless { it.isEmpty }

    private fun frame() {
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }

    private fun settle() {
        repeat(60) { frame() }
    }

    /** Opens agent A from its row and lets it settle, giving where its screen rests. */
    private fun openA(): Rect {
        compose.onNode(rowA).performClick()
        settle()
        assertEquals(listOf(Destination.AgentList, agentA), backStack.toList())
        return bounds(hasTestTag(agentA.id))!!
    }

    private fun swipeBack() {
        compose.runOnIdle { back.dispatchOnBackStarted(BackEventCompat(0f, 800f, 0f, BackEventCompat.EDGE_LEFT)) }
        frame()
        for (step in 1..4) {
            compose.runOnIdle { back.dispatchOnBackProgressed(BackEventCompat(0f, 800f, 0.5f * step / 4, BackEventCompat.EDGE_LEFT)) }
            frame()
        }
        compose.runOnIdle { back.onBackPressed() }
    }

    /**
     * Lets the list show: it is still composed after a gesture, which
     * revealed it, and NavDisplay composes it again within three frames
     * where back went without one.
     */
    private fun awaitList() {
        var frames = 0
        do {
            frame()
            frames++
        } while (bounds(rowA) == null && frames < 3)
        assertNotNull("the list shows", bounds(rowA))
    }

    /** Asserts back went at once, then taps A's row while its screen plays out, and asserts A is open again at once, and settles as it was. */
    private fun reopensAtOnce(rest: Rect) {
        assertEquals("back goes as it commits", listOf<Destination>(Destination.AgentList), backStack.toList())
        awaitList()
        compose.onNode(rowA).performClick()
        assertEquals("the row takes the touch", listOf(Destination.AgentList, agentA), backStack.toList())
        assertEquals("the screen closing is not touched", emptyList<String>(), screenTaps)
        frame()
        assertNotNull("the screen shows again at once, returning from where back took it", bounds(hasTestTag(agentA.id)))
        assertEquals("it is the same screen, not loaded again", listOf(agentA.id), screensComposed)
        settle()
        assertEquals(rest, bounds(hasTestTag(agentA.id)))
        assertEquals(listOf(Destination.AgentList, agentA), backStack.toList())
        compose.onNode(hasTestTag(agentA.id)).performClick()
        assertEquals("the screen takes touches again", listOf(agentA.id), screenTaps)
    }

    @Test
    fun `an agent opened again as a back gesture closes it opens at once`() {
        val rest = openA()
        swipeBack()
        reopensAtOnce(rest)
    }

    @Test
    fun `an agent opened again as back without a gesture closes it opens at once`() {
        val rest = openA()
        compose.runOnIdle { back.onBackPressed() }
        reopensAtOnce(rest)
    }

    @Test
    fun `another agent opened as back closes one opens at once`() {
        openA()
        swipeBack()
        assertEquals(listOf<Destination>(Destination.AgentList), backStack.toList())
        awaitList()
        compose.onNode(rowB).performClick()
        assertEquals(listOf(Destination.AgentList, agentB), backStack.toList())
        repeat(2) { frame() }
        assertNotNull("B shows at once", bounds(hasTestTag(agentB.id)))
        settle()
        assertEquals(listOf(Destination.AgentList, agentB), backStack.toList())
        assertEquals("A has gone", null, bounds(hasTestTag(agentA.id)))
        assertEquals(emptyList<String>(), screenTaps)
    }
}
