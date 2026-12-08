package org.halo.fleet.ui.actions

import android.content.ComponentName
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTouchInput
import androidx.navigation3.runtime.NavBackStack
import androidx.test.core.app.ActivityScenario
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.api.ConnectionState
import org.halo.fleet.api.Connectivity
import org.halo.fleet.api.SubscriptionStatus
import org.halo.fleet.sync.AgentDetails
import org.halo.fleet.sync.AgentList
import org.halo.fleet.sync.AgentListState
import org.halo.fleet.sync.StallNotice
import org.halo.fleet.sync.RootSummary
import org.halo.fleet.sync.StallReason
import org.halo.fleet.sync.StallStatus
import org.halo.fleet.ui.AgentNavigation
import org.halo.fleet.ui.AgentScreenContent
import org.halo.fleet.ui.Destination
import org.halo.fleet.ui.SampleAgents
import org.halo.fleet.ui.SampleConversation
import org.halo.fleet.ui.ScreenshotTest.Appearance
import org.halo.fleet.ui.WithComposer
import org.halo.fleet.ui.agents.LocalClock
import org.halo.fleet.ui.agents.Section
import org.halo.fleet.ui.composer.ComposerAction
import org.halo.fleet.ui.composer.ComposerBar
import org.halo.fleet.ui.composer.Draft
import org.halo.fleet.ui.composer.ShortMessages
import org.halo.fleet.ui.conversation.ChatItem
import org.halo.fleet.ui.conversation.ChatState
import org.halo.fleet.ui.conversation.ConversationBody
import org.halo.fleet.ui.conversation.LoadState
import org.halo.fleet.ui.conversation.StallNoticeBar
import org.halo.fleet.ui.conversation.parseMarkdown
import org.halo.fleet.ui.theme.FleetTheme
import org.halo.fleet.ui.trace.TraceState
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
 * The stall notice in every appearance, the status menu on light and dark
 * phones and a light tablet, and its dialogs on a light phone.
 */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ActionsScreenshotTest(private val appearance: Appearance) {

    @get:Rule
    val compose = createEmptyComposeRule()

    @Before
    fun configure() {
        RuntimeEnvironment.setQualifiers(appearance.qualifiers)
        if (appearance.night) RuntimeEnvironment.setQualifiers("+night")
        RuntimeEnvironment.setFontScale(appearance.fontScale)
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
    }

    private val list = AgentListState(AgentList().apply { page(SampleAgents.all) }.snapshot, complete = true, status = SubscriptionStatus.Live)

    @Test
    fun stalled() = capture("stall_notice") {
        AgentWithNotice(StallStatus(StallNotice(own = true, below = 0, reason = TOOL_NOT_FOUND, until = null), retrying = false))
    }

    @Test
    fun waiting() = capture("stall_notice_waiting") {
        val until = SampleAgents.clock.millis() + 2 * HOUR + 5 * MINUTE
        AgentWithNotice(StallStatus(StallNotice(own = true, below = 0, reason = MODEL_ERROR, until = until), retrying = false))
    }

    @Test
    fun subagent() = capture("stall_notice_subagent") {
        val reason = StallReason("role_not_found", role = "researcher-v2")
        AgentWithNotice(StallStatus(StallNotice(own = false, below = 1, reason = reason, until = null), retrying = false))
    }

    @Test
    fun subagents() = capture("stall_notice_subagents") {
        val reason = StallReason("model_not_found", role = "researcher", model = "anthropic:opus-9")
        AgentWithNotice(StallStatus(StallNotice(own = false, below = 3, reason = reason, until = null), retrying = false))
    }

    @Test
    fun retrying() = capture("stall_notice_retrying", only = Appearance.PhoneLight) {
        AgentWithNotice(StallStatus(StallNotice(own = true, below = 0, reason = TOOL_NOT_FOUND, until = null), retrying = true))
    }

    @Test
    fun menuIdle() = captureMenu("status_menu_idle", SampleAgents.READY)

    @Test
    fun menuWorking() = captureMenu("status_menu_working", WORKING, background = true)

    @Test
    fun menuSettled() = captureMenu("status_menu_settled", SETTLED)

    /** An agent with subagents, whose menu offers them beside Show trace. */
    @Test
    fun menuSubagents() = captureMenu("status_menu_subagents", SampleAgents.READY, subagents = true)

    @Test
    fun menuSnoozed() = captureMenu("status_menu_snoozed", SNOOZED)

    /** A long-press on a reply opens **Copy** and **Select text** at the finger. */
    @Test
    fun replyMenu() {
        assumeTrue(appearance == Appearance.PhoneLight || appearance == Appearance.PhoneDark)
        captureScreen("reply_menu", before = {
            compose.onNodeWithText("Shall I draft a summary?", substring = true).performTouchInput { longClick(center) }
        }) { Agent(SampleAgents.READY) }
    }

    /** **Unpin** for a pinned agent, in each color scheme and with large text. */
    @Test
    fun menuPinned() = captureMenu("status_menu_pinned", PINNED, only = PINNED_APPEARANCES)

    /** The menu partway through turning to the snooze choices, its groups whole. */
    @Test
    fun menuSnoozeTurning() = captureMenu("status_menu_snooze_turning", SampleAgents.READY, snooze = true, only = setOf(Appearance.PhoneLight), turning = true)

    /** **Snooze** turns the menu to its choices in place. */
    @Test
    fun menuSnoozeChoices() = captureMenu("status_menu_snooze", SampleAgents.READY, snooze = true)

    @Test
    fun rename() = capture("rename", only = Appearance.PhoneLight) {
        val actions = rememberActions { openRename(summary(SampleAgents.READY)) }
        Agent(SampleAgents.READY, actions)
    }

    @Test
    fun renameConflict() = capture("rename_conflict", only = Appearance.PhoneLight) {
        val actions = rememberActions {
            openRename(summary(SampleAgents.READY))
            rename!!.apply {
                field.setTextAndPlaceCursorAtEnd("Customer feedback themes")
                conflict = true
                message = "Could not load the current title. Your draft is kept. Load it before saving again."
            }
        }
        Agent(SampleAgents.READY, actions)
    }

    @Test
    fun renameUnconfirmed() = capture("rename_review", only = Appearance.PhoneLight) {
        val actions = rememberActions {
            openRename(summary(SampleAgents.READY))
            rename!!.apply {
                field.setTextAndPlaceCursorAtEnd("Customer feedback themes")
                message = "The title changed elsewhere to “Feedback digest”. Your draft is kept. Review it, then save again."
            }
        }
        Agent(SampleAgents.READY, actions)
    }

    @Test
    fun delete() = capture("delete", only = Appearance.PhoneLight) {
        val actions = rememberActions { confirmDelete(WORKING) }
        Agent(WORKING, actions, working = true)
    }

    @Test
    fun snooze() = capture("snooze", only = Appearance.PhoneLight) {
        val actions = rememberActions { openSnooze(SampleAgents.READY) }
        Agent(SampleAgents.READY, actions)
    }

    /** Actions with a dialog already open by [open]. */
    @Composable
    private fun rememberActions(open: AgentActions.() -> Unit): AgentActions {
        val scope = rememberCoroutineScope()
        return remember {
            AgentActions(
                scope,
                write = { ApiResponse(null, null) },
                read = { ApiResponse(null, null) },
                removeTree = {},
                summaries = { null },
                messages = ShortMessages(),
            ).apply(open)
        }
    }

    private fun summary(id: String) = checkNotNull(list.agents[id])

    private fun details(id: String) = (summary(id) as RootSummary).let { AgentDetails(id = it.id, role = it.role, title = it.title, pinned = it.pinned, metadataVersion = it.metadataVersion) }

    /** The agent [id] with its menu open from the top app bar, turned to the snooze choices when [snooze]. */
    private fun captureMenu(
        screen: String,
        id: String,
        background: Boolean = false,
        snooze: Boolean = false,
        only: Set<Appearance> = MENU_APPEARANCES,
        turning: Boolean = false,
        subagents: Boolean = false,
    ) {
        assumeTrue(appearance in only)
        val open = {
            compose.onNodeWithContentDescription("Agent actions").performClick()
            if (snooze) {
                ShadowLooper.idleMainLooper()
                compose.mainClock.advanceTimeBy(SETTLE_MILLIS)
                compose.onNodeWithText("Snooze").performClick()
            }
        }
        captureScreen(screen, before = open, turning = turning) { Agent(id, background = background, subagents = subagents) }
    }

    @Composable
    private fun AgentWithNotice(stall: StallStatus) = Agent(SampleAgents.READY, notice = stall)

    /** The agent [id] open beside or over the list, with its menu and an optional [notice]. */
    @Composable
    private fun Agent(
        id: String,
        actions: AgentActions? = null,
        working: Boolean = false,
        background: Boolean = false,
        notice: StallStatus? = null,
        subagents: Boolean = false,
    ) {
        val backStack = remember { NavBackStack<Destination>(Destination.AgentList, Destination.Agent(id)) }
        val chat = remember { quiet().apply { hasSubagents = subagents } }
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
                AgentScreenContent(
                    chat,
                    remember { TraceState() },
                    agent.id,
                    list.agents,
                    SampleAgents.roleTitles,
                    chrome,
                    onShowTrace = {},
                    menu = statusMenu(list.agents[agent.id], details(agent.id), background = background),
                ) {
                    if (actions != null) {
                        ActionDialogs(actions, list.agents, SampleAgents.roleTitles, agent.id, working, onSnooze = {})
                    }
                    WithComposer(
                        showComposer = true,
                        notice = notice?.let { { StallNoticeBar(it, onRetry = {}) } },
                        composer = {
                            ComposerBar(
                                draft = remember { Draft(agent.id, TextFieldState(), mutableStateListOf()) },
                                placeholder = "Send a message…",
                                action = ComposerAction.Send(enabled = false, chooseDelivery = false),
                                enabled = true,
                                sending = false,
                                role = "Assistant",
                                queued = emptyList(),
                                messages = remember { ShortMessages() },
                                images = SampleConversation.images,
                                onSend = { _, _ -> },
                                onInterrupt = {},
                                onAttach = {},
                                onRetry = {},
                                onRemove = {},
                            )
                        },
                    ) {
                        ConversationBody(chat, SampleConversation.images, connectionDown = false, onRetry = {}, onLoadOlder = {}, onLeave = {})
                    }
                }
            },
        )
    }

    private fun quiet() = ChatState(
        load = LoadState.Ready,
        history = listOf(
            ChatItem.UserMessage("event:1", "Group the feedback from the last three sprint reviews by theme.", emptyList()),
            ChatItem.AgentReply(
                "event:2",
                parseMarkdown("Three themes stand out: **onboarding**, **search speed** and **export formats**.\n\nShall I draft a summary?"),
                copyText = "",
            ),
        ),
    )

    private fun capture(screen: String, only: Appearance? = null, content: @Composable () -> Unit) {
        assumeTrue(only == null || appearance == only)
        captureScreen(screen, content = content)
    }

    /**
     * Captures every window, so that sheets, menus and dialogs show, after
     * two seconds on the test's own clock, running [before] once content is
     * set.
     */
    private fun captureScreen(screen: String, before: () -> Unit = {}, turning: Boolean = false, content: @Composable () -> Unit) {
        val application = RuntimeEnvironment.getApplication()
        shadowOf(application.packageManager).addActivityIfNotPresent(ComponentName(application, ComponentActivity::class.java))
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { it.setContent { Themed(content) } }
            compose.mainClock.advanceTimeBy(SETTLE_MILLIS)
            before()
            ShadowLooper.idleMainLooper()
            if (turning) {
                // Partway through the page turn, where clipping would cut into the groups.
                compose.mainClock.advanceTimeBy(TURNING_MILLIS)
            } else {
                compose.mainClock.advanceTimeBy(SETTLE_MILLIS)
                ShadowLooper.idleMainLooper()
                compose.mainClock.advanceTimeBy(SETTLE_MILLIS)
            }
            captureScreenRoboImage("src/test/screenshots/${screen}_${appearance.fileSuffix}.png")
        }
    }

    @Composable
    private fun Themed(content: @Composable () -> Unit) {
        CompositionLocalProvider(LocalClock provides SampleAgents.clock) {
            val scheme = appearance.colorScheme
            val surface = @Composable { Surface(content = content) }
            FleetTheme(scheme, surface)
        }
    }

    private val Appearance.fileSuffix: String
        get() = name.replace(Regex("(?<=.)([A-Z])"), "_$1").lowercase()

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun appearances() = Appearance.entries.map { arrayOf(it) }

        private const val MINUTE = 60_000L
        private const val HOUR = 60 * MINUTE
        private const val SETTLE_MILLIS = 2_000L
        private const val TURNING_MILLIS = 180L
        private val MENU_APPEARANCES = setOf(Appearance.PhoneLight, Appearance.PhoneDark, Appearance.TabletLight)
        private val PINNED_APPEARANCES = setOf(Appearance.PhoneLight, Appearance.PhoneDark, Appearance.PhoneWallpaper, Appearance.PhoneLargeFont)
        private const val PINNED = "100000000000000000000000000000000012"
        private const val WORKING = "100000000000000000000000000000000021"
        private const val SETTLED = "100000000000000000000000000000000041"
        private const val SNOOZED = "100000000000000000000000000000000031"
        private val TOOL_NOT_FOUND = StallReason("tool_not_found", role = "assistant", alias = "migrate", tool = "billing:migrate")
        private val MODEL_ERROR = StallReason("model_error", model = "openai:gpt")
    }
}
