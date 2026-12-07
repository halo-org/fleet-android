package org.halo.fleet.ui

import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import org.halo.fleet.sync.AgentDetails
import org.halo.fleet.sync.AgentList
import org.halo.fleet.sync.AgentMetadata
import org.halo.fleet.sync.AgentParent
import org.halo.fleet.sync.Agents
import org.halo.fleet.ui.actions.statusMenu
import org.halo.fleet.ui.conversation.ChatState
import org.halo.fleet.ui.theme.FleetTheme
import org.halo.fleet.ui.trace.TraceState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** How an agent's screen switches between chat and Trace. */
@RunWith(RobolectricTestRunner::class)
class AgentViewTest {

    @get:Rule
    val compose = createComposeRule()

    private val agents: Agents = AgentList().apply { page(SampleAgents.all) }.snapshot
    private val chrome = DetailChrome(listShowing = false, stalled = 0, connection = null, live = true, connectionDown = false, onBack = {}, onRetryConnection = {})
    private val trace = TraceState()
    private lateinit var back: OnBackPressedDispatcher

    /** Chooses [item] from the agent's menu, a sheet on this phone-sized window, once it has slid away. */
    private fun choose(item: String) {
        compose.onNodeWithContentDescription("Agent actions").performClick()
        // The sheet is still sliding up, so its item is clicked by its action rather than at a point.
        compose.onNodeWithText(item).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    private fun show(agent: String, chat: ChatState = ChatState(), knownAgents: Map<String, AgentMetadata> = emptyMap()) {
        compose.setContent {
            back = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            FleetTheme(lightColorScheme()) {
                AgentScreenContent(
                    chat = chat,
                    trace = trace,
                    agentId = agent,
                    agents = agents,
                    roleTitles = SampleAgents.roleTitles,
                    chrome = chrome,
                    onShowTrace = { trace.showing = it },
                    knownAgents = knownAgents,
                    menu = statusMenu(agents[agent], null),
                ) {}
            }
        }
    }

    @Test
    fun `the agent's menu opens Trace, which the bar names and back leaves`() {
        show(SampleAgents.READY)

        choose("Show trace")
        assertTrue(trace.showing)
        compose.onNodeWithText("Trace").assertExists()

        compose.runOnIdle { back.onBackPressed() }
        compose.waitForIdle()
        assertFalse(trace.showing)
        compose.onNodeWithText("Trace").assertDoesNotExist()
    }

    @Test
    fun `a back gesture from Trace returns to chat, unless cancelled`() {
        trace.showing = true
        show(SampleAgents.READY)
        fun swipe() {
            compose.runOnIdle { back.dispatchOnBackStarted(BackEventCompat(0f, 400f, 0f, BackEventCompat.EDGE_RIGHT)) }
            compose.runOnIdle { back.dispatchOnBackProgressed(BackEventCompat(0f, 400f, 0.5f, BackEventCompat.EDGE_RIGHT)) }
            compose.waitForIdle()
        }

        swipe()
        compose.runOnIdle { back.dispatchOnBackCancelled() }
        compose.waitForIdle()
        assertTrue(trace.showing)

        swipe()
        compose.runOnIdle { back.onBackPressed() }
        compose.waitForIdle()
        assertFalse(trace.showing)
        compose.onNodeWithText("Trace").assertDoesNotExist()
    }

    @Test
    fun `in Trace the bar's back arrow leaves Trace like system back`() {
        trace.showing = true
        show(SampleAgents.READY)

        compose.onNodeWithContentDescription("Back to chat").performClick()
        compose.waitForIdle()
        assertFalse(trace.showing)
        compose.onNodeWithContentDescription("Back to agents").assertExists()
    }

    @Test
    fun `in Trace the menu offers chat again`() {
        trace.showing = true
        show(SampleAgents.READY)

        choose("Show chat")
        assertFalse(trace.showing)
    }

    @Test
    fun `a subagent's menu only switches the view`() {
        show(SUBAGENT)

        compose.onNodeWithContentDescription("Agent actions").performClick()
        compose.onNodeWithText("Show trace").assertExists()
        compose.onNodeWithText("Pin").assertDoesNotExist()
        compose.onNodeWithText("Delete agent…").assertDoesNotExist()
    }

    @Test
    fun `a nested subagent names its parent by its title once it is known`() {
        val nested = ChatState(metadata = AgentDetails("31", role = "reviewer", parent = AgentParent("100000000000000000000000000000000077", "call_1")))
        val known = mutableStateMapOf<String, AgentMetadata>()
        show("31", nested, known)
        compose.onNodeWithText("Subagent of Parent agent · 000077").assertExists()

        known["100000000000000000000000000000000077"] = AgentDetails("100000000000000000000000000000000077", title = "Check auth")
        compose.onNodeWithText("Subagent of Check auth").assertExists()
        compose.onNodeWithContentDescription("Back to Check auth’s trace").assertExists()
    }

    private companion object {
        const val SUBAGENT = "100000000000000000000000000000000023"
    }
}
