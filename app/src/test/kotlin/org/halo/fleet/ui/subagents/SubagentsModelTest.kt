package org.halo.fleet.ui.subagents

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.api.ServerSentEvent
import org.halo.fleet.api.SubscriptionStatus
import org.halo.fleet.api.SubscriptionUpdate
import org.halo.fleet.sync.AgentParent
import org.halo.fleet.sync.AgentsPage
import org.halo.fleet.sync.AgentsUpdate
import org.halo.fleet.sync.ChildState
import org.halo.fleet.sync.ChildSummary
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

        /** Each subscription as its path and the revision it resumes after. */
        val subscriptions = mutableListOf<Pair<String, String?>>()
        var stream = Channel<SubscriptionUpdate>(Channel.UNLIMITED)

        fun follow(path: String, after: String?): Flow<SubscriptionUpdate> {
            subscriptions += path to after
            stream = Channel(Channel.UNLIMITED)
            return stream.receiveAsFlow()
        }

        fun update(id: String, agents: List<ChildSummary> = emptyList(), removed: List<String> = emptyList()) {
            stream.trySend(ServerSentEvent("update", FleetJson.encodeToString(AgentsUpdate.serializer(), AgentsUpdate(agents, removed)), id))
        }
    }

    private val fleet = FakeFleet()
    private val foreground = MutableStateFlow(true)

    private fun TestScope.model(restore: PagesRead? = null, call: String? = null) = SubagentsModel(
        parent = "1",
        call = call,
        read = fleet::read,
        follow = fleet::follow,
        foreground = foreground,
        scope = backgroundScope,
        restore = restore,
        decoding = UnconfinedTestDispatcher(testScheduler),
    ).also { it.showing(true) }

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

    private val List<ChildSummary>.ids get() = map { it.id }

    /** One page of each state, all read at [revision]. */
    private fun pages(
        revision: String,
        working: List<ChildSummary> = emptyList(),
        idle: List<ChildSummary> = emptyList(),
        ended: List<ChildSummary> = emptyList(),
        call: String? = null,
    ) {
        fleet.page(path("working", call = call), revision, working)
        fleet.page(path("idle", call = call), revision, idle)
        fleet.page(path("ended", call = call), revision, ended)
    }

    private fun stream(call: String? = null) = "/agents/subscription?parent=1" + (call?.let { "&call=$it" } ?: "")

    @Test
    fun `it reads working subagents, then idle ones as soon as working runs out, then ended ones as soon as idle runs out`() = runTest {
        fleet.page(path("working"), "10", listOf(child("3", ChildState.Working, 30)))
        fleet.page(path("idle"), "10", listOf(child("2", ChildState.Idle, 20)), next = "idle:20:2")
        fleet.page(path("idle", "idle:20:2"), "11", listOf(child("1", ChildState.Idle, 10)))
        fleet.page(path("ended"), "11", listOf(child("5", ChildState.Ended, 50)), next = "ended:50:5")
        val model = model()

        model.show()
        runCurrent()

        assertEquals(listOf(path("working"), path("idle")), fleet.reads)
        assertEquals(listOf("3", "2"), model.rows.live.ids)
        assertTrue(model.rows.loaded)
        assertTrue(model.rows.more)

        model.load()
        runCurrent()

        assertEquals(listOf(path("working"), path("idle"), path("idle", "idle:20:2"), path("ended")), fleet.reads)
        assertEquals(listOf("3", "2", "1"), model.rows.live.ids)
        assertEquals(listOf("5"), model.rows.ended.ids)
        assertTrue(model.rows.more)
    }

    @Test
    fun `each read that ends is counted, whether it succeeded or failed`() = runTest {
        pages("10")
        fleet.page(path("ended"), "10", emptyList(), next = "ended:50:5")
        fleet.fail(path("ended", "ended:50:5"))
        val model = model()

        model.show()
        runCurrent()
        assertEquals(1, model.rows.reads)

        model.load()
        runCurrent()
        assertEquals(2, model.rows.reads)
        assertTrue(model.rows.failed)
    }

    @Test
    fun `Load more is ignored while a page is on its way, and showing again reads nothing`() = runTest {
        pages("10")
        fleet.page(path("ended"), "10", listOf(child("5", ChildState.Ended, 50)), next = "ended:50:5")
        fleet.page(path("ended", "ended:50:5"), "10", listOf(child("4", ChildState.Ended, 40)))
        val model = model()

        model.show()
        assertTrue(model.rows.loading)
        model.load()
        runCurrent()
        model.show()
        runCurrent()

        assertEquals(listOf(path("working"), path("idle"), path("ended")), fleet.reads)
        assertEquals(listOf("5"), model.rows.ended.ids)
        assertFalse(model.rows.loading)

        model.load()
        runCurrent()
        assertEquals(listOf("5", "4"), model.rows.ended.ids)
        assertFalse(model.rows.more)
    }

    @Test
    fun `an ended subagent waits for the ended pages, which follow the last live page`() = runTest {
        fleet.page(path("working"), "10", listOf(child("3", ChildState.Working, 30)), next = "working:30:3")
        val model = model()
        model.show()
        runCurrent()

        fleet.update("11", listOf(child("3", ChildState.Ended, 40, version = "11")))
        runCurrent()
        assertEquals(emptyList<String>(), model.rows.live.ids)
        assertEquals(emptyList<String>(), model.rows.ended.ids)

        fleet.page(path("working", "working:30:3"), "11", emptyList())
        fleet.page(path("idle"), "11", emptyList())
        fleet.page(path("ended"), "11", listOf(child("3", ChildState.Ended, 40, version = "11")))
        model.load()
        runCurrent()
        assertEquals(listOf("3"), model.rows.ended.ids)
        assertFalse(model.rows.more)
    }

    @Test
    fun `a failed read keeps what is loaded and Retry reads the same page`() = runTest {
        fleet.page(path("working"), "10", listOf(child("3", ChildState.Working, 30)), next = "working:30:3")
        fleet.fail(path("working", "working:30:3"))
        val model = model()
        model.show()
        runCurrent()

        model.load()
        runCurrent()

        assertTrue(model.rows.failed)
        assertEquals(listOf("3"), model.rows.live.ids)

        pages("11")
        fleet.page(path("working", "working:30:3"), "11", listOf(child("2", ChildState.Working, 20)))
        model.load()
        runCurrent()

        assertFalse(model.rows.failed)
        assertEquals(listOf("3", "2"), model.rows.live.ids)
    }

    @Test
    fun `slow first reads say they are loading after a second`() = runTest {
        val model = model()
        fleet.pages[path("working")] = { kotlinx.coroutines.awaitCancellation() }

        model.show()
        advanceTimeBy(999)
        assertFalse(model.rows.slow)
        advanceTimeBy(2)
        assertTrue(model.rows.slow)
        assertTrue(model.rows.loading)
    }

    @Test
    fun `it follows its subagents from the first page's revision, and their updates move them between live and ended at once`() = runTest {
        fleet.page(path("working"), "10", listOf(child("3", ChildState.Working, 30)))
        fleet.page(path("idle"), "11", listOf(child("2", ChildState.Idle, 20)))
        fleet.page(path("ended"), "12", emptyList())
        val model = model()
        model.show()
        runCurrent()
        assertEquals(listOf(stream() to "10"), fleet.subscriptions)

        fleet.update("13", listOf(child("3", ChildState.Ended, 40, version = "13")))
        fleet.update("14", listOf(child("4", ChildState.Working, 45, version = "14")))
        runCurrent()

        assertEquals(listOf("4", "2"), model.rows.live.ids)
        assertEquals(listOf("3"), model.rows.ended.ids)

        fleet.update("15", removed = listOf("2"))
        runCurrent()
        assertEquals(listOf("4"), model.rows.live.ids)
    }

    @Test
    fun `a page read at a lower revision than the stream started from starts it again from there`() = runTest {
        val held = CompletableDeferred<Unit>()
        fleet.page(path("working"), "10", listOf(child("3", ChildState.Working, 30)))
        fleet.pages[path("idle")] = {
            held.await()
            ApiResponse(FleetJson.encodeToJsonElement(AgentsPage.serializer(), AgentsPage(listOf(child("2", ChildState.Idle, 20)))), "8")
        }
        // Read later, at a revision the stream already covers, so it starts nothing.
        fleet.page(path("ended"), "20", emptyList())
        val model = model()
        model.show()
        runCurrent()
        fleet.update("11", listOf(child("4", ChildState.Working, 40, version = "11")))
        runCurrent()

        held.complete(Unit)
        runCurrent()

        assertEquals(listOf(stream() to "10", stream() to "8"), fleet.subscriptions)
        assertEquals(listOf(path("working"), path("idle"), path("ended")), fleet.reads)
        assertEquals(listOf("4", "3", "2"), model.rows.live.ids)
    }

    @Test
    fun `an update without changes moves the stream on, and it resumes from there after the background`() = runTest {
        pages("10", working = listOf(child("3", ChildState.Working, 30)))
        val model = model()
        model.show()
        runCurrent()
        val shown = model.rows

        fleet.stream.trySend(ServerSentEvent("update", "{}", "300"))
        runCurrent()
        assertTrue(shown === model.rows)

        foreground.value = false
        runCurrent()
        foreground.value = true
        runCurrent()

        assertEquals(listOf(stream() to "10", stream() to "300"), fleet.subscriptions)
        assertEquals(3, fleet.reads.size)
    }

    @Test
    fun `while the app is in the background, nothing is followed, and the stream starts from the lowest page read meanwhile`() = runTest {
        foreground.value = false
        pages("12")
        fleet.page(path("working"), "10", listOf(child("3", ChildState.Working, 30)))
        val model = model()
        model.show()
        runCurrent()
        assertEquals(emptyList<Pair<String, String?>>(), fleet.subscriptions)

        foreground.value = true
        runCurrent()
        assertEquals(listOf(stream() to "10"), fleet.subscriptions)
    }

    @Test
    fun `a screen that never shows follows nothing`() = runTest {
        pages("10", working = listOf(child("3", ChildState.Working, 30)))
        val model = SubagentsModel(
            parent = "1",
            read = fleet::read,
            follow = fleet::follow,
            scope = backgroundScope,
            decoding = UnconfinedTestDispatcher(testScheduler),
        )
        model.show()
        runCurrent()

        assertEquals(listOf("3"), model.rows.live.ids)
        assertEquals(emptyList<Pair<String, String?>>(), fleet.subscriptions)
    }

    @Test
    fun `it follows only while the screen shows, and resumes where it was when shown again`() = runTest {
        pages("10", working = listOf(child("3", ChildState.Working, 30)))
        val model = model()
        model.show()
        runCurrent()
        fleet.update("11", listOf(child("4", ChildState.Working, 40, version = "11")))
        runCurrent()

        // A subagent opens over the screen.
        model.showing(false)
        runCurrent()
        fleet.update("12", listOf(child("5", ChildState.Working, 50, version = "12")))
        runCurrent()
        assertEquals(listOf("4", "3"), model.rows.live.ids)

        model.showing(true)
        runCurrent()
        assertEquals(listOf(stream() to "10", stream() to "11"), fleet.subscriptions)
        assertEquals(3, fleet.reads.size)
    }

    @Test
    fun `the stream's status is the screen's to report while it runs`() = runTest {
        fleet.page(path("working"), "10", listOf(child("3", ChildState.Working, 30)), next = "working:30:3")
        val model = model()
        assertEquals(null, model.streamStatus)
        model.show()
        runCurrent()

        fleet.stream.trySend(SubscriptionUpdate.Status(SubscriptionStatus.Live))
        runCurrent()
        assertEquals(SubscriptionStatus.Live, model.streamStatus)

        // Started again from a page read earlier, the stream keeps its status until the new one reports.
        pages("8")
        fleet.page(path("working", "working:30:3"), "8", emptyList())
        model.load()
        runCurrent()
        assertEquals(stream() to "8", fleet.subscriptions.last())
        assertEquals(SubscriptionStatus.Live, model.streamStatus)

        foreground.value = false
        runCurrent()
        assertEquals(null, model.streamStatus)
    }

    @Test
    fun `a refusal of the revision just read waits for Retry, which reads again, so a Fleet that keeps refusing is not asked in a loop`() = runTest {
        pages("10", working = listOf(child("3", ChildState.Working, 30)))
        val model = model()
        model.show()
        runCurrent()

        fleet.stream.trySend(SubscriptionUpdate.Reset(400))
        runCurrent()
        advanceTimeBy(60_000)
        assertEquals(3, fleet.reads.size)
        assertEquals(1, fleet.subscriptions.size)
        assertTrue(model.rows.failed)
        assertEquals(listOf("3"), model.rows.live.ids)
        assertEquals(null, model.streamStatus)

        model.load()
        runCurrent()
        assertEquals(6, fleet.reads.size)
        assertEquals(listOf(stream() to "10", stream() to "10"), fleet.subscriptions)
        assertFalse(model.rows.failed)

        // Once Fleet has accepted the stream, a refusal means it can no longer resume, and the pages are read again at once.
        fleet.stream.trySend(SubscriptionUpdate.Status(SubscriptionStatus.Live))
        fleet.stream.trySend(SubscriptionUpdate.Reset(410))
        runCurrent()
        assertEquals(9, fleet.reads.size)
        assertEquals(3, fleet.subscriptions.size)
    }

    @Test
    fun `a subagent the stream reports deleted means the parent's tree is gone`() = runTest {
        val heard = mutableListOf<String?>()
        pages("10", working = listOf(child("3", ChildState.Working, 30)))
        val model = SubagentsModel(
            parent = "1",
            read = fleet::read,
            follow = fleet::follow,
            scope = backgroundScope,
            onParent = { heard += it?.id },
            decoding = UnconfinedTestDispatcher(testScheduler),
        )
        model.showing(true)
        model.show()
        runCurrent()
        fleet.update("11", listOf(child("3", ChildState.Idle, 31, version = "11")))
        runCurrent()
        assertEquals(emptyList<String?>(), heard)

        fleet.update("12", removed = listOf("3"))
        runCurrent()

        assertEquals(listOf<String?>(null), heard)
    }

    @Test
    fun `an update that cannot be read is not passed over, and the stream resumes before it after a pause`() = runTest {
        pages("10", working = listOf(child("3", ChildState.Working, 30)))
        val model = model()
        model.show()
        runCurrent()
        fleet.update("11", listOf(child("4", ChildState.Working, 40, version = "11")))
        runCurrent()
        fleet.stream.trySend(ServerSentEvent("update", """{"removed":{}}""", "12"))
        runCurrent()

        assertEquals(listOf("4", "3"), model.rows.live.ids)
        assertEquals(SubscriptionStatus.Offline, model.streamStatus)
        advanceTimeBy(5_001)
        runCurrent()
        assertEquals(listOf(stream() to "10", stream() to "11"), fleet.subscriptions)
        assertEquals(3, fleet.reads.size)
    }

    @Test
    fun `when Fleet refuses to resume, pages are read again whatever their revision, and followed from there`() = runTest {
        pages("80", working = listOf(child("3", ChildState.Working, 30)))
        val model = model()
        model.show()
        runCurrent()
        fleet.update("81")
        foreground.value = false
        runCurrent()
        foreground.value = true
        runCurrent()

        // Fleet started again with fewer revisions, and without 3.
        pages("21")
        fleet.page(path("working"), "20", emptyList())
        fleet.stream.trySend(SubscriptionUpdate.Reset(410))
        runCurrent()

        assertEquals(emptyList<String>(), model.rows.live.ids)
        assertEquals(listOf(stream() to "80", stream() to "81", stream() to "20"), fleet.subscriptions)
    }

    @Test
    fun `after process death it reads as many pages of each state as it had`() = runTest {
        fleet.page(path("working"), "10", listOf(child("4", ChildState.Working, 40)), next = "working:40:4")
        fleet.page(path("working", "working:40:4"), "10", listOf(child("3", ChildState.Working, 30)))
        fleet.page(path("idle"), "10", listOf(child("2", ChildState.Idle, 20)))
        fleet.page(path("ended"), "10", listOf(child("6", ChildState.Ended, 60)), next = "ended:60:6")
        fleet.page(path("ended", "ended:60:6"), "10", listOf(child("5", ChildState.Ended, 50)), next = "ended:50:5")
        val before = model()
        before.show()
        runCurrent()
        before.load()
        runCurrent()
        before.load()
        runCurrent()
        val pages = before.pagesRead()
        val read = fleet.reads.toList()
        fleet.reads.clear()

        val after = model(restore = pages)
        after.show()
        runCurrent()

        assertEquals(read, fleet.reads)
        assertEquals(listOf(path("working"), path("working", "working:40:4"), path("idle"), path("ended"), path("ended", "ended:60:6")), read)
        assertEquals(listOf("4", "3", "2"), after.rows.live.ids)
        assertEquals(listOf("6", "5"), after.rows.ended.ids)
        assertTrue(after.rows.more)
        assertEquals(stream() to "10", fleet.subscriptions.last())
    }

    @Test
    fun `after process death, a state that has grown is read to its end to reach the pages after it`() = runTest {
        fleet.page(path("working"), "10", listOf(child("4", ChildState.Working, 40)))
        // Idle grew past a page while the process was gone.
        fleet.page(path("idle"), "10", listOf(child("3", ChildState.Idle, 30)), next = "idle:30:3")
        fleet.page(path("idle", "idle:30:3"), "10", listOf(child("2", ChildState.Idle, 20)))
        fleet.page(path("ended"), "10", listOf(child("6", ChildState.Ended, 60)), next = "ended:60:6")
        fleet.page(path("ended", "ended:60:6"), "10", listOf(child("5", ChildState.Ended, 50)), next = "ended:50:5")

        val model = model(restore = intArrayOf(1, 1, 2))
        runCurrent()

        assertEquals(
            listOf(path("working"), path("idle"), path("idle", "idle:30:3"), path("ended"), path("ended", "ended:60:6")),
            fleet.reads,
        )
        assertEquals(listOf("4", "3", "2"), model.rows.live.ids)
        assertEquals(listOf("6", "5"), model.rows.ended.ids)
        assertEquals(listOf(1, 2, 2), model.pagesRead().toList())
    }

    @Test
    fun `a restore that fails on its way to the ended pages keeps how many to read`() = runTest {
        fleet.page(path("working"), "10", listOf(child("4", ChildState.Working, 40)))
        fleet.page(path("idle"), "10", listOf(child("3", ChildState.Idle, 30)), next = "idle:30:3")
        fleet.fail(path("idle", "idle:30:3"))

        val model = model(restore = intArrayOf(1, 1, 2))
        runCurrent()

        assertTrue(model.rows.failed)
        assertEquals(listOf(1, 1, 2), model.pagesRead().toList())
    }

    @Test
    fun `reading again follows the last page of each state with the first of the next`() = runTest {
        fleet.page(path("working"), "10", listOf(child("3", ChildState.Working, 30)), next = "working:30:3")
        val model = model()
        model.show()
        runCurrent()

        // Meanwhile 3 went idle unseen.
        pages("20", idle = listOf(child("3", ChildState.Idle, 40, version = "20")))
        fleet.reads.clear()
        fleet.stream.trySend(SubscriptionUpdate.Status(SubscriptionStatus.Live))
        fleet.stream.trySend(SubscriptionUpdate.Reset(410))
        runCurrent()

        assertEquals(listOf(path("working"), path("idle"), path("ended")), fleet.reads)
        assertEquals(listOf(ChildState.Idle), model.rows.live.map { it.state })
        assertEquals(listOf("3"), model.rows.live.ids)
        assertEquals(stream() to "20", fleet.subscriptions.last())
    }

    @Test
    fun `a failed restore keeps how many pages to read, and nothing reads into the old list meanwhile`() = runTest {
        fleet.fail(path("working"))
        val model = model(restore = intArrayOf(2, 1, 1))
        runCurrent()

        assertTrue(model.rows.failed)
        assertEquals(listOf(2, 1, 1), model.pagesRead().toList())

        // Retry reads the whole restore again.
        pages(
            "10",
            working = listOf(child("4", ChildState.Working, 40)),
            idle = listOf(child("2", ChildState.Idle, 20)),
            ended = listOf(child("1", ChildState.Ended, 10)),
        )
        model.load()
        runCurrent()

        assertEquals(listOf("4", "2"), model.rows.live.ids)
        assertEquals(listOf("1"), model.rows.ended.ids)
        assertFalse(model.rows.failed)
    }

    @Test
    fun `a call's subagents are read and followed with the call, and only that call's updates reach them`() = runTest {
        pages("10", working = listOf(child("3", ChildState.Working, 30, call = "call_1")), call = "call_1")
        val model = model(call = "call_1")

        model.show()
        runCurrent()
        assertEquals(listOf(path("working", call = "call_1"), path("idle", call = "call_1"), path("ended", call = "call_1")), fleet.reads)
        assertEquals(listOf(stream("call_1") to "10"), fleet.subscriptions)

        fleet.update("11", listOf(child("4", ChildState.Working, 40, version = "11", call = "call_2")))
        fleet.update("12", listOf(child("5", ChildState.Working, 50, version = "12", call = "call_1")))
        fleet.update("13", listOf(child("3", ChildState.Ended, 60, version = "13", call = "call_1")))
        runCurrent()

        assertEquals(listOf("5"), model.rows.live.ids)
        assertEquals(listOf("3"), model.rows.ended.ids)
    }

    @Test
    fun `a call's subagents are read again with the call, after a refused resume and after process death`() = runTest {
        pages("10", working = listOf(child("3", ChildState.Working, 30, call = "call_1")), call = "call_1")
        val before = model(call = "call_1")
        before.show()
        runCurrent()

        fleet.stream.trySend(SubscriptionUpdate.Status(SubscriptionStatus.Live))
        fleet.stream.trySend(SubscriptionUpdate.Reset(410))
        runCurrent()
        val pages = before.pagesRead()
        val after = model(restore = pages, call = "call_1")
        after.show()
        runCurrent()

        val scans = fleet.reads.filter { it.startsWith("/agents?") }
        assertEquals(List(3) { listOf("working", "idle", "ended").map { path(it, call = "call_1") } }.flatten(), scans)
        assertEquals(listOf("3"), after.rows.live.ids)
        assertEquals(List(3) { stream("call_1") to "10" }, fleet.subscriptions)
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
    fun `whenever the agent list's stream starts afresh, the parent is read again, and one deleted meanwhile is reported gone`() = runTest {
        val heard = mutableListOf<String?>()
        val rootRestarts = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        SubagentsModel(
            parent = "1",
            read = fleet::read,
            rootRestarts = rootRestarts,
            scope = backgroundScope,
            onParent = { heard += it?.id },
            decoding = UnconfinedTestDispatcher(testScheduler),
        )
        runCurrent()
        fleet.pages["/agents/1"] = { ApiResponse(FleetJson.parseToJsonElement("""{"id":"1","role":"assistant","metadata_version":"3"}"""), "10") }
        rootRestarts.emit(Unit)
        runCurrent()
        assertEquals(listOf<String?>("1"), heard)

        fleet.pages["/agents/1"] = { throw ApiError(404, null, "Not found") }
        rootRestarts.emit(Unit)
        runCurrent()

        assertEquals(listOf("/agents/1", "/agents/1"), fleet.reads)
        assertEquals(listOf("1", null), heard)
    }

    @Test
    fun `reading again reaches as far down as before, and idle rows wait until working ones are all read`() = runTest {
        pages("10", working = listOf(child("3", ChildState.Working, 30)), idle = listOf(child("2", ChildState.Idle, 20)))
        val model = model()
        model.show()
        runCurrent()
        assertEquals(listOf("3", "2"), model.rows.live.ids)

        // A hundred newer working subagents arrived unseen, so 3 is now on the second working page.
        val newer = (100 downTo 1).map { child("${1_000 + it}", ChildState.Working, 1_000L + it) }
        pages("20", idle = listOf(child("2", ChildState.Idle, 20)))
        fleet.page(path("working"), "20", newer, next = "working:1001:1001")
        fleet.page(path("working", "working:1001:1001"), "20", listOf(child("3", ChildState.Working, 30)))
        fleet.update("11")
        fleet.stream.trySend(SubscriptionUpdate.Reset(410))
        runCurrent()

        assertEquals(newer.map { it.id } + listOf("3", "2"), model.rows.live.ids)
        assertEquals(stream() to "20", fleet.subscriptions.last())
    }
}
