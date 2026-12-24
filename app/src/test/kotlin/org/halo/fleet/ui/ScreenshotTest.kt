package org.halo.fleet.ui

import android.provider.Settings
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.navigation3.runtime.NavBackStack
import androidx.compose.ui.graphics.Color
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.RoborazziComposeCaptureOption
import com.github.takahirom.roborazzi.RoborazziComposeOptions
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import org.halo.fleet.api.SignInCheck
import org.halo.fleet.api.ConnectionState
import org.halo.fleet.api.Connectivity
import org.halo.fleet.api.SubscriptionStatus
import org.halo.fleet.sync.AgentList
import org.halo.fleet.sync.AgentListState
import org.halo.fleet.sync.AgentSummary
import org.halo.fleet.sync.Inbox
import org.halo.fleet.sync.RootSummary
import org.halo.fleet.sync.SettledPages
import org.halo.fleet.ui.actions.statusMenu
import org.halo.fleet.ui.agents.LocalClock
import org.halo.fleet.ui.agents.Section
import org.halo.fleet.ui.signin.SignInProblem
import org.halo.fleet.ui.signin.SignInScreen
import org.halo.fleet.ui.signin.SignInStatus
import org.halo.fleet.ui.theme.FleetTheme
import org.halo.fleet.ui.theme.fleetColorScheme
import org.halo.fleet.ui.conversation.ChatState
import org.halo.fleet.ui.conversation.ChatStatus
import org.halo.fleet.ui.conversation.ConversationBody
import org.halo.fleet.ui.conversation.LoadState
import org.halo.fleet.ui.conversation.OlderHistory
import org.halo.fleet.ui.trace.TraceList
import org.halo.fleet.ui.trace.TraceState
import org.halo.fleet.ui.newagent.SampleNewAgent
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

/**
 * Renders each screen in every appearance. Robolectric has no wallpaper, so
 * light and dark use Fleet's own neutral scheme, and a fixed green scheme
 * stands in for a wallpaper-derived one.
 */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenshotTest(private val appearance: Appearance) {

    enum class Appearance(
        val qualifiers: String,
        val night: Boolean = false,
        val fontScale: Float = 1f,
        val colorScheme: ColorScheme = fleetColorScheme(dark = false),
    ) {
        PhoneLight(RobolectricDeviceQualifiers.Pixel7),
        PhoneDark(RobolectricDeviceQualifiers.Pixel7, night = true, colorScheme = fleetColorScheme(dark = true)),
        PhoneWallpaper(RobolectricDeviceQualifiers.Pixel7, colorScheme = greenScheme),
        PhoneLargeFont(RobolectricDeviceQualifiers.Pixel7, fontScale = 2f),
        TabletLight(RobolectricDeviceQualifiers.MediumTablet),
        TabletDark(RobolectricDeviceQualifiers.MediumTablet, night = true, colorScheme = fleetColorScheme(dark = true)),
    }

    @Before
    fun configure() {
        RuntimeEnvironment.setQualifiers(appearance.qualifiers)
        if (appearance.night) RuntimeEnvironment.setQualifiers("+night")
        RuntimeEnvironment.setFontScale(appearance.fontScale)
        // Still frames: the system's remove-animations setting stops pulses and spinners.
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
    }

    @Test
    fun signInEmpty() = capture("sign_in_empty") {
        SignInScreen(TextFieldState(), TextFieldState(), SignInStatus.Editing, onSignIn = {})
    }

    @Test
    fun signInError() = capture("sign_in_error") {
        SignInScreen(
            TextFieldState("https://fleet.example.com/api"),
            TextFieldState("0123456789abcdef0123456789abcdef"),
            SignInStatus.Failed(SignInProblem.Refused("fleet.example.com", SignInCheck.TokenRejected)),
            onSignIn = {},
        )
    }

    @Test
    fun signInCleartextWarning() = capture("sign_in_http_warning") {
        SignInScreen(TextFieldState("http://192.168.1.20:1337"), TextFieldState(), SignInStatus.Editing, onSignIn = {})
    }

    @Test
    fun agentList() = captureAgents("agent_list")

    @Test
    fun agentListOnePinned() {
        val agents = SampleAgents.all.map { if (it is RootSummary && it.pinned == 2L) it.copy(pinned = null) else it }
        val pinned = agents.first { it is RootSummary && it.pinned != null }.id
        captureAgents("agent_list_one_pinned", agents = agents, open = Destination.Agent(pinned).takeIf { appearance.wide })
    }

    @Test
    fun agentListWorking() = captureAgents("agent_list_working", section = Section.Working)

    @Test
    fun agentListSnoozed() = captureAgents("agent_list_snoozed", section = Section.Snoozed)

    @Test
    fun agentListSettled() = captureAgents(
        "agent_list_settled",
        section = Section.Settled,
        settled = SettledPages(loaded = true, more = true),
    )

    @Test
    fun agentListNothingWaiting() = captureAgents(
        "agent_list_nothing_waiting",
        agents = SampleAgents.all.filter { it is RootSummary && it.inbox != Inbox.PENDING && it.pinned == null && it.stalled == null },
    )

    @Test
    fun agentListNoAgents() = captureAgents(
        "agent_list_no_agents",
        agents = emptyList(),
        settled = SettledPages(loaded = true),
    )

    @Test
    fun agentListSettledFailed() = captureAgents(
        "agent_list_settled_failed",
        agents = emptyList(),
        section = Section.Settled,
        settled = SettledPages(failed = true),
    )

    @Test
    fun agentListReconnecting() = captureAgents(
        "agent_list_reconnecting",
        connection = ConnectionState(Connectivity.Stage.Slow, Connectivity.Problem.Reconnecting),
        // Its loading indicator keeps moving, so the frame captured varies.
        tolerance = 0.001f,
    )

    @Test
    fun agentListLost() = captureAgents(
        "agent_list_lost",
        connection = ConnectionState(Connectivity.Stage.Lost, Connectivity.Problem.Lost),
    )

    @Test
    fun agentListOffline() = captureAgents(
        "agent_list_offline",
        connection = ConnectionState(Connectivity.Stage.Offline, Connectivity.Problem.Offline),
    )

    /** An agent opened from the list: over it on phones, beside it on tablets. */
    @Test
    fun agent() = captureAgents(
        "agent",
        open = Destination.Agent(SampleAgents.STALLED),
        connection = ConnectionState(Connectivity.Stage.Slow, Connectivity.Problem.Reconnecting),
    )

    /** A long reply, for the spacing of its Markdown and of the messages around it. */
    @Test
    fun agentReading() = captureAgents("agent_reading", open = Destination.Agent(SampleAgents.READY), chat = SampleConversation.reading())

    /** Two finished turns, the first with its earlier messages folded and the second with them open. */
    @Test
    fun agentFolded() = captureAgents("agent_folded", open = Destination.Agent(SampleAgents.READY), chat = SampleConversation.folded())

    /** The end of the same conversation, where only the latest reply shows its copy button. */
    @Test
    fun conversationEnd() = captureConversation("conversation_end", SampleConversation.reading().apply { restore = null })

    /** A tablet with the list hidden, which the toggle over the open agent's top bar shows again. */
    @Test
    fun agentListHidden() {
        assumeTrue(appearance == Appearance.TabletLight)
        captureAgents("agent_list_hidden", listHidden = true)
    }

    /** A subagent with the list hidden, whose way up to its parent sits after the toggle. */
    @Test
    fun agentListHiddenSubagent() {
        assumeTrue(appearance == Appearance.TabletLight)
        captureAgents(
            "agent_list_hidden_subagent",
            agents = SampleAgents.all + SampleTrace.children,
            open = Destination.Agent(SampleTrace.QUERIES),
            under = listOf(Destination.Agent(SampleAgents.READY)),
            listHidden = true,
        )
    }

    /** A background task's message, a quiet note rather than the user's own, in every appearance. */
    @Test
    fun conversationTask() = captureAgents("conversation_task", open = Destination.Agent(SampleAgents.READY), chat = SampleConversation.task())

    @Test
    fun conversationBlobs() = captureConversation("conversation_blobs", SampleConversation.blobReply())

    @Test
    fun conversationStreaming() = captureConversation("conversation_streaming", SampleConversation.streaming())

    @Test
    fun conversationRefused() = captureConversation("conversation_refused", SampleConversation.refused())

    @Test
    fun conversationWorking() = captureConversation("conversation_working", SampleConversation.working())

    @Test
    fun conversationCompacting() = captureConversation("conversation_compacting", SampleConversation.compacting())

    @Test
    fun conversationBackground() = captureConversation("conversation_background", SampleConversation.background())

    @Test
    fun conversationEmpty() = captureConversation(
        "conversation_empty",
        ChatState(load = LoadState.Ready, status = ChatStatus(empty = true)),
    )

    @Test
    fun conversationOlderFailed() = captureConversation(
        "conversation_older_failed",
        SampleConversation.background().apply { older = OlderHistory.Failed },
    )

    @Test
    fun conversationLoading() = captureConversation("conversation_loading", ChatState(load = LoadState.Loading(slow = true)))

    @Test
    fun conversationFailed() = captureConversation("conversation_failed", ChatState(load = LoadState.Failed(notFound = false)))

    @Test
    fun conversationDeleted() = captureConversation("conversation_deleted", ChatState(load = LoadState.Deleted))

    /** Trace with its controls, beside the list on tablets, where subagents never appear. */
    @Test
    fun trace() = captureAgents("trace", agents = SampleAgents.all + SampleTrace.children, open = Destination.Agent(SampleAgents.READY), trace = SampleTrace.top())

    @Test
    fun traceEnd() = captureTrace("trace_end", SampleTrace.end())

    @Test
    fun traceStreaming() = captureTrace("trace_streaming", SampleTrace.streaming())

    /** A subagent opened from its parent's Trace, with the way back up to it. */
    @Test
    fun traceSubagent() = captureTrace(
        "trace_subagent",
        SampleTrace.child(),
        under = listOf(Destination.Agent(SampleAgents.READY)),
        open = Destination.Agent(SampleTrace.QUERIES),
    )

    /** A subagent's conversation, with its role where the composer would be. */
    @Test
    fun conversationSubagent() {
        assumeTrue(appearance == Appearance.PhoneLight)
        captureAgents(
            "conversation_subagent",
            agents = SampleAgents.all + SampleTrace.children,
            open = Destination.Agent(SampleTrace.QUERIES),
            under = listOf(Destination.Agent(SampleAgents.READY)),
            chat = SampleConversation.markdown(),
        )
    }

    /** Other states of Trace, on a light phone only. */
    private fun captureTrace(
        screen: String,
        trace: TraceState,
        under: List<Destination> = emptyList(),
        open: Destination = Destination.Agent(SampleAgents.READY),
    ) {
        assumeTrue(appearance == Appearance.PhoneLight)
        captureAgents(screen, agents = SampleAgents.all + SampleTrace.children, open = open, under = under, trace = trace)
    }

    /** Other states of a conversation, on a light phone only. */
    private fun captureConversation(screen: String, chat: ChatState) {
        assumeTrue(appearance == Appearance.PhoneLight)
        captureAgents(screen, open = Destination.Agent(SampleAgents.READY), chat = chat)
    }

    private fun captureAgents(
        screen: String,
        agents: List<AgentSummary> = SampleAgents.all,
        section: Section = Section.Ready,
        settled: SettledPages = SettledPages(),
        connection: ConnectionState = ConnectionState(Connectivity.Stage.Live, null),
        open: Destination? = Destination.Agent(SampleAgents.READY).takeIf { appearance.wide && agents.any { it.id == SampleAgents.READY } },
        under: List<Destination> = emptyList(),
        trace: TraceState? = null,
        chat: ChatState = if (trace != null) ChatState(load = LoadState.Ready) else SampleConversation.markdown(),
        listHidden: Boolean = false,
        tolerance: Float = 0f,
    ) = capture(screen, tolerance) {
        val list = AgentList().apply { page(agents) }
        val state = AgentListState(list.snapshot, complete = true, settled = settled, status = SubscriptionStatus.Offline)
        val backStack = remember { NavBackStack<Destination>(Destination.AgentList).apply { addAll(under); open?.let(::add) } }
        AgentNavigation(
            backStack = backStack,
            list = state,
            roleTitles = SampleAgents.roleTitles,
            connection = connection,
            section = section,
            onChooseSection = {},
            onLoadSettled = {},
            onRetryConnection = {},
            newAgent = { SampleNewAgent() },
            // As in the app, the list hides only where it shows beside the open screen.
            listHidden = listHidden,
            onToggleList = if (appearance.wide) ({}) else null,
            agentScreen = { agent, chrome ->
                AgentScreenContent(
                    chat,
                    trace ?: remember { TraceState() },
                    agent.id,
                    state.agents,
                    SampleAgents.roleTitles,
                    chrome,
                    onShowTrace = {},
                    menu = statusMenu(state.agents[agent.id], null),
                ) {
                    // The composer is left out, but a subagent shows its role in its place.
                    val subagentRole = state.agents[agent.id]?.takeIf { it.parent != null }?.role
                    WithComposer(
                        showComposer = subagentRole != null,
                        composer = { subagentRole?.let { SubagentRole(SampleAgents.roleTitles.getValue(it)) {} } },
                    ) {
                        ConversationBody(
                            chat = chat,
                            images = SampleConversation.images,
                            connectionDown = chrome.connectionDown,
                            onRetry = {},
                            onLoadOlder = {},
                            onLeave = {},
                            trace = trace?.let { shown ->
                                {
                                    TraceList(
                                        trace = shown,
                                        older = chat.older,
                                        latestRequests = { 0 },
                                        onSelectRow = {},
                                        onShowCall = {},
                                        onRevealed = {},
                                        onLoadOlder = {},
                                        onLeave = {},
                                    )
                                }
                            },
                        )
                    }
                }
            },
        )
    }

    /** Captures [content]; [tolerance] is the share of pixels that may differ, for indicators that never rest. */
    private fun capture(screen: String, tolerance: Float = 0f, content: @Composable () -> Unit) {
        captureRoboImage(
            "src/test/screenshots/${screen}_${appearance.fileSuffix}.png",
            roborazziOptions = RoborazziOptions(compareOptions = RoborazziOptions.CompareOptions(changeThreshold = tolerance)),
            roborazziComposeOptions = RoborazziComposeOptions { addOption(Settle) },
        ) {
            CompositionLocalProvider(LocalClock provides SampleAgents.clock) {
                FleetTheme(appearance.colorScheme, content)
            }
        }
    }

    private val Appearance.wide: Boolean
        get() = qualifiers == RobolectricDeviceQualifiers.MediumTablet

    private val Appearance.fileSuffix: String
        get() = name.replace(Regex("(?<=.)([A-Z])"), "_$1").lowercase()

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun appearances() = Appearance.entries.map { arrayOf(it) }
    }
}

/** Lets effects that wait for a frame run before the capture, such as images loading. */
@OptIn(ExperimentalRoborazziApi::class)
private object Settle : RoborazziComposeCaptureOption {
    override fun beforeCapture() = ShadowLooper.idleMainLooper(500, TimeUnit.MILLISECONDS)

    override fun afterCapture() = Unit
}

private val greenScheme = lightColorScheme(
    primary = Color(0xFF4C662B),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFCDEDA3),
    onPrimaryContainer = Color(0xFF354E16),
    secondary = Color(0xFF586249),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDCE7C8),
    onSecondaryContainer = Color(0xFF404A33),
    tertiary = Color(0xFF386663),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFBCECE7),
    onTertiaryContainer = Color(0xFF1F4E4B),
    background = Color(0xFFF9FAEF),
    onBackground = Color(0xFF1A1C16),
    surface = Color(0xFFF9FAEF),
    onSurface = Color(0xFF1A1C16),
    surfaceVariant = Color(0xFFE1E4D5),
    onSurfaceVariant = Color(0xFF44483D),
    outline = Color(0xFF75796C),
    outlineVariant = Color(0xFFC5C8BA),
    inverseSurface = Color(0xFF2F312A),
    inverseOnSurface = Color(0xFFF1F2E6),
    inversePrimary = Color(0xFFB1D18A),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF3F4E9),
    surfaceContainer = Color(0xFFEEEFE3),
    surfaceContainerHigh = Color(0xFFE8E9DE),
    surfaceContainerHighest = Color(0xFFE2E3D8),
    surfaceDim = Color(0xFFDADBD0),
    surfaceBright = Color(0xFFF9FAEF),
)
