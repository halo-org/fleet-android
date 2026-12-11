package org.halo.fleet.ui.queue

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.api.WriteOperation
import org.halo.fleet.api.prepareWrite
import org.halo.fleet.sync.ContentBlock
import org.halo.fleet.sync.FleetJson
import org.halo.fleet.sync.MessageRecord
import kotlin.time.Duration.Companion.milliseconds

enum class QueueChangeKind { Edit, Remove, Move }

/**
 * One change to a queued message, prepared once so that a retry repeats
 * the same request under the same idempotency key. An edit has the new
 * [content], and a move the message it goes [before], or null for the end.
 */
class QueueChange internal constructor(
    val kind: QueueChangeKind,
    val id: String,
    val content: List<ContentBlock>?,
    val before: String?,
    val operation: WriteOperation,
) {
    enum class State { Sending, Sent, Failed }

    var state: State by mutableStateOf(State.Sending)
        internal set

    private var editedFrom: QueuedMessage? = null
    private var editedTo: QueuedMessage? = null

    /** [message] as this edit leaves it, made once for each message it is applied to. */
    internal fun edit(message: QueuedMessage): QueuedMessage {
        if (editedFrom !== message) {
            editedFrom = message
            editedTo = message.edited(checkNotNull(content))
        }
        return checkNotNull(editedTo)
    }
}

/** A read of the pending messages, at its read revision. */
class MessagesRead(val records: List<MessageRecord>, val revision: String)

/**
 * The reader's changes to one agent's queued messages, as Fleet Web's
 * `QueueChanges` keeps them: edits, removals and moves, in the order they
 * were made. A change shows from the moment it is made, through [apply].
 * Changes are sent one at a time, so they reach Fleet in that order, in
 * [scope], which outlives the screen. Once none is left to send, one read
 * of the pending messages shows what they did: [onRead] merges it with the
 * conversation as the changes Fleet made stop showing, so a change never
 * shows after Fleet's own state has taken its place. [onRead] hears null
 * when Fleet made none of them or the read failed, and the subscription
 * shows what Fleet reports. A change whose result is uncertain keeps its
 * request, and [send] sends it again with the same idempotency key.
 *
 * Use it from the main thread.
 */
class QueueChanges(
    private val agent: String,
    private val scope: CoroutineScope,
    private val write: suspend (WriteOperation) -> ApiResponse,
    private val read: suspend (path: String) -> ApiResponse,
    private val onRead: (MessagesRead?) -> Unit,
    private val decoding: CoroutineDispatcher,
) {
    /** The changes not yet replaced by what Fleet reports, oldest first. */
    val changes: List<QueueChange> get() = held

    private val held = mutableStateListOf<QueueChange>()
    private val order = Mutex()
    private var unsent = 0

    /** Whether a change is on its way to Fleet, or the read after them. */
    var sending: Boolean = false
        private set

    fun edit(id: String, content: List<ContentBlock>): Deferred<Boolean> = send(
        change(QueueChangeKind.Edit, id, "/content", "PUT", content = content) {
            putJsonArray("content") { for (block in content) add(contentJson(block)) }
        },
    )

    fun remove(id: String): Deferred<Boolean> = send(change(QueueChangeKind.Remove, id, "", "DELETE", body = false))

    /** Moves message [id] before message [before], or to the end with null. */
    fun move(id: String, before: String?): Deferred<Boolean> =
        send(change(QueueChangeKind.Move, id, "/moves", "POST", before = before) { put("before", before) })

    /**
     * Sends [change], or sends again one whose result was uncertain. Its
     * result is true once Fleet has made it, and false when the message is
     * no longer pending, or a move's place is gone, which the conversation
     * then shows. It fails with Fleet's error, or [java.io.IOException]
     * when no answer came.
     */
    fun send(change: QueueChange): Deferred<Boolean> {
        forget(change)
        held += change
        change.state = QueueChange.State.Sending
        unsent++
        sending = true
        // Started at once, so that changes take their turn in the order they were made.
        return scope.async(start = CoroutineStart.UNDISPATCHED) {
            try {
                order.withLock { write(change.operation) }
                change.state = QueueChange.State.Sent
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isUncertain(e)) change.state = QueueChange.State.Failed else forget(change)
                if (e is ApiError && e.status == 409 && e.code in SETTLED_CODES) false else throw e
            } finally {
                if (--unsent == 0) scope.launch { readPending() }
            }
        }
    }

    /** The latest change of [kind] to message [id] whose result was uncertain, to send again. */
    fun failed(kind: QueueChangeKind, id: String): QueueChange? =
        held.lastOrNull { it.state == QueueChange.State.Failed && it.kind == kind && it.id == id }

    /** Stops showing [change], as when its uncertain edit is given up. */
    fun forget(change: QueueChange?) {
        held.remove(change)
    }

    /**
     * The queued [messages] in Fleet's order, as the changes make them. A
     * message being removed is marked [QueuedMessage.removing].
     */
    fun apply(messages: List<QueuedMessage>): List<QueuedMessage> {
        if (held.isEmpty()) return messages
        val shown = messages.toMutableList()
        for (change in held) {
            val index = shown.indexOfFirst { it.id == change.id }
            if (change.state == QueueChange.State.Failed || index < 0) continue
            val message = shown[index]
            when (change.kind) {
                QueueChangeKind.Edit -> shown[index] = change.edit(message)
                QueueChangeKind.Remove ->
                    if (change.state == QueueChange.State.Sent) shown.removeAt(index) else shown[index] = message.copy(removing = true)
                QueueChangeKind.Move -> {
                    val before = change.before
                    val place = shown.indexOfFirst { it.id == before }
                    if (before != null && place < 0) continue
                    shown.removeAt(index)
                    shown.add(if (before == null) shown.size else place - if (place > index) 1 else 0, message)
                }
            }
        }
        return shown
    }

    /** A new change, which replaces an uncertain one of its kind to the same message. */
    private fun change(
        kind: QueueChangeKind,
        id: String,
        suffix: String,
        method: String,
        content: List<ContentBlock>? = null,
        before: String? = null,
        body: Boolean = true,
        fields: JsonObjectBuilder.() -> Unit = {},
    ): QueueChange {
        forget(failed(kind, id))
        val path = "/agents/$agent/messages/$id$suffix"
        return QueueChange(kind, id, content, before, prepareWrite(path, if (body) buildJsonObject(fields) else null, method))
    }

    /**
     * Reads what the changes Fleet has made did, for [onRead], and stops
     * showing them. If the read fails, the subscription shows what Fleet
     * reports.
     */
    private suspend fun readPending() {
        val sent = held.filter { it.state == QueueChange.State.Sent }
        if (sent.isEmpty()) {
            sending = unsent > 0
            if (!sending) onRead(null)
            return
        }
        val read = try {
            readWithRetries()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        for (change in sent) forget(change)
        sending = unsent > 0
        onRead(read)
    }

    /** A read with the retries of a write. */
    private suspend fun readWithRetries(): MessagesRead {
        var attempt = 0
        while (true) {
            try {
                val response = read("/agents/$agent/messages")
                val records = withContext(decoding) {
                    FleetJson.decodeFromJsonElement(ListSerializer(MessageRecord.serializer()), response.data ?: JsonNull)
                }
                return MessagesRead(records, response.revision ?: "0")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (attempt == LAST_READ_ATTEMPT || !isUncertain(e)) throw e
            }
            delay(READ_RETRY_DELAY * (1 shl attempt))
            attempt++
        }
    }

    private companion object {
        /** A message that started its turn or was withdrawn, or a move's place that is gone. */
        val SETTLED_CODES = setOf("message_not_pending", "conflict")
        const val LAST_READ_ATTEMPT = 2
        val READ_RETRY_DELAY = 400.milliseconds
    }
}

/** Whether Fleet may have made a change that failed: there was no answer, or a server error. */
fun isUncertain(error: Throwable): Boolean = !(error is ApiError && error.status < 500)

/** Whether Fleet lacks the requests that change pending messages, as before halo-org/fleet#95. */
fun isUnsupported(error: Throwable): Boolean =
    error is ApiError && (error.status == 405 || error.status == 404 && error.code == "not_found")

/** [block] as Fleet takes it in a message's content. */
private fun contentJson(block: ContentBlock): JsonObject = when (block) {
    is ContentBlock.Text -> buildJsonObject {
        put("type", "text")
        put("text", block.text)
    }
    is ContentBlock.Image -> buildJsonObject {
        put("type", "image")
        put("blob_id", block.blobId)
    }
    is ContentBlock.Unknown -> block.raw
}

/** A queued message's text, as it is edited. */
fun messageText(content: List<ContentBlock>): String =
    content.filterIsInstance<ContentBlock.Text>().joinToString("\n\n") { it.text }

/** [content] with its text replaced by [text]. Images and other blocks stay, after the text. */
fun editedContent(content: List<ContentBlock>, text: String): List<ContentBlock> =
    listOfNotNull(ContentBlock.Text(text).takeIf { text.isNotBlank() }) + content.filter { it !is ContentBlock.Text }

/**
 * The message that message [id] goes before to be at index [to] of [ids],
 * or null for the end. A move names the message it goes before.
 */
fun moveBefore(ids: List<String>, id: String, to: Int): String? = ids.filter { it != id }.getOrNull(to)
