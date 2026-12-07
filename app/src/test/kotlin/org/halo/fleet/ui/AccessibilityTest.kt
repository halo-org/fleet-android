package org.halo.fleet.ui

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.navigation3.runtime.NavBackStack
import org.halo.fleet.ui.actions.statusMenu
import org.halo.fleet.api.ConnectionState
import org.halo.fleet.api.Connectivity
import org.halo.fleet.api.SubscriptionStatus
import org.halo.fleet.notifications.NotificationState
import org.halo.fleet.notifications.NotificationStatus
import org.halo.fleet.sync.AgentList
import org.halo.fleet.sync.AgentListState
import org.halo.fleet.ui.agents.LocalClock
import org.halo.fleet.ui.agents.Section
import org.halo.fleet.ui.conversation.ChatState
import org.halo.fleet.ui.conversation.ConversationBody
import org.halo.fleet.ui.conversation.LoadState
import org.halo.fleet.ui.settings.SettingsActions
import org.halo.fleet.ui.settings.SettingsScreen
import org.halo.fleet.ui.signin.SignInScreen
import org.halo.fleet.ui.signin.SignInStatus
import org.halo.fleet.ui.theme.FleetTheme
import org.halo.fleet.ui.trace.TraceList
import org.halo.fleet.ui.trace.TraceState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What screen readers learn from the main screens, on a tablet so that the list and an agent show together. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1280dp-h800dp-xhdpi")
class AccessibilityTest {

    @get:Rule
    val compose = createComposeRule()

    private fun show(content: @Composable () -> Unit) {
        compose.setContent {
            CompositionLocalProvider(LocalClock provides SampleAgents.clock) {
                FleetTheme(lightColorScheme(), content)
            }
        }
        compose.waitForIdle()
    }

    /** Every control says what it is: its text, or a description for one with an icon alone. */
    private fun assertControlsLabelled() {
        val unlabelled = compose.onAllNodes(hasClickAction()).fetchSemanticsNodes().filter { node ->
            val config = node.config
            config.getOrNull(SemanticsProperties.ContentDescription).isNullOrEmpty() &&
                config.getOrNull(SemanticsProperties.Text).isNullOrEmpty() &&
                config.getOrNull(SemanticsProperties.EditableText) == null
        }
        assertEquals(emptyList<String>(), unlabelled.map { "${it.boundsInRoot} ${it.config}" })
    }

    private fun headings() = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).fetchSemanticsNodes()
        .map { node ->
            node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
                ?: node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString()
        }

    private fun paneTitles() = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.PaneTitle)).fetchSemanticsNodes()
        .map { it.config[SemanticsProperties.PaneTitle] }

    @Composable
    private fun Agents(chat: ChatState, trace: TraceState? = null, connection: ConnectionState = ConnectionState(Connectivity.Stage.Live, null)) {
        val list = AgentListState(AgentList().apply { page(SampleAgents.all) }.snapshot, complete = true, status = SubscriptionStatus.Offline)
        val backStack = remember { NavBackStack<Destination>(Destination.AgentList, Destination.Agent(SampleAgents.READY)) }
        AgentNavigation(
            backStack = backStack,
            list = list,
            roleTitles = SampleAgents.roleTitles,
            connection = connection,
            section = Section.Ready,
            onChooseSection = {},
            onLoadSettled = {},
            onRetryConnection = {},
            agentScreen = { agent, chrome ->
                AgentScreenContent(chat, trace ?: remember { TraceState() }, agent.id, list.agents, SampleAgents.roleTitles, chrome, onShowTrace = {}, menu = statusMenu(list.agents[agent.id], null)) {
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
                                    roleTitles = SampleAgents.roleTitles,
                                    onSelectRow = {},
                                    onOpenAgent = {},
                                    onShowCall = {},
                                    onRevealed = {},
                                    onRetryChildren = {},
                                    onLoadOlder = {},
                                    onLeave = {},
                                )
                            }
                        },
                    )
                }
            },
        )
    }

    @Test
    fun `the list and a conversation label their controls, messages and pages`() {
        show { Agents(SampleConversation.streaming(), connection = ConnectionState(Connectivity.Stage.Lost, Connectivity.Problem.Lost)) }

        assertControlsLabelled()
        assertTrue(compose.onAllNodesWithContentDescription("Your message").fetchSemanticsNodes().isNotEmpty())
        assertEquals(1, compose.onAllNodesWithContentDescription("Agent response in progress").fetchSemanticsNodes().size)
        // Beside the open agent the navigation bar names the list's section, so only its pane title says “Agents”.
        assertEquals(listOf("Summarize customer feedback from the last three sprint reviews"), headings())
        assertTrue(paneTitles().containsAll(listOf("Agents", "Summarize customer feedback from the last three sprint reviews")))
    }

    @Test
    fun `a finished response says so`() {
        show { Agents(SampleConversation.markdown()) }

        assertEquals(0, compose.onAllNodesWithContentDescription("Agent response in progress").fetchSemanticsNodes().size)
        assertTrue(compose.onAllNodesWithContentDescription("Agent response").fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun `Trace labels its rows and controls`() {
        show { Agents(ChatState(load = LoadState.Ready), SampleTrace.details()) }

        assertControlsLabelled()
    }

    @Test
    fun `Trace and the list's sections say which is on, and rows say they open details and which is selected`() {
        show { Agents(ChatState(load = LoadState.Ready), SampleTrace.details()) }

        compose.onNodeWithText("Trace").assertExists()
        // The list's navigation bar says which section shows, and gives the counts.
        val tab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
        compose.onNode(hasText("Ready") and tab).assertIsSelected()
        compose.onNode(hasText("Working") and hasText("2") and tab).assertIsNotSelected()
        compose.onNode(hasText("Settled") and tab).assertIsNotSelected()
        val selected = SemanticsMatcher.expectValue(SemanticsProperties.Selected, true)
        val opensDetails = SemanticsMatcher("opens details") { it.config.getOrNull(SemanticsActions.OnClick)?.label == "Show details" }
        compose.onNode(selected and opensDetails and hasContentDescription("Tool call · bash", substring = true)).assertExists()
        assertTrue(compose.onAllNodes(opensDetails and SemanticsMatcher.expectValue(SemanticsProperties.Selected, false)).fetchSemanticsNodes().size > 3)
    }

    @Test
    fun `Settings labels its controls and names its page`() {
        show {
            SettingsScreen(
                server = "https://fleet.example.com/api",
                unreachable = true,
                notifications = NotificationState(NotificationStatus.On),
                signingOut = false,
                actions = SettingsActions({}, {}, {}, {}, {}, {}, {}),
            )
        }

        assertControlsLabelled()
        assertEquals(listOf("Settings"), paneTitles())
        assertEquals("Settings", headings().first())
    }

    @Test
    fun `sign-in labels its controls`() {
        show { SignInScreen(TextFieldState(), TextFieldState(), SignInStatus.Editing, onSignIn = {}) }

        assertControlsLabelled()
        assertEquals(listOf("Sign in to Fleet"), headings())
    }
}
