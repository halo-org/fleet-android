package org.halo.fleet.ui

import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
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
import org.halo.fleet.ui.trace.WithTraceDetails
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Going back from a subagent opened from its parent's Trace, with the real navigation. */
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
                    roleTitles = SampleAgents.roleTitles,
                    onOpenAgent = chrome.onOpenSubagent,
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
                                    roleTitles = SampleAgents.roleTitles,
                                    onSelectRow = { trace.selected = it },
                                    onOpenAgent = chrome.onOpenSubagent,
                                    onShowCall = {},
                                    onRevealed = {},
                                    onRetryChildren = {},
                                    onLoadOlder = {},
                                    onLeave = {},
                                )
                            },
                        )
                    }
                }
            },
        )
    }

    /** Opens a subagent from the last of its links, which is the one in the details where they show. */
    private fun openChild(title: String, id: String) {
        compose.onAllNodesWithContentDescription(title, substring = true).let { links ->
            links.fetchSemanticsNodes().size.let { links[it - 1] }
        }.performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals(Destination.Agent(id), backStack.last())
    }

    /** A back gesture from the edge, previewing the screen below before it commits. */
    private fun swipeBack() {
        compose.runOnIdle {
            back.dispatchOnBackStarted(BackEventCompat(0f, 400f, 0f, BackEventCompat.EDGE_LEFT))
            back.dispatchOnBackProgressed(BackEventCompat(200f, 400f, 0.5f, BackEventCompat.EDGE_LEFT))
        }
        compose.waitForIdle()
        // The parent's details sheet would be a window over the gesture, taking it.
        compose.onAllNodes(isRoot()).assertCountEquals(1)
        compose.runOnIdle { back.onBackPressed() }
        compose.waitForIdle()
    }

    private fun assertParentShowing() {
        assertEquals(listOf(Destination.AgentList, parent), backStack.toList())
        assertTrue(trace(parent.id).showing)
        compose.onNodeWithContentDescription("Back to chat").assertIsDisplayed()
    }

    @Test
    fun `back from a subagent opened from a details sheet returns to the parent with the sheet open`() {
        show(selected = "tool:call_auth")
        compose.onNodeWithText("Agents created").assertIsDisplayed()

        openChild("Check auth", SampleTrace.AUTH)
        compose.onNodeWithText("Agents created").assertDoesNotExist()

        swipeBack()
        assertParentShowing()
        assertEquals("tool:call_auth", trace(parent.id).selected)
        compose.onNodeWithText("Agents created").assertIsDisplayed()
    }

    @Test
    fun `back from a subagent opened from the running calls returns to the parent's Trace`() {
        show()
        openChild("Check queries", SampleTrace.QUERIES)

        swipeBack()
        assertParentShowing()
    }

    @Test
    @Config(qualifiers = WIDE_TABLET)
    fun `back from a subagent opened from the details pane returns to the parent with the pane open`() {
        show(selected = "tool:call_auth")
        compose.onNodeWithContentDescription("Close details").assertIsDisplayed()

        openChild("Check auth", SampleTrace.AUTH)
        compose.onNodeWithContentDescription("Close details").assertDoesNotExist()

        swipeBack()
        assertEquals(listOf(Destination.AgentList, parent), backStack.toList())
        assertEquals("tool:call_auth", trace(parent.id).selected)
        compose.onNodeWithContentDescription("Close details").assertIsDisplayed()
        compose.onAllNodesWithContentDescription("Check auth", substring = true).onFirst().assertIsDisplayed()
    }
}

private const val PHONE = "w411dp-h891dp-xxhdpi"
private const val WIDE_TABLET = "w1280dp-h800dp-xhdpi"
