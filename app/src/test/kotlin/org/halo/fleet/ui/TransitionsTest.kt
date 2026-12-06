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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.LayoutDirection
import androidx.navigation3.runtime.NavBackStack
import org.halo.fleet.api.ConnectionState
import org.halo.fleet.api.Connectivity
import org.halo.fleet.api.SubscriptionStatus
import org.halo.fleet.sync.AgentList
import org.halo.fleet.sync.AgentListState
import org.halo.fleet.sync.Inbox
import org.halo.fleet.ui.agents.AgentListContent
import org.halo.fleet.ui.agents.AgentListPane
import org.halo.fleet.ui.agents.AgentRowModel
import org.halo.fleet.ui.agents.LocalClock
import org.halo.fleet.ui.agents.Section
import org.halo.fleet.ui.back.BackPreviewHandler
import org.halo.fleet.ui.back.BackPreviewState
import org.halo.fleet.ui.back.backPreview
import org.halo.fleet.ui.back.rememberBackPreviewState
import org.halo.fleet.ui.conversation.ConversationBody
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
 * How screens and views replace one another: along the shared axis through
 * the hierarchy, fading through between peers, and at once with animations
 * removed or after a back gesture already showed the change.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class TransitionsTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val list = AgentListState(AgentList().apply { page(SampleAgents.all) }.snapshot, complete = true, status = SubscriptionStatus.Live)
    private val agent = Destination.Agent(SampleAgents.READY)
    private val other = Destination.Agent(SampleAgents.STALLED)
    private lateinit var back: OnBackPressedDispatcher
    private val density get() = compose.density.density
    private val clock get() = compose.mainClock

    @Before
    fun animate() = animations(1f)

    private fun animations(scale: Float) {
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, scale)
    }

    private fun show(backStack: NavBackStack<Destination>, direction: LayoutDirection = LayoutDirection.Ltr) {
        compose.setContent {
            back = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            CompositionLocalProvider(LocalClock provides SampleAgents.clock, LocalLayoutDirection provides direction) {
                FleetTheme(lightColorScheme()) { Navigation(backStack) }
            }
        }
        compose.waitForIdle()
    }

    /** The list, with each agent a solid red screen tagged with its id, and the other screens tagged by what they are. */
    @Composable
    private fun Navigation(backStack: NavBackStack<Destination>) {
        AgentNavigation(
            backStack = backStack,
            list = list,
            roleTitles = SampleAgents.roleTitles,
            connection = ConnectionState(Connectivity.Stage.Live, null),
            section = Section.Ready,
            onChooseSection = {},
            onLoadSettled = {},
            onRetryConnection = {},
            newAgent = { Box(Modifier.fillMaxSize().testTag(NEW_AGENT)) },
            roleScreen = { Box(Modifier.fillMaxSize().testTag(ROLE)) },
            agentScreen = { agent, _ -> Box(Modifier.fillMaxSize().background(Color.Red).testTag(agent.id)) },
        )
    }

    private fun bounds(tag: String): Rect = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    /** Where the screen tagged [tag] starts, past any clipping. */
    private fun left(tag: String): Float = compose.onNodeWithTag(tag).fetchSemanticsNode().positionInRoot.x

    private fun row(): Rect = compose.onNode(hasText(ROW)).fetchSemanticsNode().boundsInRoot

    /** How much of the window shows the red agent screen, from 0 to 1. */
    private fun red(): Float {
        val pixels = compose.onRoot().captureToImage().toPixelMap()
        var sum = 0f
        for (x in 0 until pixels.width step 8) for (y in 0 until pixels.height step 8) {
            val color = pixels[x, y]
            sum += (color.red - color.green).coerceAtLeast(0f)
        }
        return sum / ((pixels.width + 7) / 8 * ((pixels.height + 7) / 8))
    }

    /** Makes [change] and lets [millis] pass after the frame that starts its transition. */
    private fun during(millis: Long = 0, change: () -> Unit) {
        clock.autoAdvance = false
        compose.runOnIdle(change)
        // A frame to compose the change, and one for the navigation to start its transition.
        advance(2 * FRAME + millis)
    }

    /** Lets [millis] pass a frame at a time, running what each frame starts. */
    private fun advance(millis: Long) {
        repeat((millis / FRAME).toInt()) {
            clock.advanceTimeByFrame()
            compose.waitForIdle()
        }
    }

    private fun settle() {
        clock.autoAdvance = true
        compose.waitForIdle()
    }

    @Test
    fun `an agent opened from the list comes in from the end and fades in after the list fades out`() {
        val backStack = NavBackStack<Destination>(Destination.AgentList)
        show(backStack)
        val listRest = row()

        during(48) { backStack.add(agent) }
        val early = bounds(agent.id)
        assertTrue("starts toward the end, ${early.left}", early.left > 0f && early.left <= 30 * density)
        assertTrue("the list moves toward the start", row().left < listRest.left)
        assertTrue("not showing yet", red() < 0.15f)

        advance(96)
        assertTrue("fading in", red() in 0.15f..0.9f)
        assertTrue("still arriving", bounds(agent.id).left in 0f..early.left)

        settle()
        assertEquals(0f, bounds(agent.id).left)
        assertTrue(red() > 0.95f)
    }

    @Test
    fun `back without a gesture moves the other way`() {
        val backStack = NavBackStack<Destination>(Destination.AgentList)
        show(backStack)
        val listRest = row()
        compose.runOnIdle { backStack.add(agent) }
        compose.waitForIdle()

        during(48) { back.onBackPressed() }
        assertTrue("the agent leaves toward the end", bounds(agent.id).left > 0f)
        assertTrue("the list comes from the start", row().left < listRest.left)

        settle()
        assertEquals(listRest, row())
        compose.onNodeWithTag(agent.id).assertDoesNotExist()
    }

    @Test
    fun `the end is on the left in right-to-left layouts`() {
        val backStack = NavBackStack<Destination>(Destination.AgentList)
        show(backStack, LayoutDirection.Rtl)
        during(48) { backStack.add(agent) }
        assertTrue(bounds(agent.id).left < 0f)
    }

    @Test
    fun `an agent that replaces another fades through`() {
        val backStack = NavBackStack<Destination>(Destination.AgentList, agent)
        show(backStack)
        val rest = bounds(agent.id)

        during(48) { backStack.show(other) }
        val early = bounds(other.id)
        assertEquals(0.92f, early.width / rest.width, 0.01f)
        assertEquals(rest.center.x, early.center.x, 1f)

        settle()
        assertEquals(rest, bounds(other.id))
    }

    @Test
    fun `back after a gesture plays out the gesture's preview alone`() {
        val backStack = NavBackStack<Destination>(Destination.AgentList, agent)
        show(backStack)
        compose.runOnIdle { back.dispatchOnBackStarted(BackEventCompat(0f, 800f, 0f, BackEventCompat.EDGE_LEFT)) }
        compose.runOnIdle { back.dispatchOnBackProgressed(BackEventCompat(0f, 800f, 0.5f, BackEventCompat.EDGE_LEFT)) }
        compose.waitForIdle()
        val listRest = row()

        during { back.onBackPressed() }
        repeat(30) {
            assertEquals("the list stays put", listRest, row())
            advance(FRAME)
        }
        settle()
        assertEquals(listOf<Destination>(Destination.AgentList), backStack.toList())
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-xhdpi")
    fun `beside the list a role opened from an agent comes forward in the pane`() {
        val backStack = NavBackStack<Destination>(Destination.AgentList, agent)
        show(backStack)
        val pane = bounds(agent.id)
        val listRest = row()

        during(48) { backStack.add(Destination.Role("assistant")) }
        val role = left(ROLE)
        assertTrue("starts toward the end, ${role - pane.left}", role > pane.left && role <= pane.left + 30 * density)
        assertTrue("the agent moves toward the start", left(agent.id) < pane.left)
        assertEquals(listRest, row())

        settle()
        assertEquals(pane, bounds(ROLE))
        compose.onNodeWithTag(agent.id).assertDoesNotExist()

        during(48) { back.onBackPressed() }
        assertTrue("back brings the agent from the start", left(agent.id) < pane.left)
        assertTrue("and the role leaves toward the end", left(ROLE) > pane.left)
        settle()
        assertEquals(pane, bounds(agent.id))
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-xhdpi")
    fun `beside the list another agent fades through in the pane`() {
        val backStack = NavBackStack<Destination>(Destination.AgentList, agent)
        show(backStack)
        val pane = bounds(agent.id)

        during(48) { backStack.show(other) }
        assertEquals(0.92f, bounds(other.id).width / pane.width, 0.01f)
        assertEquals(pane.center.x, bounds(other.id).center.x, 1f)

        settle()
        assertEquals(pane, bounds(other.id))
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-xhdpi")
    fun `beside the list back after a gesture shows the new agent page without another transition`() {
        val backStack = NavBackStack<Destination>(Destination.AgentList, agent)
        show(backStack)
        val pane = bounds(agent.id)
        compose.runOnIdle { back.dispatchOnBackStarted(BackEventCompat(0f, 800f, 0f, BackEventCompat.EDGE_LEFT)) }
        compose.runOnIdle { back.dispatchOnBackProgressed(BackEventCompat(0f, 800f, 0.5f, BackEventCompat.EDGE_LEFT)) }
        compose.waitForIdle()

        during { back.onBackPressed() }
        while (backStack.size > 1) advance(FRAME)
        advance(2 * FRAME)
        assertEquals("not scaled", pane.width, bounds(NEW_AGENT).width, 1f)
        assertEquals(pane.left, bounds(NEW_AGENT).left, 1f)
    }

    /** An agent's conversation, as chat or as a stand-in for Trace, with back from Trace previewed on [backToChat]. */
    @Composable
    private fun Conversation(showTrace: Boolean, backToChat: BackPreviewState) {
        val chat = remember { SampleConversation.markdown() }
        BackPreviewHandler(backToChat, enabled = showTrace) { traceShowing = false }
        Box(Modifier.fillMaxSize().backPreview(scrim = true) { backToChat.preview }) {
            ConversationBody(
                chat = chat,
                images = SampleConversation.images,
                connectionDown = false,
                onRetry = {},
                onLoadOlder = {},
                onLeave = {},
                trace = if (showTrace) ({ Box(Modifier.fillMaxSize().testTag(TRACE)) }) else null,
                traceBack = backToChat,
            )
        }
    }

    private var traceShowing by mutableStateOf(false)

    private fun showConversation() {
        compose.setContent {
            back = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            FleetTheme(lightColorScheme()) { Conversation(traceShowing, rememberBackPreviewState(replaces = true)) }
        }
        compose.waitForIdle()
    }

    @Test
    fun `chat and Trace fade through`() {
        traceShowing = true
        showConversation()
        val rest = bounds(TRACE)
        compose.runOnIdle { traceShowing = false }
        compose.waitForIdle()

        during(48) { traceShowing = true }
        assertEquals(0.92f, bounds(TRACE).width / rest.width, 0.01f)
        settle()
        assertEquals(rest, bounds(TRACE))
    }

    @Test
    fun `back from Trace after a gesture shows chat without another transition`() {
        traceShowing = true
        showConversation()
        compose.runOnIdle { back.dispatchOnBackStarted(BackEventCompat(0f, 800f, 0f, BackEventCompat.EDGE_LEFT)) }
        compose.runOnIdle { back.dispatchOnBackProgressed(BackEventCompat(0f, 800f, 0.5f, BackEventCompat.EDGE_LEFT)) }
        compose.waitForIdle()

        during { back.onBackPressed() }
        while (traceShowing) advance(FRAME)
        advance(2 * FRAME)
        compose.onNodeWithTag(TRACE).assertDoesNotExist()
        settle()
    }

    @Test
    fun `switching sections fades the list through, under a bar that stays`() {
        var section by mutableStateOf(Section.Ready)
        fun rows(label: String) = (1..5).map { AgentRowModel("$label$it", "$label $it", "Assistant", Inbox.PENDING, 0L) }
        fun content(label: String) = AgentListContent(
            pinned = emptyList(), agents = rows(label), empty = null, working = 0, snoozed = 0, stalled = 0,
            loadMore = false, loadingMore = false, settledFailed = false,
        )
        compose.setContent {
            FleetTheme(lightColorScheme()) {
                AgentListPane(
                    content = content(section.name), section = section, openAgent = null, connection = null, live = true,
                    onChooseSection = { section = it }, onOpenAgent = {}, onNewAgent = {}, onLoadSettled = {},
                    onRetryConnection = {}, onOpenSettings = {},
                )
            }
        }
        compose.waitForIdle()
        val rest = compose.onNodeWithText("Ready 1").fetchSemanticsNode().boundsInRoot
        val bar = compose.onNodeWithText("Working").fetchSemanticsNode().boundsInRoot

        during(48) { section = Section.Working }
        val early = compose.onNodeWithText("Working 1").fetchSemanticsNode().boundsInRoot
        assertTrue("grows from smaller, ${early.width / rest.width}", early.width / rest.width < 0.95f)
        compose.onNodeWithText("Ready 1").assertExists()
        assertEquals(bar, compose.onNodeWithText("Working").fetchSemanticsNode().boundsInRoot)

        settle()
        assertEquals(rest, compose.onNodeWithText("Working 1").fetchSemanticsNode().boundsInRoot)
        compose.onNodeWithText("Ready 1").assertDoesNotExist()
    }
}

private const val FRAME = 16L
private const val ROW = "Release checklist for 2.4"
private const val ROLE = "role"
private const val NEW_AGENT = "new agent"
private const val TRACE = "trace"
