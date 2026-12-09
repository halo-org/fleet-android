package org.halo.fleet.ui.conversation

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import org.halo.fleet.api.FleetApi
import org.halo.fleet.api.newId
import org.halo.fleet.api.prepareWrite
import org.halo.fleet.session.ServerAddress
import org.halo.fleet.session.Session
import org.halo.fleet.sync.AgentCollection
import org.halo.fleet.ui.trace.TraceKind
import org.halo.fleet.ui.trace.TraceRow
import org.halo.fleet.ui.trace.TraceStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

/**
 * Follows scripted agents in Trace on a running Fleet sandbox: one runs a
 * tool, a subagent and an async subagent that outlives its turn, and one
 * streams a response with its row open. Set FLEET_SANDBOX_URL and
 * FLEET_SANDBOX_TOKEN to run it.
 */
class TraceSandboxTest {

    private val url: String? = System.getenv("FLEET_SANDBOX_URL")

    @Test
    fun `Trace shows calls, how many agents they created, and async calls running after the turn until they resolve`() = runBlocking {
        assumeTrue("FLEET_SANDBOX_URL is not set", url != null)
        val slow = buildJsonObject {
            putJsonArray("steps") { addJsonObject { put("text", "Reviewing the queries slowly, one word at a time."); put("delay_ms", 300) } }
        }
        val script = buildJsonObject {
            putJsonArray("steps") {
                addJsonObject {
                    put("reasoning", "Check the build, then split the review.")
                    putJsonArray("tool_calls") {
                        addJsonObject {
                            put("tool", "bash")
                            putJsonObject("input") { put("command", "./gradlew test") }
                        }
                        addJsonObject {
                            put("tool", "delegate")
                            putJsonObject("input") { put("role", "helper"); put("prompt", "hello"); put("title", "Check auth") }
                        }
                        addJsonObject {
                            put("tool", "delegate_async")
                            putJsonObject("input") { put("role", "helper"); put("prompt", slow.toString()); put("task", "queries"); put("title", "Check queries") }
                        }
                    }
                }
                addJsonObject { put("text", "Started.") }
            }
        }
        follow(script, "Android Trace test") { model, agents ->
            // The turn ends while the async call still runs, listed with its count of the agent it created.
            withTimeout(30.seconds) {
                while (model.trace.rows.none { it.kind == TraceKind.TurnEnd } || (model.trace.running.firstOrNull()?.subagents ?: 0L) == 0L) delay(20)
            }
            val tools = model.trace.rows.filter { it.kind == TraceKind.Tool }
            assertEquals(listOf("bash", "delegate", "delegate_async"), tools.map { it.name })
            assertEquals(listOf(TraceStatus.Complete, TraceStatus.Complete, TraceStatus.Pending), tools.map { it.status })
            assertEquals(listOf(0L, 1L, 1L), tools.map { it.subagents })
            val running = model.trace.running.single()
            assertEquals("delegate_async", running.name)
            assertEquals(1L, running.subagents)
            assertEquals(running.id, tools[2].call?.id)
            assertTrue(agents.state.value.agents.section(org.halo.fleet.sync.Inbox.BUSY).none { it.parent?.agent == model.agent })

            // The async call resolves in place and leaves the running list.
            withTimeout(60.seconds) {
                while (model.trace.running.isNotEmpty()) delay(50)
            }
            val resolved = model.trace.rows.single { it.key == "tool:${running.id}" }
            assertEquals(TraceStatus.Complete to 1L, resolved.status to resolved.subagents)
            println("Sandbox: followed ${model.agent} in Trace through ${model.trace.rows.size} rows")
        }
    }

    @Test
    fun `an open row's details follow its response as it commits`() = runBlocking {
        assumeTrue("FLEET_SANDBOX_URL is not set", url != null)
        val script = buildJsonObject {
            putJsonArray("steps") {
                addJsonObject {
                    put("text", "Reading the build output one word at a time before running it.")
                    put("delay_ms", 100)
                    putJsonArray("tool_calls") {
                        addJsonObject {
                            put("tool", "bash")
                            putJsonObject("input") { put("command", "echo done") }
                        }
                    }
                }
                addJsonObject { put("text", "Done.") }
            }
        }
        follow(script, "Android Trace details test") { model, _ ->
            val streaming = withTimeout(30.seconds) { awaitRow { model.trace.live.firstOrNull { it.kind == TraceKind.Text } } }
            model.selectRow(streaming.key)
            val committed = withTimeout(30.seconds) { awaitRow { model.trace.rows.firstOrNull { it.kind == TraceKind.Text } } }
            assertEquals(committed.key, model.trace.selected)
            assertTrue(committed.event != null)
        }
    }

    private suspend fun awaitRow(find: () -> TraceRow?): TraceRow {
        while (true) {
            find()?.let { return it }
            delay(5)
        }
    }

    /** Creates an agent that runs [script] and follows it in Trace, deleting it afterwards. */
    private suspend fun follow(script: JsonObject, title: String, check: suspend (ConversationModel, AgentCollection) -> Unit) = coroutineScope {
        val server = (ServerAddress.parse(url!!) as ServerAddress.Parsed.Valid).address
        val session = Session(server, System.getenv("FLEET_SANDBOX_TOKEN").orEmpty())
        val api = FleetApi(lazyOf(OkHttpClient()))
        val scope = CoroutineScope(coroutineContext + Job())
        val agents = AgentCollection(scope, read = { api.request(session, it) }, follow = { path, after -> api.subscribe(session, path, after) })
        agents.start()
        val id = newId()
        api.write(
            session,
            prepareWrite(
                "/agents",
                buildJsonObject {
                    put("id", id)
                    put("role", "assistant")
                    putJsonObject("parameters") {}
                    put("title", title)
                    putJsonObject("message") {
                        put("id", newId())
                        put("mode", "steer")
                        putJsonArray("content") { addJsonObject { put("type", "text"); put("text", script.toString()) } }
                    }
                },
            ),
        )
        val model = ConversationModel(
            agent = id,
            call = null,
            read = { api.request(session, it) },
            follow = { path, after -> api.subscribe(session, path, after) },
            agents = agents,
            positions = ReadingPositions(),
            onStreamStatus = {},
            retries = emptyFlow(),
            scope = scope,
        )
        model.start()
        model.showTrace(true)
        check(model, agents)

        api.request(session, "/agents/$id", method = "DELETE")
        model.stop()
        agents.stop()
        scope.cancel()
    }
}
