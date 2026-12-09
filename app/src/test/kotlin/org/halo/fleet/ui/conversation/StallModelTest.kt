package org.halo.fleet.ui.conversation

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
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

    private companion object {
        const val CHILDREN = "/agents?parent=7&stalled=true&limit=100"
    }

    private val answers = mutableMapOf<String, suspend () -> ApiResponse>()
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

    /** Agent 7's children, each stalled with its reason or not stalled. */
    private fun children(vararg children: Pair<String, StallReason?>) = answer(
        CHILDREN,
        "11",
        buildJsonObject {
            putJsonArray("agents") {
                for ((id, reason) in children) {
                    add(
                        buildJsonObject {
                            put("id", id)
                            putJsonObject("parent") { put("agent", "7"); put("call", "c") }
                            if (reason != null) putJsonObject("stalled") { put("kind", reason.kind); reason.role?.let { put("role", it) } }
                        },
                    )
                }
            }
        },
    )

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

    private val gone = StallReason("role_not_found", role = "gone")
    private val missing = StallReason("model_not_found", role = "missing")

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
            CHILDREN,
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

        assertTrue(CHILDREN in reads)
        val notice = model.chat.stall!!.notice!!
        assertFalse(notice.own)
        assertEquals(1L, notice.below)
        assertEquals(StallReason("role_not_found", role = "gone"), notice.reason)
    }

    @Test
    fun `the search runs again when the activity changes`() = runTest {
        agent(activity(below = 1))
        fun children(stalled: Boolean) = answer(
            CHILDREN,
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

        assertEquals(2, reads.count { it == CHILDREN })
        assertEquals(StallReason("role_not_found", role = "gone"), model.chat.stall!!.notice!!.reason)
    }

    @Test
    fun `a subagent's notice leaves when nothing below is stalled, and returns naming the one stalled now`() = runTest {
        agent(activity(below = 1))
        children("8" to gone)
        val model = model()
        model.start()
        runCurrent()
        assertEquals(gone, model.chat.stall!!.notice!!.reason)

        update("12", buildJsonObject { put("activity", activity(below = 0)) })
        runCurrent()
        assertNull(model.chat.stall)

        children("8" to null, "9" to missing)
        update("13", buildJsonObject { put("activity", activity(below = 1)) })
        runCurrent()

        assertEquals(2, reads.count { it == CHILDREN })
        assertEquals(missing, model.chat.stall!!.notice!!.reason)
    }

    @Test
    fun `each minute while the notice names a stalled subagent, its stall is read again for its current reason`() = runTest {
        agent(activity(below = 1))
        children("8" to gone)
        val model = model()
        model.start()
        runCurrent()

        // 8 stalled again for another reason, which changes nothing above it.
        answer("/agents/8/activity", "12", buildJsonObject { putJsonObject("stalled") { put("kind", missing.kind); put("role", missing.role) } })
        advanceTimeBy(59_000)
        assertEquals(gone, model.chat.stall!!.notice!!.reason)
        advanceTimeBy(1_001)
        runCurrent()
        assertEquals(missing, model.chat.stall!!.notice!!.reason)

        // Recovered, it no longer leads the notice, and is not read again.
        answer("/agents/8/activity", "13", buildJsonObject { })
        advanceTimeBy(60_001)
        runCurrent()
        assertNull(model.chat.stall!!.notice!!.reason)
        advanceTimeBy(120_000)
        runCurrent()

        assertEquals(1, reads.count { it == CHILDREN })
        assertEquals(2, reads.count { it == "/agents/8/activity" })
    }

    @Test
    fun `while a new search runs, the subagent found before keeps its place unless fewer are stalled`() = runTest {
        agent(activity(below = 2))
        children("8" to gone)
        val model = model()
        model.start()
        runCurrent()
        // The next search waits for its answer.
        answers[CHILDREN] = { awaitCancellation() }

        update("12", buildJsonObject { put("activity", activity(below = 2)) })
        runCurrent()
        assertEquals(gone, model.chat.stall!!.notice!!.reason)

        update("13", buildJsonObject { put("activity", activity(below = 1)) })
        runCurrent()
        assertNull(model.chat.stall!!.notice!!.reason)
    }

    @Test
    fun `a conversation loaded again searches again, even at the same activity revision`() = runTest {
        agent(activity(below = 1))
        children("8" to gone)
        val model = model()
        model.start()
        runCurrent()
        assertEquals(gone, model.chat.stall!!.notice!!.reason)

        children("8" to null, "9" to missing)
        streams.getValue("/agents/7/subscription").trySend(SubscriptionUpdate.Reset(410))
        runCurrent()

        assertEquals(2, reads.count { it == CHILDREN })
        assertEquals(missing, model.chat.stall!!.notice!!.reason)
    }

    @Test
    fun `a failed search looks again a minute later`() = runTest {
        agent(activity(below = 1))
        answers[CHILDREN] = { throw IOException("unreachable") }
        val model = model()
        model.start()
        runCurrent()
        assertNull(model.chat.stall!!.notice!!.reason)

        children("8" to gone)
        advanceTimeBy(60_001)
        runCurrent()

        assertEquals(gone, model.chat.stall!!.notice!!.reason)
    }

    @Test
    fun `a retry searches below again, even when the activity is unchanged`() = runTest {
        agent(activity(below = 1))
        children("8" to gone)
        val model = model()
        model.start()
        runCurrent()

        model.retryStall()
        runCurrent()

        assertEquals("/agents/7/resumes", writes.single().path)
        assertEquals(2, reads.count { it == CHILDREN })
    }

    @Test
    fun `the search follows stalled branches down with the stalled scan, nearest first and by ID`() = runTest {
        fun page(path: String, next: String?, vararg agents: JsonObject) = answer(
            path,
            "11",
            buildJsonObject {
                putJsonArray("agents") { agents.forEach(::add) }
                put("next", next)
            },
        )
        fun child(id: String, parent: String, below: Int = 0, reason: StallReason? = null) = buildJsonObject {
            put("id", id)
            putJsonObject("parent") { put("agent", parent); put("call", "c") }
            if (reason != null) putJsonObject("stalled") { put("kind", reason.kind); reason.role?.let { put("role", it) } }
            put("stalled_descendants", below)
        }
        agent(activity(below = 2))
        page(CHILDREN, "idle:5:12", child("12", "7", below = 1))
        page("$CHILDREN&from=idle%3A5%3A12", null, child("9", "7", below = 1))
        page("/agents?parent=9&stalled=true&limit=100", null, child("20", "9", reason = gone))
        page("/agents?parent=12&stalled=true&limit=100", null, child("15", "12", reason = missing))
        val model = model()
        model.start()
        runCurrent()

        assertEquals(gone, model.chat.stall!!.notice!!.reason)
        assertEquals(
            listOf(CHILDREN, "$CHILDREN&from=idle%3A5%3A12", "/agents?parent=9&stalled=true&limit=100"),
            reads.filter { "stalled=true" in it },
        )
    }

    @Test
    fun `a failed search keeps the general line`() = runTest {
        agent(activity(below = 2))
        answers[CHILDREN] = { throw IOException("unreachable") }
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
