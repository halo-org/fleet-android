package org.halo.fleet.ui.queue

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.api.WriteOperation
import org.halo.fleet.sync.AgentUpdate
import org.halo.fleet.sync.ContentBlock
import org.halo.fleet.sync.Conversation
import org.halo.fleet.sync.MessageOrigin
import org.halo.fleet.sync.MessageRecord
import org.halo.fleet.sync.RecordStatus
import org.halo.fleet.sync.call
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** Changes to queued messages, ported from Fleet Web's `queue.test.mjs`. */
class QueueChangesTest {

    private fun text(text: String) = ContentBlock.Text(text)

    private fun queuedRecord(id: String, position: String, content: List<ContentBlock> = listOf(text("Message $id"))) =
        MessageRecord(RecordStatus.PENDING, id, position, mode = "queue", content = content, origin = MessageOrigin())

    private fun conversation(vararg messages: MessageRecord) = Conversation().apply { loadMessages(messages.toList(), "10") }

    private fun Conversation.ids() = queuedMessages(pendingMessages()).map { it.id }

    private val ok = ApiResponse(null, null)

    /**
     * A Fleet that answers writes with [respond], given how many writes it
     * has had, and reads of the pending messages with [pending] at [revision].
     */
    private inner class Fleet(
        var respond: suspend (count: Int) -> ApiResponse = { ok },
        var pending: () -> List<MessageRecord> = { emptyList() },
        var revision: String = "20",
    ) {
        val writes = mutableListOf<WriteOperation>()
        val reads = mutableListOf<String>()

        suspend fun write(operation: WriteOperation): ApiResponse {
            writes += operation
            return respond(writes.size)
        }

        suspend fun read(path: String): ApiResponse {
            reads += path
            return ApiResponse(buildJsonArray { pending().forEach { add(json(it)) } }, revision)
        }
    }

    /** A scope for the changes, as the session's: a failed change fails only its own result. */
    private fun TestScope.session() = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))

    /** Changes for agent 7 whose reads merge into [log]. */
    private fun TestScope.changesFor(log: Conversation, fleet: Fleet, reads: MutableList<MessagesRead?> = mutableListOf()) = QueueChanges(
        "7",
        session(),
        fleet::write,
        fleet::read,
        onRead = { read ->
            reads += read
            if (read?.stashed == true) log.readStash(read.records, read.revision)
            else if (read != null) log.readMessages(read.records, read.revision)
        },
        decoding = StandardTestDispatcher(testScheduler),
    )

    private fun QueueChanges.shown(log: Conversation) = apply(queuedMessages(log.pendingMessages()))

    private fun conflict(code: String) = ApiError(409, code, "Message is not pending")

    @Test
    fun `a message from a tool call names its call, and others come from the person`() {
        assertEquals("call_1", MessageOrigin(MessageOrigin.TOOL_CALL, "call_1").call)
        assertNull(MessageOrigin(MessageOrigin.CLIENT).call)
        // An older Fleet sends no origin.
        assertNull((null as MessageOrigin?).call)
    }

    @Test
    fun `Fleet's reordered, edited and withdrawn messages show in its order`() {
        val log = conversation(queuedRecord("1", "1"), queuedRecord("2", "2"), queuedRecord("3", "3"))
        log.update(AgentUpdate(messages = listOf(queuedRecord("3", "1", listOf(text("Sooner"))))), "11")
        log.update(AgentUpdate(messages = listOf(queuedRecord("1", "4"), MessageRecord("deleted", "2"))), "12")

        assertEquals(listOf("3", "1"), log.ids())
        assertEquals(listOf(text("Sooner")), log.pendingMessages()[0].content)

        // An update from before the snapshot changes nothing.
        log.update(AgentUpdate(messages = listOf(queuedRecord("2", "0"))), "9")
        assertEquals(listOf("3", "1"), log.ids())
    }

    @Test
    fun `positions compare as numbers, not as text`() {
        val log = conversation(queuedRecord("1", "9"), queuedRecord("2", "10"))
        assertEquals(listOf("1", "2"), log.ids())
    }

    @Test
    fun `a read of the pending messages leaves out the rest, unless an update is newer`() {
        val log = conversation(queuedRecord("1", "1"), queuedRecord("2", "2"))
        log.update(AgentUpdate(messages = listOf(queuedRecord("3", "3"))), "13")
        log.readMessages(listOf(queuedRecord("2", "1")), "12")

        assertEquals(listOf("2", "3"), log.ids())
    }

    @Test
    fun `a read moves a withdrawn message's revision on, so an older update cannot bring it back`() {
        val log = conversation(queuedRecord("1", "1"))
        log.update(AgentUpdate(messages = listOf(MessageRecord("deleted", "1"))), "11")
        log.readMessages(emptyList(), "20")
        log.update(AgentUpdate(messages = listOf(queuedRecord("1", "1"))), "15")

        assertEquals(emptyList<String>(), log.ids())
    }

    @Test
    fun `an agent's changes are kept only while some are left to send or retry`() = runTest {
        var fail = true
        val fleet = Fleet(respond = { if (fail) throw IOException("Connection lost") else ok })
        val queues = MessageQueues(
            session(),
            write = fleet::write,
            read = fleet::read,
            messages = org.halo.fleet.ui.composer.ShortMessages(),
            onRead = { _, _ -> },
            removals = kotlinx.coroutines.flow.emptyFlow(),
            decoding = StandardTestDispatcher(testScheduler),
        )
        val queued = listOf(queued("1", "First"), queued("2", "Second"))
        // Showing a queue keeps nothing.
        assertTrue(queues.shown("7", queued) === queued)

        runCatching { queues.move("7", "2", "1").await() }
        runCurrent()
        // An uncertain move is kept for Retry, and shows nothing meanwhile.
        assertNotNull(queues.of("7").failed(QueueChangeKind.Move, "2"))
        assertEquals(listOf("1", "2"), queues.shown("7", queued).map { it.id })

        fail = false
        val failed = queues.of("7").failed(QueueChangeKind.Move, "2")!!
        assertTrue(queues.of("7").send(failed).await())
        runCurrent()
        assertTrue(queues.shown("7", queued) === queued)
    }

    @Test
    fun `editing keeps a message's images and drops its old text`() {
        val image = ContentBlock.Image("5")
        val content = listOf(text("First"), image, text("Second"))

        assertEquals("First\n\nSecond", messageText(content))
        assertEquals(listOf(text("Both"), image), editedContent(content, "Both"))
        assertEquals(listOf(image), editedContent(content, "  "))
    }

    @Test
    fun `a message moved to a place goes before the message that follows it there`() {
        val ids = listOf("1", "2", "3")

        assertEquals("1", moveBefore(ids, "3", 0))
        assertEquals("3", moveBefore(ids, "1", 1))
        assertNull(moveBefore(ids, "1", 2))
        assertEquals("3", moveBefore(ids, "2", 1))
    }

    @Test
    fun `consumption wins a race to stash a queued message`() = runTest {
        val fleet = Fleet(respond = { throw conflict("message_not_pending") })
        val changes = changesFor(conversation(), fleet)
        assertFalse(changes.stash("12").await())
        runCurrent()
        assertTrue(changes.changes.isEmpty())
        assertEquals(listOf("/agents/7/messages"), fleet.reads)
    }

    @Test
    fun `a draft stash joins the transfer sequence and refreshes the stash even without a delta`() = runTest {
        val gate = CompletableDeferred<ApiResponse>()
        val fleet = Fleet(respond = { gate.await() })
        val changes = changesFor(conversation(), fleet)
        changes.stash("12")
        var created = false
        launch { changes.createStash { created = true } }
        runCurrent()
        assertFalse(created)
        gate.complete(ok)
        runCurrent()
        assertTrue(created)
        assertTrue("/agents/7/stash" in fleet.reads)
        fleet.reads.clear()
        changes.createStash {}
        runCurrent()
        assertEquals(listOf("/agents/7/stash"), fleet.reads)
    }

    @Test
    fun `failed confirmation read cannot resurrect a released message`() = runTest {
        val fleet = Fleet()
        var unsupported = false
        var status = 503
        val changes = QueueChanges(
            "7", session(), fleet::write,
            read = { path -> if (path.endsWith("/stash")) throw ApiError(status, null, "Unavailable") else fleet.read(path) },
            onRead = {}, decoding = StandardTestDispatcher(testScheduler), onStashUnsupported = { unsupported = true },
        )
        val rows = listOf(queued("12", "One"))
        assertTrue(changes.release("12", "steer").await())
        testScheduler.advanceUntilIdle()
        assertTrue(changes.apply(rows, stashed = true).isEmpty())
        assertFalse(unsupported)
        changes.reconcile(emptyList(), emptyList())
        assertTrue(changes.changes.isEmpty())
        status = 405
        changes.createStash {}
        testScheduler.advanceUntilIdle()
        assertTrue(unsupported)
    }

    @Test
    fun `a full stash read keeps newer stream changes and bars replay even of unknown IDs`() {
        val log = Conversation()
        val old = MessageRecord("stashed", "1", "1")
        val newest = MessageRecord("stashed", "2", "2")
        log.update(AgentUpdate(stash = listOf(newest, MessageRecord("deleted", "1"))), "15")
        assertNull(log.stash.value)
        log.readStash(listOf(old), "12")
        log.update(AgentUpdate(stash = listOf(old.copy(id = "3"))), "11")
        assertEquals(listOf(newest), log.stash.value?.records)
        log.readStash(emptyList(), "19")
        log.readStash(listOf(old, newest), "16")
        assertEquals(emptyList<MessageRecord>(), log.stash.value?.records)
    }

    @Test
    fun `transfers allocate destination IDs once and read both collections`() = runTest {
        val fleet = Fleet(respond = { if (it == 2) throw IOException("Lost response") else ok })
        val changes = changesFor(conversation(), fleet)
        assertTrue(changes.stash("1").await())
        runCurrent()
        assertEquals(listOf("/agents/7/messages", "/agents/7/stash"), fleet.reads)
        assertTrue(runCatching { changes.release("2", "queue").await() }.isFailure)
        assertTrue(changes.release("2", "queue").await())
        runCurrent()
        val (stash, send, retry) = fleet.writes
        assertEquals("/agents/7/messages/1/stash", stash.path)
        assertEquals(setOf("id"), stash.body!!.jsonObject.keys)
        assertEquals("/agents/7/stash/2/send", send.path)
        assertEquals(setOf("mode", "id"), send.body!!.jsonObject.keys)
        assertEquals(JsonPrimitive("queue"), send.body.jsonObject["mode"])
        assertNotEquals(send.body.jsonObject["id"], stash.body.jsonObject["id"])
        assertNotEquals(stash.key, send.key)
        assertEquals(send, retry)
    }

    @Test
    fun `stash edits do not overlay a queue item of the same ID and gone messages refresh`() = runTest {
        val fleet = Fleet(respond = { if (it == 2) throw conflict("message_not_stashed") else ok })
        val changes = changesFor(conversation(), fleet)
        val rows = listOf(queued("12", "Old"))
        val saved = changes.edit("12", listOf(text("New")), stashed = true)
        assertEquals("New", changes.apply(rows, stashed = true).single().text)
        assertEquals("Old", changes.apply(rows).single().text)
        assertTrue(saved.await())
        runCurrent()
        assertFalse(changes.remove("12", stashed = true).await())
        runCurrent()
        val (edit, remove) = fleet.writes
        assertEquals("/agents/7/stash/12/content", edit.path)
        assertEquals("PUT", edit.method)
        assertEquals("/agents/7/stash/12", remove.path)
        assertEquals("DELETE", remove.method)
        assertEquals(listOf("/agents/7/stash", "/agents/7/stash"), fleet.reads)
        assertTrue(changes.changes.isEmpty())
    }

    @Test
    fun `each change sends its request with an idempotency key`() = runTest {
        val fleet = Fleet()
        val log = conversation(queuedRecord("1", "1"), queuedRecord("2", "2"))
        val changes = changesFor(log, fleet)
        val image = ContentBlock.Image("5")

        changes.edit("1", listOf(text("Shorter"), image)).await()
        changes.remove("2").await()

        val (edit, remove) = fleet.writes
        assertEquals("/agents/7/messages/1/content", edit.path)
        assertEquals("PUT", edit.method)
        assertEquals(
            buildJsonObject {
                putJsonArray("content") {
                    addJsonObject {
                        put("type", "text")
                        put("text", "Shorter")
                    }
                    addJsonObject {
                        put("type", "image")
                        put("blob_id", "5")
                    }
                }
            },
            edit.body,
        )
        assertEquals("/agents/7/messages/2", remove.path)
        assertEquals("DELETE", remove.method)
        assertNull(remove.body)
        assertNotNull(edit.key)
        assertNotNull(remove.key)
        assertNotEquals(edit.key, remove.key)
    }

    @Test
    fun `a move shows at once, until a read shows what Fleet made of it`() = runTest {
        val fleet = Fleet(pending = { listOf(queuedRecord("3", "0"), queuedRecord("1", "1")) })
        val log = conversation(queuedRecord("1", "1"), queuedRecord("2", "2"), queuedRecord("3", "3"))
        val reads = mutableListOf<MessagesRead?>()
        val changes = changesFor(log, fleet, reads)

        val moved = changes.move("3", "1")
        assertEquals(listOf("3", "1", "2"), changes.shown(log).map { it.id })
        assertTrue(moved.await())
        val sent = fleet.writes.single()
        assertEquals("/agents/7/messages/3/moves", sent.path)
        assertEquals("POST", sent.method)
        assertEquals(buildJsonObject { put("before", "1") }, sent.body)

        // Message 2 started its turn meanwhile, and the read shows it.
        runCurrent()
        assertEquals(listOf("/agents/7/messages"), fleet.reads)
        assertEquals(1, reads.size)
        assertTrue(changes.changes.isEmpty())
        assertEquals(listOf("3", "1"), changes.shown(log).map { it.id })
    }

    @Test
    fun `a move to the end names no message`() = runTest {
        val fleet = Fleet()
        val changes = changesFor(conversation(queuedRecord("1", "1")), fleet)
        changes.move("1", null).await()
        assertEquals(buildJsonObject { put("before", kotlinx.serialization.json.JsonNull) }, fleet.writes.single().body)
    }

    @Test
    fun `a removal marks the message until Fleet answers, then hides it`() = runTest {
        val answer = CompletableDeferred<ApiResponse>()
        val fleet = Fleet(respond = { answer.await() })
        val log = conversation(queuedRecord("1", "1"), queuedRecord("2", "2"))
        val changes = changesFor(log, fleet)

        val removed = changes.remove("1")
        runCurrent()
        assertEquals("DELETE", fleet.writes.single().method)
        assertTrue(changes.shown(log)[0].removing)

        answer.complete(ok)
        removed.await()
        assertEquals(listOf("2"), changes.shown(log).map { it.id })
    }

    @Test
    fun `a removal after a move stays hidden while the move is reported`() = runTest {
        val fleet = Fleet(pending = { listOf(queuedRecord("2", "2")) })
        val log = conversation(queuedRecord("1", "1"), queuedRecord("2", "2"))
        val changes = changesFor(log, fleet)

        val moved = changes.move("1", null)
        val removed = changes.remove("1")
        moved.await()
        removed.await()
        // The subscription reports the move before the removal.
        log.update(AgentUpdate(messages = listOf(queuedRecord("1", "3"))), "11")
        assertEquals(listOf("2"), changes.shown(log).map { it.id })
        runCurrent()
        assertEquals(listOf("2"), changes.shown(log).map { it.id })
    }

    @Test
    fun `moves show in the order they were made, as Fleet makes them`() = runTest {
        val fleet = Fleet(respond = { CompletableDeferred<ApiResponse>().await() })
        val log = conversation(queuedRecord("A", "1"), queuedRecord("B", "2"), queuedRecord("C", "3"), queuedRecord("D", "4"))
        val changes = changesFor(log, fleet)

        changes.move("A", "D")
        assertEquals(listOf("B", "C", "A", "D"), changes.shown(log).map { it.id })
        changes.move("D", "A")
        assertEquals(listOf("B", "C", "D", "A"), changes.shown(log).map { it.id })
        changes.move("A", "B")
        assertEquals(listOf("A", "B", "C", "D"), changes.shown(log).map { it.id })
    }

    @Test
    fun `an edit shows its text at once, keeping the message's place`() = runTest {
        val fleet = Fleet(respond = { CompletableDeferred<ApiResponse>().await() })
        val log = conversation(queuedRecord("1", "1"), queuedRecord("2", "2"))
        val changes = changesFor(log, fleet)

        changes.edit("1", listOf(text("Edited")))
        val shown = changes.shown(log)
        assertEquals(listOf("1", "2"), shown.map { it.id })
        assertEquals("Edited", shown[0].text)
    }

    @Test
    fun `changes reach Fleet one at a time, in the order they were made`() = runTest {
        val answers = mutableListOf<CompletableDeferred<ApiResponse>>()
        val fleet = Fleet(respond = { CompletableDeferred<ApiResponse>().also(answers::add).await() })
        val log = conversation(queuedRecord("1", "1"), queuedRecord("2", "2"), queuedRecord("3", "3"))
        val changes = changesFor(log, fleet)

        val first = changes.move("3", "1")
        val second = changes.move("2", "3")
        runCurrent()
        assertEquals(1, fleet.writes.size)
        answers[0].complete(ok)
        first.await()
        runCurrent()
        assertEquals(2, fleet.writes.size)
        assertEquals(buildJsonObject { put("before", "3") }, fleet.writes[1].body)
        answers[1].complete(ok)
        second.await()
        runCurrent()
        // One read, once none is left to send.
        assertEquals(1, fleet.reads.size)
    }

    @Test
    fun `a message that started its turn ends the change quietly`() = runTest {
        val fleet = Fleet(respond = { throw conflict("message_not_pending") })
        val log = conversation(queuedRecord("1", "1"), queuedRecord("2", "2"))
        val changes = changesFor(log, fleet)

        assertFalse(changes.edit("1", listOf(text("Too late"))).await())
        assertFalse(changes.move("2", "1").await())
        assertEquals(listOf("1", "2"), changes.shown(log).map { it.id })
        assertEquals("Message 1", changes.shown(log)[0].text)
        assertTrue(changes.changes.isEmpty())
    }

    @Test
    fun `a move before a message no longer pending ends quietly`() = runTest {
        val fleet = Fleet(respond = { throw conflict("conflict") })
        val log = conversation(queuedRecord("1", "1"), queuedRecord("2", "2"))
        val changes = changesFor(log, fleet)

        assertFalse(changes.move("2", "1").await())
        assertTrue(changes.changes.isEmpty())
    }

    @Test
    fun `retrying an uncertain change repeats its request exactly`() = runTest {
        val fleet = Fleet(respond = { count -> if (count == 1) throw IOException("Connection lost") else ok })
        val log = conversation(queuedRecord("1", "1"), queuedRecord("2", "2"))
        val changes = changesFor(log, fleet)

        val error = runCatching { changes.edit("2", listOf(text("Mine"))).await() }.exceptionOrNull()
        assertTrue(error is IOException && isUncertain(error))
        // Fleet's state shows meanwhile, even as another client edits the message.
        log.update(AgentUpdate(messages = listOf(queuedRecord("2", "2", listOf(text("Theirs"))))), "11")
        assertEquals("Theirs", changes.shown(log)[1].text)

        val failed = changes.failed(QueueChangeKind.Edit, "2")
        assertNotNull(failed)
        assertTrue(changes.send(failed!!).await())
        assertEquals(2, fleet.writes.size)
        assertEquals(fleet.writes[0], fleet.writes[1])
    }

    @Test
    fun `a server error leaves the change uncertain too`() = runTest {
        val fleet = Fleet(respond = { throw ApiError(503, null, "Unavailable") })
        val changes = changesFor(conversation(queuedRecord("1", "1")), fleet)

        runCatching { changes.remove("1").await() }
        assertNotNull(changes.failed(QueueChangeKind.Remove, "1"))
        // An uncertain change no longer shows.
        assertFalse(changes.shown(conversation(queuedRecord("1", "1")))[0].removing)
    }

    @Test
    fun `a new change after an uncertain one is a new request`() = runTest {
        val fleet = Fleet(respond = { count -> if (count == 1) throw IOException("Connection lost") else ok })
        val log = conversation(queuedRecord("1", "1"), queuedRecord("2", "2"))
        val changes = changesFor(log, fleet)

        runCatching { changes.move("2", "1").await() }
        changes.move("2", "1").await()
        assertNotEquals(fleet.writes[0].key, fleet.writes[1].key)
        assertNull(changes.failed(QueueChangeKind.Move, "2"))
    }

    @Test
    fun `a Fleet without these requests leaves the queue as it was`() = runTest {
        val fleet = Fleet(respond = { throw ApiError(404, "not_found", "Not found") })
        val log = conversation(queuedRecord("1", "1"), queuedRecord("2", "2"))
        val changes = changesFor(log, fleet)

        val error = runCatching { changes.remove("1").await() }.exceptionOrNull()
        assertTrue(error != null && isUnsupported(error) && !isUncertain(error))
        assertEquals(listOf("1", "2"), changes.shown(log).map { it.id })
        assertTrue(changes.changes.isEmpty())
        assertFalse(isUnsupported(ApiError(404, "agent_not_found", "No agent")))
        assertTrue(isUnsupported(ApiError(405, null, "Method not allowed")))
        assertEquals("This version of Fleet can’t reorder queued messages.", MessageQueues.describe(ApiError(405, null, ""), QueueChangeKind.Move))
    }

    @Test
    fun `a failed read stops showing the changes, and the subscription shows Fleet's state`() = runTest {
        var reads = 0
        val fleet = Fleet()
        val log = conversation(queuedRecord("1", "1"), queuedRecord("2", "2"))
        val merged = mutableListOf<MessagesRead?>()
        val changes = QueueChanges(
            "7",
            session(),
            fleet::write,
            read = {
                reads++
                throw IOException("Connection lost")
            },
            onRead = { merged += it },
            decoding = StandardTestDispatcher(testScheduler),
        )

        changes.move("2", "1").await()
        testScheduler.advanceUntilIdle()
        // Read three times, as a write retries, then given up.
        assertEquals(3, reads)
        assertEquals(listOf<MessagesRead?>(null), merged)
        assertTrue(changes.changes.isEmpty())
    }

    @Test
    fun `failures are described as Fleet Web describes them`() {
        assertEquals("Could not confirm the removal. Retry to confirm it.", MessageQueues.describe(IOException(), QueueChangeKind.Remove))
        assertEquals("Could not confirm the edit. Retry to confirm it.", MessageQueues.describe(ApiError(502, null, ""), QueueChangeKind.Edit))
        assertEquals("Managed agents require a driving tool call", MessageQueues.describe(ApiError(403, "agent_denied", "Managed agents require a driving tool call"), QueueChangeKind.Move))
    }

    private fun json(record: MessageRecord): JsonObject = buildJsonObject {
        put("status", record.status)
        put("id", record.id)
        record.position?.let { put("position", it) }
        record.mode?.let { put("mode", it) }
        put(
            "content",
            JsonArray(
                record.content.map { block ->
                    buildJsonObject {
                        when (block) {
                            is ContentBlock.Text -> {
                                put("type", "text")
                                put("text", block.text)
                            }
                            is ContentBlock.Image -> {
                                put("type", "image")
                                put("blob_id", block.blobId)
                            }
                            is ContentBlock.Attachment, is ContentBlock.Unknown -> error("Not used here")
                        }
                    }
                },
            ),
        )
        record.origin?.let { origin ->
            putJsonObject("origin") {
                put("type", origin.type)
                origin.callId?.let { put("call_id", it) }
            }
        }
    }
}
