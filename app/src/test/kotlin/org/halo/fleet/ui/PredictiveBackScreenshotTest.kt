package org.halo.fleet.ui

import android.provider.Settings
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.navigation3.runtime.NavBackStack
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import org.halo.fleet.api.ConnectionState
import org.halo.fleet.api.Connectivity
import org.halo.fleet.api.SubscriptionStatus
import org.halo.fleet.sync.AgentList
import org.halo.fleet.sync.AgentListState
import org.halo.fleet.ui.actions.statusMenu
import org.halo.fleet.ui.agents.LocalClock
import org.halo.fleet.ui.agents.Section
import org.halo.fleet.ui.back.BackPreview
import org.halo.fleet.ui.back.LIGHT_SCRIM
import org.halo.fleet.ui.back.backPreview
import org.halo.fleet.ui.back.backReveal
import org.halo.fleet.ui.conversation.ChatState
import org.halo.fleet.ui.conversation.ConversationBody
import org.halo.fleet.ui.conversation.LoadState
import org.halo.fleet.ui.newagent.SampleNewAgent
import org.halo.fleet.ui.theme.FleetTheme
import org.halo.fleet.ui.theme.fleetColorScheme
import org.halo.fleet.ui.trace.TraceList
import org.halo.fleet.ui.trace.TraceState
import org.halo.fleet.ui.subagents.CallScope
import org.halo.fleet.ui.subagents.SampleSubagents
import org.halo.fleet.ui.subagents.SubagentRows
import org.halo.fleet.ui.subagents.SubagentView
import org.halo.fleet.ui.subagents.SubagentsContent
import org.halo.fleet.ui.trace.WithTraceDetails
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Halfway through a back gesture: the agent lifted off the list on a phone,
 * from either edge, with the list set back under it, and on a tablet the
 * agent's pane alone lifted off the new-agent page beside the list, and a
 * subagent lifted off its parent, whose details sheet shows under it.
 *
 * On a phone the agent and the list are drawn as the navigation draws a
 * leaving and a revealed screen, from the first frame. A live gesture moves it as [PredictiveBackTest]
 * shows, but captured after another test in the same run, a phone's window
 * can show the frame from before the gesture.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PredictiveBackScreenshotTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var back: OnBackPressedDispatcher

    /** The preview shows only with animations on, which other tests in the same run may have turned off. */
    @Before
    fun animate() {
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    }

    @Test
    @Config(qualifiers = RobolectricDeviceQualifiers.Pixel7)
    fun fromLeftEdge() = captureLifted("predictive_back_left_phone_light", BackEventCompat.EDGE_LEFT)

    @Test
    @Config(qualifiers = RobolectricDeviceQualifiers.Pixel7)
    fun fromRightEdge() = captureLifted("predictive_back_right_phone_light", BackEventCompat.EDGE_RIGHT)

    @Test
    @Config(qualifiers = RobolectricDeviceQualifiers.MediumTablet)
    fun besideList() {
        show { Navigation() }
        compose.runOnIdle { back.dispatchOnBackStarted(BackEventCompat(0f, 900f, 0f, BackEventCompat.EDGE_LEFT)) }
        compose.waitForIdle()
        // Halfway, with the finger a little lower than it started.
        compose.runOnIdle { back.dispatchOnBackProgressed(BackEventCompat(0f, 1100f, 0.5f, BackEventCompat.EDGE_LEFT)) }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("src/test/screenshots/predictive_back_pane_tablet_light.png")
    }

    /**
     * A call's subagents opened from its details in the parent's Trace,
     * halfway through a gesture back: the parent shows set back under them
     * with its details sheet still open, as part of its screen.
     */
    @Test
    @Config(qualifiers = RobolectricDeviceQualifiers.Pixel7)
    fun fromCallSubagentsOverDetailsSheet() {
        val preview = BackPreview(0.5f, BackEventCompat.EDGE_LEFT, dragY = 200f)
        val parent = Destination.Agent(SampleAgents.READY)
        show {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
                Box(Modifier.fillMaxSize().backReveal { preview }) { AgentWithTrace(listOf(Destination.AgentList, parent)) }
                Box(Modifier.fillMaxSize().backPreview(scrim = LIGHT_SCRIM) { preview }) {
                    AgentWithTrace(listOf(Destination.AgentList, parent, Destination.Subagents(SampleAgents.READY, "call_auth")))
                }
            }
        }
        compose.onRoot().captureRoboImage("src/test/screenshots/predictive_back_call_subagents_sheet_phone_light.png")
    }

    /** The screen last in [stack]: the agent with Trace showing and the details of the call that created agents, or that call's subagents. */
    @Composable
    private fun AgentWithTrace(stack: List<Destination>) {
        val list = AgentListState(
            AgentList().apply { page(SampleAgents.all + SampleTrace.children) }.snapshot,
            complete = true,
            status = SubscriptionStatus.Live,
        )
        val backStack = remember { NavBackStack(*stack.toTypedArray()) }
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
                val trace = remember { if (agent.id == SampleAgents.READY) SampleTrace.subagents() else TraceState().apply { showing = true } }
                val chat = remember { ChatState(load = LoadState.Ready) }
                WithTraceDetails(
                    trace = trace,
                    images = SampleConversation.images,
                    onOpenSubagents = {},
                    onClose = {},
                    onTop = chrome.onTop,
                ) {
                    AgentScreenContent(chat, trace, agent.id, list.agents, SampleAgents.roleTitles, chrome, onShowTrace = {}) {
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
                                    onSelectRow = {},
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
                    live = SubagentRows(SampleSubagents.working.take(1), loaded = true),
                    ended = SubagentRows(),
                    roleTitles = SampleAgents.roleTitles,
                    parentTitle = "Summarize customer feedback",
                    chrome = chrome,
                    onChooseView = {},
                    onLoad = {},
                    scope = destination.call?.let { CallScope(it, "delegate", "Check auth") },
                )
            },
        )
    }

    /** The agent over the list, halfway through a gesture from [edge] with the finger a little lower than it started. */
    private fun captureLifted(screen: String, edge: Int) {
        val preview = BackPreview(0.5f, edge, dragY = 200f)
        show {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
                Box(Modifier.fillMaxSize().backReveal { preview }) { Navigation(open = false) }
                Box(Modifier.fillMaxSize().backPreview(scrim = LIGHT_SCRIM) { preview }) { Navigation() }
            }
        }
        compose.onRoot().captureRoboImage("src/test/screenshots/$screen.png")
    }

    private fun show(content: @Composable () -> Unit) {
        compose.setContent {
            back = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            CompositionLocalProvider(LocalClock provides SampleAgents.clock) {
                FleetTheme(fleetColorScheme(dark = false), content)
            }
        }
        compose.waitForIdle()
    }

    /** The list, with the agent [open] over or beside it. */
    @Composable
    private fun Navigation(open: Boolean = true) {
        val list = AgentListState(AgentList().apply { page(SampleAgents.all) }.snapshot, complete = true, status = SubscriptionStatus.Live)
        val backStack = remember {
            NavBackStack<Destination>(Destination.AgentList).apply { if (open) add(Destination.Agent(SampleAgents.READY)) }
        }
        val chat = remember { SampleConversation.markdown() }
        AgentNavigation(
            backStack = backStack,
            list = list,
            roleTitles = SampleAgents.roleTitles,
            connection = ConnectionState(Connectivity.Stage.Live, null),
            section = Section.Ready,
            onChooseSection = {},
            onLoadSettled = {},
            onRetryConnection = {},
            newAgent = { SampleNewAgent() },
            agentScreen = { agent, chrome ->
                AgentScreenContent(
                    chat,
                    remember { TraceState() },
                    agent.id,
                    list.agents,
                    SampleAgents.roleTitles,
                    chrome,
                    onShowTrace = {},
                    menu = statusMenu(list.agents[agent.id], null),
                ) {
                    ConversationBody(
                        chat = chat,
                        images = SampleConversation.images,
                        connectionDown = false,
                        onRetry = {},
                        onLoadOlder = {},
                        onLeave = {},
                    )
                }
            },
        )
    }
}
