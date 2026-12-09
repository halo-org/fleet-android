package org.halo.fleet.sync

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.api.ServerSentEvent
import org.halo.fleet.api.SubscriptionStatus
import org.halo.fleet.api.SubscriptionUpdate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** Connecting, resuming and resetting the agent list against a fake Fleet. */
@OptIn(ExperimentalCoroutinesApi::class)
class AgentCollectionTest {

    private class FakeFleet {
        val pages = mutableMapOf<String, suspend () -> ApiResponse>()
        val reads = mutableListOf<String>()
        val subscriptions = mutableListOf<String?>()
        var stream = Channel<SubscriptionUpdate>(Channel.UNLIMITED)

        fun page(path: String, revision: String, agents: List<AgentSummary>, next: String? = null) {
            pages[path] = { ApiResponse(FleetJson.encodeToJsonElement(AgentsPage.serializer(), AgentsPage(agents, next)), revision) }
        }

        fun fail(path: String) {
            pages[path] = { throw IOException("unreachable") }
        }

        suspend fun read(path: String): ApiResponse {
            reads += path
            // Answers arrive later, as over a network.
            yield()
            return checkNotNull(pages[path]) { "Unexpected read of $path" }()
        }

        fun follow(path: String, after: String?): Flow<SubscriptionUpdate> {
            assertEquals("/agents/subscription", path)
            subscriptions += after
            stream = Channel(Channel.UNLIMITED)
            return stream.receiveAsFlow()
        }

        fun update(id: String, agents: List<AgentSummary> = emptyList(), removed: List<String> = emptyList()) {
            val data = FleetJson.encodeToString(AgentsUpdate.serializer(), AgentsUpdate(agents, removed))
            stream.trySend(ServerSentEvent("update", data, id))
        }
    }

    private val fleet = FakeFleet()

    private fun TestScope.collection() = AgentCollection(
        backgroundScope,
        read = fleet::read,
        follow = fleet::follow,
        decoding = UnconfinedTestDispatcher(testScheduler),
    )

    private fun agent(id: String, version: String, inbox: String = Inbox.PENDING) =
        RootSummary(id = id, version = version, inbox = inbox, role = "test", since = id.toLong(), position = "$inbox:$id:$id")

    private val AgentCollection.ids get() = state.value.agents.all.map { it.id }.sorted()

    @Test
    fun `children read for Trace merge by version and stay out of the list's sections`() = runTest {
        fleet.page(UNSETTLED, "10", listOf(agent("1", "10")))
        val child = agent("2", "12", Inbox.BUSY).under(AgentParent("1", "call-a"))
        fleet.page("/agents?parent=1&limit=100", "12", listOf(child.copy(version = "11")), next = "busy:2:2")
        fleet.page("/agents?parent=1&limit=100&from=busy%3A2%3A2", "12", listOf(agent("3", "12").under(AgentParent("1", "call-b"))))
        val list = collection()
        list.start()
        runCurrent()
        fleet.update("12", listOf(child))
        runCurrent()

        val read = backgroundScope.async { list.loadChildren("1") }
        runCurrent()

        assertTrue(read.await())
        val agents = list.state.value.agents
        assertEquals(listOf("2", "3"), agents.children("1").map { it.id })
        // The page was older than the update, which keeps its version.
        assertEquals("12", agents["2"]?.version)
        assertEquals(listOf("1"), agents.section(Inbox.PENDING).map { it.id })
        assertEquals(emptyList<AgentSummary>(), agents.section(Inbox.BUSY))
    }

    @Test
    fun `children read across a rebuild are dropped and need reading again`() = runTest {
        fleet.page(UNSETTLED, "10", listOf(agent("1", "10")))
        fleet.page("/agents?parent=1&limit=100", "12", listOf(agent("2", "12").under(AgentParent("1", "a"))))
        val list = collection()
        list.start()
        runCurrent()
        val generation = list.state.value.generation

        // The list rebuilds while the children's page is on its way.
        list.reconnect()
        val read = backgroundScope.async { list.loadChildren("1") }
        runCurrent()

        assertFalse(read.await())
        assertEquals(generation + 1, list.state.value.generation)
        assertEquals(emptyList<AgentSummary>(), list.state.value.agents.children("1"))
    }

    @Test
    fun `loads every unsettled page and follows the stream from the first page's revision`() = runTest {
        fleet.page(UNSETTLED, "10", listOf(agent("1", "10")), next = "pending:1:1")
        fleet.page("$UNSETTLED&from=pending%3A1%3A1", "11", listOf(agent("2", "11", Inbox.BUSY)))
        val list = collection()

        list.start()
        runCurrent()

        assertEquals(listOf(UNSETTLED, "$UNSETTLED&from=pending%3A1%3A1"), fleet.reads)
        assertEquals(listOf<String?>("10"), fleet.subscriptions)
        assertEquals(listOf("1", "2"), list.ids)
        assertTrue(list.state.value.complete)
        assertEquals(SubscriptionStatus.Connecting, list.state.value.status)

        fleet.stream.trySend(SubscriptionUpdate.Status(SubscriptionStatus.Live))
        fleet.update("12", listOf(agent("3", "12")))
        runCurrent()

        assertEquals(SubscriptionStatus.Live, list.state.value.status)
        assertEquals(listOf("1", "2", "3"), list.ids)
    }

    @Test
    fun `with nothing unsettled, the first settled page decides whether there are agents at all`() = runTest {
        fleet.page(UNSETTLED, "10", emptyList())
        fleet.page(SETTLED, "10", listOf(agent("4", "10", Inbox.SETTLED)), next = "settled:4:4")
        val list = collection()

        list.start()
        runCurrent()

        assertEquals(listOf(UNSETTLED, SETTLED), fleet.reads)
        assertEquals(SettledPages(loaded = true, more = true), list.state.value.settled)
        assertEquals(listOf("4"), list.ids)
    }

    @Test
    fun `settled agents load when shown, and a page at a time after that`() = runTest {
        fleet.page(UNSETTLED, "10", listOf(agent("1", "10")))
        fleet.page(SETTLED, "10", listOf(agent("4", "10", Inbox.SETTLED)), next = "settled:4:4")
        fleet.page("$SETTLED&from=settled%3A4%3A4", "10", listOf(agent("3", "10", Inbox.SETTLED)))
        val list = collection()
        list.start()
        runCurrent()
        assertFalse(SETTLED in fleet.reads)

        list.showSettled(true)
        runCurrent()
        list.loadSettled()
        runCurrent()
        list.loadSettled()
        runCurrent()

        assertEquals(listOf(UNSETTLED, SETTLED, "$SETTLED&from=settled%3A4%3A4"), fleet.reads)
        assertEquals(SettledPages(loaded = true, more = false), list.state.value.settled)
        assertEquals(listOf("1", "3", "4"), list.ids)
    }

    @Test
    fun `a failed settled page can be retried`() = runTest {
        fleet.page(UNSETTLED, "10", listOf(agent("1", "10")))
        fleet.fail(SETTLED)
        val list = collection()
        list.start()
        runCurrent()

        list.showSettled(true)
        runCurrent()
        assertEquals(SettledPages(failed = true), list.state.value.settled)

        fleet.page(SETTLED, "10", listOf(agent("4", "10", Inbox.SETTLED)))
        list.loadSettled()
        runCurrent()
        assertEquals(SettledPages(loaded = true), list.state.value.settled)
    }

    @Test
    fun `resuming rebuilds the list from the last revision applied and keeps deleted agents`() = runTest {
        fleet.page(UNSETTLED, "10", listOf(agent("1", "10"), agent("2", "10")))
        val list = collection()
        list.start()
        runCurrent()
        fleet.update("12", removed = listOf("1"))
        runCurrent()

        list.stop()
        // A page read from a replica that has not seen the deletion yet.
        fleet.page(UNSETTLED, "11", listOf(agent("1", "10"), agent("2", "10")))
        list.start()
        runCurrent()

        assertEquals(listOf<String?>("10", "12"), fleet.subscriptions)
        assertEquals(listOf("2"), list.ids)
        assertEquals(setOf("1"), list.state.value.agents.deleted)
    }

    @Test
    fun `a reset starts over from a fresh revision and still keeps deleted agents`() = runTest {
        fleet.page(UNSETTLED, "10", listOf(agent("1", "10"), agent("2", "10")))
        val list = collection()
        list.start()
        runCurrent()
        fleet.update("12", removed = listOf("1"))
        runCurrent()

        fleet.page(UNSETTLED, "20", listOf(agent("1", "10"), agent("2", "20")))
        fleet.stream.trySend(SubscriptionUpdate.Reset(410))
        runCurrent()

        assertEquals(listOf<String?>("10", "20"), fleet.subscriptions)
        assertEquals(listOf("2"), list.ids)
    }

    @Test
    fun `each fresh start of the stream is told, and a resumed one is not`() = runTest {
        fleet.page(UNSETTLED, "10", listOf(agent("1", "10")))
        val list = collection()
        var restarts = 0
        backgroundScope.launch { list.restarts.collect { restarts++ } }
        list.start()
        runCurrent()
        assertEquals(1, restarts)

        list.reconnect()
        runCurrent()
        assertEquals(1, restarts)

        fleet.page(UNSETTLED, "20", listOf(agent("1", "20")))
        fleet.stream.trySend(SubscriptionUpdate.Reset(410))
        runCurrent()

        assertEquals(listOf<String?>("10", "10", "20"), fleet.subscriptions)
        assertEquals(2, restarts)
    }

    @Test
    fun `a failure retries the whole list after 5 s, resuming the stream`() = runTest {
        fleet.page(UNSETTLED, "10", listOf(agent("1", "10")), next = "pending:1:1")
        fleet.fail("$UNSETTLED&from=pending%3A1%3A1")
        val list = collection()
        list.start()
        runCurrent()

        assertEquals(SubscriptionStatus.Offline, list.state.value.status)
        assertFalse(list.state.value.complete)
        fleet.page("$UNSETTLED&from=pending%3A1%3A1", "11", emptyList())
        advanceTimeBy(4_999)
        assertEquals(1, fleet.subscriptions.size)

        advanceTimeBy(2)
        assertEquals(listOf<String?>("10", "10"), fleet.subscriptions)
        assertTrue(list.state.value.complete)
    }

    @Test
    fun `reconnecting resumes from the last revision applied, and does nothing while stopped`() = runTest {
        fleet.page(UNSETTLED, "10", listOf(agent("1", "10")))
        val list = collection()
        list.reconnect()
        runCurrent()
        assertEquals(emptyList<String>(), fleet.reads)

        list.start()
        runCurrent()
        fleet.update("12", listOf(agent("2", "12")))
        runCurrent()
        fleet.page(UNSETTLED, "12", listOf(agent("1", "10"), agent("2", "12")))
        list.reconnect()
        runCurrent()

        assertEquals(listOf<String?>("10", "12"), fleet.subscriptions)
        assertEquals(listOf("1", "2"), list.ids)
    }

    @Test
    fun `reports agents deleted elsewhere once`() = runTest {
        fleet.page(UNSETTLED, "10", listOf(agent("1", "10")))
        val list = collection()
        val removals = mutableListOf<List<String>>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { list.removals.collect(removals::add) }
        list.start()
        runCurrent()

        fleet.update("11", removed = listOf("1"))
        fleet.update("12", removed = listOf("1"))
        runCurrent()

        assertEquals(listOf(listOf("1")), removals)
    }

    @Test
    fun `an update without changes moves the stream on and leaves the list as it was`() = runTest {
        fleet.page(UNSETTLED, "10", listOf(agent("1", "10")))
        val list = collection()
        list.start()
        runCurrent()
        val shown = list.state.value

        fleet.stream.trySend(ServerSentEvent("update", "{}", "300"))
        runCurrent()
        assertTrue(shown === list.state.value)

        list.reconnect()
        runCurrent()
        assertEquals(listOf<String?>("10", "300"), fleet.subscriptions)
    }

    @Test
    fun `a root deleted elsewhere takes the subagents known below it`() = runTest {
        val known = KnownAgents()
        val opened = agent("2", "10").under(AgentParent("1", "a"))
        known.remember(AgentDetails(id = "3", parent = AgentParent("2", "b")))
        fleet.page(UNSETTLED, "10", listOf(agent("1", "10"), agent("4", "10")))
        val list = AgentCollection(backgroundScope, fleet::read, fleet::follow, known, decoding = UnconfinedTestDispatcher(testScheduler))
        val removals = mutableListOf<List<String>>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { list.removals.collect(removals::add) }
        list.start()
        runCurrent()
        list.merge(opened)

        // The root's subscription names only the root.
        fleet.update("11", removed = listOf("1"))
        runCurrent()

        assertEquals(listOf(listOf("1", "2", "3")), removals)
        assertEquals(listOf("4"), list.ids)
        assertTrue(list.isDeleted("3"))
    }

    @Test
    fun `after process death, the agents between a subagent and its root are read, so that the root's deletion finds it`() = runTest {
        val known = KnownAgents()
        fleet.page(UNSETTLED, "10", listOf(agent("1", "10")))
        fleet.pages["/agents/2"] = { ApiResponse(FleetJson.encodeToJsonElement(AgentDetails.serializer(), AgentDetails(id = "2", parent = AgentParent("1", "a"))), "10") }
        val list = AgentCollection(backgroundScope, fleet::read, fleet::follow, known, decoding = UnconfinedTestDispatcher(testScheduler))
        val removals = mutableListOf<List<String>>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { list.removals.collect(removals::add) }
        list.start()
        runCurrent()
        // The restored screen read its own agent, 3, which names 2 as its parent.
        known.remember(AgentDetails(id = "3", parent = AgentParent("2", "b")))

        known.rememberAncestors("2", list, fleet::read, UnconfinedTestDispatcher(testScheduler))
        // Everything above 2 is known now, so nothing more is read.
        known.rememberAncestors("2", list, fleet::read, UnconfinedTestDispatcher(testScheduler))
        fleet.update("11", removed = listOf("1"))
        runCurrent()

        assertEquals(1, fleet.reads.count { it == "/agents/2" })
        assertEquals(listOf(listOf("1", "2", "3")), removals)
    }

    @Test
    fun `an agent read after its root was deleted takes the subagents known below it`() = runTest {
        val known = KnownAgents()
        val held = CompletableDeferred<Unit>()
        fleet.page(UNSETTLED, "10", listOf(agent("1", "10")))
        fleet.pages["/agents/2"] = {
            held.await()
            ApiResponse(FleetJson.encodeToJsonElement(AgentDetails.serializer(), AgentDetails(id = "2", parent = AgentParent("1", "a"))), "10")
        }
        val list = AgentCollection(backgroundScope, fleet::read, fleet::follow, known, decoding = UnconfinedTestDispatcher(testScheduler))
        val removals = mutableListOf<List<String>>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { list.removals.collect(removals::add) }
        list.start()
        runCurrent()
        known.remember(AgentDetails(id = "3", parent = AgentParent("2", "b")))
        val reading = backgroundScope.launch { known.rememberAncestors("2", list, fleet::read, UnconfinedTestDispatcher(testScheduler)) }
        runCurrent()

        // The root goes while 2 is on its way, before anything here knows 2 is below it.
        fleet.update("11", removed = listOf("1"))
        runCurrent()
        held.complete(Unit)
        runCurrent()

        assertTrue(reading.isCompleted)
        assertEquals(listOf(listOf("1"), listOf("2", "3")), removals)
        assertEquals(null, known["2"])
    }

    @Test
    fun `an agent between a subagent and its root that Fleet no longer has takes the subagents known below it`() = runTest {
        val known = KnownAgents()
        fleet.page(UNSETTLED, "10", emptyList())
        fleet.pages["/agents/2"] = { throw ApiError(404, null, "Not found") }
        val list = AgentCollection(backgroundScope, fleet::read, fleet::follow, known, decoding = UnconfinedTestDispatcher(testScheduler))
        val removals = mutableListOf<List<String>>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { list.removals.collect(removals::add) }
        list.start()
        runCurrent()
        known.remember(AgentDetails(id = "3", parent = AgentParent("2", "b")))

        known.rememberAncestors("2", list, fleet::read, UnconfinedTestDispatcher(testScheduler))

        assertEquals(listOf(listOf("2", "3")), removals)
    }

    private companion object {
        const val UNSETTLED = "/agents?inbox=unsettled&direction=backward&limit=100"
        const val SETTLED = "/agents?inbox=settled&direction=backward&limit=100"
    }
}
