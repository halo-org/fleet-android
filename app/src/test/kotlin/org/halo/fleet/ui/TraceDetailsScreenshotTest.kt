package org.halo.fleet.ui

import android.content.ComponentName
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.navigation3.runtime.NavBackStack
import androidx.test.core.app.ActivityScenario
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.halo.fleet.api.ConnectionState
import org.halo.fleet.api.Connectivity
import org.halo.fleet.api.SubscriptionStatus
import org.halo.fleet.sync.AgentList
import org.halo.fleet.sync.AgentListState
import org.halo.fleet.ui.ScreenshotTest.Appearance
import org.halo.fleet.ui.actions.statusMenu
import org.halo.fleet.ui.agents.LocalClock
import org.halo.fleet.ui.agents.Section
import org.halo.fleet.ui.conversation.ChatState
import org.halo.fleet.ui.conversation.ConversationBody
import org.halo.fleet.ui.conversation.LoadState
import org.halo.fleet.ui.theme.FleetTheme
import org.halo.fleet.ui.trace.TraceList
import org.halo.fleet.ui.trace.TraceState
import org.halo.fleet.ui.trace.WithTraceDetails
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/**
 * A Trace row's details: in a sheet over Trace on phones, and in a pane
 * beside it on tablets, with the agent list still showing.
 */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TraceDetailsScreenshotTest(private val appearance: Appearance) {

    @get:Rule
    val compose = createEmptyComposeRule()

    @Before
    fun configure() {
        RuntimeEnvironment.setQualifiers(appearance.qualifiers)
        if (appearance.night) RuntimeEnvironment.setQualifiers("+night")
        RuntimeEnvironment.setFontScale(appearance.fontScale)
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
    }

    /** A call's arguments and text output, in a sheet that starts partway up. */
    @Test
    fun sheet() = capture("trace_details_sheet", Appearance.PhoneLight, Appearance.PhoneDark) { Agent(SampleTrace.details()) }

    /** The call that created an agent, counted, with **Subagents** to see it. */
    @Test
    fun subagents() = capture(
        "trace_details_subagents",
        Appearance.PhoneLight,
        Appearance.PhoneDark,
        Appearance.TabletLight,
        Appearance.TabletDark,
        Appearance.PhoneLargeFont,
    ) { Agent(SampleTrace.subagents()) }

    /** A message from a background task, marked as such, which leads to the call that sent it. */
    @Test
    fun task() = capture(
        "trace_details_task",
        Appearance.PhoneLight,
        Appearance.PhoneDark,
        Appearance.PhoneLargeFont,
        Appearance.TabletLight,
    ) { Agent(SampleTrace.task()) }

    /** The list, Trace and a toolkit call's details side by side. */
    @Test
    fun pane() = capture("trace_details_pane", Appearance.TabletLight, Appearance.TabletDark) { Agent(SampleTrace.issue()) }

    @Composable
    private fun Agent(trace: TraceState) {
        val agents = SampleAgents.all + SampleTrace.children
        val list = AgentListState(AgentList().apply { page(agents) }.snapshot, complete = true, status = SubscriptionStatus.Live)
        val backStack = remember { NavBackStack<Destination>(Destination.AgentList, Destination.Agent(SampleAgents.READY)) }
        val chat = remember { ChatState(load = LoadState.Ready) }
        AgentNavigation(
            backStack = backStack,
            list = list,
            roleTitles = SampleAgents.roleTitles,
            connection = ConnectionState(Connectivity.Stage.Live, null),
            section = Section.Ready,
            onChooseSection = {},
            onLoadSettled = {},
            onRetryConnection = {},
            onToggleList = {},
            agentScreen = { agent, chrome ->
                val beside = remember { BesideDetails {} }
                WithTraceDetails(
                    trace = trace,
                    images = SampleConversation.images,
                    onOpenSubagents = {},
                    onClose = {},
                    listMakesRoom = chrome.listMakesRoom,
                    onBeside = { chrome.onDetailsBeside(beside, it) },
                ) {
                    AgentScreenContent(chat, trace, agent.id, list.agents, SampleAgents.roleTitles, chrome, onShowTrace = {}, menu = statusMenu(list.agents[agent.id], null)) {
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
        )
    }

    /**
     * Captures every window, so that the sheet shows, after two seconds on
     * the test's own clock, as the composer's screenshots do.
     */
    private fun capture(screen: String, vararg only: Appearance, content: @Composable () -> Unit) {
        assumeTrue(appearance in only)
        val application = RuntimeEnvironment.getApplication()
        shadowOf(application.packageManager).addActivityIfNotPresent(ComponentName(application, ComponentActivity::class.java))
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    CompositionLocalProvider(LocalClock provides SampleAgents.clock) {
                        FleetTheme(appearance.colorScheme) { Surface(content = content) }
                    }
                }
            }
            compose.mainClock.advanceTimeBy(SETTLE_MILLIS)
            ShadowLooper.idleMainLooper()
            compose.mainClock.advanceTimeBy(SETTLE_MILLIS)
            captureScreenRoboImage("src/test/screenshots/${screen}_${appearance.fileSuffix}.png")
        }
    }

    private val Appearance.fileSuffix: String
        get() = name.replace(Regex("(?<=.)([A-Z])"), "_$1").lowercase()

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun appearances() = Appearance.entries.map { arrayOf(it) }
    }
}

private const val SETTLE_MILLIS = 2_000L
