package org.halo.fleet.shortcuts

import android.app.Application
import android.content.pm.ShortcutManager
import androidx.test.core.app.ApplicationProvider
import org.halo.fleet.sync.AgentListState
import org.halo.fleet.sync.Agents
import org.halo.fleet.sync.Inbox
import org.halo.fleet.sync.RootSummary
import org.halo.fleet.sync.StallReason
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

    private fun ready(id: String, title: String, pinned: Boolean = false) = ReadyAgent(id, title, pinned)

    private fun rankOf(id: String) = manager.dynamicShortcuts.single { it.id == "agent-$id" }.rank

    @Test
    fun onlyAgentsStillInReadyKeepTheirShortcuts() {
        shortcuts.show(listOf(ready("1", "Fix the build"), ready("2", "Write docs")))
        assertEquals(listOf("agent-1" to "Fix the build", "agent-2" to "Write docs"), published())

        shortcuts.show(listOf(ready("2", "Write docs")))
        assertEquals(listOf("agent-2" to "Write docs"), published())
    }

    @Test
    fun aFinishedAgentGoesJustAfterThePins() {
        shortcuts.show(listOf(ready("1", "Keep the docs", pinned = true), ready("2", "Watch CI", pinned = true), ready("3", "Write docs")))
        shortcuts.push("4", "Plan the release")
        assertEquals(2, rankOf("4"))

        // A pinned agent that finishes keeps its place.
        shortcuts.push("2", "Watch CI")
        assertEquals(1, rankOf("2"))
    }

    @Test
    fun aFinishedAgentDoesNotPushOutAPin() {
        val pins = (1..manager.maxShortcutCountPerActivity - 1).map { ready("$it", "Pinned $it", pinned = true) }
        shortcuts.show(pins)
        shortcuts.push("99", "Plan the release")
        assertEquals(pins.map { "agent-${it.id}" to it.title }, published())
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
    fun readyAgentsArePinsThenStalledAgentsThenTheRestNewestFirst() {
        fun agent(id: String, inbox: String, since: Long, pinned: Long? = null, title: String? = "Agent $id") =
            RootSummary(id = id, role = "coder", title = title, inbox = inbox, since = since, pinned = pinned, position = "$inbox:$since:$id")
        val agents = Agents(
            listOf(
                agent("1", Inbox.PENDING, since = 1),
                agent("2", Inbox.PENDING, since = 3, title = null),
                agent("3", Inbox.BUSY, since = 4, pinned = 10),
                agent("4", Inbox.SETTLED, since = 5, pinned = 1),
                agent("5", Inbox.PENDING, since = 2, pinned = 5),
                agent("6", Inbox.BUSY, since = 6),
                agent("7", Inbox.BUSY, since = 0).copy(stalled = StallReason(kind = "missing_tool")),
            ),
            deleted = emptySet(),
        )
        assertEquals(
            listOf(
                ready("5", "Agent 5", pinned = true),
                ready("3", "Agent 3", pinned = true),
                ready("7", "Agent 7"),
                ready("2", "Coder · 2"),
                ready("1", "Agent 1"),
            ),
            readyAgents(AgentListState(agents, complete = true), mapOf("coder" to "Coder")),
        )
    }
}
