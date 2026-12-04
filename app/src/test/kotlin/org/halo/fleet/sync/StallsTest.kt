package org.halo.fleet.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.test.runTest

/** Which agents the list marks stalled, ported from Fleet Web's `stalled.test.mjs`. */
class StallsTest {

    private val toolNotFound = StallReason(kind = "tool_not_found", role = "broken", alias = "missing", tool = "tools:missing")
    private val modelError = StallReason(kind = "model_error", model = "openai:gpt")
    private val today = 1796335500000L // 3 December 2026, 22:05 UTC

    private fun agent(id: String, version: String, inbox: String = Inbox.BUSY) = AgentSummary(
        id = id,
        version = version,
        inbox = inbox,
        role = "test",
        since = id.toLong(),
        position = "busy:$id:$id",
    )

    private fun AgentList.marked(held: String? = null) = stalledRoots(snapshot.all, held)

    @Test
    fun `marks roots that are stalled or have stalled agents below them`() {
        val list = AgentList()
        list.page(
            listOf(
                agent("1", "10"),
                agent("2", "10").copy(stalled = toolNotFound),
                agent("3", "10", Inbox.SETTLED).copy(stalledDescendants = 2),
                agent("4", "10").copy(stalled = toolNotFound, parent = AgentParent("3", "delegate")),
                agent("5", "10", Inbox.SNOOZED).copy(pinned = 1, stalledDescendants = 1),
            ),
        )

        // The count is of conversations, not of the stalled agents in them.
        assertEquals(setOf("2", "3", "5"), list.marked())
    }

    @Test
    fun `leaves a root alone when only its own stall waits for a deadline`() {
        val list = AgentList()
        list.page(
            listOf(
                agent("1", "10").copy(stalled = modelError, stalledUntil = today),
                agent("2", "10").copy(stalled = modelError, stalledUntil = today, stalledDescendants = 1),
                // Fleet doesn't say whether stalled agents below have deadlines.
                agent("3", "10").copy(stalledDescendants = 1),
                agent("4", "10").copy(stalled = modelError, stalledUntil = today, parent = AgentParent("3", "delegate")),
                agent("5", "10").copy(stalled = modelError),
            ),
        )
        val marked = list.marked()

        assertEquals(setOf("2", "3", "5"), marked)
        // The waiting root keeps its place and says when it goes on.
        assertEquals(listOf("1"), list.snapshot.section(Inbox.BUSY, marked).map { it.id })
        assertEquals(today, list.snapshot["1"]?.deadline)
        assertNull(list.snapshot["5"]?.deadline)
        // Its deadline passes and Fleet clears the stall.
        list.update(AgentsUpdate(listOf(agent("1", "11"))), "11")
        assertNull(list.snapshot["1"]?.deadline)
    }

    @Test
    fun `a missing or impossible deadline is a stall that needs someone`() {
        for (until in listOf(null, 100_000_000_000_000_000L, Long.MIN_VALUE)) {
            val agent = agent("1", "10").copy(stalled = modelError, stalledUntil = until)
            assertNull(agent.deadline)
            assertTrue(agent.needsAttention)
            assertEquals(setOf("1"), stalledRoots(listOf(agent)))
        }
        // A deadline without a stall means nothing.
        val cleared = agent("1", "10").copy(stalledUntil = today)
        assertNull(cleared.deadline)
        assertFalse(cleared.isStalled)
    }

    @Test
    fun `a deadline that is not a number is no deadline`() {
        fun activity(until: String) = FleetJson.decodeFromString(
            Activity.serializer(),
            """{"turn":"idle","stalled":{"kind":"model_error"},"stalled_until":$until}""",
        )
        for (until in listOf("\"1796335500000\"", "true", "{}", "[1]", "null")) {
            val activity = activity(until)
            assertNull(until, activity.stalledUntil)
            assertTrue(activity.needsAttention)
        }
        assertEquals(today, activity("$today").deadline)
        assertEquals(today, activity("$today.0").deadline)
    }

    @Test
    fun `a cleared stall unmarks its root until it stalls again`() {
        val list = AgentList()
        list.page(listOf(agent("2", "10").copy(stalled = toolNotFound)))
        list.update(AgentsUpdate(listOf(agent("2", "11"))), "11")
        assertEquals(emptySet<String>(), list.marked())

        // A page read before the stall cleared doesn't bring it back.
        list.page(listOf(agent("2", "10").copy(stalled = toolNotFound)))
        assertEquals(emptySet<String>(), list.marked())

        list.update(AgentsUpdate(listOf(agent("2", "12").copy(stalledDescendants = 1))), "12")
        assertEquals(setOf("2"), list.marked())
    }

    @Test
    fun `the open agent stays marked while its notice holds through a retry`() {
        val list = AgentList()
        list.page(listOf(agent("1", "10"), agent("2", "10").copy(stalled = toolNotFound)))
        // Fleet clears the stall to retry; the notice is still in place.
        list.update(AgentsUpdate(listOf(agent("2", "11"))), "11")
        assertEquals(setOf("2"), list.marked(held = "2"))
        // It stalls again without ever leaving, and the count never dropped.
        list.update(AgentsUpdate(listOf(agent("2", "12").copy(stalled = toolNotFound))), "12")
        assertEquals(setOf("2"), list.marked(held = "2"))
        // A retry that worked lets the notice go, and the mark with it.
        list.update(AgentsUpdate(listOf(agent("2", "13"))), "13")
        assertEquals(emptySet<String>(), list.marked())
        // A deleted agent isn't held.
        list.update(AgentsUpdate(removed = listOf("2")), "14")
        assertEquals(emptySet<String>(), list.marked(held = "2"))
    }

    @Test
    fun `descends only into branches that report stalled agents`() = runTest {
        val tree = mapOf(
            "1" to listOf(agent("2", "10"), agent("3", "10").copy(stalledDescendants = 1)),
            "3" to listOf(agent("4", "10").copy(stalledDescendants = 1)),
            "4" to listOf(agent("5", "10"), agent("6", "10").copy(stalled = toolNotFound)),
        )
        val visited = mutableListOf<String>()

        val found = findStalled("1") { id ->
            visited += id
            tree[id].orEmpty()
        }

        assertEquals("6", found?.id)
        assertEquals(listOf("1", "3", "4"), visited)
    }

    @Test
    fun `a descent that races with a cleared stall finds nothing`() = runTest {
        assertNull(findStalled("1") { id -> if (id == "1") listOf(agent("2", "10")) else emptyList() })
    }

    @Test
    fun `a notice waits only when its deadline speaks for everything stalled`() {
        val waiting = Activity(stalled = modelError, stalledUntil = today)
        assertTrue(stallNotice(waiting)!!.waiting)
        assertFalse(stallNotice(waiting.copy(stalledDescendants = 1))!!.waiting)
        val below = Activity(stalledDescendants = 1)
        val descendant = agent("3", "10").copy(stalled = modelError, stalledUntil = today)
        assertTrue(stallNotice(below, descendant)!!.waiting)
        assertFalse(stallNotice(below.copy(stalledDescendants = 2), descendant)!!.waiting)
        // Without a stall, a deadline means nothing, and backends without the fields show no notice.
        assertNull(stallNotice(Activity(stalledUntil = today)))
        assertNull(stallNotice(Activity()))
    }
}
