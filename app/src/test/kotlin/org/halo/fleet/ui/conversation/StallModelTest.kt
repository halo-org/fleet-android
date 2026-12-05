package org.halo.fleet.ui.conversation

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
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
import org.halo.fleet.api.SubscriptionUpdate
import org.halo.fleet.api.WriteOperation
import org.halo.fleet.sync.AgentCollection
import org.halo.fleet.sync.EventPayload
import org.halo.fleet.sync.event
import org.halo.fleet.sync.StallReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** The stall notice of an open agent: its reason, the search below it, and retrying. */
@OptIn(ExperimentalCoroutinesApi::class)
class StallModelTest {

    private val answers = mutableMapOf<String, () -> ApiResponse>()
    private val reads = mutableListOf<String>()
    private val writes = mutableListOf<WriteOperation>()
    private val writeAnswers = ArrayDeque<() -> ApiResponse>()
    private val streams = mutableMapOf<String, Channel<SubscriptionUpdate>>()
    private val held = mutableListOf<String?>()
    private val messages = mutableListOf<String>()

    private suspend fun read(path: String): ApiResponse {
        reads += path
        yield()
        return checkNotNull(answers[path]) { "Unexpected read of $path" }()
    }

    private fun follow(path: String, @Suppress("UNUSED_PARAMETER") after: String?): Flow<SubscriptionUpdate> =
        Channel<SubscriptionUpdate>(Channel.UNLIMITED).also { streams[path] = it }.receiveAsFlow()

    private fun answer(path: String, revision: String, data: JsonElement) {
        answers[path] = { ApiResponse(data, revision) }
    }

    private fun agent(activity: JsonObject) {
        answer("/agents/7", "10", buildJsonObject { put("id", "7"); put("role", "assistant"); put("metadata_version", "1") })
        answer("/agents/7/events?direction=backward&limit=100", "10", JsonArray(emptyList()))
        answer("/agents/7/messages", "10", JsonArray(emptyList()))
        answer("/agents/7/activity", "10", activity)
        answer("/agents/7/tool-calls", "10", JsonArray(emptyList()))
    }

    private fun activity(stalled: Boolean = false, below: Int = 0, turn: String = "active") = buildJsonObject {
        put("turn", turn)
        if (stalled) {
            putJsonObject("stalled") {
                put("kind", "tool_not_found")
                put("role", "broken")
                put("alias", "missing")
                put("tool", "tools:missing")
            }
        }
        put("stalled_descendants", below)
    }

    private fun update(revision: String, data: JsonObject) {
        streams.getValue("/agents/7/subscription").trySend(ServerSentEvent("update", data.toString(), revision))
    }

    private fun TestScope.model(): ConversationModel {
        val decoding = UnconfinedTestDispatcher(testScheduler)
        val agents = AgentCollection(backgroundScope, read = ::read, follow = { _, _ -> emptyFlow() }, decoding = decoding)
        return ConversationModel(
            agent = "7",
            call = null,
            read = ::read,
            follow = ::follow,
            agents = agents,
            positions = ReadingPositions(),
            onStreamStatus = {},
            retries = MutableSharedFlow(),
            scope = backgroundScope,
            decoding = decoding,
            write = { operation ->
                writes += operation
                (writeAnswers.removeFirstOrNull() ?: { ApiResponse(null, null) })()
            },
            onMessage = { messages += it },
            onStallHeld = { held += it },
        )
    }

    @Test
    fun `the agent's own stall shows its reason and stays through a retry that stalls again`() = runTest {
        agent(activity(stalled = true))
        val model = model()
        model.start()
        runCurrent()

        val notice = model.chat.stall?.notice
        assertTrue(notice!!.own)
        assertEquals("tool_not_found", notice.reason?.kind)
        assertFalse(model.chat.stall!!.retrying)
        assertEquals("7", held.last())

        answer("/agents/7/activity", "12", activity())
        model.retryStall()
        runCurrent()
        assertEquals("/agents/7/resumes", writes.single().path)
        // Fleet cleared the stall to retry, and nothing has happened yet.
        assertTrue(model.chat.stall!!.retrying)
        assertEquals(notice, model.chat.stall!!.notice)
        // The list keeps the mark while the notice holds.
        assertEquals("7", held.last())

        update("13", buildJsonObject { put("activity", activity(stalled = true)) })
        runCurrent()
        assertFalse(model.chat.stall!!.retrying)
        assertEquals("7", held.last())
    }

    @Test
    fun `a retry that moves the conversation on lets the notice go`() = runTest {
        agent(activity(stalled = true))
        val model = model()
        model.start()
        runCurrent()
        answer("/agents/7/activity", "12", activity())

        model.retryStall()
        model.retryStall()
        runCurrent()
        update(
            "13",
            buildJsonObject {
                putJsonArray("events") {
                    add(event("20", EventPayload.TURN_END).raw)
                }
            },
        )
        runCurrent()

        assertEquals(1, writes.size)
        assertNull(model.chat.stall)
        assertNull(held.last())
    }

    @Test
    fun `a stall below names the stalled subagent once the search finds it`() = runTest {
        agent(activity(below = 1))
        answer(
            "/agents?parent=7&limit=100",
            "11",
            buildJsonObject {
                putJsonArray("agents") {
                    add(
                        buildJsonObject {
                            put("id", "8")
                            putJsonObject("parent") { put("agent", "7"); put("call", "c") }
                            putJsonObject("stalled") { put("kind", "role_not_found"); put("role", "gone") }
                        },
                    )
                }
            },
        )
        val model = model()
        model.start()
        runCurrent()

        assertTrue("/agents?parent=7&limit=100" in reads)
        val notice = model.chat.stall!!.notice!!
        assertFalse(notice.own)
        assertEquals(1L, notice.below)
        assertEquals(StallReason("role_not_found", role = "gone"), notice.reason)
    }

    @Test
    fun `the search runs again when the activity changes`() = runTest {
        agent(activity(below = 1))
        fun children(stalled: Boolean) = answer(
            "/agents?parent=7&limit=100",
            "11",
            buildJsonObject {
                putJsonArray("agents") {
                    add(
                        buildJsonObject {
                            put("id", "8")
                            putJsonObject("parent") { put("agent", "7"); put("call", "c") }
                            if (stalled) putJsonObject("stalled") { put("kind", "role_not_found"); put("role", "gone") }
                        },
                    )
                }
            },
        )
        children(stalled = false)
        val model = model()
        model.start()
        runCurrent()
        assertNull(model.chat.stall!!.notice!!.reason)

        children(stalled = true)
        update("12", buildJsonObject { put("activity", activity(below = 1)) })
        runCurrent()

        assertEquals(2, reads.count { it == "/agents?parent=7&limit=100" })
        assertEquals(StallReason("role_not_found", role = "gone"), model.chat.stall!!.notice!!.reason)
    }

    @Test
    fun `a failed search keeps the general line`() = runTest {
        agent(activity(below = 2))
        answers["/agents?parent=7&limit=100"] = { throw IOException("unreachable") }
        val model = model()
        model.start()
        runCurrent()

        val notice = model.chat.stall!!.notice!!
        assertEquals(2L, notice.below)
        assertNull(notice.reason)
    }

    @Test
    fun `a failed retry says whether it may have reached Fleet`() = runTest {
        agent(activity(stalled = true))
        val model = model()
        model.start()
        runCurrent()

        writeAnswers += { throw IOException("unreachable") }
        model.retryStall()
        runCurrent()
        writeAnswers += { throw ApiError(404, null, "Agent not found") }
        model.retryStall()
        runCurrent()

        assertEquals(listOf("Could not confirm the retry. Try again.", "Agent not found"), messages)
        assertEquals(writes[0].key, writes[1].key)
        assertFalse(model.chat.stall!!.retrying)
    }
}
