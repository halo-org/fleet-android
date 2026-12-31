package org.halo.fleet.ui.conversation

import org.halo.fleet.ui.queue.MessagesRead
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.api.FleetApi
import org.halo.fleet.api.TestServer
import org.halo.fleet.session.Session
import okhttp3.OkHttpClient
import java.util.Collections
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.halo.fleet.api.ServerSentEvent
import org.halo.fleet.api.SubscriptionUpdate
import org.halo.fleet.sync.AgentCollection
import org.halo.fleet.sync.input
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Leaving agents and coming back to them, against a fake Fleet. */
@OptIn(ExperimentalCoroutinesApi::class)
class ConversationCacheTest {

    private class FakeFleet {
        val answers = mutableMapOf<String, ApiResponse>()
        val reads = mutableListOf<String>()
        val subscriptions = mutableListOf<Pair<String, String?>>()
        val streams = mutableMapOf<String, Channel<SubscriptionUpdate>>()
        val open = mutableSetOf<String>()

        /** While set, reads wait for it. */
        var gate: CompletableDeferred<Unit>? = null

        suspend fun read(path: String): ApiResponse {
            reads += path
            yield()
            gate?.await()
            return checkNotNull(answers[path]) { "Unexpected read of $path" }
        }

        fun follow(path: String, after: String?): Flow<SubscriptionUpdate> {
            subscriptions += path to after
            return Channel<SubscriptionUpdate>(Channel.UNLIMITED).also { streams[path] = it }.receiveAsFlow()
                .onStart { open += path }
                .onCompletion { open -= path }
        }

        /** Answers the six reads of opening agent [id], whose events are inputs with cursors [cursors]. */
        fun agent(id: String, revision: String, vararg cursors: Int) {
            val base = "/agents/$id"
            answers[base] = ApiResponse(buildJsonObject { put("id", id); put("role", "test"); put("metadata_version", "1") }, revision)
            answers["$base/events?direction=backward&limit=100"] = ApiResponse(JsonArray(cursors.sortedDescending().map { input("$it").raw }), revision)
            answers["$base/messages"] = ApiResponse(JsonArray(emptyList()), revision)
            answers["$base/stash"] = ApiResponse(JsonArray(emptyList()), revision)
            answers["$base/activity"] = ApiResponse(buildJsonObject { put("turn", "idle") }, revision)
            answers["$base/tool-calls"] = ApiResponse(JsonArray(emptyList()), revision)
        }

        fun send(id: String, update: SubscriptionUpdate) {
            streams.getValue(updates(id)).trySend(update)
        }

        fun update(id: String, revision: String, cursor: Int) {
            val data = buildJsonObject { put("events", JsonArray(listOf(input("$cursor").raw))) }
            send(id, ServerSentEvent("update", data.toString(), revision))
        }

        fun readsOf(id: String) = reads.count { it.startsWith("/agents/$id") }

        fun following(id: String) = updates(id) in open
    }

    /** An agent's screen, which holds its model until [leave]. */
    private class Screen(private val store: ViewModelStore, val model: ConversationModel) {
        val keys get() = model.chat.history.map { it.key }

        fun leave() {
            model.stop()
            store.clear()
        }
    }

    private val fleet = FakeFleet()
    private val positions = ReadingPositions()

    private fun TestScope.agents() = AgentCollection(backgroundScope, read = { error("unused") }, follow = { _, _ -> emptyFlow() })

    private fun TestScope.cache(
        agents: AgentCollection = agents(),
        maxAgents: Int = ConversationCache.MAX_AGENTS,
        maxEvents: Int = ConversationCache.MAX_EVENTS,
    ) = ConversationCache(
        backgroundScope,
        fleet::follow,
        agents,
        positions,
        UnconfinedTestDispatcher(testScheduler),
        maxAgents = maxAgents,
        maxEvents = maxEvents,
    ).also { it.start() }

    /** Shows agent [id], without waiting for anything to happen. */
    private fun TestScope.show(id: String, cache: ConversationCache, agents: AgentCollection = agents()): Screen {
        val store = ViewModelStore()
        val scope = CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext.job))
        val factory = viewModelFactory {
            initializer {
                ConversationModel(
                    agent = id,
                    call = null,
                    read = fleet::read,
                    follow = fleet::follow,
                    agents = agents,
                    positions = positions,
                    onStreamStatus = {},
                    retries = MutableSharedFlow(),
                    scope = scope,
                    decoding = UnconfinedTestDispatcher(testScheduler),
                    cache = cache,
                )
            }
        }
        val model = ViewModelProvider.create(store, factory)[ConversationModel::class]
        model.start()
        return Screen(store, model)
    }

    /** Opens agent [id] and leaves it once it has loaded. */
    private fun TestScope.visit(id: String, cache: ConversationCache, agents: AgentCollection = agents()) {
        val screen = show(id, cache, agents)
        runCurrent()
        screen.leave()
        runCurrent()
    }

    @Test
    fun `an agent opened again shows at once and resumes after the revision it held`() = runTest {
        val cache = cache()
        fleet.agent("7", "10", 1)
        val first = show("7", cache)
        runCurrent()
        fleet.update("7", "14", 2)
        runCurrent()
        first.leave()
        runCurrent()
        cache.stop()
        runCurrent()

        val again = show("7", cache)

        assertEquals(LoadState.Ready, again.model.chat.load)
        assertEquals(listOf("event:1", "event:2"), again.keys)
        runCurrent()
        // The conversation is not read again. Whether it has subagents is, as it had none.
        assertEquals(6, fleet.reads.count { !it.startsWith("/agents?parent=") })
        assertEquals("/agents/7/subscription" to "14", fleet.subscriptions.last { it.first == updates("7") })
        assertEquals(previews("7") to null, fleet.subscriptions.last())
    }

    @Test
    fun `a call's count of its subagents stays with the cached conversation, and the resumed stream raises it`() = runTest {
        val cache = cache()
        fleet.agent("7", "10", 1)
        fun call(subagents: Int) = buildJsonObject {
            put("status", "pending")
            put("id", "a")
            put("tool", "delegate")
            put("is_async", true)
            put("subagents", subagents)
        }
        fun count(revision: String, subagents: Int) =
            fleet.send("7", ServerSentEvent("update", buildJsonObject { put("tool_calls", JsonArray(listOf(call(subagents)))) }.toString(), revision))
        fleet.answers["/agents/7/tool-calls"] = ApiResponse(JsonArray(listOf(call(2))), "10")
        visit("7", cache)
        count("12", 3)
        runCurrent()
        cache.stop()
        runCurrent()

        val again = show("7", cache)
        again.model.showTrace(true)
        runCurrent()
        assertEquals(3L, again.model.trace.running.single().subagents)
        assertEquals(6, fleet.readsOf("7"))
        assertEquals(updates("7") to "12", fleet.subscriptions.last { it.first == updates("7") })

        // An update from before the count it holds, as a resumed stream can replay, leaves it; a newer one raises it.
        count("11", 2)
        runCurrent()
        assertEquals(3L, again.model.trace.running.single().subagents)
        count("13", 4)
        runCurrent()
        assertEquals(4L, again.model.trace.running.single().subagents)
    }

    @Test
    fun `updates that arrive while an agent stays live are there on return without reading it`() = runTest {
        val cache = cache()
        fleet.agent("7", "10", 1)
        visit("7", cache)
        assertEquals(listOf("7"), cache.live)
        assertEquals(updates("7") to "10", fleet.subscriptions.last())
        assertFalse(previews("7") in fleet.open)

        fleet.update("7", "12", 2)
        runCurrent()
        val again = show("7", cache)
        runCurrent()

        assertEquals(listOf("event:1", "event:2"), again.keys)
        assertEquals(6, fleet.readsOf("7"))
        assertEquals(updates("7") to "12", fleet.subscriptions.last { it.first == updates("7") })
        assertEquals(emptyList<String>(), cache.live)
    }

    @Test
    fun `a 410 reset while live reads the agent again on return, showing what it had until then`() = runTest {
        val cache = cache()
        fleet.agent("7", "10", 1)
        visit("7", cache)
        fleet.send("7", SubscriptionUpdate.Reset(410))
        runCurrent()
        assertFalse(fleet.following("7"))

        fleet.agent("7", "30", 1, 2, 3)
        fleet.gate = CompletableDeferred()
        val again = show("7", cache)
        runCurrent()
        assertEquals(11, fleet.readsOf("7"))
        assertEquals(LoadState.Ready, again.model.chat.load)
        assertEquals(listOf("event:1"), again.keys)

        fleet.gate?.complete(Unit)
        runCurrent()
        assertEquals(listOf("event:1", "event:2", "event:3"), again.keys)
        assertEquals(updates("7") to "30", fleet.subscriptions.last { it.first == updates("7") })
    }

    @Test
    fun `a 400 reset on screen reads the agent again, showing what it had until then`() = runTest {
        val cache = cache()
        fleet.agent("7", "10", 1)
        val screen = show("7", cache)
        runCurrent()

        // As when Fleet restarted without its store, and the revision held is ahead of it.
        fleet.agent("7", "3", 4)
        fleet.gate = CompletableDeferred()
        fleet.send("7", SubscriptionUpdate.Reset(400))
        runCurrent()
        assertEquals(LoadState.Ready, screen.model.chat.load)
        assertEquals(listOf("event:1"), screen.keys)

        fleet.gate?.complete(Unit)
        runCurrent()
        assertEquals(listOf("event:4"), screen.keys)
        assertEquals(updates("7") to "3", fleet.subscriptions.last { it.first == updates("7") })
    }

    @Test
    fun `a read after changes to the queue outlasts an older read of the agent read again meanwhile`() = runTest {
        val cache = cache()
        fleet.agent("7", "10", 1)
        val queued = buildJsonObject {
            put("status", "pending")
            put("id", "40")
            put("position", "1")
            put("mode", "queue")
            put("content", JsonArray(emptyList()))
        }
        fleet.answers["/agents/7/messages"] = ApiResponse(JsonArray(listOf(queued)), "10")
        val screen = show("7", cache)
        runCurrent()
        assertEquals(listOf("40"), screen.model.chat.queued.map { it.id })

        fleet.gate = CompletableDeferred()
        fleet.send("7", SubscriptionUpdate.Reset(400))
        runCurrent()
        // Removing message 40 is confirmed while the agent is read again, by reads from before it.
        cache.readMessages("7", MessagesRead(emptyList(), "15"))
        runCurrent()
        assertEquals(emptyList<String>(), screen.model.chat.queued.map { it.id })

        fleet.gate?.complete(Unit)
        runCurrent()
        assertEquals(emptyList<String>(), screen.model.chat.queued.map { it.id })
    }

    @Test
    fun `forgets the least recently viewed agents beyond the limit, but not open or live ones`() = runTest {
        val cache = cache(maxAgents = 3)
        for (id in 1..5) fleet.agent("$id", "10", 1)
        val held = show("1", cache)
        runCurrent()
        // Another screen covers the first, which stays in the back stack.
        held.model.stop()

        for (id in 2..5) visit("$id", cache)

        assertEquals(listOf("1", "4", "5"), cache.cached)
        assertEquals(listOf("4", "5"), cache.live)
        assertFalse(fleet.following("2"))
        assertFalse(fleet.following("3"))
    }

    @Test
    fun `forgets the least recently viewed agents beyond the event budget`() = runTest {
        val cache = cache(maxEvents = 5)
        fleet.agent("1", "10", 1, 2, 3)
        fleet.agent("2", "10", 1, 2)
        fleet.agent("3", "10", 1, 2)
        visit("1", cache)
        visit("2", cache)
        assertEquals(listOf("1", "2"), cache.cached)

        val open = show("3", cache)
        runCurrent()

        // The open agent and the two live ones stay, even over the budget.
        assertEquals(listOf("1", "2", "3"), cache.cached)
        visit("1", cache)
        open.leave()
        runCurrent()
        assertEquals(listOf("3", "1"), cache.cached)
    }

    @Test
    fun `an agent opened again after it was forgotten is read again`() = runTest {
        val cache = cache(maxAgents = 1)
        fleet.agent("1", "10", 1)
        fleet.agent("2", "10", 1)
        visit("1", cache)
        visit("2", cache)
        cache.stop()
        runCurrent()

        val again = show("1", cache)
        assertEquals(LoadState.Loading(), again.model.chat.load)
        runCurrent()

        assertEquals(12, fleet.readsOf("1"))
        assertEquals(LoadState.Ready, again.model.chat.load)
    }

    @Test
    fun `a deleted agent is forgotten and stops following`() = runTest {
        val agents = agents()
        val cache = cache(agents)
        fleet.agent("7", "10", 1)
        visit("7", cache, agents)
        assertTrue(fleet.following("7"))

        agents.deleteTree("7", null)
        runCurrent()

        assertEquals(emptyList<String>(), cache.cached)
        assertFalse(fleet.following("7"))
    }

    @Test
    fun `a 404 while live deletes the agent`() = runTest {
        val agents = agents()
        val cache = cache(agents)
        fleet.agent("7", "10", 1)
        visit("7", cache, agents)

        fleet.send("7", SubscriptionUpdate.Reset(404))
        runCurrent()

        assertTrue(agents.isDeleted("7"))
        assertEquals(emptyList<String>(), cache.cached)
        val again = show("7", cache, agents)
        runCurrent()
        assertEquals(LoadState.Deleted, again.model.chat.load)
        assertEquals(6, fleet.readsOf("7"))
    }

    @Test
    fun `leaving the foreground stops every stream and returning resumes them`() = runTest {
        val cache = cache()
        fleet.agent("1", "10", 1)
        fleet.agent("2", "10", 1)
        visit("1", cache)
        fleet.update("1", "11", 2)
        val open = show("2", cache)
        runCurrent()
        assertEquals(setOf(updates("1"), updates("2"), previews("2")), fleet.open)

        // As the activity stops: the screen first, then the session.
        open.model.stop()
        cache.stop()
        runCurrent()
        assertEquals(emptySet<String>(), fleet.open)

        cache.start()
        open.model.start()
        runCurrent()
        assertEquals(setOf(updates("1"), updates("2"), previews("2")), fleet.open)
        assertEquals(updates("1") to "11", fleet.subscriptions.last { it.first == updates("1") })
        // The stream handed over in between never connected.
        assertEquals(2, fleet.subscriptions.count { it.first == updates("2") })
    }

    @Test
    fun `an agent opened again resumes its stream over HTTP after the revision it held`() = runBlocking {
        val server = TestServer()
        val session = Session(server.address, "0123456789abcdef0123456789abcdef")
        val api = FleetApi(lazyOf(OkHttpClient()))
        val streams = LinkedBlockingQueue<TestServer.Exchange>()
        val requests = Collections.synchronizedList(mutableListOf<String>())
        val serving = thread(isDaemon = true) {
            while (true) {
                val exchange = try {
                    server.poll(50) ?: continue
                } catch (_: InterruptedException) {
                    break
                }
                val path = exchange.path
                requests += "$path ${exchange.headers["last-event-id"]}"
                val revision = mapOf("Read-Revision" to "10")
                when {
                    path.endsWith("/subscription") -> {
                        exchange.stream()
                        if (!path.contains("preview")) streams.put(exchange)
                    }
                    path.contains("/events") -> exchange.respond(200, JsonArray(listOf(input("1").raw)).toString(), headers = revision)
                    path.endsWith("/messages") || path.endsWith("/tool-calls") || path.endsWith("/stash") -> exchange.respond(200, "[]", headers = revision)
                    path.endsWith("/activity") -> exchange.respond(200, """{"turn":"idle"}""", headers = revision)
                    else -> exchange.respond(200, """{"id":"7","role":"test","metadata_version":"1"}""", headers = revision)
                }
            }
        }
        val scope = CoroutineScope(coroutineContext + Job())
        val agents = AgentCollection(scope, read = { error("unused") }, follow = { _, _ -> emptyFlow() })
        val follow = { path: String, after: String? -> api.subscribe(session, path, after) }
        val cache = ConversationCache(scope, follow, agents, positions).also { it.start() }

        fun open(): Screen {
            val store = ViewModelStore()
            val factory = viewModelFactory {
                initializer {
                    ConversationModel(
                        agent = "7",
                        call = null,
                        read = { api.request(session, it) },
                        follow = follow,
                        agents = agents,
                        positions = positions,
                        onStreamStatus = {},
                        retries = emptyFlow(),
                        scope = CoroutineScope(scope.coroutineContext + Job(scope.coroutineContext.job)),
                        cache = cache,
                    )
                }
            }
            return Screen(store, ViewModelProvider.create(store, factory)[ConversationModel::class].also { it.start() })
        }

        suspend fun nextStream() = withContext(Dispatchers.IO) { checkNotNull(streams.poll(10, TimeUnit.SECONDS)) }

        fun update(stream: TestServer.Exchange, revision: String, cursor: Int) =
            stream.write("id: $revision\nevent: update\ndata: {\"events\":[${input("$cursor").raw}]}\n\n")

        try {
            val first = open()
            update(nextStream(), "14", 2)
            withTimeout(10.seconds) { while (first.keys.size < 2) delay(10) }
            first.leave()

            // Kept live, it resumes after the update it applied.
            update(nextStream(), "15", 3)
            withTimeout(10.seconds) { while (!applied(cache, "15")) delay(10) }
            cache.stop()
            val again = open()

            assertEquals(LoadState.Ready, again.model.chat.load)
            assertEquals(listOf("event:1", "event:2"), again.keys)
            nextStream()
            withTimeout(10.seconds) { while (again.keys.size < 3) delay(10) }
            val subscriptions = requests.filter { it.startsWith("/agents/7/subscription") }
            assertEquals(listOf("/agents/7/subscription 10", "/agents/7/subscription 14", "/agents/7/subscription 15"), subscriptions)
            assertEquals(6, requests.count { !it.contains("subscription") && !it.startsWith("/agents?parent=") })
            again.leave()
        } finally {
            scope.cancel()
            serving.interrupt()
            server.close()
        }
    }

    /** Whether the conversation the cache holds for agent 7 has applied [revision]. */
    private fun applied(cache: ConversationCache, revision: String): Boolean {
        val entry = cache.take("7")
        cache.release(entry)
        return entry.revision == revision
    }

    private companion object {
        fun updates(id: String) = "/agents/$id/subscription"

        fun previews(id: String) = "/agents/$id/preview/subscription"
    }
}
