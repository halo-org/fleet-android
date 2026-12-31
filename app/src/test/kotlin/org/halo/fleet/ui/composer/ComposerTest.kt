package org.halo.fleet.ui.composer

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.AttachmentFile
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.api.WriteOperation
import org.halo.fleet.ui.newagent.NewAgentInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** Sending, retrying and forgetting, against a fake Fleet that answers each write as told. */
@OptIn(ExperimentalCoroutinesApi::class)
class ComposerTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val file: File get() = File(folder.root, "drafts.json")
    private val writes = mutableListOf<WriteOperation>()
    private val answers = ArrayDeque<suspend () -> ApiResponse>()
    private val deleted = mutableSetOf<String>()
    private val discarded = mutableListOf<String>()
    private val removals = MutableSharedFlow<List<String>>(extraBufferCapacity = 8)
    private val events = mutableListOf<ComposerEvent>()

    private fun TestScope.composer(load: Boolean = true): Composer {
        val composer = Composer(
            backgroundScope,
            DraftStore(file, backgroundScope, StandardTestDispatcher(testScheduler)),
            write = { operation ->
                writes += operation
                (answers.removeFirstOrNull() ?: { ApiResponse(null, null) })()
            },
            upload = { _, _ -> "42" },
            discardUpload = { discarded += it },
            isDeleted = { it in deleted },
            removals = removals,
        )
        backgroundScope.launch { composer.events.collect { events += it } }
        if (load) runCurrent()
        return composer
    }

    private fun TestScope.type(composer: Composer, key: String, text: String) {
        composer.draft(key).text.setTextAndPlaceCursorAtEnd(text)
        Snapshot.sendApplyNotifications()
        runCurrent()
    }

    private fun TestScope.saved(): SavedDrafts {
        val store = DraftStore(file, backgroundScope, StandardTestDispatcher(testScheduler))
        val read = CompletableDeferred<SavedDrafts>()
        backgroundScope.launch { read.complete(store.read()) }
        runCurrent()
        return read.getCompleted()
    }

    private fun failWith(error: Exception) = answers.addLast { throw error }

    private val WriteOperation.message get() = body!!.jsonObject

    @Test
    fun `a message steers by default and the sent draft is cleared`() = runTest {
        val composer = composer()
        type(composer, "7", "  Fix the build \n")

        assertEquals(SendStart.Started, composer.send("7"))
        assertTrue(composer.sending)
        runCurrent()

        val operation = writes.single()
        assertEquals("/agents/7/messages", operation.path)
        assertEquals("steer", operation.message["mode"]!!.jsonPrimitive.content)
        assertEquals(
            listOf(buildJsonObject {
                put("type", "text")
                put("text", "Fix the build")
            }),
            operation.message["content"]!!.jsonArray,
        )
        assertEquals("", composer.draft("7").text.text.toString())
        assertNull(composer.unconfirmed)
        assertEquals(false, composer.sending)
        assertNull(saved().unconfirmed)
    }

    @Test
    fun `stash keeps the draft and repeats its exact request after a lost response and restart`() = runTest {
        val first = composer()
        type(first, "7", "Later")
        first.attachments.restore("7", listOf(AttachmentRef("42", "diagram.png", 500)))
        failWith(IOException("reset"))
        first.send("7", Delivery.Stash)
        runCurrent()
        val operation = writes.single()
        assertEquals("/agents/7/stash", operation.path)
        assertEquals("POST", operation.method)
        assertEquals(setOf("id", "content"), operation.message.keys)
        assertEquals(JsonPrimitive("42"), operation.message.getValue("content").jsonArray.last().jsonObject["blob_id"])
        val second = composer()
        assertEquals("Later", second.draft("7").text.text.toString())
        assertEquals(SendStart.Ignored, second.send("7"))
        assertEquals(SendStart.Started, second.send("7", Delivery.Stash))
        runCurrent()
        assertEquals(listOf(operation, operation), writes)
        assertTrue(second.draft("7").images.isEmpty())
        assertTrue(second.draft("7").text.text.isEmpty())
    }

    @Test
    fun `startup cannot replace a persisted stash and a downgrade need not block other sends`() = runTest {
        val first = composer()
        type(first, "7", "Later")
        failWith(IOException("reset"))
        first.send("7", Delivery.Stash)
        runCurrent()
        val second = composer(load = false)
        second.draft("7").text.setTextAndPlaceCursorAtEnd("Later")
        assertEquals(SendStart.Ignored, second.send("7", Delivery.Stash))
        runCurrent()
        assertEquals(writes.single(), second.unconfirmed!!.operation)
        type(second, "8", "Different message")
        assertEquals(SendStart.Ignored, second.send("8"))
        val forget = second.messages.current!!.action!!
        assertEquals("Forget request", forget.label)
        forget.run()
        assertEquals(SendStart.Started, second.send("8"))
        runCurrent()
        assertEquals("/agents/8/messages", writes.last().path)
        assertEquals("Later", second.draft("7").text.text.toString())
        assertNull(saved().unconfirmed)
    }

    @Test
    fun `manual completion invalidates an earlier stash Retry`() = runTest {
        val composer = composer()
        type(composer, "7", "A")
        failWith(IOException("reset"))
        composer.send("7", Delivery.Stash)
        runCurrent()
        val retry = composer.messages.current!!.action!!
        composer.send("7", Delivery.Stash)
        runCurrent()
        assertNull(composer.messages.current)
        type(composer, "7", "B")
        retry.run()
        runCurrent()
        assertEquals(2, writes.size)
        assertEquals(writes.first(), writes.last())
        assertEquals("B", composer.draft("7").text.text.toString())
    }

    @Test
    fun `stash waits for picked files and is never a new agent mode`() = runTest {
        val composer = composer()
        type(composer, NEW_AGENT, "New")
        assertEquals(SendStart.Ignored, composer.send(NEW_AGENT, Delivery.Stash))
        type(composer, "7", "Wait")
        backgroundScope.launch { composer.attach("7") { CompletableDeferred<List<AttachmentFile>>().await() } }
        runCurrent()
        assertEquals(SendStart.Ignored, composer.send("7", Delivery.Stash))
        assertTrue(writes.isEmpty())
    }

    @Test
    fun `queueing sends for the next turn`() = runTest {
        val composer = composer()
        type(composer, "7", "After this")
        composer.send("7", Delivery.Queue)
        runCurrent()
        assertEquals("queue", writes.single().message["mode"]!!.jsonPrimitive.content)
    }

    @Test
    fun `nothing is sent without content, or while another send runs`() = runTest {
        val composer = composer()
        type(composer, "7", " \n ")
        assertEquals(SendStart.Ignored, composer.send("7"))
        type(composer, "7", "One")
        answers.addLast { CompletableDeferred<ApiResponse>().await() }
        composer.send("7")
        runCurrent()
        type(composer, "8", "Two")
        assertEquals(SendStart.Ignored, composer.send("8"))
        assertEquals(1, writes.size)
    }

    @Test
    fun `the send is saved before its request starts`() = runTest {
        val composer = composer()
        type(composer, "7", "Hello")
        var savedFirst: UnconfirmedSend? = null
        answers.addLast {
            savedFirst = DraftStore(file, backgroundScope, StandardTestDispatcher(testScheduler)).read().unconfirmed
            ApiResponse(null, null)
        }
        composer.send("7")
        runCurrent()
        assertEquals(writes.single(), savedFirst?.operation)
    }

    @Test
    fun `a lost answer keeps the draft and Retry repeats the exact request`() = runTest {
        val composer = composer()
        type(composer, "7", "Hello")
        failWith(IOException("reset"))
        composer.send("7")
        runCurrent()

        val message = composer.messages.current!!
        assertEquals("Could not reach Fleet. Your draft is kept.", message.text)
        assertEquals("Retry", message.action!!.label)
        assertEquals("Hello", composer.draft("7").text.text.toString())
        assertNotNull(composer.unconfirmed)

        message.action!!.run()
        runCurrent()
        assertEquals(2, writes.size)
        assertEquals(writes[0], writes[1])
        assertNull(composer.unconfirmed)
    }

    @Test
    fun `after a restart the unconfirmed send is retried with the same IDs and key`() = runTest {
        val first = composer()
        type(first, "7", "Hello")
        first.send("7", Delivery.Queue)
        failWith(ApiError(503, null, "Fleet is busy."))
        runCurrent()

        // A new process reads the draft, its images and the unconfirmed send back, and sends nothing by itself.
        first.attachments.restore("7", listOf(AttachmentRef("42", "cat.png", 10)))
        runCurrent()
        val second = composer()
        assertEquals("Hello", second.draft("7").text.text.toString())
        assertEquals(listOf(AttachmentRef("42", "cat.png", 10)), second.attachments.ready("7"))
        assertEquals(AttachmentStatus.Ready("42"), second.attachments.of("7").single().status)
        assertEquals(writes[0], second.unconfirmed?.operation)
        assertEquals(1, writes.size)
        // A plain send repeats it as first sent, queued.
        second.attachments.restore("7", emptyList())
        second.send("7")
        runCurrent()
        assertEquals(writes[0], writes[1])
        assertNull(saved().unconfirmed)
    }

    @Test
    fun `a media-only draft retains types and names through a restart and queue`() = runTest {
        val first = composer()
        first.attachments.restore("7", listOf(AttachmentRef("42", "voice.m4a", 10, "audio/mp4"), AttachmentRef("43", "clip.mp4", 20, "video/mp4")))
        runCurrent()
        composer().send("7", Delivery.Queue)
        runCurrent()

        val parts = writes.single().message.getValue("content").jsonArray
        assertEquals(listOf("audio/mp4", "video/mp4"), parts.map { it.jsonObject.getValue("media_type").jsonPrimitive.content })
        assertEquals(JsonPrimitive("voice.m4a"), parts.first().jsonObject["name"])
        assertEquals(JsonPrimitive("attachment"), parts.last().jsonObject["type"])
    }

    @Test
    fun `a removed image is retained while a send is uncertain`() = runTest {
        val composer = composer()
        val file = AttachmentFile("chart.png", "image/png", 10) { error("not opened") }
        composer.attachments.add("7", listOf(file))
        runCurrent()
        failWith(IOException("reset"))
        composer.send("7")
        runCurrent()
        composer.attachments.remove("7", composer.attachments.of("7").single())
        runCurrent()
        assertTrue(discarded.isEmpty())
    }

    @Test
    fun `an expired image asks for reattachment instead of a retry`() = runTest {
        val composer = composer()
        composer.attachments.restore("7", listOf(AttachmentRef("42", "chart.png", 10)))
        failWith(ApiError(404, "not_found", "Blob or upload not found"))
        composer.send("7")
        runCurrent()
        val message = composer.messages.current!!
        assertTrue(message.text.contains("attach it again"))
        assertNull(message.action)
        assertNull(composer.unconfirmed)
    }

    @Test
    fun `a rejection drops the unconfirmed send and the next attempt gets a new key`() = runTest {
        val composer = composer()
        type(composer, "7", "Hello")
        failWith(ApiError(422, null, "Too long."))
        composer.send("7")
        runCurrent()
        assertEquals("Too long. Your draft is kept.", composer.messages.current!!.text)
        assertNull(composer.unconfirmed)

        composer.send("7")
        runCurrent()
        assertNotEquals(writes[0].key, writes[1].key)
        assertNotEquals(writes[0].message["id"], writes[1].message["id"])
    }

    @Test
    fun `a conflict or a server error keeps the unconfirmed send`() = runTest {
        val composer = composer()
        type(composer, "7", "Hello")
        failWith(ApiError(409, null, "Conflict."))
        composer.send("7")
        runCurrent()
        assertNotNull(composer.unconfirmed)
        failWith(ApiError(500, null, "Oops."))
        composer.send("7")
        runCurrent()
        assertNotNull(composer.unconfirmed)
        assertEquals(writes[0], writes[1])
    }

    @Test
    fun `a different message waits for the unconfirmed one, and Restore puts it back`() = runTest {
        val composer = composer()
        type(composer, "7", "Hello")
        failWith(IOException("reset"))
        composer.send("7", Delivery.Queue)
        runCurrent()

        type(composer, "8", "Something else")
        assertEquals(SendStart.Ignored, composer.send("8"))
        val blocked = composer.messages.current!!
        assertEquals("An earlier send is still unconfirmed. Retry it before sending a different message.", blocked.text)
        assertEquals("7", blocked.agent)
        assertEquals(1, writes.size)

        type(composer, "7", "Hello, edited")
        blocked.action!!.run()
        runCurrent()
        assertEquals("Hello", composer.draft("7").text.text.toString())
        assertEquals("7", (events.single() as ComposerEvent.Restored).fingerprint.agent)
    }

    @Test
    fun `a draft changed while sending is kept`() = runTest {
        val composer = composer()
        type(composer, "7", "Hello")
        val answer = CompletableDeferred<ApiResponse>()
        answers.addLast { answer.await() }
        composer.send("7")
        runCurrent()
        type(composer, "7", "Hello, and more")
        answer.complete(ApiResponse(null, null))
        runCurrent()
        assertEquals("Hello, and more", composer.draft("7").text.text.toString())
    }

    @Test
    fun `a new agent is created with its role, parameters and a title from its message`() = runTest {
        val composer = composer()
        type(composer, NEW_AGENT, "Plan the\nrelease")
        val parameters = buildJsonObject { put("depth", 2) }

        composer.send(NEW_AGENT, newAgent = { NewAgentInput.Ready("planner", parameters) }, focused = true)
        runCurrent()

        val operation = writes.single()
        assertEquals("/agents", operation.path)
        val body = operation.message
        val id = body["id"]!!.jsonPrimitive.content
        assertEquals(JsonPrimitive("planner"), body["role"])
        assertEquals(parameters, body["parameters"])
        assertEquals(JsonPrimitive("Plan the release"), body["title"])
        assertEquals("steer", body["message"]!!.jsonObject["mode"]!!.jsonPrimitive.content)
        assertEquals(listOf(ComposerEvent.Created(id, "planner")), events)
        assertEquals(id, composer.focusOnOpen)
        assertEquals("", composer.draft(NEW_AGENT).text.text.toString())
    }

    @Test
    fun `a new agent needs a role, and parameters that read`() = runTest {
        val composer = composer()
        type(composer, NEW_AGENT, "Plan")
        assertEquals(SendStart.NeedsRole, composer.send(NEW_AGENT, newAgent = { NewAgentInput.NoRole }))
        assertEquals(SendStart.Ignored, composer.send(NEW_AGENT, newAgent = { NewAgentInput.Invalid("Depth: Enter a number.") }))
        assertTrue(writes.isEmpty())
    }

    @Test
    fun `a deleted agent takes its draft, unconfirmed send and messages with it`() = runTest {
        val composer = composer()
        type(composer, "7", "Hello")
        type(composer, "8", "Keep me")
        failWith(IOException("reset"))
        composer.send("7")
        runCurrent()

        removals.emit(listOf("7"))
        runCurrent()

        assertNull(composer.unconfirmed)
        assertNull(composer.messages.current)
        assertEquals("", composer.draft("7").text.text.toString())
        assertEquals(mapOf("8" to "Keep me"), saved().texts)
    }

    @Test
    fun `a failure for an agent deleted meanwhile says nothing`() = runTest {
        val composer = composer()
        type(composer, "7", "Hello")
        answers.addLast {
            deleted += "7"
            throw ApiError(404, null, "Not found.")
        }
        composer.send("7")
        runCurrent()
        assertNull(composer.messages.current)
    }

    @Test
    fun `an agent Fleet cannot find drops the message waiting for it`() = runTest {
        val composer = composer()
        type(composer, "7", "Hello")
        failWith(IOException("reset"))
        composer.send("7")
        runCurrent()
        composer.agentMissing("8")
        assertNotNull(composer.unconfirmed)
        composer.agentMissing("7")
        assertNull(composer.unconfirmed)
    }

    @Test
    fun `drafts are saved as they change, and an emptied draft is removed`() = runTest {
        val composer = composer()
        type(composer, "7", "Hello")
        type(composer, NEW_AGENT, "A task")
        assertEquals(mapOf("7" to "Hello", NEW_AGENT to "A task"), saved().texts)

        type(composer, "7", "")
        assertEquals(mapOf(NEW_AGENT to "A task"), saved().texts)
    }

    @Test
    fun `short messages last 6,5 s, or 12 s with an action`() {
        assertEquals(6500L, ShortMessage("Saved.").duration.inWholeMilliseconds)
        assertEquals(12_000L, ShortMessage("Failed.", ShortMessage.Action("Retry") {}).duration.inWholeMilliseconds)
        val messages = ShortMessages()
        val first = ShortMessage("First")
        messages.show(first)
        messages.show("Second")
        messages.dismiss(first)
        assertEquals("Second", messages.current?.text)
    }

    @Test
    fun `interrupting leaves async calls running and runs once at a time`() = runTest {
        val composer = composer()
        val answer = CompletableDeferred<ApiResponse>()
        answers.addLast { answer.await() }
        composer.interrupt("7")
        composer.interrupt("7")
        runCurrent()
        assertEquals(setOf("7"), composer.interrupting)
        answer.complete(ApiResponse(null, null))
        runCurrent()

        val operation = writes.single()
        assertEquals("/agents/7/interrupts", operation.path)
        assertEquals(buildJsonObject { put("include_async_tool_calls", false) }, operation.body)
        assertTrue(composer.interrupting.isEmpty())

        failWith(ApiError(409, null, "Nothing to interrupt."))
        composer.interrupt("7")
        runCurrent()
        assertEquals("Nothing to interrupt.", composer.messages.current?.text)
    }

    @Test
    fun `stopping background work interrupts async calls too and blocks other interrupts meanwhile`() = runTest {
        val composer = composer()
        val answer = CompletableDeferred<ApiResponse>()
        answers.addLast { answer.await() }
        composer.stopBackground("7")
        composer.stopBackground("7")
        composer.interrupt("7")
        runCurrent()
        // The interrupt shows as pending while the stop runs.
        assertEquals(setOf("7"), composer.interrupting)
        assertEquals(setOf("7"), composer.stopping)
        answer.complete(ApiResponse(null, null))
        runCurrent()

        val operation = writes.single()
        assertEquals("/agents/7/interrupts", operation.path)
        assertEquals(buildJsonObject { put("include_async_tool_calls", true) }, operation.body)
        assertTrue(composer.stopping.isEmpty())
    }

    @Test
    fun `image-only messages send image blocks`() = runTest {
        val composer = composer()
        composer.attachments.restore("7", listOf(AttachmentRef("42", "cat.png", 10)))
        composer.send("7")
        runCurrent()
        assertEquals(
            listOf(buildJsonObject {
                put("type", "image")
                put("blob_id", "42")
            }),
            writes.single().message["content"]!!.jsonArray,
        )
        assertTrue(composer.attachments.of("7").isEmpty())

        composer.attachments.restore(NEW_AGENT, listOf(AttachmentRef("43", "dog.png", 10)))
        composer.send(NEW_AGENT, newAgent = { NewAgentInput.Ready("planner", JsonObject(emptyMap())) })
        runCurrent()
        assertEquals(JsonPrimitive("Image"), writes[1].message["title"])
    }

    @Test
    fun `shared text follows what the draft already has`() = runTest {
        val composer = composer()
        type(composer, "7", "Look at this:")
        composer.share("7", "https://example.com/log")
        composer.share(NEW_AGENT, "Fresh")
        assertEquals("Look at this:\n\nhttps://example.com/log", composer.draft("7").text.text.toString())
        assertEquals("Fresh", composer.draft(NEW_AGENT).text.text.toString())
    }

    @Test
    fun `shared text that would make the draft too long is left out`() = runTest {
        val composer = composer()
        type(composer, "7", "x".repeat(MAX_DRAFT_LENGTH - 5))
        composer.share("7", "longer than five")
        assertEquals(MAX_DRAFT_LENGTH - 5, composer.draft("7").text.text.length)
        assertNotNull(composer.messages.current)
    }
}
