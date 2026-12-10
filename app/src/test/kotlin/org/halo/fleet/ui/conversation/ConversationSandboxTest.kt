package org.halo.fleet.ui.conversation

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.halo.fleet.sync.EventPayload
import okhttp3.OkHttpClient
import org.halo.fleet.api.FleetApi
import org.halo.fleet.api.newId
import org.halo.fleet.api.prepareWrite
import org.halo.fleet.session.ServerAddress
import org.halo.fleet.session.Session
import org.halo.fleet.sync.AgentCollection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.Collections
import kotlin.time.Duration.Companion.seconds

/**
 * Opens a scripted agent on a running Fleet sandbox and follows it as it
 * streams, calls a tool, answers and is deleted. Set FLEET_SANDBOX_URL and
 * FLEET_SANDBOX_TOKEN to run it.
 */
class ConversationSandboxTest {

    private val url: String? = System.getenv("FLEET_SANDBOX_URL")

    @Test
    fun `follows a scripted agent from its first message until it is deleted`() = runBlocking {
        assumeTrue("FLEET_SANDBOX_URL is not set", url != null)
        val server = (ServerAddress.parse(url!!) as ServerAddress.Parsed.Valid).address
        val session = Session(server, System.getenv("FLEET_SANDBOX_TOKEN").orEmpty())
        val api = FleetApi(lazyOf(OkHttpClient()))
        // The model is used from one thread, as on the main thread in the app.
        val scope = CoroutineScope(coroutineContext + Job())
        val agents = AgentCollection(scope, read = { api.request(session, it) }, follow = { _, _ -> emptyFlow() })
        val script = buildJsonObject {
            putJsonArray("steps") {
                addJsonObject {
                    put("text", "# Notes\n\nReading **the notes** now, one word at a time.")
                    put("delay_ms", 40)
                    putJsonArray("tool_calls") {
                        addJsonObject {
                            put("tool", "read")
                            putJsonObject("input") { put("path", "notes.txt") }
                        }
                    }
                }
                addJsonObject { put("text", "Done reading.") }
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
                    put("title", "Android conversation test")
                    putJsonObject("message") {
                        put("id", newId())
                        put("mode", "steer")
                        putJsonArray("content") {
                            addJsonObject {
                                put("type", "text")
                                put("text", script.toString())
                            }
                        }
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

        var sawPreview = false
        var sawIndicator = false
        withTimeout(30.seconds) {
            while (true) {
                sawPreview = sawPreview || model.chat.preview.isNotEmpty()
                sawIndicator = sawIndicator || model.chat.status.indicator != null
                val last = model.chat.history.lastOrNull() as? ChatItem.AgentReply
                if (last?.copyText == "Done reading." && model.chat.status.indicator == null) break
                delay(10)
            }
        }
        val kinds = model.chat.history.map { it::class.simpleName }
        // The tool call and its result belong to Trace, so chat shows the message and two replies.
        assertEquals(listOf("UserMessage", "AgentReply", "AgentReply"), kinds)
        assertTrue("a preview streamed", sawPreview)
        assertTrue("the agent was shown working", sawIndicator)
        assertEquals(emptyList<ChatItem.AgentReply>(), model.chat.preview)

        api.request(session, "/agents/$id", method = "DELETE")
        withTimeout(30.seconds) {
            while (model.chat.load != LoadState.Deleted) delay(10)
        }
        assertTrue(agents.isDeleted(id))
        model.stop()
        scope.cancel()
        println("Sandbox: followed $id through ${model.chat.history.size} chat items until it was deleted")
    }

    @Test
    fun `an agent left for another keeps up and opens again without reading`() = runBlocking {
        assumeTrue("FLEET_SANDBOX_URL is not set", url != null)
        val server = (ServerAddress.parse(url!!) as ServerAddress.Parsed.Valid).address
        val session = Session(server, System.getenv("FLEET_SANDBOX_TOKEN").orEmpty())
        val api = FleetApi(lazyOf(OkHttpClient()))
        val scope = CoroutineScope(coroutineContext + Job())
        val agents = AgentCollection(scope, read = { api.request(session, it) }, follow = { _, _ -> emptyFlow() })
        val positions = ReadingPositions()
        val follow = { path: String, after: String? -> api.subscribe(session, path, after) }
        val cache = ConversationCache(scope, follow, agents, positions).also { it.start() }
        val reads = Collections.synchronizedList(mutableListOf<String>())
        fun message(text: String) = buildJsonObject {
            put("id", newId())
            put("mode", "steer")
            putJsonArray("content") {
                addJsonObject {
                    put("type", "text")
                    put("text", buildJsonObject { putJsonArray("steps") { addJsonObject { put("text", text) } } }.toString())
                }
            }
        }
        suspend fun create(text: String): String {
            val id = newId()
            val body = buildJsonObject {
                put("id", id)
                put("role", "assistant")
                putJsonObject("parameters") {}
                put("title", "Android cache test")
                put("message", message(text))
            }
            api.write(session, prepareWrite("/agents", body))
            return id
        }
        fun open(id: String): Pair<ViewModelStore, ConversationModel> {
            val store = ViewModelStore()
            val factory = viewModelFactory {
                initializer {
                    ConversationModel(
                        agent = id,
                        call = null,
                        read = { reads += it; api.request(session, it) },
                        follow = follow,
                        agents = agents,
                        positions = positions,
                        onStreamStatus = {},
                        retries = emptyFlow(),
                        scope = CoroutineScope(scope.coroutineContext + Job(scope.coroutineContext.job)),
                        cache = cache,
                    )
                }
            }
            return store to ViewModelProvider.create(store, factory)[ConversationModel::class].also { it.start() }
        }
        suspend fun ConversationModel.awaitReply(text: String) = withTimeout(30.seconds) {
            while (chat.history.none { (it as? ChatItem.AgentReply)?.copyText == text }) delay(10)
        }
        fun Pair<ViewModelStore, ConversationModel>.leave() {
            second.stop()
            first.clear()
        }

        val a = create("First answer.")
        val b = create("Other answer.")
        try {
            val first = open(a)
            first.second.awaitReply("First answer.")
            first.leave()
            val other = open(b)
            other.second.awaitReply("Other answer.")
            val readsOfA = reads.count { it.startsWith("/agents/$a") }

            val sent = message("Second answer.")
            api.write(session, prepareWrite("/agents/$a/messages", sent))
            // A stays live while B shows, so the message reaches it there.
            val messageId = sent["id"]!!.jsonPrimitive.content
            withTimeout(30.seconds) {
                while (true) {
                    val entry = cache.take(a)
                    cache.release(entry)
                    val events = entry.conversation.state.value.events
                    if (events.any { (it.payload as? EventPayload.Input)?.messageId == messageId }) break
                    delay(10)
                }
            }
            other.leave()
            val again = open(a)

            assertEquals(LoadState.Ready, again.second.chat.load)
            again.second.awaitReply("Second answer.")
            assertEquals(readsOfA, reads.count { it.startsWith("/agents/$a") })
            again.leave()
            println("Sandbox: returned to $a and saw its new answer without reading it again")
        } finally {
            api.request(session, "/agents/$a", method = "DELETE")
            api.request(session, "/agents/$b", method = "DELETE")
            scope.cancel()
        }
    }
}
