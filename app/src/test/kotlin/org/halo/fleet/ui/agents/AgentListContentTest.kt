package org.halo.fleet.ui.agents

import org.halo.fleet.sync.AgentList
import org.halo.fleet.sync.AgentListState
import org.halo.fleet.sync.AgentParent
import org.halo.fleet.sync.AgentSummary
import org.halo.fleet.sync.AgentsUpdate
import org.halo.fleet.sync.Inbox
import org.halo.fleet.sync.SettledPages
import org.halo.fleet.sync.StallReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.halo.fleet.sync.RootSummary
import org.halo.fleet.sync.under

/** What the list shows for each section, as Fleet Web's sidebar chooses it. */
class AgentListContentTest {

    private val titles = mapOf("test" to "Tester")

    private fun agent(id: String, inbox: String, changes: RootSummary.() -> AgentSummary = { this }) =
        RootSummary(id = id, version = "10", inbox = inbox, role = "test", since = id.toLong(), position = "$inbox:$id:$id").changes()

    private fun state(
        vararg agents: AgentSummary,
        complete: Boolean = true,
        settled: SettledPages = SettledPages(),
    ): AgentListState {
        val list = AgentList()
        list.page(agents.toList())
        return AgentListState(list.snapshot, complete, settled)
    }

    private fun AgentListState.show(section: Section) = agentListContent(this, section, titles)

    @Test
    fun `pins lead the ready agents, and only while Ready shows`() {
        val state = state(
            agent("1", Inbox.PENDING),
            agent("2", Inbox.BUSY) { copy(pinned = 5) },
            agent("3", Inbox.PENDING) { copy(pinned = 9) },
            agent("4", Inbox.BUSY),
        )

        val ready = state.show(Section.Ready)
        assertEquals(listOf("2", "3"), ready.pinned.map { it.id })
        assertEquals(listOf("1"), ready.agents.map { it.id })
        assertEquals(1, ready.working)

        val working = state.show(Section.Working)
        assertEquals(emptyList<AgentRowModel>(), working.pinned)
        assertEquals(listOf("4"), working.agents.map { it.id })
    }

    @Test
    fun `each root agent is known by the section that lists it, so focus can follow a row that moves`() {
        val state = state(
            agent("1", Inbox.PENDING),
            agent("2", Inbox.BUSY) { copy(pinned = 5) },
            agent("3", Inbox.BUSY),
            agent("4", Inbox.SNOOZED) { copy(stalled = StallReason("role_not_found", role = "gone")) },
            agent("5", Inbox.SETTLED),
            agent("6", Inbox.PENDING) { under(AgentParent("1", "c")) },
        )

        assertEquals(
            mapOf("1" to Section.Ready, "2" to Section.Ready, "3" to Section.Working, "4" to Section.Ready, "5" to Section.Settled),
            state.show(Section.Working).sections,
        )
    }

    @Test
    fun `a snoozed pin leaves the pins and returns to them when it wakes`() {
        val list = AgentList()
        list.page(
            listOf(
                agent("1", Inbox.SNOOZED) { copy(pinned = 1, until = 99) },
                agent("2", Inbox.PENDING) { copy(pinned = 2) },
            ),
        )
        fun content() = agentListContent(AgentListState(list.snapshot, complete = true), Section.Ready, titles)
        assertEquals(listOf("2"), content().pinned.map { it.id })
        assertEquals(1, content().snoozed)

        list.update(AgentsUpdate(listOf(agent("1", Inbox.PENDING) { copy(pinned = 1, version = "11") })), "11")
        assertEquals(listOf("1", "2"), content().pinned.map { it.id })
        assertEquals(0, content().snoozed)
    }

    @Test
    fun `stalled roots lead Ready and leave their section's count`() {
        val stalled = StallReason(kind = "tool_not_found", role = "broken", tool = "missing")
        val waiting = StallReason(kind = "model_error", model = "openai:gpt")
        val state = state(
            agent("1", Inbox.PENDING),
            agent("2", Inbox.BUSY) { copy(stalled = stalled) },
            agent("3", Inbox.SNOOZED) { copy(stalledDescendants = 1, until = 99) },
            agent("4", Inbox.BUSY) { copy(stalled = waiting, stalledUntil = 1_800_000_000_000) },
        )

        val ready = state.show(Section.Ready)
        assertEquals(listOf("3", "2", "1"), ready.agents.map { it.id })
        assertEquals(listOf(true, true, false), ready.agents.map { it.stalled })
        assertEquals(2, ready.stalled)
        assertEquals(1, ready.working)
        assertEquals(0, ready.snoozed)
        // A snoozed agent's time is when it wakes.
        assertEquals(99L, ready.agents.first().time)

        val row = state.show(Section.Working).agents.single()
        assertFalse(row.stalled)
        assertEquals(1_800_000_000_000, row.waitingUntil)
    }

    @Test
    fun `subagents never appear, even pinned or stalled`() {
        val state = state(
            agent("1", Inbox.PENDING),
            agent("2", Inbox.PENDING) { copy(pinned = 1).under(AgentParent("1", "a")) },
            agent("3", Inbox.BUSY) { copy(stalled = StallReason("role_not_found")).under(AgentParent("1", "b")) },
        )
        for (section in Section.entries) {
            val content = state.show(section)
            assertFalse((content.pinned + content.agents).any { it.id != "1" })
        }
        assertEquals(0, state.show(Section.Ready).stalled)
    }

    @Test
    fun `an empty Ready list says nothing until every agent that may be waiting is known`() {
        // Still loading unsettled pages.
        assertNull(state(complete = false).show(Section.Ready).empty)
        // Nothing unsettled, and Settled has not said whether there are agents at all.
        assertNull(state().show(Section.Ready).empty)
        assertEquals(EmptyText.NoAgents, state(settled = SettledPages(loaded = true)).show(Section.Ready).empty)
        assertEquals(
            EmptyText.NothingWaiting,
            state(agent("4", Inbox.SETTLED), settled = SettledPages(loaded = true)).show(Section.Ready).empty,
        )
        assertEquals(EmptyText.NothingWaiting, state(agent("1", Inbox.BUSY)).show(Section.Ready).empty)
        // Pins stand in for the ready agents.
        assertNull(state(agent("1", Inbox.BUSY) { copy(pinned = 1) }).show(Section.Ready).empty)
    }

    @Test
    fun `each section names what it lacks, and Settled says when it is loading`() {
        val state = state(agent("1", Inbox.PENDING))
        assertEquals(EmptyText.NoWorking, state.show(Section.Working).empty)
        assertEquals(EmptyText.NoSnoozed, state.show(Section.Snoozed).empty)
        assertEquals(EmptyText.NoSettled, state(settled = SettledPages(loaded = true)).show(Section.Settled).empty)
        assertEquals(EmptyText.Loading, state(settled = SettledPages(loading = true)).show(Section.Settled).empty)
        assertNull(state(settled = SettledPages(failed = true)).show(Section.Settled).empty)
        assertNull(state.show(Section.Ready).empty)
    }

    @Test
    fun `Load more and a failed settled read show where they matter`() {
        val more = state(agent("4", Inbox.SETTLED), settled = SettledPages(loaded = true, more = true))
        assertTrue(more.show(Section.Settled).loadMore)
        assertFalse(more.show(Section.Ready).loadMore)

        val failed = state(settled = SettledPages(failed = true))
        assertTrue(failed.show(Section.Settled).settledFailed)
        // Ready waits on Settled to say whether there are any agents.
        assertTrue(failed.show(Section.Ready).settledFailed)
        assertFalse(state(agent("1", Inbox.BUSY), settled = SettledPages(failed = true)).show(Section.Ready).settledFailed)
    }

    @Test
    fun `rows read titles, roles and interrupts`() {
        val state = state(
            agent("1234567", Inbox.PENDING) { copy(interruptPending = true) },
            agent("2", Inbox.PENDING) { copy(title = "Review", role = "unknown") },
        )
        val rows = state.show(Section.Ready).agents.associateBy { it.id }
        assertEquals("Tester · 234567", rows.getValue("1234567").title)
        assertTrue(rows.getValue("1234567").interrupting)
        assertEquals("Review", rows.getValue("2").title)
        assertEquals("unknown", rows.getValue("2").roleTitle)
    }

    @Test
    fun `a deleted agent leaves at once`() {
        val list = AgentList()
        list.page(listOf(agent("1", Inbox.PENDING), agent("2", Inbox.PENDING)))
        list.update(AgentsUpdate(removed = listOf("1")), "11")
        list.page(listOf(agent("1", Inbox.PENDING)))
        val content = agentListContent(AgentListState(list.snapshot, complete = true), Section.Ready, titles)
        assertEquals(listOf("2"), content.agents.map { it.id })
    }
}
