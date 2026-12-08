package org.halo.fleet.ui.conversation

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.api.ServerSentEvent
import org.halo.fleet.api.SubscriptionUpdate
import org.halo.fleet.sync.AgentCollection
import org.halo.fleet.sync.Event
import org.halo.fleet.ui.trace.call
import org.halo.fleet.ui.trace.input
import org.halo.fleet.ui.trace.response
import org.halo.fleet.ui.trace.result
import org.halo.fleet.ui.trace.text
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** Trace in an open agent: its children, open rows, switching from and to chat, and showing calls. */
@OptIn(ExperimentalCoroutinesApi::class)
class TraceModelTest {

    private val answers = mutableMapOf<String, () -> ApiResponse>()
    private val reads = mutableListOf<String>()
    private val streams = mutableMapOf<String, Channel<SubscriptionUpdate>>()
    private val positions = ReadingPositions()

    private suspend fun read(path: String): ApiResponse {
        reads += path
        yield()
        return checkNotNull(answers[path]) { "Unexpected read of $path" }()
    }

    private fun follow(path: String, after: String?): Flow<SubscriptionUpdate> =
        Channel<SubscriptionUpdate>(Channel.UNLIMITED).also { streams[path] = it }.receiveAsFlow()

    private fun answer(path: String, data: JsonElement, revision: String = "10") {
        answers[path] = { ApiResponse(data, revision) }
    }

    private fun agent(events: List<Event>, tools: JsonElement = JsonArray(emptyList())) {
        answer(BASE, buildJsonObject { put("id", "7"); put("role", "assistant") })
        answer(FIRST_PAGE, JsonArray(events.map { it.raw }))
        answer("$BASE/messages", JsonArray(emptyList()))
        answer("$BASE/activity", buildJsonObject { put("turn", "idle") })
        answer("$BASE/tool-calls", tools)
    }

    private fun children(vararg ids: Pair<String, String>, next: String? = null) = buildJsonObject {
        putJsonArray("agents") {
            for ((id, call) in ids) {
                add(
                    buildJsonObject {
                        put("id", id)
                        put("role", "helper")
                        putJsonObject("parent") { put("agent", "7"); put("call", call) }
                        put("version", "1")
                        put("state", "working")
                    },
                )
            }
        }
        put("next", next)
    }

    private fun update(id: String, events: List<Event>) {
        val data = buildJsonObject { put("events", JsonArray(events.map { it.raw })) }
        streams.getValue("$BASE/subscription").trySend(ServerSentEvent("update", data.toString(), id))
    }

    private fun TestScope.collection() =
        AgentCollection(backgroundScope, read = ::read, follow = { _, _ -> emptyFlow() }, decoding = UnconfinedTestDispatcher(testScheduler))

    private fun TestScope.model(call: String? = null, agents: AgentCollection = collection()) = ConversationModel(
        agent = "7",
        call = call,
        read = ::read,
        follow = ::follow,
        agents = agents,
        positions = positions,
        onStreamStatus = {},
        retries = emptyFlow(),
        scope = backgroundScope,
        decoding = UnconfinedTestDispatcher(testScheduler),
    )

    @Test
    fun `opening Trace reads every page of children once, and they join the calls that created them`() = runTest {
        agent(listOf(input("1", "Go"), response("2", call("a"), call("b"))))
        answer("/agents?parent=7&limit=100", children("20" to "a", next = "x"))
        answer("/agents?parent=7&limit=100&from=x", children("21" to "b"))
        val model = model()
        model.start()
        runCurrent()
        assertFalse(reads.any { it.startsWith("/agents?parent") && it.endsWith("limit=100") })

        model.showTrace(true)
        runCurrent()
        model.showTrace(false)
        model.showTrace(true)
        runCurrent()

        assertEquals(listOf("/agents?parent=7&limit=100", "/agents?parent=7&limit=100&from=x"), reads.filter { it.startsWith("/agents?parent") && "limit=100" in it })
        val rows = model.trace.rows.associateBy { it.key }
        assertEquals(listOf("20"), rows.getValue("tool:a").children.map { it.id })
        assertEquals(listOf("21"), rows.getValue("tool:b").children.map { it.id })
    }

    @Test
    fun `a failed child listing keeps the conversation and offers a retry that reads again`() = runTest {
        agent(listOf(response("2", call("a"))))
        answers["/agents?parent=7&limit=100"] = { throw IOException("unreachable") }
        val model = model()
        model.start()
        model.showTrace(true)
        runCurrent()
        assertTrue(model.trace.childrenFailed)
        assertEquals(LoadState.Ready, model.chat.load)

        answer("/agents?parent=7&limit=100", children("20" to "a"))
        model.loadChildren()
        runCurrent()
        assertFalse(model.trace.childrenFailed)
        assertEquals(listOf("20"), model.trace.rows.single().children.map { it.id })
    }

    @Test
    fun `a selected row keeps its details open through live updates, switching views and leaving the agent`() = runTest {
        agent(listOf(response("2", call("a"))), tools = JsonArray(listOf(buildJsonObject { put("status", "pending"); put("id", "a"); put("tool", "read") })))
        answer("/agents?parent=7&limit=100", children())
        val model = model()
        model.start()
        model.showTrace(true)
        runCurrent()
        model.selectRow("tool:a")

        update("11", listOf(result("3", "a")))
        runCurrent()
        assertEquals("tool:a", model.trace.selected)
        assertEquals(org.halo.fleet.ui.trace.TraceStatus.Complete, model.trace.rows.single { it.key == "tool:a" }.status)

        model.showTrace(false)
        model.showTrace(true)
        assertEquals("tool:a", model.trace.selected)

        model.leaveTrace(ReadingPosition(end = false, key = "tool:a", offset = 12))
        val again = model()
        assertTrue(again.trace.showing)
        assertEquals("tool:a", again.trace.selected)
        assertEquals("tool:a", again.trace.restore?.key)
        assertEquals(12, again.trace.restore?.offset)
    }

    @Test
    fun `selecting another row replaces the details, and closing them clears the selection`() = runTest {
        agent(listOf(input("1", "Hi"), response("2", text("Hello"))))
        val model = model()
        model.start()
        runCurrent()

        model.selectRow("event:1")
        model.selectRow("event:2:0")
        assertEquals("event:2:0", model.trace.selected)

        model.closeDetails()
        assertNull(model.trace.selected)
    }

    @Test
    fun `a committed row takes over its preview row's selection`() = runTest {
        agent(listOf(input("1", "Hi")))
        val model = model()
        model.start()
        runCurrent()
        streams.getValue("$BASE/preview/subscription").trySend(
            ServerSentEvent("preview", """{"status":"streaming","input_cursor":"1","output":[{"index":0,"type":"text","text":"Hel"}]}""", null),
        )
        runCurrent()
        assertEquals(listOf("preview:1:0"), model.trace.live.map { it.key })
        model.selectRow("preview:1:0")

        update("11", listOf(response("2", text("Hello"))))
        runCurrent()
        assertEquals(emptyList<Any>(), model.trace.live)
        assertEquals("event:2:0", model.trace.selected)
    }

    @Test
    fun `a streaming row's details wait for its event when the preview ends first`() = runTest {
        agent(listOf(input("1", "Hi")))
        answer("$BASE/activity", buildJsonObject { put("turn", "active") })
        val model = model()
        model.start()
        runCurrent()
        val preview = streams.getValue("$BASE/preview/subscription")
        preview.trySend(
            ServerSentEvent("preview", """{"status":"streaming","input_cursor":"1","output":[{"index":0,"type":"text","text":"Hel"}]}""", null),
        )
        runCurrent()
        model.selectRow("preview:1:0")

        preview.trySend(ServerSentEvent("preview", """{"status":"idle"}""", null))
        runCurrent()
        assertEquals(emptyList<Any>(), model.trace.live)
        assertEquals("preview:1:0", model.trace.selected)

        update("11", listOf(response("2", text("Hello"))))
        runCurrent()
        assertEquals("event:2:0", model.trace.selected)
    }

    @Test
    fun `a row that goes closes its details`() = runTest {
        agent(listOf(input("1", "Hi")))
        val model = model()
        model.start()
        runCurrent()
        streams.getValue("$BASE/preview/subscription").trySend(
            ServerSentEvent("preview", """{"status":"streaming","input_cursor":"1","output":[{"index":0,"type":"text","text":"Hel"}]}""", null),
        )
        runCurrent()
        model.selectRow("preview:1:0")

        // Stopping drops the response in progress, and its row with it.
        model.stop()
        runCurrent()
        assertEquals(emptyList<Any>(), model.trace.live)
        assertNull(model.trace.selected)
    }

    @Test
    fun `switching keeps the same event in view, and switching back unmoved returns to the exact place`() = runTest {
        agent(listOf(input("1", "Hi"), response("2", text("Hello"))))
        val model = model()
        model.start()
        runCurrent()
        val inChat = ReadingPosition(end = false, key = "event:2", offset = 300, cursor = "2")
        model.chat.position = { inChat }

        model.showTrace(true)
        assertEquals(ReadingPosition(end = false, cursor = "2"), model.trace.restore)

        model.trace.position = { ReadingPosition(end = false, key = "event:2:0", offset = 0, cursor = "2") }
        model.showTrace(false)
        assertEquals(inChat, model.chat.restore)

        model.chat.position = { inChat }
        model.showTrace(true)
        model.readerMoved()
        model.trace.position = { ReadingPosition(end = false, key = "event:1", offset = 40, cursor = "1") }
        model.showTrace(false)
        assertEquals(ReadingPosition(end = false, cursor = "1"), model.chat.restore)

        model.chat.position = { ReadingPosition(end = true) }
        model.readerMoved()
        model.showTrace(true)
        assertEquals(ReadingPosition(end = true), model.trace.restore)
    }

    @Test
    fun `showing a call outside the loaded history loads earlier pages until it is found`() = runTest {
        agent((300 downTo 201).map { input("$it", "Message $it") })
        answer("$FIRST_PAGE&from=201", JsonArray((200 downTo 101).map { input("$it", "Message $it").raw }))
        answer("$FIRST_PAGE&from=101", JsonArray(listOf(response("100", call("old", async = true)).raw) + (99 downTo 1).map { input("$it", "x").raw }))
        answer("/agents?parent=7&limit=100", children())
        val model = model()
        model.start()
        model.showTrace(true)
        runCurrent()
        assertNull(model.trace.reveal)

        model.showCall("old")
        runCurrent()

        assertEquals("tool:old", model.trace.reveal)
        assertEquals("tool:old", model.trace.selected)
        assertTrue(model.trace.rows.any { it.key == "tool:old" })
        model.revealed("tool:old")
        assertNull(model.trace.reveal)
    }

    @Test
    fun `Subagents shows once a read finds a subagent as the agent opens`() = runTest {
        agent(listOf(input("1", "Go")))
        answer("/agents?parent=7&limit=1", children("20" to "a"))
        val model = model()
        assertFalse(model.chat.hasSubagents)

        model.start()
        runCurrent()

        assertTrue(model.chat.hasSubagents)
        assertEquals(1, reads.count { it == "/agents?parent=7&limit=1" })
    }

    @Test
    fun `Subagents stays hidden without subagents, until the collection reports one`() = runTest {
        agent(listOf(input("1", "Go")))
        answer("/agents?parent=7&limit=1", children())
        answer("/agents?inbox=unsettled&direction=backward&limit=100", buildJsonObject { putJsonArray("agents") {}; put("next", null as String?) })
        answer("/agents?inbox=settled&direction=backward&limit=100", buildJsonObject { putJsonArray("agents") {}; put("next", null as String?) })
        val stream = Channel<SubscriptionUpdate>(Channel.UNLIMITED)
        val agents = AgentCollection(backgroundScope, read = ::read, follow = { _, _ -> stream.receiveAsFlow() }, decoding = UnconfinedTestDispatcher(testScheduler))
        agents.start()
        val model = model(agents = agents)
        model.start()
        runCurrent()
        assertFalse(model.chat.hasSubagents)

        // Another agent's subagent changes nothing.
        val other = """{"agents":[{"id":"30","parent":{"agent":"8","call":"a"},"state":"working","version":"11"}]}"""
        stream.trySend(ServerSentEvent("update", other, "11"))
        runCurrent()
        assertFalse(model.chat.hasSubagents)

        val created = """{"agents":[{"id":"20","parent":{"agent":"7","call":"a"},"state":"working","version":"12"}]}"""
        stream.trySend(ServerSentEvent("update", created, "12"))
        runCurrent()
        assertTrue(model.chat.hasSubagents)
    }

    @Test
    fun `subagents read for Trace show Subagents even when the first read failed`() = runTest {
        agent(listOf(input("1", "Go"), response("2", call("a"))))
        answers["/agents?parent=7&limit=1"] = { throw IOException("unreachable") }
        answer("/agents?parent=7&limit=100", children("20" to "a"))
        val model = model()
        model.start()
        runCurrent()
        assertFalse(model.chat.hasSubagents)

        model.showTrace(true)
        runCurrent()

        assertTrue(model.chat.hasSubagents)
    }

    private companion object {
        const val BASE = "/agents/7"
        const val FIRST_PAGE = "/agents/7/events?direction=backward&limit=100"
    }
}
