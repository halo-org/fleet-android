package org.halo.fleet.ui.subagents

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import org.halo.fleet.api.FleetApi
import org.halo.fleet.api.ServerSentEvent
import org.halo.fleet.api.SubscriptionStatus
import org.halo.fleet.api.newId
import org.halo.fleet.api.prepareWrite
import org.halo.fleet.session.ServerAddress
import org.halo.fleet.session.Session
import org.halo.fleet.sync.AgentsPage
import org.halo.fleet.sync.ChildSummary
import org.halo.fleet.sync.Conversation
import org.halo.fleet.sync.Event
import org.halo.fleet.sync.FleetJson
import org.halo.fleet.sync.PreviewEvent
import org.halo.fleet.sync.ToolCallRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assume.assumeTrue
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

/**
 * Reads a scripted agent's subagents by state from a running Fleet sandbox:
 * one created by a call that has finished, and one by an async call that
 * still runs and then finishes; each call's count and its own subagents;
 * and a call's subagent joining its screen live. Set FLEET_SANDBOX_URL and FLEET_SANDBOX_TOKEN to run it.
 */
class SubagentsSandboxTest {

    private val url: String? = System.getenv("FLEET_SANDBOX_URL")

    @Test
    fun `one read lists each subagent by its state, live ones first and each newest first`() = runBlocking {
        assumeTrue("FLEET_SANDBOX_URL is not set", url != null)
        val server = (ServerAddress.parse(url!!) as ServerAddress.Parsed.Valid).address
        val session = Session(server, System.getenv("FLEET_SANDBOX_TOKEN").orEmpty())
        val api = FleetApi(lazyOf(OkHttpClient()))
        val scope = CoroutineScope(coroutineContext + Job())
        val slow = buildJsonObject {
            putJsonArray("steps") {
                addJsonObject { put("text", "Reading every query slowly, one word at a time, before it ends."); put("delay_ms", 500) }
            }
        }
        val script = buildJsonObject {
            putJsonArray("steps") {
                addJsonObject {
                    putJsonArray("tool_calls") {
                        addJsonObject {
                            put("tool", "delegate")
                            putJsonObject("input") { put("role", "helper"); put("prompt", "hello"); put("title", "Check auth") }
                        }
                    }
                }
                addJsonObject {
                    putJsonArray("tool_calls") {
                        addJsonObject {
                            put("tool", "delegate_async")
                            putJsonObject("input") { put("role", "helper"); put("prompt", slow.toString()); put("task", "queries"); put("title", "Check queries") }
                        }
                    }
                }
                addJsonObject { put("text", "Started.") }
            }
        }
        val id = newId()
        api.write(
            session,
            prepareWrite(
                "/agents",
                buildJsonObject {
                    put("id", id)
                    put("role", "assistant")
                    putJsonObject("parameters") {}
                    put("title", "Android Subagents test")
                    putJsonObject("message") {
                        put("id", newId())
                        put("mode", "steer")
                        putJsonArray("content") { addJsonObject { put("type", "text"); put("text", script.toString()) } }
                    }
                },
            ),
        )
        suspend fun titles(state: String): List<String?> {
            val response = api.request(session, "/agents?parent=$id&state=$state&direction=backward&limit=100")
            return FleetJson.decodeFromJsonElement(AgentsPage.serializer(), response.data ?: JsonNull).agents.map { it.title }
        }
        suspend fun read(): SubagentRows {
            val model = SubagentsModel(parent = id, read = { api.request(session, it) }, scope = scope)
            model.show()
            withTimeout(15.seconds) {
                while (!model.rows.loaded || model.rows.loading) delay(20)
            }
            return model.rows.also(::assertReadThrough)
        }
        try {
            // The first call has finished, and the async one runs on.
            withTimeout(30.seconds) {
                while (titles("ended").isEmpty() || (titles("working") + titles("idle")).isEmpty()) delay(100)
            }
            // One read reaches the ended subagents after the live ones.
            val first = read()
            assertEquals(listOf("Check queries"), first.live.map { it.title })
            assertEquals(listOf("Check auth"), first.ended.map { it.title })

            // Once it finishes too, both have ended, the latest first.
            withTimeout(60.seconds) {
                while (titles("ended").size < 2) delay(200)
            }
            val ended = read()
            assertEquals(listOf("Check queries", "Check auth"), ended.ended.map { it.title })
            assertEquals(emptyList<String>(), ended.live.map { it.title })
        } finally {
            api.request(session, "/agents/$id", method = "DELETE")
            scope.cancel()
        }
    }

    @Test
    fun `each call counts the agents it created, in tool calls and events pages, and lists only its own`() = runBlocking {
        assumeTrue("FLEET_SANDBOX_URL is not set", url != null)
        val server = (ServerAddress.parse(url!!) as ServerAddress.Parsed.Valid).address
        val session = Session(server, System.getenv("FLEET_SANDBOX_TOKEN").orEmpty())
        val api = FleetApi(lazyOf(OkHttpClient()))
        val scope = CoroutineScope(coroutineContext + Job())
        val slow = buildJsonObject {
            putJsonArray("steps") {
                addJsonObject { put("text", "Reading every page slowly, one word at a time, before it ends."); put("delay_ms", 500) }
            }
        }
        val script = buildJsonObject {
            putJsonArray("steps") {
                addJsonObject {
                    putJsonArray("tool_calls") {
                        addJsonObject {
                            put("tool", "delegate")
                            putJsonObject("input") { put("role", "helper"); put("prompt", "hello"); put("title", "Check auth") }
                        }
                    }
                }
                addJsonObject {
                    putJsonArray("tool_calls") {
                        addJsonObject {
                            put("tool", "delegate_async")
                            putJsonObject("input") { put("role", "helper"); put("prompt", slow.toString()); put("task", "docs"); put("title", "Check docs") }
                        }
                    }
                }
                addJsonObject { put("text", "Started.") }
            }
        }
        val id = newId()
        api.write(
            session,
            prepareWrite(
                "/agents",
                buildJsonObject {
                    put("id", id)
                    put("role", "assistant")
                    putJsonObject("parameters") {}
                    put("title", "Android call count test")
                    putJsonObject("message") {
                        put("id", newId())
                        put("mode", "steer")
                        putJsonArray("content") { addJsonObject { put("type", "text"); put("text", script.toString()) } }
                    }
                },
            ),
        )
        suspend fun children(state: String): List<ChildSummary> {
            val response = api.request(session, "/agents?parent=$id&state=$state&direction=backward&limit=100")
            return FleetJson.decodeFromJsonElement(AgentsPage.serializer(), response.data ?: JsonNull).agents.filterIsInstance<ChildSummary>()
        }
        try {
            // The first call has finished, and the async one runs on.
            val (auth, docs) = withTimeout(30.seconds) {
                var ended: List<ChildSummary>
                var live: List<ChildSummary>
                do {
                    delay(100)
                    ended = children("ended")
                    live = children("working") + children("idle")
                } while (ended.isEmpty() || live.isEmpty())
                ended.single().parent.call to live.single().parent.call
            }

            // The tool calls read counts the call still running on its own.
            val pending = Conversation()
            val tools = api.request(session, "/agents/$id/tool-calls")
            pending.loadToolCalls(FleetJson.decodeFromJsonElement(ListSerializer(ToolCallRecord.serializer()), tools.data ?: JsonNull), tools.revision ?: "0")
            assertEquals(mapOf(docs to 1L), pending.state.value.subagents)

            // An events page counts both calls, the finished one and the running one.
            val history = Conversation()
            val events = api.request(session, "/agents/$id/events?direction=backward&limit=100")
            history.eventPage(FleetJson.decodeFromJsonElement(ListSerializer(Event.serializer()), events.data ?: JsonNull), events.revision ?: "0")
            assertEquals(mapOf(auth to 1L, docs to 1L), history.state.value.subagents)

            // Each call's Subagents screen reads and lists only the subagent that call created.
            suspend fun read(call: String): SubagentRows {
                val model = SubagentsModel(parent = id, call = call, read = { api.request(session, it) }, scope = scope)
                model.show()
                withTimeout(15.seconds) {
                    while (!model.rows.loaded || model.rows.loading) delay(20)
                }
                return model.rows.also(::assertReadThrough)
            }
            val docsRows = read(docs)
            assertEquals(listOf("Check docs"), docsRows.live.map { it.title })
            assertEquals(emptyList<String>(), docsRows.ended.map { it.title })
            val authRows = read(auth)
            assertEquals(emptyList<String>(), authRows.live.map { it.title })
            assertEquals(listOf("Check auth"), authRows.ended.map { it.title })
        } finally {
            api.request(session, "/agents/$id", method = "DELETE")
            scope.cancel()
        }
    }

    @Test
    fun `a call's Subagents screen shows a subagent that call creates after it opens, and no other call's`() = runBlocking {
        assumeTrue("FLEET_SANDBOX_URL is not set", url != null)
        val server = (ServerAddress.parse(url!!) as ServerAddress.Parsed.Valid).address
        val session = Session(server, System.getenv("FLEET_SANDBOX_TOKEN").orEmpty())
        val api = FleetApi(lazyOf(OkHttpClient()))
        val scope = CoroutineScope(coroutineContext + Job())
        val slow = buildJsonObject {
            putJsonArray("steps") {
                addJsonObject { put("text", "Reading every change slowly, one word at a time, before it ends."); put("delay_ms", 500) }
            }
        }
        // Each call streams 2 s after the one before, and Fleet creates their agents once the response commits.
        val script = buildJsonObject {
            putJsonArray("steps") {
                addJsonObject {
                    put("delay_ms", 2_000)
                    putJsonArray("tool_calls") {
                        addJsonObject {
                            put("tool", "delegate_async")
                            putJsonObject("input") { put("role", "helper"); put("prompt", slow.toString()); put("task", "changes"); put("title", "Check changes") }
                        }
                        addJsonObject {
                            put("tool", "delegate_async")
                            putJsonObject("input") { put("role", "helper"); put("prompt", slow.toString()); put("task", "other"); put("title", "Other call") }
                        }
                    }
                }
                addJsonObject { put("text", "Started.") }
            }
        }
        val id = newId()
        api.write(
            session,
            prepareWrite(
                "/agents",
                buildJsonObject {
                    put("id", id)
                    put("role", "assistant")
                    putJsonObject("parameters") {}
                    put("title", "Android call subagents stream test")
                    putJsonObject("message") {
                        put("id", newId())
                        put("mode", "steer")
                        putJsonArray("content") { addJsonObject { put("type", "text"); put("text", script.toString()) } }
                    }
                },
            ),
        )
        // The first call's ID, from the response as it streams.
        val firstCall = CompletableDeferred<String>()
        val previews = launch {
            api.subscribe(session, "/agents/$id/preview/subscription", null).collect { update ->
                if (update !is ServerSentEvent) return@collect
                val event = PreviewEvent.decode(update.type, update.data)
                val block = when (event) {
                    is PreviewEvent.Select -> event.start
                    is PreviewEvent.Replace -> event.preview.output.firstOrNull { it.type == "tool_call" }
                    else -> null
                }
                if (block?.type == "tool_call" && block.id != null) firstCall.complete(block.id)
            }
        }
        suspend fun titles(): List<String?> {
            val response = api.request(session, "/agents?parent=$id&limit=100")
            return FleetJson.decodeFromJsonElement(AgentsPage.serializer(), response.data ?: JsonNull).agents.map { it.title }
        }
        try {
            val call = withTimeout(30.seconds) { firstCall.await() }
            previews.cancel()
            val model = SubagentsModel(
                parent = id,
                call = call,
                read = { api.request(session, it) },
                follow = { path, after -> api.subscribe(session, path, after) },
                scope = scope,
            )
            model.showing(true)
            model.show()
            withTimeout(15.seconds) {
                while (!model.rows.loaded || model.rows.loading || model.streamStatus != SubscriptionStatus.Live) delay(20)
            }
            assertEquals(emptyList<String>(), titles())
            assertEquals(emptyList<String>(), model.rows.live.map { it.title })

            // Both calls create their agents, and only the first call's joins its screen, through its stream alone.
            withTimeout(30.seconds) {
                while (model.rows.live.isEmpty() || titles().size < 2) delay(50)
            }
            delay(500)
            assertEquals(listOf("Check changes"), model.rows.live.map { it.title })
            assertEquals(1, model.rows.reads)
        } finally {
            previews.cancel()
            api.request(session, "/agents/$id", method = "DELETE")
            scope.cancel()
        }
    }

    /** Every page of these few subagents was read, rather than a failed read leaving a state empty. */
    private fun assertReadThrough(rows: SubagentRows) {
        assertFalse("A read failed", rows.failed)
        assertFalse("Pages remain", rows.more)
    }
}
