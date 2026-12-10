package org.halo.fleet.shortcuts

import android.app.Application
import android.content.pm.ShortcutManager
import androidx.test.core.app.ApplicationProvider
import org.halo.fleet.sync.AgentListState
import org.halo.fleet.sync.Agents
import org.halo.fleet.sync.Inbox
import org.halo.fleet.sync.RootSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AgentShortcutsTest {

    private val application = ApplicationProvider.getApplicationContext<Application>()
    private val manager = application.getSystemService(ShortcutManager::class.java)
    private val shortcuts = AgentShortcuts(application)

    private fun published() = manager.dynamicShortcuts.sortedBy { it.rank }.map { it.id to it.shortLabel.toString() }

    @Test
    fun onlyAgentsStillWaitingKeepTheirShortcuts() {
        shortcuts.show(listOf("1" to "Fix the build", "2" to "Write docs"))
        shortcuts.push("3", "Plan the release")
        assertEquals(listOf("agent-3" to "Plan the release", "agent-1" to "Fix the build", "agent-2" to "Write docs"), published())

        shortcuts.show(listOf("3" to "Plan the release"))
        assertEquals(listOf("agent-3" to "Plan the release"), published())
    }

    // Robolectric leaves out removing long-lived shortcuts and disabling them, which TESTING.md checks on a device.

    @Test
    fun aShareNamesTheAgentOnlyThroughItsShortcut() {
        assertEquals("123", AgentShortcuts.agentOf("agent-123"))
        assertNull(AgentShortcuts.agentOf("new_agent"))
        assertNull(AgentShortcuts.agentOf("agent-12x"))
        assertNull(AgentShortcuts.agentOf(null))
    }

    @Test
    fun waitingAgentsAreThePendingRootsNewestFirst() {
        val agents = Agents(
            listOf(
                RootSummary(id = "1", role = "coder", title = "Old", since = 1),
                RootSummary(id = "2", role = "coder", title = null, since = 3),
                RootSummary(id = "3", role = "coder", title = "Busy", inbox = Inbox.BUSY, since = 4),
                RootSummary(id = "4", role = "coder", title = "Settled", inbox = Inbox.SETTLED, since = 5),
            ),
            deleted = emptySet(),
        )
        assertEquals(
            listOf("2" to "Coder · 2", "1" to "Old"),
            waitingAgents(AgentListState(agents, complete = true), mapOf("coder" to "Coder")),
        )
    }
}
