package org.halo.fleet.ui.queue

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import org.halo.fleet.api.FleetApi
import org.halo.fleet.api.ServerSentEvent
import org.halo.fleet.api.newId
import org.halo.fleet.api.prepareWrite
import org.halo.fleet.session.ServerAddress
import org.halo.fleet.session.Session
import org.halo.fleet.sync.AgentUpdate
import org.halo.fleet.sync.ContentBlock
import org.halo.fleet.sync.Conversation
import org.halo.fleet.sync.FleetJson
import org.halo.fleet.sync.MessageRecord
import org.halo.fleet.ui.composer.ShortMessages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

/**
 * Reorders, edits and removes queued messages of a busy agent on a running
 * Fleet sandbox with halo-org/fleet#95, and follows what its subscription
 * reports. Set FLEET_SANDBOX_URL and FLEET_SANDBOX_TOKEN to run it.
 */
class QueueSandboxTest {

    private val url: String? = System.getenv("FLEET_SANDBOX_URL")

    @Test
    fun `reorders, edits and removes queued messages, and ends late changes quietly`() = runBlocking {
        assumeTrue("FLEET_SANDBOX_URL is not set", url != null)
        val server = (ServerAddress.parse(url!!) as ServerAddress.Parsed.Valid).address
        val session = Session(server, System.getenv("FLEET_SANDBOX_TOKEN").orEmpty())
        val api = FleetApi(lazyOf(OkHttpClient()))
        val scope = CoroutineScope(coroutineContext + Job())
        suspend fun read(path: String) = api.request(session, path)
        fun message(mode: String, text: String) = buildJsonObject {
            put("id", newId())
            put("mode", mode)
            putJsonArray("content") {
                addJsonObject {
                    put("type", "text")
                    put("text", text)
                }
            }
        }

        // A slow reply keeps the first turn busy, so that queued messages wait.
        val script = buildJsonObject {
            put("text", List(80) { "word$it" }.joinToString(" "))
            put("delay_ms", 250)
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
                    put("title", "Android queue test")
                    put("message", message("steer", script.toString()))
                },
            ),
        )
        withTimeout(20.seconds) {
            while (read("/agents/$id/activity").data?.jsonObject?.get("turn")?.jsonPrimitive?.content != "active") delay(50)
        }
        val ids = listOf("First", "Second", "Third").map { text ->
            val queued = message("queue", text)
            api.write(session, prepareWrite("/agents/$id/messages", queued))
            queued["id"]!!.jsonPrimitive.content
        }
        val (first, second, third) = ids
        val start = read("/agents/$id/messages")
        val log = Conversation().apply { loadMessages(decode(start.data!!), start.revision!!) }
        assertEquals(ids, queuedMessages(log.pendingMessages()).map { it.id })
        val updates = api.subscribe(session, "/agents/$id/subscription", start.revision).produceIn(scope)

        val reads = mutableListOf<MessagesRead>()
        val queues = MessageQueues(
            scope,
            write = { api.write(session, it) },
            read = { api.request(session, it) },
            messages = ShortMessages(),
            onRead = { _, read -> reads += read },
            removals = emptyFlow(),
        )
        val queue = queues.of(id)
        val moved = queues.move(id, third, first)
        val edited = queues.edit(id, second, listOf(ContentBlock.Text("Second, edited")))
        val removed = queues.remove(id, first)
        // Shown at once, in the order made.
        assertEquals(listOf(third, second), queue.apply(queuedMessages(log.pendingMessages())).filterNot { it.removing }.map { it.id })
        assertTrue(moved.await())
        assertTrue(edited.await())
        assertTrue(removed.await())
        withTimeout(20.seconds) { while (reads.isEmpty()) delay(20) }
        assertTrue(queue.changes.isEmpty())

        // The confirming read, merged, and the subscription each give Fleet's queue as the changes left it.
        log.readMessages(reads.single().records, reads.single().revision)
        val shown = queuedMessages(log.pendingMessages())
        assertEquals(listOf(third, second), shown.map { it.id })
        assertEquals("Second, edited", shown[1].text)
        val followed = Conversation().apply { loadMessages(decode(start.data!!), start.revision!!) }
        withTimeout(20.seconds) {
            while (queuedMessages(followed.pendingMessages()).map { it.id } != listOf(third, second)) {
                val update = updates.receive() as? ServerSentEvent ?: continue
                if (update.type != "update" || update.id == null) continue
                followed.update(FleetJson.decodeFromString(AgentUpdate.serializer(), update.data), update.id!!)
            }
        }
        assertEquals("Second, edited", queuedMessages(followed.pendingMessages())[1].text)

        // A withdrawn message, and a place that is gone, end later changes quietly.
        assertFalse(queues.move(id, first, null).await())
        assertFalse(queues.move(id, third, first).await())
        assertTrue(queues.move(id, third, null).await())
        withTimeout(20.seconds) { while (reads.size < 2) delay(20) }
        assertEquals(listOf(second, third), queuedMessages(reads.last().records).map { it.id })
        assertNull(queues.of(id).failed(QueueChangeKind.Move, third))

        api.request(session, "/agents/$id/interrupts", method = "POST", body = buildJsonObject { put("include_async_tool_calls", false) }, key = newId())
        api.request(session, "/agents/$id", method = "DELETE")
        scope.cancel()
        println("Sandbox: agent $id queued ${ids.size} messages, reordered, edited and removed them; ${reads.size} confirming reads")
    }

    private fun decode(data: kotlinx.serialization.json.JsonElement): List<MessageRecord> =
        FleetJson.decodeFromJsonElement(ListSerializer(MessageRecord.serializer()), data)
}
