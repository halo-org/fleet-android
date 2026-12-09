package org.halo.fleet.ui.subagents

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.sync.AgentParent
import org.halo.fleet.sync.AgentsPage
import org.halo.fleet.sync.AgentsUpdate
import org.halo.fleet.sync.ChildState
import org.halo.fleet.sync.ChildSummary
import org.halo.fleet.sync.CollectionChange
import org.halo.fleet.sync.FleetJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** Reading one agent's subagents a page at a time, and keeping them current, against a fake Fleet. */
@OptIn(ExperimentalCoroutinesApi::class)
class SubagentsModelTest {

    private class FakeFleet {
        val pages = mutableMapOf<String, suspend () -> ApiResponse>()
        val reads = mutableListOf<String>()
        val pagesRead get() = reads.count { it.startsWith("/agents?") }

        fun page(path: String, revision: String, agents: List<ChildSummary>, next: String? = null) {
            pages[path] = { ApiResponse(FleetJson.encodeToJsonElement(AgentsPage.serializer(), AgentsPage(agents, next)), revision) }
        }

        fun fail(path: String) {
            pages[path] = { throw IOException("unreachable") }
        }

        suspend fun read(path: String): ApiResponse {
            reads += path
            yield()
            return checkNotNull(pages[path]) { "Unexpected read of $path" }()
        }
    }

    private val fleet = FakeFleet()
    private val changes = MutableSharedFlow<CollectionChange>(extraBufferCapacity = 64)

    private fun TestScope.model(restore: PagesRead? = null, call: String? = null) = SubagentsModel(
        parent = "1",
        call = call,
        read = fleet::read,
        changes = changes,
        scope = backgroundScope,
        restore = restore,
        decoding = UnconfinedTestDispatcher(testScheduler),
    )

    private fun child(id: String, state: ChildState, order: Long, version: String = "10", call: String = "call") = ChildSummary(
        id = id,
        parent = AgentParent("1", call),
        version = version,
        state = state,
        since = order,
        position = "${state.name.lowercase()}:$order:$id",
    )

    private fun path(state: String, from: String? = null, call: String? = null) =
        "/agents?parent=1" + (call?.let { "&call=$it" } ?: "") + "&state=$state&direction=backward&limit=100" +
            (from?.let { "&from=" + it.replace(":", "%3A") } ?: "")

    private val SubagentRows.ids get() = rows.map { it.id }

    @Test
    fun `Live reads working subagents, then idle ones as soon as working runs out`() = runTest {
        fleet.page(path("working"), "10", listOf(child("3", ChildState.Working, 30)))
        fleet.page(path("idle"), "10", listOf(child("2", ChildState.Idle, 20)), next = "idle:20:2")
        fleet.page(path("idle", "idle:20:2"), "11", listOf(child("1", ChildState.Idle, 10)))
        val model = model()

        model.show(SubagentView.Live)
        runCurrent()

        assertEquals(listOf(path("working"), path("idle")), fleet.reads)
        assertEquals(listOf("3", "2"), model.live.ids)
        assertTrue(model.live.loaded)
        assertTrue(model.live.more)

        model.load(SubagentView.Live)
        runCurrent()

        assertEquals(listOf("3", "2", "1"), model.live.ids)
        assertFalse(model.live.more)
        // Ended was never shown, so it was never read.
        assertTrue(fleet.reads.none { "state=ended" in it })
    }

    @Test
    fun `each read of a view that ends is counted, whether it succeeded or failed`() = runTest {
        fleet.page(path("ended"), "10", emptyList(), next = "ended:50:5")
        fleet.fail(path("ended", "ended:50:5"))
        val model = model()

        model.show(SubagentView.Ended)
        runCurrent()
        assertEquals(1, model.ended.reads)

        model.load(SubagentView.Ended)
        runCurrent()
        assertEquals(2, model.ended.reads)
        assertTrue(model.ended.failed)
        assertEquals(0, model.live.reads)
    }

    @Test
    fun `Ended is read when first shown, and Load more is ignored while a page is on its way`() = runTest {
        fleet.page(path("ended"), "10", listOf(child("5", ChildState.Ended, 50)), next = "ended:50:5")
        fleet.page(path("ended", "ended:50:5"), "10", listOf(child("4", ChildState.Ended, 40)))
        val model = model()

        model.show(SubagentView.Ended)
        assertTrue(model.ended.loading)
        model.load(SubagentView.Ended)
        runCurrent()
        model.show(SubagentView.Ended)
        runCurrent()

        assertEquals(listOf(path("ended")), fleet.reads)
        assertEquals(listOf("5"), model.ended.ids)
        assertFalse(model.ended.loading)

        model.load(SubagentView.Ended)
        runCurrent()
        assertEquals(listOf("5", "4"), model.ended.ids)
        assertFalse(model.ended.more)
    }

    @Test
    fun `a failed read keeps what is loaded and Retry reads the same page`() = runTest {
        fleet.page(path("working"), "10", listOf(child("3", ChildState.Working, 30)), next = "working:30:3")
        fleet.fail(path("working", "working:30:3"))
        val model = model()
        model.show(SubagentView.Live)
        runCurrent()

        model.load(SubagentView.Live)
        runCurrent()

        assertTrue(model.live.failed)
        assertEquals(listOf("3"), model.live.ids)

        fleet.page(path("working", "working:30:3"), "11", listOf(child("2", ChildState.Working, 20)))
        fleet.page(path("idle"), "11", emptyList())
        model.load(SubagentView.Live)
        runCurrent()

        assertFalse(model.live.failed)
        assertEquals(listOf("3", "2"), model.live.ids)
    }

    @Test
    fun `slow first reads say they are loading after a second`() = runTest {
        val model = model()
        fleet.pages[path("working")] = { kotlinx.coroutines.awaitCancellation() }

        model.show(SubagentView.Live)
        advanceTimeBy(999)
        assertFalse(model.live.slow)
        advanceTimeBy(2)
        assertTrue(model.live.slow)
        assertTrue(model.live.loading)
    }

    @Test
    fun `collection updates move subagents between the views at once`() = runTest {
        fleet.page(path("working"), "10", listOf(child("3", ChildState.Working, 30)))
        fleet.page(path("idle"), "10", listOf(child("2", ChildState.Idle, 20)))
        fleet.page(path("ended"), "10", emptyList())
        val model = model()
        model.show(SubagentView.Live)
        model.show(SubagentView.Ended)
        runCurrent()

        changes.emit(CollectionChange.Update(AgentsUpdate(listOf(child("3", ChildState.Ended, 40, version = "11"))), "11"))
        changes.emit(CollectionChange.Update(AgentsUpdate(listOf(child("4", ChildState.Working, 45, version = "12"))), "12"))
        runCurrent()

        assertEquals(listOf("4", "2"), model.live.ids)
        assertEquals(listOf("3"), model.ended.ids)

        changes.emit(CollectionChange.Update(AgentsUpdate(removed = listOf("2")), "13"))
        runCurrent()
        assertEquals(listOf("4"), model.live.ids)
    }

    @Test
    fun `a fresh start of the stream after the pages were read reads them again`() = runTest {
        fleet.page(path("working"), "10", listOf(child("3", ChildState.Working, 30)))
        fleet.page(path("idle"), "10", listOf(child("2", ChildState.Idle, 20)))
        val model = model()
        model.show(SubagentView.Live)
        runCurrent()

        // Resuming loses nothing, so a restart from a revision the pages already cover reads nothing.
        changes.emit(CollectionChange.Restart("9", reset = false))
        runCurrent()
        assertEquals(2, fleet.pagesRead)

        // Meanwhile 3 ended unseen, and 4 started working.
        fleet.page(path("working"), "20", listOf(child("4", ChildState.Working, 50, version = "20")))
        fleet.page(path("idle"), "20", listOf(child("2", ChildState.Idle, 20)))
        changes.emit(CollectionChange.Restart("20", reset = false))
        runCurrent()

        assertEquals(4, fleet.pagesRead)
        assertEquals(listOf("4", "2"), model.live.ids)
    }

    @Test
    fun `after process death it reads as many pages as it had`() = runTest {
        fleet.page(path("working"), "10", listOf(child("4", ChildState.Working, 40)), next = "working:40:4")
        fleet.page(path("working", "working:40:4"), "10", listOf(child("3", ChildState.Working, 30)))
        fleet.page(path("idle"), "10", listOf(child("2", ChildState.Idle, 20)), next = "idle:20:2")
        val before = model()
        before.show(SubagentView.Live)
        runCurrent()
        before.load(SubagentView.Live)
        runCurrent()
        val pages = before.pagesRead()
        fleet.reads.clear()

        val after = model(restore = pages)
        after.show(SubagentView.Live)
        runCurrent()

        assertEquals(listOf(path("working"), path("working", "working:40:4"), path("idle")), fleet.reads)
        assertEquals(listOf("4", "3", "2"), after.live.ids)
        assertTrue(after.live.more)
    }

    @Test
    fun `a fresh start while the first page is on its way reads it again`() = runTest {
        val held = CompletableDeferred<Unit>()
        fleet.pages[path("working")] = {
            held.await()
            ApiResponse(FleetJson.encodeToJsonElement(AgentsPage.serializer(), AgentsPage(listOf(child("3", ChildState.Working, 30)))), "10")
        }
        fleet.page(path("idle"), "10", emptyList())
        val model = model()
        model.show(SubagentView.Live)
        runCurrent()

        // 3 ended before the stream started again, and the page on its way is older than that.
        changes.emit(CollectionChange.Restart("20", reset = false))
        fleet.page(path("working"), "20", emptyList())
        held.complete(Unit)
        runCurrent()

        assertEquals(emptyList<String>(), model.live.ids)
        assertTrue(model.live.loaded)
    }

    @Test
    fun `after Fleet refuses to resume, pages are read again whatever their revision`() = runTest {
        fleet.page(path("working"), "80", listOf(child("3", ChildState.Working, 30)))
        fleet.page(path("idle"), "80", emptyList())
        val model = model()
        model.show(SubagentView.Live)
        runCurrent()

        // Fleet started again with fewer revisions, and without 3.
        fleet.page(path("working"), "20", emptyList())
        fleet.page(path("idle"), "20", emptyList())
        changes.emit(CollectionChange.Restart("20", reset = true))
        runCurrent()

        assertEquals(emptyList<String>(), model.live.ids)
    }

    @Test
    fun `reading again follows the last working page with the first idle one`() = runTest {
        fleet.page(path("working"), "10", listOf(child("3", ChildState.Working, 30)), next = "working:30:3")
        val model = model()
        model.show(SubagentView.Live)
        runCurrent()

        // Meanwhile 3 went idle unseen.
        fleet.page(path("working"), "20", emptyList())
        fleet.page(path("idle"), "20", listOf(child("3", ChildState.Idle, 40, version = "20")))
        changes.emit(CollectionChange.Restart("20", reset = true))
        runCurrent()

        assertEquals(listOf("3"), model.live.ids)
    }

    @Test
    fun `a failed restore keeps how many pages to read, and nothing reads into the old list meanwhile`() = runTest {
        fleet.fail(path("working"))
        val model = model(restore = intArrayOf(2, 1, 1))
        runCurrent()

        assertTrue(model.live.failed)
        assertEquals(listOf(2, 1, 1), model.pagesRead().toList())

        // Load more on Ended retries the whole restore first.
        fleet.page(path("working"), "10", listOf(child("4", ChildState.Working, 40)))
        fleet.page(path("idle"), "10", listOf(child("2", ChildState.Idle, 20)))
        fleet.page(path("ended"), "10", listOf(child("1", ChildState.Ended, 10)))
        model.load(SubagentView.Ended)
        runCurrent()

        assertEquals(listOf("4", "2"), model.live.ids)
        assertEquals(listOf("1"), model.ended.ids)
        assertFalse(model.live.failed)
    }

    @Test
    fun `a call's subagents are read with the call, and only that call's updates reach them`() = runTest {
        fleet.page(path("working", call = "call_1"), "10", listOf(child("3", ChildState.Working, 30, call = "call_1")))
        fleet.page(path("idle", call = "call_1"), "10", emptyList())
        fleet.page(path("ended", call = "call_1"), "10", emptyList())
        val model = model(call = "call_1")

        model.show(SubagentView.Live)
        model.show(SubagentView.Ended)
        runCurrent()
        assertEquals(setOf(path("working", call = "call_1"), path("idle", call = "call_1"), path("ended", call = "call_1")), fleet.reads.toSet())
        assertEquals(3, fleet.reads.size)

        changes.emit(CollectionChange.Update(AgentsUpdate(listOf(child("4", ChildState.Working, 40, version = "11", call = "call_2"))), "11"))
        changes.emit(CollectionChange.Update(AgentsUpdate(listOf(child("5", ChildState.Working, 50, version = "12", call = "call_1"))), "12"))
        changes.emit(CollectionChange.Update(AgentsUpdate(listOf(child("3", ChildState.Ended, 60, version = "13", call = "call_1"))), "13"))
        runCurrent()

        assertEquals(listOf("5"), model.live.ids)
        assertEquals(listOf("3"), model.ended.ids)
    }

    @Test
    fun `a call's subagents are read again with the call, after a fresh start and after process death`() = runTest {
        fleet.page(path("working", call = "call_1"), "10", listOf(child("3", ChildState.Working, 30, call = "call_1")))
        fleet.page(path("idle", call = "call_1"), "10", emptyList())
        val before = model(call = "call_1")
        before.show(SubagentView.Live)
        runCurrent()

        changes.emit(CollectionChange.Restart("20", reset = true))
        runCurrent()
        val pages = before.pagesRead()
        val after = model(restore = pages, call = "call_1")
        after.show(SubagentView.Live)
        runCurrent()

        val scans = fleet.reads.filter { it.startsWith("/agents?") }
        assertEquals(List(3) { listOf(path("working", call = "call_1"), path("idle", call = "call_1")) }.flatten(), scans)
        assertEquals(listOf("3"), after.live.ids)
    }

    @Test
    fun `an unknown parent is read once, and one Fleet no longer has is reported gone`() = runTest {
        val heard = mutableListOf<String?>()
        fleet.pages["/agents/1"] = { throw ApiError(404, null, "Not found") }
        SubagentsModel(
            parent = "1",
            read = fleet::read,
            scope = backgroundScope,
            parentKnown = false,
            onParent = { heard += it?.id },
            decoding = UnconfinedTestDispatcher(testScheduler),
        )
        runCurrent()

        assertEquals(listOf<String?>(null), heard)
        assertEquals(listOf("/agents/1"), fleet.reads)
    }

    @Test
    fun `whenever the collection stream starts afresh, the parent is read again, and one deleted meanwhile is reported gone`() = runTest {
        val heard = mutableListOf<String?>()
        SubagentsModel(
            parent = "1",
            read = fleet::read,
            changes = changes,
            scope = backgroundScope,
            onParent = { heard += it?.id },
            decoding = UnconfinedTestDispatcher(testScheduler),
        )
        runCurrent()
        fleet.pages["/agents/1"] = { ApiResponse(FleetJson.parseToJsonElement("""{"id":"1","role":"assistant","metadata_version":"3"}"""), "10") }
        changes.emit(CollectionChange.Restart("10", reset = false))
        runCurrent()
        assertEquals(listOf<String?>("1"), heard)

        fleet.pages["/agents/1"] = { throw ApiError(404, null, "Not found") }
        changes.emit(CollectionChange.Restart("20", reset = true))
        runCurrent()

        assertEquals(listOf("/agents/1", "/agents/1"), fleet.reads)
        assertEquals(listOf("1", null), heard)
    }

    @Test
    fun `reading again reaches as far down as before, and idle rows wait until working ones are all read`() = runTest {
        fleet.page(path("working"), "10", listOf(child("3", ChildState.Working, 30)))
        fleet.page(path("idle"), "10", listOf(child("2", ChildState.Idle, 20)))
        val model = model()
        model.show(SubagentView.Live)
        runCurrent()
        assertEquals(listOf("3", "2"), model.live.ids)

        // A hundred newer working subagents arrived unseen, so 3 is now on the second working page.
        val newer = (100 downTo 1).map { child("${1_000 + it}", ChildState.Working, 1_000L + it) }
        fleet.page(path("working"), "20", newer, next = "working:1001:1001")
        fleet.page(path("working", "working:1001:1001"), "20", listOf(child("3", ChildState.Working, 30)))
        fleet.page(path("idle"), "20", listOf(child("2", ChildState.Idle, 20)))
        changes.emit(CollectionChange.Restart("20", reset = true))
        runCurrent()

        assertEquals(newer.map { it.id } + listOf("3", "2"), model.live.ids)
    }
}
