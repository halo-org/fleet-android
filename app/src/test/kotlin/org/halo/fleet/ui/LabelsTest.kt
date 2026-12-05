package org.halo.fleet.ui

import android.text.format.DateUtils
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import org.halo.fleet.sync.Agents
import org.halo.fleet.sync.Inbox
import org.halo.fleet.ui.actions.StatusLine
import org.halo.fleet.ui.actions.StatusMenu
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

    @Test
    fun `the state under an agent's title says until when it sleeps and that it is pinned`() {
        val until = SampleAgents.clock.millis() + 24 * 60 * 60_000L
        val menu = StatusMenu(
            inbox = Inbox.SNOOZED, until = until, pinned = true, rename = true, pin = true,
            restore = true, settle = true, snooze = true, stopBackground = false, delete = true,
        )
        show { StatusLine(menu) }

        compose.onNode(hasContentDescription("Snoozed until ", substring = true) and hasContentDescription(", pinned", substring = true))
            .assertExists()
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
