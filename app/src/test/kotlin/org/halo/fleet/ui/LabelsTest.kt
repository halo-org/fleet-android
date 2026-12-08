package org.halo.fleet.ui

import android.text.format.DateUtils
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import org.halo.fleet.sync.AgentSummary
import org.halo.fleet.sync.Agents
import org.halo.fleet.sync.Inbox
import org.halo.fleet.ui.actions.statusMenu
import org.halo.fleet.ui.agents.AgentRow
import org.halo.fleet.ui.agents.AgentRowModel
import org.halo.fleet.ui.agents.LocalClock
import org.halo.fleet.ui.conversation.ChatState
import org.halo.fleet.ui.theme.FleetTheme
import org.halo.fleet.ui.trace.TraceState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.halo.fleet.sync.RootSummary

/** What screen readers hear for times, states and titles that show in short. */
@RunWith(RobolectricTestRunner::class)
class LabelsTest {

    @get:Rule
    val compose = createComposeRule()

    private fun show(content: @Composable () -> Unit) {
        compose.setContent {
            CompositionLocalProvider(LocalClock provides SampleAgents.clock) { FleetTheme(lightColorScheme(), content) }
        }
    }

    @Test
    fun `a row's time gives its full local date and time`() {
        val time = SampleAgents.clock.millis() - 3 * 60 * 60_000L
        show { AgentRow(AgentRowModel("1", "Draft the notes", "Writer", Inbox.PENDING, time), selected = false, onClick = {}) }

        val full = DateUtils.formatDateTime(
            RuntimeEnvironment.getApplication(),
            time,
            DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR or DateUtils.FORMAT_SHOW_TIME,
        )
        compose.onNode(hasContentDescription(full, substring = true)).assertExists()
    }

    private fun showAgent(inbox: String, until: Long? = null) = show {
        val summary = RootSummary(id = "7", role = "assistant", title = "Draft the notes", inbox = inbox, until = until, pinned = 1, metadataVersion = "5")
        AgentScreenContent(
            chat = ChatState(),
            trace = TraceState(),
            agentId = "7",
            agents = Agents(listOf(summary), emptySet()),
            roleTitles = emptyMap(),
            chrome = DetailChrome(listShowing = true, stalled = 0, connection = null, live = true, connectionDown = false, onBack = {}, onRetryConnection = {}),
            onShowTrace = {},
            menu = statusMenu(summary, null),
        ) {}
    }

    @Test
    fun `a snoozed agent's title stands alone, its state heard with it, and no pin`() {
        showAgent(Inbox.SNOOZED, until = SampleAgents.clock.millis() + 24 * 60 * 60_000L)

        compose.onNodeWithText("Snoozed until ", substring = true).assertDoesNotExist()
        compose.onNode(hasText("Draft the notes") and SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Snoozed")).assertExists()
        compose.onNode(hasText("pinned", substring = true, ignoreCase = true)).assertDoesNotExist()
    }

    @Test
    fun `a working agent's state is heard with its title rather than shown`() {
        showAgent(Inbox.BUSY)

        compose.onNodeWithText("Working").assertDoesNotExist()
        compose.onNodeWithText("Draft the notes").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Working"))
    }

    @Test
    fun `an agent whose metadata is not known yet is titled by the end of its ID`() {
        show {
            AgentScreenContent(
                chat = ChatState(),
                trace = TraceState(),
                agentId = "100000000000000000000000000000123456",
                agents = Agents(emptyList(), emptySet()),
                roleTitles = emptyMap(),
                chrome = DetailChrome(listShowing = false, stalled = 0, connection = null, live = true, connectionDown = false, onBack = {}, onRetryConnection = {}),
                onShowTrace = {},
            ) {}
        }

        compose.onNodeWithText("Agent · 123456").assertExists()
        compose.onNodeWithContentDescription("Back to agents").assertExists()
    }
}
