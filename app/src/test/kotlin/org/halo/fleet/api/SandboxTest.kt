package org.halo.fleet.api

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import org.halo.fleet.session.ServerAddress
import org.halo.fleet.session.Session
import org.halo.fleet.sync.AgentCollection
import org.halo.fleet.sync.agentTitle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

/**
 * Talks to a running Fleet sandbox. Set FLEET_SANDBOX_URL and
 * FLEET_SANDBOX_TOKEN to run it, for example against `fleet sandbox` on
 * http://127.0.0.1:1337.
 */
class SandboxTest {

    private val url: String? = System.getenv("FLEET_SANDBOX_URL")

    @Test
    fun `creates an agent and hears about it on the collection stream`() = runBlocking {
        assumeTrue("FLEET_SANDBOX_URL is not set", url != null)
        val server = (ServerAddress.parse(url!!) as ServerAddress.Parsed.Valid).address
        val session = Session(server, System.getenv("FLEET_SANDBOX_TOKEN").orEmpty())
        val api = FleetApi(lazyOf(OkHttpClient()))

        val roles = api.request(session, "/roles").data!!.jsonArray
        val role = roles.first().jsonObject["name"]!!.jsonPrimitive.content
        val list = api.request(session, "/agents?inbox=unsettled&direction=backward&limit=100")
        val revision = list.revision
        assertNotNull(revision)

        val id = newId()
        val operation = prepareWrite(
            "/agents",
            buildJsonObject {
                put("id", id)
                put("role", role)
                putJsonObject("parameters") {}
                put("title", "Android transport test")
                putJsonObject("message") {
                    put("id", newId())
                    put("mode", "steer")
                    putJsonArray("content") {
                        addJsonObject {
                            put("type", "text")
                            put("text", "Hello from the Android test")
                        }
                    }
                }
            },
        )

        val update = withTimeout(20.seconds) {
            val updates = api.subscribe(session, "/agents/subscription", revision).produceIn(this)
            while (updates.receive() != SubscriptionUpdate.Status(SubscriptionStatus.Live)) continue
            api.write(session, operation)
            var event: SubscriptionUpdate
            do {
                event = updates.receive()
            } while (event !is ServerSentEvent || event.type != "update" || id !in event.data)
            updates.cancel()
            event as ServerSentEvent
        }
        val agents = Json.parseToJsonElement(update.data).jsonObject["agents"]!!.jsonArray
        assertTrue(agents.any { it.jsonObject["id"]?.jsonPrimitive?.content == id })
        println("Sandbox: roles=${roles.size}, list revision=$revision, created $id, update id=${update.id}")
    }

    @Test
    fun `the agent list follows an agent created and deleted, and keeps it deleted after resuming`() = runBlocking {
        assumeTrue("FLEET_SANDBOX_URL is not set", url != null)
        val server = (ServerAddress.parse(url!!) as ServerAddress.Parsed.Valid).address
        val session = Session(server, System.getenv("FLEET_SANDBOX_TOKEN").orEmpty())
        val api = FleetApi(lazyOf(OkHttpClient()))
        // The list is used from one thread, as on the main thread in the app.
        val scope = CoroutineScope(coroutineContext + Job())
        val list = AgentCollection(
            scope,
            read = { api.request(session, it) },
            follow = { path, after -> api.subscribe(session, path, after) },
        )
        val removals = Channel<List<String>>(Channel.UNLIMITED)
        scope.launch { list.removals.collect { removals.send(it) } }
        suspend fun connected() = withTimeout(20.seconds) {
            list.state.first { it.complete && it.status == SubscriptionStatus.Live }
        }

        list.start()
        connected()
        val role = api.request(session, "/roles").data!!.jsonArray.first().jsonObject["name"]!!.jsonPrimitive.content
        val id = newId()
        api.write(
            session,
            prepareWrite(
                "/agents",
                buildJsonObject {
                    put("id", id)
                    put("role", role)
                    putJsonObject("parameters") {}
                    put("title", "Android list test")
                },
            ),
        )
        val created = withTimeout(20.seconds) { list.state.first { it.agents[id] != null } }.agents[id]!!
        assertEquals("Android list test", agentTitle(created))

        api.request(session, "/agents/$id", method = "DELETE")
        withTimeout(20.seconds) { list.state.first { id in it.agents.deleted } }
        // The list state and the removals arrive separately, and other clients may delete agents too.
        val removed = withTimeout(20.seconds) {
            var batch: List<String>
            do batch = removals.receive() while (id !in batch)
            batch
        }
        assertEquals(listOf(id), removed)

        list.stop()
        list.start()
        connected()
        assertNull(list.state.value.agents[id])
        scope.cancel()
        println("Sandbox: listed ${list.state.value.agents.all.size} agents, created and deleted $id")
    }
}
