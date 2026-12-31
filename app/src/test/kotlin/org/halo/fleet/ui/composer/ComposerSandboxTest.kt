package org.halo.fleet.ui.composer

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import org.halo.fleet.api.FleetApi
import org.halo.fleet.api.AttachmentFile
import org.halo.fleet.api.discardUpload
import org.halo.fleet.api.upload
import org.halo.fleet.session.ServerAddress
import org.halo.fleet.session.Session
import org.halo.fleet.ui.newagent.NewAgentInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Base64
import kotlin.time.Duration.Companion.seconds

/**
 * Creates an agent from the composer on a running Fleet sandbox, keeps its
 * turn busy with a slow script, then queues, steers, sends an image and
 * interrupts. Set FLEET_SANDBOX_URL and FLEET_SANDBOX_TOKEN to run it.
 */
class ComposerSandboxTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val url: String? = System.getenv("FLEET_SANDBOX_URL")

    @Test
    fun `creates, queues, steers, sends an image and interrupts`() = runBlocking {
        assumeTrue("FLEET_SANDBOX_URL is not set", url != null)
        val server = (ServerAddress.parse(url!!) as ServerAddress.Parsed.Valid).address
        val session = Session(server, System.getenv("FLEET_SANDBOX_TOKEN").orEmpty())
        val api = FleetApi(lazyOf(OkHttpClient()))
        val scope = CoroutineScope(coroutineContext + Job())
        val composer = Composer(
            scope,
            DraftStore(File(folder.root, "drafts.json"), scope),
            write = { api.write(session, it) },
            upload = { upload, onProgress -> api.upload(session, upload, onProgress) },
            discardUpload = { api.discardUpload(session, it) },
            isDeleted = { false },
            removals = emptyFlow(),
        )
        fun type(key: String, text: String) {
            composer.draft(key).text.setTextAndPlaceCursorAtEnd(text)
            Snapshot.sendApplyNotifications()
        }
        suspend fun read(path: String) = api.request(session, path).data!!
        suspend fun idle() = withTimeout(20.seconds) { while (composer.sending) delay(20) }

        // A slow reply keeps the first turn busy for several seconds.
        val script = buildJsonObject {
            put("text", List(60) { "word$it" }.joinToString(" "))
            put("delay_ms", 150)
        }
        withTimeout(20.seconds) { while (!composer.ready) delay(10) }
        type(NEW_AGENT, script.toString())
        val created = scope.async { composer.events.first() as ComposerEvent.Created }
        assertEquals(
            SendStart.Started,
            composer.send(NEW_AGENT, newAgent = { NewAgentInput.Ready("assistant", JsonObject(emptyMap())) }),
        )
        val id = withTimeout(20.seconds) { created.await() }.agent
        idle()
        assertNull(composer.unconfirmed)
        withTimeout(20.seconds) {
            while (read("/agents/$id/activity").jsonObject["turn"]?.jsonPrimitive?.content != "active") delay(50)
        }

        type(id, "Then say goodbye.")
        composer.send(id, Delivery.Queue)
        idle()
        val queued = read("/agents/$id/messages").jsonArray.map { it.jsonObject }
        assertTrue(queued.any { it["mode"]?.jsonPrimitive?.content == "queue" })
        assertEquals("", composer.draft(id).text.text.toString())

        type(id, "Steer: keep going.")
        composer.send(id, Delivery.Steer)
        idle()
        assertNull(composer.messages.current)

        // An image-only message, uploaded in chunks and sent by reference.
        val png = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==")
        composer.attach(id, listOf(AttachmentFile("dot.png", "image/png", png.size.toLong()) { png.inputStream() }))
        withTimeout(20.seconds) { while (composer.attachments.pending(id)) delay(20) }
        val blob = composer.attachments.ready(id).single().blobId
        composer.send(id, Delivery.Queue)
        idle()
        assertTrue(composer.attachments.of(id).isEmpty())

        composer.interrupt(id)
        withTimeout(20.seconds) { while (composer.interrupting.isNotEmpty()) delay(20) }
        assertNull(composer.messages.current)
        suspend fun events() = read("/agents/$id/events?direction=backward&limit=100").jsonArray.map { it.jsonObject["payload"]?.jsonObject }
        fun interrupted(payload: JsonObject?) =
            payload?.get("type")?.jsonPrimitive?.content == "turn_end" && payload["reason"]?.jsonPrimitive?.content == "interrupted"
        fun hasImage(payload: JsonObject?) =
            (payload?.get("content") as? JsonArray)?.any { it.jsonObject["blob_id"]?.jsonPrimitive?.content == blob } == true
        var events = events()
        withTimeout(30.seconds) {
            while (events.none(::interrupted) || events.none(::hasImage)) {
                delay(100)
                events = events()
            }
        }
        api.request(session, "/agents/$id", method = "DELETE")
        scope.cancel()
        println("Sandbox: created $id, queued, steered, sent blob $blob and interrupted; ${events.size} events")
    }
}
