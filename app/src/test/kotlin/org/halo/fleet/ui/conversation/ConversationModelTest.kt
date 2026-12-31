package org.halo.fleet.ui.conversation

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.api.ServerSentEvent
import org.halo.fleet.api.SubscriptionStatus
import org.halo.fleet.api.SubscriptionUpdate
import org.halo.fleet.sync.AgentCollection
import org.halo.fleet.sync.Event
import org.halo.fleet.sync.EventPayload
import org.halo.fleet.sync.KnownAgents
import org.halo.fleet.sync.input
import org.halo.fleet.sync.deleted
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.seconds
import org.halo.fleet.sync.event
import java.io.IOException

/** Opening, following, resetting and paging one agent's conversation against a fake Fleet. */
@OptIn(ExperimentalCoroutinesApi::class)
class ConversationModelTest {

    private class FakeFleet {
        val answers = mutableMapOf<String, () -> ApiResponse>()
        val reads = mutableListOf<String>()
        val subscriptions = mutableListOf<Pair<String, String?>>()
        val streams = mutableMapOf<String, Channel<SubscriptionUpdate>>()
        var open = 0

        suspend fun read(path: String): ApiResponse {
            // Whether the agent has subagents is TraceModelTest's concern, and none are here.
            if (path.startsWith("/agents?parent=")) return ApiResponse(buildJsonObject { put("agents", JsonArray(emptyList())) }, "1")
            reads += path
            // Answers arrive later, as over a network.
            yield()
            return checkNotNull(answers[path]) { "Unexpected read of $path" }()
        }

        fun follow(path: String, after: String?): Flow<SubscriptionUpdate> {
            subscriptions += path to after
            return Channel<SubscriptionUpdate>(Channel.UNLIMITED).also { streams[path] = it }.receiveAsFlow()
                .onStart { open++ }
                .onCompletion { open-- }
        }

        fun answer(path: String, revision: String, data: JsonElement) {
            answers[path] = { ApiResponse(data, revision) }
        }

        fun fail(path: String, status: Int? = null) {
            answers[path] = { throw if (status == null) IOException("unreachable") else ApiError(status, null, "Failed") }
        }

        /** Answers the five reads of opening agent 7. */
        fun agent(events: List<Event>, revisions: List<String> = listOf("10", "10", "10", "10", "10")) {
            answer(BASE, revisions[0], details("7"))
            answer(FIRST_PAGE, revisions[1], page(events))
            answer("$BASE/messages", revisions[2], JsonArray(emptyList()))
            answer("$BASE/activity", revisions[3], buildJsonObject { put("turn", "idle") })
            answer("$BASE/tool-calls", revisions[4], JsonArray(emptyList()))
            fail("$BASE/stash", 404)
        }

        fun update(id: String, events: List<Event>) {
            val data = buildJsonObject { put("events", page(events)) }
            streams.getValue(UPDATES).trySend(ServerSentEvent("update", data.toString(), id))
        }
    }

    private val fleet = FakeFleet()
    private val retries = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val statuses = mutableListOf<SubscriptionStatus?>()
    private val positions = ReadingPositions()

    private fun TestScope.agents() = AgentCollection(backgroundScope, read = { error("unused") }, follow = { _, _ -> emptyFlow() }, known = known)

    private var missing = 0

    private val known = KnownAgents()

    private fun TestScope.model(
        call: String? = null,
        agents: AgentCollection = agents(),
        cache: ConversationCache = ConversationCache(backgroundScope, fleet::follow, agents, positions, UnconfinedTestDispatcher(testScheduler)),
    ) = ConversationModel(
        cache = cache,
        agent = "7",
        call = call,
        read = fleet::read,
        follow = fleet::follow,
        agents = agents,
        positions = positions,
        onStreamStatus = { statuses += it },
        retries = retries,
        scope = backgroundScope,
        onMissing = { missing++ },
        known = known,
        decoding = UnconfinedTestDispatcher(testScheduler),
    )

    private val ConversationModel.keys get() = chat.history.map { it.key }

    @Test
    fun `a cache deletion while stopped invalidates a retained chat's earlier messages`() = runTest {
        val agents = agents()
        val cache = ConversationCache(backgroundScope, fleet::follow, agents, positions, UnconfinedTestDispatcher(testScheduler))
        fleet.agent(page(200, 299))
        val model = model(agents = agents, cache = cache)
        model.start()
        cache.start()
        runCurrent()
        val event = input("7")
        model.chat.earlier = HistorySpan(listOf(event to chatItems(event)), "7", "106")
        model.leave(ReadingPosition(false, key = "event:7"))
        model.stop()
        runCurrent()
        fleet.update("11", listOf(deleted("7")))
        runCurrent()
        model.start()
        runCurrent()
        assertTrue(UPDATES to "11" in fleet.subscriptions)
        assertNull(model.chat.earlier)
        assertEquals(model.keys, model.chat.timeline.map { it.key })
    }

    @Test
    fun `a jump leaves the normal chat position for Trace and resume`() = runTest {
        val model = model()
        val saved = ReadingPosition(false, key = "event:150", offset = 13, cursor = "150")
        model.chat.position = { saved }
        model.chat.earlier = HistorySpan(emptyList(), "12", "70")
        model.showTrace(true)
        assertEquals("150", model.trace.restore?.cursor)
        model.trace.position = { ReadingPosition(false, cursor = "150") }
        model.showTrace(false)
        assertEquals(saved.copy(cursor = "150"), model.chat.restore)
        model.stop()
        assertEquals(saved, model.chat.restore)
    }

    @Test
    fun `reads five resources at once and follows after the smallest revision`() = runTest {
        fleet.agent(listOf(reply("2", "Hi"), input("1")), revisions = listOf("12", "11", "9", "13", "10"))
        val model = model()

        model.start()
        runCurrent()

        assertEquals(listOf(BASE, FIRST_PAGE, "$BASE/messages", "$BASE/activity", "$BASE/tool-calls", "$BASE/stash"), fleet.reads)
        assertNull(model.chat.stash)
        assertEquals(listOf(UPDATES to "9", PREVIEWS to null), fleet.subscriptions)
        assertEquals(LoadState.Ready, model.chat.load)
        assertEquals(listOf("event:1", "event:2"), model.keys)
        assertEquals(OlderHistory.None, model.chat.older)
    }

    @Test
    fun `stash reads and replayed updates are ordered by revision separately from pending messages`() = runTest {
        fleet.agent(listOf(input("1")))
        val one = """{"status":"stashed","id":"1","position":"9","content":[{"type":"text","text":"Later"}]}"""
        val two = """{"status":"stashed","id":"2","position":"11","content":[{"type":"text","text":"Newest"}]}"""
        val json = org.halo.fleet.sync.FleetJson
        fleet.answer("$BASE/stash", "12", json.parseToJsonElement("[$one]"))
        val model = model()
        model.start()
        runCurrent()
        assertEquals("Later", model.chat.stash!!.single().text)
        fun update(revision: String, delta: String) {
            fleet.streams.getValue(UPDATES).trySend(ServerSentEvent("update", """{"stash":[$delta]}""", revision))
            runCurrent()
        }
        update("11", two)
        assertEquals(listOf("1"), model.chat.stash!!.map { it.id })
        update("13", two)
        assertEquals(listOf("2", "1"), model.chat.stash!!.map { it.id })
        update("14", """{"status":"deleted","id":"1"}""")
        model.stop()
        model.start()
        runCurrent()
        update("13", one)
        assertEquals(listOf("2"), model.chat.stash!!.map { it.id })
        assertTrue(model.chat.queued.isEmpty())
        assertEquals(listOf("event:1"), model.keys)
        assertTrue(UPDATES to "14" in fleet.subscriptions)
    }

    @Test
    fun `rate limiting discovery is temporary and does not restart chat`() = runTest {
        fleet.agent(emptyList())
        fleet.fail("$BASE/stash", 429)
        val model = model()
        model.start()
        runCurrent()
        assertNull(model.chat.stash)
        assertEquals(LoadState.Ready, model.chat.load)
        fleet.answer("$BASE/stash", "12", JsonArray(emptyList()))
        advanceTimeBy(1_001)
        assertTrue(model.chat.stash!!.isEmpty())
        assertEquals(1, fleet.reads.count { it == BASE })
    }

    @Test
    fun `405 leaves stash unavailable and chat ready`() = runTest {
        fleet.agent(emptyList())
        fleet.fail("$BASE/stash", 405)
        val model = model()
        model.start()
        runCurrent()
        assertNull(model.chat.stash)
        assertEquals(LoadState.Ready, model.chat.load)
    }

    @Test
    fun `applies updates and reports the stream's status once loaded`() = runTest {
        fleet.agent(listOf(input("1")))
        val model = model()
        model.start()
        runCurrent()

        fleet.streams.getValue(UPDATES).trySend(SubscriptionUpdate.Status(SubscriptionStatus.Live))
        fleet.update("11", listOf(reply("2", "Hello")))
        runCurrent()

        assertEquals(listOf("event:1", "event:2"), model.keys)
        assertEquals(listOf<SubscriptionStatus?>(SubscriptionStatus.Live), statuses)

        model.stop()
        assertEquals(listOf(SubscriptionStatus.Live, null), statuses)
    }

    @Test
    fun `a message that arrives live keeps rising through the next update, for a second`() = runTest {
        fleet.agent(listOf(input("1")))
        val model = model()
        model.start()
        runCurrent()

        fleet.update("11", listOf(reply("2", "Hello")))
        runCurrent()
        assertEquals(setOf("event:2"), model.chat.rising)
        fleet.update("12", listOf(event("3", EventPayload.TOOL_RESULT)))
        runCurrent()
        assertEquals(setOf("event:2"), model.chat.rising)

        advanceTimeBy(1.seconds)
        runCurrent()
        assertEquals(emptySet<String>(), model.chat.rising)
    }

    @Test
    fun `leaving the agent closes both of its streams`() = runTest {
        fleet.agent(listOf(input("1")))
        val model = model()
        model.start()
        runCurrent()
        assertEquals(2, fleet.open)

        model.stop()
        runCurrent()

        assertEquals(0, fleet.open)
    }

    @Test
    fun `starting again resumes the stream after the last revision applied`() = runTest {
        fleet.agent(listOf(input("1")))
        val model = model()
        model.start()
        runCurrent()
        fleet.update("14", listOf(reply("2", "Hello")))
        runCurrent()

        model.stop()
        model.start()
        runCurrent()

        assertEquals(6, fleet.reads.size)
        assertEquals(listOf(UPDATES to "10", PREVIEWS to null, UPDATES to "14", PREVIEWS to null), fleet.subscriptions)
    }

    @Test
    fun `streams a preview and clears it when its stream goes offline`() = runTest {
        fleet.agent(listOf(input("1")))
        val model = model()
        model.start()
        runCurrent()
        val previews = fleet.streams.getValue(PREVIEWS)

        previews.trySend(ServerSentEvent("preview", """{"status":"streaming","input_cursor":"1","output":[]}""", null))
        previews.trySend(ServerSentEvent("preview_block", """{"index":0,"type":"text"}""", null))
        previews.trySend(ServerSentEvent("preview_text", "Thinking aloud", null))
        runCurrent()
        assertEquals(listOf(ChatItem.PREVIEW), model.chat.preview.map { it.key })
        assertNull(model.chat.status.indicator)

        previews.trySend(SubscriptionUpdate.Status(SubscriptionStatus.Offline))
        runCurrent()
        assertTrue(model.chat.preview.isEmpty())
    }

    @Test
    fun `a 404 reset means the agent was deleted, with its tree`() = runTest {
        fleet.agent(listOf(input("1")))
        val agents = agents()
        val model = model(agents = agents)
        model.start()
        runCurrent()

        fleet.streams.getValue(UPDATES).trySend(SubscriptionUpdate.Reset(404))
        runCurrent()

        assertEquals(LoadState.Deleted, model.chat.load)
        assertTrue(agents.isDeleted("7"))
        assertEquals(6, fleet.reads.size)
        assertEquals(null, statuses.last())
    }

    @Test
    fun `any other reset loads the conversation again`() = runTest {
        fleet.agent(listOf(input("1")))
        val model = model()
        model.start()
        runCurrent()

        fleet.agent(listOf(reply("2", "Later"), input("1")), revisions = listOf("20", "20", "20", "20", "20"))
        fleet.streams.getValue(UPDATES).trySend(SubscriptionUpdate.Reset(410))
        runCurrent()

        assertEquals(12, fleet.reads.size)
        assertEquals(UPDATES to "20", fleet.subscriptions[2])
        assertEquals(listOf("event:1", "event:2"), model.keys)
        assertEquals(LoadState.Ready, model.chat.load)
    }

    @Test
    fun `a reset cannot combine a new index with the history still on screen`() = runTest {
        fleet.agent(listOf(input("2"), input("1")))
        val model = model()
        model.start()
        runCurrent()
        fleet.agent(listOf(input("1")))
        val answer = fleet.answers.getValue(FIRST_PAGE)
        fleet.answers[FIRST_PAGE] = {
            assertEquals(listOf("event:1", "event:2"), model.keys)
            assertEquals(false, model.navigation.historyReady)
            answer()
        }
        fleet.streams.getValue(UPDATES).trySend(SubscriptionUpdate.Reset(410))
        runCurrent()
        assertEquals(listOf("event:1"), model.keys)
        assertTrue(model.navigation.historyReady)
    }

    @Test
    fun `an agent already deleted is not read`() = runTest {
        val agents = agents()
        agents.deleteTree("7", null)
        val model = model(agents = agents)

        model.start()
        runCurrent()

        assertEquals(LoadState.Deleted, model.chat.load)
        assertEquals(emptyList<String>(), fleet.reads)
    }

    @Test
    fun `a missing agent and other failures offer Retry`() = runTest {
        fleet.agent(listOf(input("1")))
        fleet.fail(BASE, 404)
        val model = model()
        model.start()
        runCurrent()
        assertEquals(LoadState.Failed(notFound = true), model.chat.load)
        // A message waiting for an agent Fleet cannot find is dropped.
        assertEquals(1, missing)

        fleet.fail(BASE)
        model.reload()
        runCurrent()
        assertEquals(LoadState.Failed(notFound = false), model.chat.load)
        assertEquals(1, missing)

        fleet.agent(listOf(input("1")))
        model.reload()
        runCurrent()
        assertEquals(LoadState.Ready, model.chat.load)
    }

    @Test
    fun `Retry now reloads a conversation that has not loaded`() = runTest {
        fleet.agent(listOf(input("1")))
        fleet.fail(BASE)
        val model = model()
        model.start()
        runCurrent()

        fleet.agent(listOf(input("1")))
        retries.tryEmit(Unit)
        runCurrent()
        assertEquals(LoadState.Ready, model.chat.load)

        // Once loaded, the streams reconnect by themselves.
        retries.tryEmit(Unit)
        runCurrent()
        assertEquals(11, fleet.reads.size)
    }

    @Test
    fun `says it is loading only after a second`() = runTest {
        val model = ConversationModel(
            agent = "7",
            call = null,
            read = { awaitCancellation() },
            follow = fleet::follow,
            agents = agents(),
            positions = positions,
            onStreamStatus = {},
            retries = retries,
            scope = backgroundScope,
            decoding = UnconfinedTestDispatcher(testScheduler),
        )

        model.start()
        advanceTimeBy(999)
        assertEquals(LoadState.Loading(slow = false), model.chat.load)
        advanceTimeBy(2)
        assertEquals(LoadState.Loading(slow = true), model.chat.load)
    }

    @Test
    fun `loads earlier pages a page at a time`() = runTest {
        fleet.agent(page(101, 200))
        fleet.answer("$FIRST_PAGE&from=101", "12", JsonArray(pageEvents(1, 100)))
        val model = model()
        model.start()
        runCurrent()
        assertEquals(OlderHistory.Available, model.chat.older)
        assertEquals(100, model.chat.history.size)

        model.loadOlder()
        assertEquals(OlderHistory.Loading, model.chat.older)
        runCurrent()

        assertEquals("$FIRST_PAGE&from=101", fleet.reads.last())
        assertEquals(200, model.chat.history.size)
        assertEquals("event:1", model.chat.history.first().key)
        // A full page might have more before it.
        assertEquals(OlderHistory.Available, model.chat.older)

        fleet.answer("$FIRST_PAGE&from=1", "12", JsonArray(emptyList()))
        model.loadOlder()
        runCurrent()
        assertEquals(OlderHistory.None, model.chat.older)
    }

    @Test
    fun `a failed earlier page can be retried`() = runTest {
        fleet.agent(page(101, 200))
        fleet.fail("$FIRST_PAGE&from=101")
        val model = model()
        model.start()
        runCurrent()

        model.loadOlder()
        runCurrent()
        assertEquals(OlderHistory.Failed, model.chat.older)

        fleet.answer("$FIRST_PAGE&from=101", "12", JsonArray(pageEvents(51, 100)))
        model.loadOlder()
        runCurrent()
        assertEquals(OlderHistory.None, model.chat.older)
        assertEquals("51", model.chat.lastPageFrom)
        assertEquals(false, model.chat.partialHistory)
        assertEquals(150, model.chat.history.size)
    }

    @Test
    fun `opened at a tool call, it loads history back to the call`() = runTest {
        fleet.agent(page(201, 300))
        fleet.answer("$FIRST_PAGE&from=201", "10", JsonArray(pageEvents(101, 200)))
        fleet.answer("$FIRST_PAGE&from=101", "10", JsonArray(listOf(toolCall("100", "call-1").raw) + pageEvents(1, 99)))
        val model = model(call = "call-1")

        model.start()
        runCurrent()

        assertEquals(listOf(FIRST_PAGE, "$FIRST_PAGE&from=201", "$FIRST_PAGE&from=101"), fleet.reads.filter { it.contains("events") })
        assertEquals(LoadState.Ready, model.chat.load)
        assertEquals(OlderHistory.Available, model.chat.older)
        // It opens in Trace, with the call's details open and its row in view.
        assertTrue(model.trace.showing)
        assertEquals("tool:call-1", model.trace.selected)
        assertEquals(ReadingPosition(end = false, key = "tool:call-1", focusRow = true), model.trace.restore)
        assertTrue(model.trace.rows.any { it.key == "tool:call-1" })
    }

    @Test
    fun `reopening loads back as far as the reader had and restores their place`() = runTest {
        positions["7"] = ReadingPosition(end = false, key = "event:120", offset = 30, oldest = "101")
        fleet.agent(page(201, 300))
        fleet.answer("$FIRST_PAGE&from=201", "10", JsonArray(pageEvents(101, 200)))
        val model = model()

        model.start()
        runCurrent()

        assertEquals(200, model.chat.history.size)
        assertEquals("event:120", model.chat.restore?.key)

        model.leave(ReadingPosition(end = true))
        assertEquals(ReadingPosition(end = true, oldest = "101"), positions["7"])
    }

    @Test
    fun `a parent the list does not hold is read once to name it`() = runTest {
        fleet.agent(listOf(input("1")))
        fleet.answer(BASE, "10", buildJsonObject {
            put("id", "7")
            put("role", "test")
            put("metadata_version", "1")
            putJsonObject("parent") {
                put("agent", "5")
                put("call", "call_1")
            }
        })
        fleet.answer("/agents/5", "10", buildJsonObject {
            put("id", "5")
            put("title", "Check auth")
            put("metadata_version", "4")
        })
        val model = model()
        model.start()
        runCurrent()
        fleet.update("11", listOf(reply("2", "Hello")))
        runCurrent()

        assertEquals(1, fleet.reads.count { it == "/agents/5" })
        assertEquals("Check auth", known["5"]?.title)
        assertEquals("5", known["7"]?.parent?.agent)
        assertEquals(listOf("event:1", "event:2"), model.keys)
    }

    @Test
    fun `a parent Fleet no longer has takes this agent with it, as a subagent goes only with its root`() = runTest {
        fleet.agent(listOf(input("1")))
        fleet.answer(BASE, "10", buildJsonObject {
            put("id", "7")
            put("role", "test")
            put("metadata_version", "1")
            putJsonObject("parent") {
                put("agent", "5")
                put("call", "call_1")
            }
        })
        fleet.fail("/agents/5", status = 404)
        val agents = agents()
        val model = model(agents = agents)
        model.start()
        runCurrent()

        assertEquals(1, fleet.reads.count { it == "/agents/5" })
        assertTrue(agents.isDeleted("5"))
        assertTrue(agents.isDeleted("7"))
    }

    /** Inputs with cursors [from] to [to], newest first, as a backward page lists them. */
    private fun page(from: Int, to: Int): List<Event> = pageEvents(from, to).map { Event.from(it as JsonObject) }

    private fun pageEvents(from: Int, to: Int): List<JsonElement> = (to downTo from).map { input("$it").raw }

    private companion object {
        const val BASE = "/agents/7"
        const val FIRST_PAGE = "/agents/7/events?direction=backward&limit=100"
        const val UPDATES = "/agents/7/subscription"
        const val PREVIEWS = "/agents/7/preview/subscription"

        fun details(id: String) = buildJsonObject {
            put("id", id)
            put("role", "test")
            put("metadata_version", "1")
        }

        fun page(events: List<Event>): JsonArray = JsonArray(events.map { it.raw })

        fun reply(cursor: String, text: String): Event = Event.from(
            buildJsonObject {
                put("status", Event.SETTLED)
                put("cursor", cursor)
                putJsonObject("payload") {
                    put("type", EventPayload.MODEL_RESPONSE)
                    putJsonArray("output") {
                        add(buildJsonObject {
                            put("type", "text")
                            put("text", text)
                        })
                    }
                }
            },
        )

        fun toolCall(cursor: String, id: String): Event = Event.from(
            buildJsonObject {
                put("status", Event.SETTLED)
                put("cursor", cursor)
                putJsonObject("payload") {
                    put("type", EventPayload.MODEL_RESPONSE)
                    putJsonArray("output") {
                        add(buildJsonObject {
                            put("type", "tool_call")
                            put("id", id)
                            put("tool", "read")
                            putJsonObject("input") {}
                        })
                    }
                }
            },
        )
    }
}
