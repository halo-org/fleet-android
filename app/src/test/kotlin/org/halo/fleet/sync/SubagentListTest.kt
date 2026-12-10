package org.halo.fleet.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** How one agent's subagents divide into live and ended, page by page and as updates arrive. */
class SubagentListTest {

    private fun child(
        id: String,
        state: ChildState,
        order: Long,
        version: String = "10",
        parent: String = "1",
        call: String = "call",
    ) = ChildSummary(
        id = id,
        parent = AgentParent(parent, call),
        role = "helper",
        version = version,
        state = state,
        since = order,
        position = "${state.name.lowercase()}:$order:$id",
    )

    private val SubagentList.liveIds get() = live.map { it.id }
    private val SubagentList.endedIds get() = ended.map { it.id }

    @Test
    fun `live lists working subagents newest first, then idle ones, and ended the most recently ended first`() {
        val list = SubagentList("1")
        list.page(ChildState.Working, listOf(child("4", ChildState.Working, 40), child("2", ChildState.Working, 20)), nextPage = null)
        list.page(ChildState.Idle, listOf(child("5", ChildState.Idle, 50), child("3", ChildState.Idle, 30)), nextPage = null)
        list.page(ChildState.Ended, listOf(child("7", ChildState.Ended, 70), child("6", ChildState.Ended, 60)), nextPage = null)

        assertEquals(listOf("4", "2", "5", "3"), list.liveIds)
        assertEquals(listOf("7", "6"), list.endedIds)
    }

    @Test
    fun `a call's list keeps only the subagents that call created`() {
        val list = SubagentList("1", call = "a")
        list.page(ChildState.Working, listOf(child("4", ChildState.Working, 40, call = "a")), nextPage = null)

        // Another call's subagent, or another agent's with the same call ID, changes nothing.
        assertFalse(list.update(listOf(child("5", ChildState.Working, 50, call = "b")), emptyList()))
        assertFalse(list.update(listOf(child("6", ChildState.Working, 60, parent = "2", call = "a")), emptyList()))
        assertTrue(list.update(listOf(child("7", ChildState.Working, 70, call = "a")), emptyList()))

        assertEquals(listOf("7", "4"), list.liveIds)
    }

    @Test
    fun `a state shows only as far as its pages have been read`() {
        val list = SubagentList("1")
        assertEquals(emptyList<String>(), list.liveIds)

        list.page(ChildState.Working, listOf(child("9", ChildState.Working, 90), child("8", ChildState.Working, 80)), nextPage = "working:80:8")
        // An idle subagent waits until idle pages are read, after the working ones.
        list.update(listOf(child("5", ChildState.Idle, 95)), emptyList())
        // One still further down the working pages waits for its page.
        list.update(listOf(child("3", ChildState.Working, 30)), emptyList())
        assertEquals(listOf("9", "8"), list.liveIds)
        assertTrue(list.started(ChildState.Working))
        assertFalse(list.exhausted(ChildState.Working))
        assertEquals("working:80:8", list.next(ChildState.Working))

        list.page(ChildState.Working, listOf(child("3", ChildState.Working, 30)), nextPage = null)
        list.page(ChildState.Idle, emptyList(), nextPage = null)
        assertEquals(listOf("9", "8", "3", "5"), list.liveIds)
        assertEquals(2, list.pages(ChildState.Working))
    }

    @Test
    fun `an older page cannot undo a newer update`() {
        val list = SubagentList("1")
        list.page(ChildState.Working, emptyList(), nextPage = null)
        list.page(ChildState.Ended, emptyList(), nextPage = null)
        // Updated to ended before the page that still had it working arrives.
        list.update(listOf(child("2", ChildState.Ended, 50, version = "12")), emptyList())
        list.page(ChildState.Idle, listOf(child("2", ChildState.Idle, 20, version = "11")), nextPage = null)

        assertEquals(emptyList<String>(), list.liveIds)
        assertEquals(listOf("2"), list.endedIds)
    }

    @Test
    fun `live updates move subagents between working, idle and ended, keeping one row each`() {
        val list = SubagentList("1")
        list.page(ChildState.Working, listOf(child("2", ChildState.Working, 20)), nextPage = null)
        list.page(ChildState.Idle, listOf(child("3", ChildState.Idle, 30)), nextPage = null)
        list.page(ChildState.Ended, emptyList(), nextPage = null)

        list.update(listOf(child("3", ChildState.Working, 40, version = "11")), emptyList())
        assertEquals(listOf("3", "2"), list.liveIds)

        list.update(listOf(child("2", ChildState.Idle, 50, version = "11")), emptyList())
        assertEquals(listOf("3", "2"), list.liveIds)

        list.update(listOf(child("3", ChildState.Ended, 60, version = "12")), emptyList())
        assertEquals(listOf("2"), list.liveIds)
        assertEquals(listOf("3"), list.endedIds)

        // A replayed update changes nothing.
        assertFalse(list.update(listOf(child("3", ChildState.Working, 40, version = "11")), emptyList()))
        assertEquals(listOf("3"), list.endedIds)
    }

    @Test
    fun `new subagents arrive at the top, and other parents' children never show`() {
        val list = SubagentList("1")
        list.page(ChildState.Working, listOf(child("2", ChildState.Working, 20)), nextPage = "working:20:2")

        assertTrue(list.update(listOf(child("9", ChildState.Working, 90)), emptyList()))
        assertFalse(list.update(listOf(child("8", ChildState.Working, 95, parent = "7")), emptyList()))
        assertFalse(list.update(listOf(RootSummary(id = "6", version = "20")), emptyList()))

        assertEquals(listOf("9", "2"), list.liveIds)
    }

    @Test
    fun `deleted subagents leave and stay gone`() {
        val list = SubagentList("1")
        list.page(ChildState.Working, listOf(child("2", ChildState.Working, 20), child("3", ChildState.Working, 30)), nextPage = null)

        assertTrue(list.update(emptyList(), removed = listOf("2")))
        list.page(ChildState.Idle, listOf(child("2", ChildState.Idle, 20, version = "30")), nextPage = null)

        assertEquals(listOf("3"), list.liveIds)
    }

    @Test
    fun `a view's rows are built again only when they change`() {
        val list = SubagentList("1")
        list.page(ChildState.Working, listOf(child("2", ChildState.Working, 20)), nextPage = null)
        list.page(ChildState.Idle, emptyList(), nextPage = null)
        list.page(ChildState.Ended, listOf(child("3", ChildState.Ended, 30)), nextPage = null)
        val live = list.live
        val ended = list.ended

        list.update(listOf(child("4", ChildState.Ended, 40)), emptyList())

        assertSame(live, list.live)
        assertEquals(listOf("4", "3"), list.endedIds)
        assertSame(list.ended, list.ended)
        assertTrue(ended !== list.ended)
    }

    @Test
    fun `a page of one state leaves the other's rows as they were`() {
        val list = SubagentList("1")
        list.page(ChildState.Working, listOf(child("9", ChildState.Working, 90)), nextPage = null)
        list.page(ChildState.Idle, listOf(child("5", ChildState.Idle, 50)), nextPage = null)
        list.page(ChildState.Ended, listOf(child("7", ChildState.Ended, 70)), nextPage = "ended:70:7")
        val live = list.live

        list.page(ChildState.Ended, listOf(child("6", ChildState.Ended, 60)), nextPage = null)

        assertSame(live, list.live)
        assertEquals(listOf("7", "6"), list.endedIds)
    }

    @Test
    fun `a page that moves a row from another state builds that state's rows again`() {
        val list = SubagentList("1")
        list.page(ChildState.Working, listOf(child("9", ChildState.Working, 90)), nextPage = null)
        list.page(ChildState.Idle, emptyList(), nextPage = null)
        list.page(ChildState.Ended, listOf(child("7", ChildState.Ended, 70)), nextPage = "ended:70:7")
        list.live

        list.page(ChildState.Ended, listOf(child("9", ChildState.Ended, 65, version = "11")), nextPage = null)

        assertEquals(emptyList<String>(), list.liveIds)
        assertEquals(listOf("7", "9"), list.endedIds)
    }

    @Test
    fun `thousands of subagents page in and move without scanning the rest`() {
        val list = SubagentList("1")
        val count = 2_000
        val all = (1..count).map { child("$it", if (it % 2 == 0) ChildState.Working else ChildState.Idle, it.toLong()) }
        for (page in all.filter { it.state == ChildState.Working }.sortedByDescending { it.since }.chunked(100)) {
            list.page(ChildState.Working, page, nextPage = if (page.last().id == "2") null else page.last().position)
        }
        for (page in all.filter { it.state == ChildState.Idle }.sortedByDescending { it.since }.chunked(100)) {
            list.page(ChildState.Idle, page, nextPage = if (page.last().id == "1") null else page.last().position)
        }
        assertEquals(count, list.live.size)
        assertEquals("2000", list.live.first().id)
        assertEquals("1", list.live.last().id)

        // A burst of updates, each read back as the screen would after it.
        val started = System.nanoTime()
        repeat(1_000) { i ->
            val id = "${i * 2 + 1}"
            list.update(listOf(child(id, ChildState.Working, 10_000L + i, version = "11")), emptyList())
            list.live
        }
        val millis = (System.nanoTime() - started) / 1_000_000
        assertEquals(count, list.live.size)
        assertEquals("1999", list.live.first().id)
        assertTrue(list.live.all { it.state == ChildState.Working })
        println("SubagentList: 1,000 moves among $count subagents, each read back, in $millis ms")
        assertTrue("Too slow: $millis ms", millis < 2_000)
    }

    @Test
    fun `an update beyond what is read leaves the view as it was`() {
        val list = SubagentList("1")
        list.page(ChildState.Working, listOf(child("3", ChildState.Working, 30)), nextPage = "working:30:3")
        val live = list.live

        assertTrue(list.update(listOf(child("2", ChildState.Working, 20)), emptyList()))

        assertSame(live, list.live)
    }

    @Test
    fun `idle subagents show only once every working page is read, and reach compares how far each list read`() {
        val list = SubagentList("1")
        list.page(ChildState.Working, listOf(child("9", ChildState.Working, 90)), nextPage = "working:90:9")
        list.page(ChildState.Idle, listOf(child("5", ChildState.Idle, 50)), nextPage = null)
        assertEquals(listOf("9"), list.liveIds)

        val other = SubagentList("1")
        assertTrue(other.reaches(list, ChildState.Ended))
        assertFalse(other.reaches(list, ChildState.Working))
        other.page(ChildState.Working, listOf(child("9", ChildState.Working, 90)), nextPage = "working:90:9")
        assertTrue(other.reaches(list, ChildState.Working))
        assertFalse(other.reaches(list, ChildState.Idle))

        list.page(ChildState.Working, listOf(child("3", ChildState.Working, 30)), nextPage = null)
        assertEquals(listOf("9", "3", "5"), list.liveIds)
        assertFalse(other.reaches(list, ChildState.Working))
    }

    @Test
    fun `ended subagents show only once every live page is read`() {
        val list = SubagentList("1")
        list.page(ChildState.Working, emptyList(), nextPage = null)
        list.page(ChildState.Idle, listOf(child("5", ChildState.Idle, 50)), nextPage = "idle:50:5")
        list.page(ChildState.Ended, listOf(child("7", ChildState.Ended, 70)), nextPage = null)
        assertEquals(emptyList<String>(), list.endedIds)

        list.page(ChildState.Idle, listOf(child("4", ChildState.Idle, 40)), nextPage = null)
        assertEquals(listOf("5", "4"), list.liveIds)
        assertEquals(listOf("7"), list.endedIds)
    }
}
