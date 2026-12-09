package org.halo.fleet.ui

import android.provider.Settings
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescriptionExactly
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.navigation3.runtime.NavBackStack
import org.halo.fleet.api.ConnectionState
import org.halo.fleet.api.Connectivity
import org.halo.fleet.api.SubscriptionStatus
import org.halo.fleet.sync.AgentList
import org.halo.fleet.sync.AgentListState
import org.halo.fleet.ui.agents.LocalClock
import org.halo.fleet.ui.agents.Section
import org.halo.fleet.ui.conversation.ChatState
import org.halo.fleet.ui.conversation.ConversationBody
import org.halo.fleet.ui.conversation.LoadState
import org.halo.fleet.ui.theme.FleetTheme
import org.halo.fleet.ui.trace.TraceList
import org.halo.fleet.ui.trace.TraceState
import org.halo.fleet.ui.subagents.CallScope
import org.halo.fleet.ui.subagents.SubagentRows
import org.halo.fleet.ui.subagents.SubagentView
import org.halo.fleet.ui.subagents.SubagentsContent
import org.halo.fleet.ui.trace.WithTraceDetails
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/** Going back from a call's subagents, opened from its details in the parent's Trace, with the real navigation. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PHONE)
class SubagentBackTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val list = AgentListState(
        AgentList().apply { page(SampleAgents.all + SampleTrace.children) }.snapshot,
        complete = true,
        status = SubscriptionStatus.Live,
    )
    private val parent = Destination.Agent(SampleAgents.READY)
    private val backStack = NavBackStack<Destination>(Destination.AgentList, parent)
    private lateinit var back: OnBackPressedDispatcher

    /** Each agent's Trace, which outlives its screen as the agent's model does. A subagent opens on its chat. */
    private val traces = mutableMapOf<String, TraceState>()
    private fun trace(agent: String) = traces.getOrPut(agent) { if (agent == parent.id) SampleTrace.end() else TraceState() }

    private fun show(selected: String? = null) {
        trace(parent.id).selected = selected
        compose.setContent {
            back = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            CompositionLocalProvider(LocalClock provides SampleAgents.clock) {
                FleetTheme(lightColorScheme()) { Navigation() }
            }
        }
        compose.waitForIdle()
    }

    /** The agent screen as AgentScreen puts it together, with Trace showing. */
    @Composable
    private fun Navigation() {
        AgentNavigation(
            backStack = backStack,
            list = list,
            roleTitles = SampleAgents.roleTitles,
            connection = ConnectionState(Connectivity.Stage.Live, null),
            section = Section.Ready,
            onChooseSection = {},
            onLoadSettled = {},
            onRetryConnection = {},
            agentScreen = { agent, chrome ->
                val trace = trace(agent.id)
                val chat = remember { ChatState(load = LoadState.Ready) }
                val beside = remember { BesideDetails { trace.selected = null } }
                WithTraceDetails(
                    trace = trace,
                    images = SampleConversation.images,
                    onOpenSubagents = { call -> chrome.onOpenSubagents(agent.id, call) },
                    onClose = { trace.selected = null },
                    onTop = chrome.onTop,
                    listMakesRoom = chrome.listMakesRoom,
                    onBeside = { chrome.onDetailsBeside(beside, it) },
                ) {
                    AgentScreenContent(chat, trace, agent.id, list.agents, SampleAgents.roleTitles, chrome, onShowTrace = { trace.showing = it }) {
                        ConversationBody(
                            chat = chat,
                            images = SampleConversation.images,
                            connectionDown = false,
                            onRetry = {},
                            onLoadOlder = {},
                            onLeave = {},
                            trace = {
                                TraceList(
                                    trace = trace,
                                    older = chat.older,
                                    latestRequests = { 0 },
                                    onSelectRow = { trace.selected = it },
                                    onShowCall = {},
                                    onRevealed = {},
                                    onLoadOlder = {},
                                    onLeave = {},
                                )
                            },
                        )
                    }
                }
            },
            subagentsScreen = { destination, chrome ->
                SubagentsContent(
                    view = SubagentView.Live,
                    live = SubagentRows(loaded = true),
                    ended = SubagentRows(),
                    roleTitles = SampleAgents.roleTitles,
                    parentTitle = "Review auth",
                    chrome = chrome,
                    onChooseView = {},
                    onLoad = {},
                    scope = destination.call?.let { CallScope(it, "delegate", "Check auth") },
                    onShowAll = { chrome.onOpenSubagents(destination.parent, null) },
                )
            },
        )
    }

    /** Opens the subagents of the call whose details show, with **Subagents**. */
    private fun openSubagents() {
        compose.onNode(subagentsButton).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals(Destination.Subagents(parent.id, "call_auth"), backStack.last())
    }

    /** A back gesture from the edge, previewing the screen below before it commits unless not to [commit]. */
    private fun swipeBack(commit: Boolean = true) {
        compose.runOnIdle {
            back.dispatchOnBackStarted(BackEventCompat(0f, 400f, 0f, BackEventCompat.EDGE_LEFT))
            back.dispatchOnBackProgressed(BackEventCompat(200f, 400f, 0.5f, BackEventCompat.EDGE_LEFT))
        }
        compose.waitForIdle()
        // Nothing is a window over the gesture, which would take it.
        compose.onAllNodes(isRoot()).assertCountEquals(1)
        if (!commit) return
        compose.runOnIdle { back.onBackPressed() }
        compose.waitForIdle()
    }

    private fun assertParentShowing() {
        assertEquals(listOf(Destination.AgentList, parent), backStack.toList())
        assertTrue(trace(parent.id).showing)
        compose.onNodeWithContentDescription("Back to chat").assertIsDisplayed()
    }

    @Test
    fun `back from a call's subagents opened from a details sheet returns to the parent with the sheet open`() {
        show(selected = "tool:call_auth")
        compose.onNode(subagentsButton).assertIsDisplayed()

        openSubagents()
        compose.onNode(subagentsButton).assertDoesNotExist()
        compose.onNodeWithContentDescription("Created by delegate Check auth").assertIsDisplayed()

        swipeBack()
        assertParentShowing()
        assertEquals("tool:call_auth", trace(parent.id).selected)
        compose.onNode(subagentsButton).assertIsDisplayed()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `back from a subagent finds the details sheet open, without opening it again`() {
        compose.mainClock.autoAdvance = false
        show(selected = "tool:call_auth")
        val opening = firstSheetFrame()
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        val open = Sheet.read(compose)
        assertTrue("The first open slides up", opening.top > open.top)
        assertTrue("The first open fades the scrim in", opening.brightness > open.brightness)

        val returned = leaveAndReturn()
        assertEquals(open.top, returned.top, 0.5f)
        assertEquals(open.brightness, returned.brightness, 0.01f)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = SHORT_PHONE)
    fun `back from a subagent finds the details sheet expanded and scrolled as it was left`() {
        show(selected = "tool:call_auth")
        val partial = Sheet.read(compose).top
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.Expand)).performSemanticsAction(SemanticsActions.Expand)
        compose.onNode(details).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100f) }
        compose.waitForIdle()
        val left = Sheet.read(compose)
        assertTrue(left.top < partial)
        assertTrue(left.scroll > 0f)

        val returned = leaveAndReturn()
        assertEquals(left.top, returned.top, 0.5f)
        assertEquals(left.scroll, returned.scroll, 0.5f)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `a back gesture from a call's subagents shows the parent's details sheet under it, where it was left`() {
        show(selected = "tool:call_auth")
        val open = Sheet.read(compose)
        openSubagents()

        swipeBack(commit = false)
        assertEquals(Destination.Subagents(parent.id, "call_auth"), backStack.last())
        compose.onNodeWithContentDescription("Drag handle").assertIsDisplayed()
        compose.onNode(subagentsButton).assertIsDisplayed()
        // Set back with the parent's screen, rather than in place over everything.
        val previewed = compose.onNodeWithContentDescription("Drag handle").fetchSemanticsNode().boundsInWindow
        assertTrue(previewed.top != open.top)
    }

    /**
     * Opens the subagent from the sheet and goes back with a gesture, then
     * reads the sheet once back has played out. The sheet shows under the
     * subagent from the gesture's start and never opens again on the way.
     */
    private fun leaveAndReturn(): Sheet {
        val left = Sheet.read(compose)
        openSubagents()
        swipeBack(commit = false)
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { back.onBackPressed() }
        val height = compose.onRoot().fetchSemanticsNode().boundsInWindow.height
        repeat(PLAY_OUT_FRAMES) {
            compose.mainClock.advanceTimeByFrame()
            val top = compose.onNodeWithContentDescription("Drag handle").fetchSemanticsNode().boundsInWindow.top
            assertTrue("The sheet stays near where it was left, at $top", abs(top - left.top) < height * 0.1f)
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertParentShowing()
        return Sheet.read(compose)
    }

    /** Advances frame by frame, with the main clock paused, until the sheet is laid out. */
    private fun firstSheetFrame(): Sheet {
        val handle = hasContentDescription("Drag handle")
        while (compose.onAllNodes(handle).fetchSemanticsNodes().singleOrNull()?.boundsInWindow?.isEmpty != false) {
            compose.mainClock.advanceTimeByFrame()
        }
        return Sheet.read(compose)
    }

    /** Where the details sheet's top is, how far its details scroll and how bright the scrim leaves the top of the screen. */
    private data class Sheet(val top: Float, val scroll: Float, val brightness: Float) {
        companion object {
            fun read(compose: AndroidComposeTestRule<*, *>): Sheet {
                val top = compose.onNodeWithContentDescription("Drag handle").fetchSemanticsNode().boundsInWindow.top
                val scroll = compose.onNode(details).fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
                val pixels = compose.onRoot().captureToImage().toPixelMap()
                return Sheet(top, scroll, pixels[pixels.width / 2, 8].luminance())
            }
        }
    }

    /** Back from the subagent, and [again] once [wait] has let the first play out partway. */
    private fun backTwiceQuickly(wait: () -> Unit = { repeat(3) { compose.mainClock.advanceTimeByFrame() } }, again: () -> Unit) {
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        show(selected = "tool:call_auth")
        openSubagents()
        swipeBack(commit = false)
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { back.onBackPressed() }
        wait()
        again()
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
    }

    private fun assertSheetClosedThenChat() {
        assertParentShowing()
        assertEquals(null, trace(parent.id).selected)
        compose.onNodeWithContentDescription("Drag handle").assertDoesNotExist()

        compose.runOnIdle { back.onBackPressed() }
        compose.waitForIdle()
        assertEquals(listOf(Destination.AgentList, parent), backStack.toList())
        assertEquals(false, trace(parent.id).showing)
    }

    @Test
    fun `back again as back from a subagent plays out closes the parent's details sheet first`() {
        backTwiceQuickly { compose.runOnIdle { back.onBackPressed() } }
        assertSheetClosedThenChat()
    }

    @Test
    fun `back again as back from a subagent ends closes the parent's details sheet first`() {
        backTwiceQuickly(wait = { while (backStack.size > 2) compose.mainClock.advanceTimeByFrame() }) {
            compose.runOnIdle { back.onBackPressed() }
        }
        assertSheetClosedThenChat()
    }

    @Test
    fun `a gesture again as back from a subagent plays out closes the parent's details sheet first`() {
        backTwiceQuickly {
            compose.runOnIdle {
                back.dispatchOnBackStarted(BackEventCompat(0f, 400f, 0f, BackEventCompat.EDGE_LEFT))
                back.dispatchOnBackProgressed(BackEventCompat(200f, 400f, 0.5f, BackEventCompat.EDGE_LEFT))
            }
            repeat(3) { compose.mainClock.advanceTimeByFrame() }
            compose.runOnIdle { back.onBackPressed() }
        }
        assertSheetClosedThenChat()
    }

    @Test
    @Config(qualifiers = WIDE_TABLET)
    fun `back from a call's subagents opened from the details pane returns to the parent with the pane open`() {
        show(selected = "tool:call_auth")
        compose.onNodeWithContentDescription("Close details").assertIsDisplayed()

        openSubagents()
        compose.onNodeWithContentDescription("Close details").assertDoesNotExist()

        swipeBack()
        assertEquals(listOf(Destination.AgentList, parent), backStack.toList())
        assertEquals("tool:call_auth", trace(parent.id).selected)
        compose.onNodeWithContentDescription("Close details").assertIsDisplayed()
        compose.onNode(subagentsButton).assertIsDisplayed()
    }

    @Test
    fun `the scope chip shows all of the agent's subagents, and back still returns to the call's details`() {
        show(selected = "tool:call_auth")
        openSubagents()

        compose.onNodeWithContentDescription("Created by delegate Check auth").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals(Destination.Subagents(parent.id), backStack.last())
        compose.onNodeWithContentDescription("Created by", substring = true).assertDoesNotExist()

        swipeBack()
        assertParentShowing()
        assertEquals("tool:call_auth", trace(parent.id).selected)
    }
}

private const val PHONE = "w411dp-h891dp-xxhdpi"

/** **Subagents** in a call's details. */
private val subagentsButton = hasContentDescriptionExactly("Subagents") and hasClickAction()
/** The details in their sheet. */
private val details = hasScrollAction() and
    hasAnyAncestor(SemanticsMatcher.keyIsDefined(SemanticsProperties.PaneTitle) and hasAnyDescendant(hasContentDescription("Drag handle")))

/** Frames enough for back to play out. */
private const val PLAY_OUT_FRAMES = 60

/** Short enough for the details sheet to expand and its details to scroll. */
private const val SHORT_PHONE = "w411dp-h480dp-xxhdpi"
private const val WIDE_TABLET = "w1280dp-h800dp-xhdpi"
