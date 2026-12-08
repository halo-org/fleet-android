package org.halo.fleet.ui.subagents

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonNull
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
import org.halo.fleet.sync.AgentsPage
import org.halo.fleet.sync.FleetJson
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

/**
 * Reads a scripted agent's subagents by state from a running Fleet sandbox:
 * one created by a call that has finished, and one by an async call that
 * still runs and then finishes. Set FLEET_SANDBOX_URL and
 * FLEET_SANDBOX_TOKEN to run it.
 */
class SubagentsSandboxTest {

    private val url: String? = System.getenv("FLEET_SANDBOX_URL")

    @Test
    fun `Live and Ended list each subagent by its state, newest first`() = runBlocking {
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
        suspend fun read(view: SubagentView): SubagentsModel {
            val model = SubagentsModel(parent = id, read = { api.request(session, it) }, scope = scope)
            model.show(view)
            withTimeout(15.seconds) {
                while (!(if (view == SubagentView.Live) model.live else model.ended).let { it.loaded && !it.loading }) delay(20)
            }
            return model
        }
        try {
            // The first call has finished, and the async one runs on.
            withTimeout(30.seconds) {
                while (titles("ended").isEmpty() || (titles("working") + titles("idle")).isEmpty()) delay(100)
            }
            assertEquals(listOf("Check queries"), read(SubagentView.Live).live.rows.map { it.title })
            assertEquals(listOf("Check auth"), read(SubagentView.Ended).ended.rows.map { it.title })

            // Once it finishes too, both have ended, the latest first.
            withTimeout(60.seconds) {
                while (titles("ended").size < 2) delay(200)
            }
            val ended = read(SubagentView.Ended)
            assertEquals(listOf("Check queries", "Check auth"), ended.ended.rows.map { it.title })
            assertEquals(emptyList<String>(), read(SubagentView.Live).live.rows.map { it.title })
        } finally {
            api.request(session, "/agents/$id", method = "DELETE")
            scope.cancel()
        }
    }
}
