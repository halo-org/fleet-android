package org.halo.fleet.api

import kotlinx.coroutines.flow.produceIn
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
import org.junit.Assert.assertNotNull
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
}
