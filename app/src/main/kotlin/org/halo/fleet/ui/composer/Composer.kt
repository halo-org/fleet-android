package org.halo.fleet.ui.composer

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateSetOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.api.AttachmentFile
import org.halo.fleet.api.AttachmentUpload
import org.halo.fleet.api.WriteOperation
import org.halo.fleet.api.failureMessage
import org.halo.fleet.api.newId
import org.halo.fleet.api.prepareWrite
import org.halo.fleet.sync.ContentBlock
import org.halo.fleet.sync.contentJson
import org.halo.fleet.sync.initialTitle
import org.halo.fleet.ui.newagent.NewAgentInput

private fun attachmentTitle(files: List<AttachmentRef>): String = when {
    files.isEmpty() -> "Message"
    files.all { it.mediaType == null || it.mediaType.startsWith("image/") } -> "Image"
    files.all { it.mediaType == "video/mp4" } -> "Video"
    files.all { it.mediaType?.startsWith("audio/") == true } -> "Audio"
    else -> "Attachments"
}

/** A draft: its text and its attachments. */
@Stable
class Draft internal constructor(val key: String, val text: TextFieldState, val images: List<Attachment>) {
    internal var saving: Job? = null
    internal var reading by mutableIntStateOf(0)
}

/** What became of asking to send. */
enum class SendStart {
    Started,

    /** The new-agent page needs a role first. */
    NeedsRole,

    /** Nothing was sent: there was nothing to send, a send was running, or the draft cannot be sent yet. */
    Ignored,
}

/** Something the screens act on. */
sealed interface ComposerEvent {
    /** A new agent was created from the new-agent page. */
    data class Created(val agent: String, val role: String) : ComposerEvent

    /** The unconfirmed send was put back into its draft, which should open. */
    data class Restored(val fingerprint: SendFingerprint) : ComposerEvent
}

/**
 * The composer for the signed-in session, as Fleet Web's sending code keeps
 * it: a draft for each agent and for the new-agent page, their attachments, the
 * send in progress, interrupts, and the one send that may not have reached
 * Fleet.
 *
 * Drafts and the unconfirmed send are saved in [store]. The unconfirmed send
 * is saved before its request starts, so that after a lost answer or a
 * restart a plain send repeats it exactly, under the same IDs and key, and
 * Fleet cannot take it twice. Nothing is ever repeated without the user.
 *
 * Use it from the main thread, where [scope] runs.
 */
class Composer(
    private val scope: CoroutineScope,
    private val store: DraftStore,
    private val write: suspend (WriteOperation) -> ApiResponse,
    upload: suspend (AttachmentUpload, onProgress: (Float) -> Unit) -> String,
    discardUpload: suspend (uploadId: String) -> Unit,
    private val isDeleted: (agent: String) -> Boolean,
    removals: Flow<List<String>>,
    /** Reserve the agent's write order before saving the request to disk. */
    private val createStash: suspend (String, suspend () -> Unit) -> Unit = { _, submit -> submit() },
) {
    val messages = ShortMessages()

    val attachments = Attachments(
        scope, upload, discardUpload, notify = { messages.show(it) }, changed = ::save,
        retained = { id -> unconfirmed?.fingerprint?.images?.any { it.blobId == id } == true },
    )

    /** A send is running. Only one runs at a time. */
    var sending by mutableStateOf(false)
        private set

    private val interruptingAgents = mutableStateSetOf<String>()
    private val stoppingAgents = mutableStateSetOf<String>()

    /** Agents this client is interrupting, or stopping with their background work. */
    val interrupting: Set<String> get() = interruptingAgents + stoppingAgents

    /** Agents whose background work this client is stopping. */
    val stopping: Set<String> get() = stoppingAgents

    /** The latest send that Fleet has not confirmed. */
    var unconfirmed: UnconfirmedSend? by mutableStateOf(null)
        private set

    /** An agent created from a focused composer, whose composer takes focus when it opens. */
    var focusOnOpen: String? = null

    private val mutableEvents = MutableSharedFlow<ComposerEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<ComposerEvent> = mutableEvents.asSharedFlow()

    private val drafts = HashMap<String, Draft>()
    private var savedTexts = HashMap<String, String>()
    private val loaded = CompletableDeferred<Unit>()
    var ready by mutableStateOf(false)
        private set
    private var retryMessage: ShortMessage? = null

    init {
        scope.launch {
            val saved = store.read()
            savedTexts = HashMap(saved.texts)
            // Anything typed before the drafts were read stays.
            for ((key, draft) in drafts) {
                if (draft.text.text.isEmpty()) savedTexts[key]?.let(draft.text::setTextAndPlaceCursorAtEnd)
            }
            for ((key, images) in saved.images) if (attachments.of(key).isEmpty()) attachments.restore(key, images)
            unconfirmed = saved.unconfirmed?.takeUnless { isDeleted(it.agentId) }
            ready = true
            loaded.complete(Unit)
            save()
        }
        scope.launch { removals.collect(::forget) }
    }

    /** The draft for [key], an agent ID or [NEW_AGENT]. */
    fun draft(key: String): Draft = drafts.getOrPut(key) {
        val draft = Draft(key, TextFieldState(savedTexts[key].orEmpty()), attachments.of(key))
        // Started at once, so that its first value is the draft as created and every edit after it counts.
        draft.saving = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            snapshotFlow { draft.text.text.toString() }.drop(1).collect { text ->
                if (text.isEmpty()) savedTexts.remove(key) else savedTexts[key] = text
                save()
            }
        }
        draft
    }

    /** Cover the interval between a picker result and the upload tiles appearing. */
    suspend fun attach(key: String, read: suspend () -> List<AttachmentFile>) {
        val draft = draft(key)
        draft.reading++
        try {
            val files = read()
            if (drafts[key] === draft) attach(key, files)
        } finally {
            draft.reading--
        }
    }

    /** Attaches [files] to draft [key], once the saved drafts are read, so that they join any attachments saved with it. */
    suspend fun attach(key: String, files: List<AttachmentFile>) {
        loaded.await()
        attachments.add(key, files)
    }

    /**
     * Adds [text] shared to the app to the end of draft [key], once the
     * saved drafts are read. Text that would make the draft too long is
     * left out, and the user is told.
     */
    suspend fun share(key: String, text: String) {
        loaded.await()
        val draft = draft(key).text
        val separator = if (draft.text.isEmpty()) "" else "\n\n"
        if (draft.text.length + separator.length + text.length > MAX_DRAFT_LENGTH) {
            return messages.show(SHARED_TOO_LONG, agent = key.takeUnless { it == NEW_AGENT })
        }
        draft.edit {
            append(separator)
            append(text)
        }
    }

    /**
     * Sends draft [key]: a message to that agent, or for [NEW_AGENT] a new
     * agent with [newAgent]'s role and parameters. [delivery] is the choice
     * of steer, queue or stash. A plain send retries a prior send as it
     * was sent, but never stashes. A different message is
     * blocked while a send is unconfirmed. [focused] says the composer had
     * focus, which a created agent's composer then takes.
     */
    fun send(
        key: String,
        delivery: Delivery? = null,
        newAgent: () -> NewAgentInput = { NewAgentInput.NoRole },
        focused: Boolean = false,
    ): SendStart {
        val draft = draft(key)
        val text = draft.text.text.toString().trim()
        val images = attachments.ready(key)
        if (!ready || sending || draft.reading != 0 || attachments.pending(key) || (text.isEmpty() && images.isEmpty())) return SendStart.Ignored
        val agent = key.takeUnless { it == NEW_AGENT }
        var role: String? = null
        var parameters: JsonObject? = null
        if (agent == null) {
            if (delivery == Delivery.Stash) return SendStart.Ignored
            when (val request = newAgent()) {
                NewAgentInput.NoRole -> return SendStart.NeedsRole
                is NewAgentInput.Invalid -> return SendStart.Ignored
                is NewAgentInput.Ready -> {
                    role = request.role
                    parameters = request.parameters
                }
            }
        }
        val prior = unconfirmed?.fingerprint?.mode
        // Tap/Enter must never silently become Stash after a lost response.
        val mode = delivery?.mode ?: prior?.takeUnless { it == Delivery.Stash.mode } ?: Delivery.Steer.mode
        val fingerprint = SendFingerprint(agent, text, images, mode, role, parameters)
        val held = unconfirmed
        if (held != null && held.fingerprint != fingerprint) {
            if (prior == Delivery.Stash.mode) {
                // A server downgrade can make retry impossible. Forget only the
                // outstanding request, never the draft or its attachments.
                messages.show(
                    "An earlier stash may have succeeded. Choose Stash again to retry or forget the request.",
                    ShortMessage.Action("Forget request") {
                        if (!sending && unconfirmed === held) {
                            unconfirmed = null
                            retryMessage = null
                            save()
                        }
                    },
                    agent = held.agentId,
                )
            } else {
                messages.show(BLOCKED, ShortMessage.Action(RESTORE) { restore(held) }, agent = held.agentId)
            }
            return SendStart.Ignored
        }
        retryMessage?.let(messages::dismiss)
        retryMessage = null
        val pending = held ?: prepare(fingerprint)
        unconfirmed = pending
        sending = true
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            deliver(key, pending, retry = { send(key, delivery, newAgent, focused) }, focused)
        }
        return SendStart.Started
    }

    /** Stops the agent's turn, leaving its async tool calls running. */
    fun interrupt(agent: String) {
        if (agent in stoppingAgents || !interruptingAgents.add(agent)) return
        requestInterrupt(agent, interruptingAgents, includeAsyncToolCalls = false)
    }

    /** Stops the agent's async tool calls, and its turn with them, for **Stop background work**. */
    fun stopBackground(agent: String) {
        if (!stoppingAgents.add(agent)) return
        requestInterrupt(agent, stoppingAgents, includeAsyncToolCalls = true)
    }

    private fun requestInterrupt(agent: String, requests: MutableSet<String>, includeAsyncToolCalls: Boolean) {
        scope.launch {
            try {
                write(
                    prepareWrite(
                        "/agents/$agent/interrupts",
                        buildJsonObject { put("include_async_tool_calls", includeAsyncToolCalls) },
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                messages.show(failureMessage(e), agent = agent)
            } finally {
                requests.remove(agent)
            }
        }
    }

    /** Drops an unconfirmed message to [agent], which Fleet says does not exist. */
    fun agentMissing(agent: String) {
        if (unconfirmed?.fingerprint?.agent == agent) {
            unconfirmed = null
            retryMessage = null
            save()
        }
    }

    private fun prepare(fingerprint: SendFingerprint): UnconfirmedSend {
        val agent = fingerprint.agent ?: newId()
        val stash = fingerprint.mode == Delivery.Stash.mode
        val message = buildJsonObject {
            put("id", newId())
            if (!stash) put("mode", fingerprint.mode)
            putJsonArray("content") {
                if (fingerprint.text.isNotEmpty()) {
                    addJsonObject {
                        put("type", "text")
                        put("text", fingerprint.text)
                    }
                }
                for (file in fingerprint.images) {
                    val block = if (file.mediaType == null) ContentBlock.Image(file.blobId)
                    else ContentBlock.Attachment(file.blobId, file.mediaType, file.name)
                    add(contentJson(block))
                }
            }
        }
        val operation = if (fingerprint.agent != null) {
            val path = if (stash) "stash" else "messages"
            prepareWrite("/agents/${fingerprint.agent}/$path", message)
        } else {
            prepareWrite(
                "/agents",
                buildJsonObject {
                    put("id", agent)
                    put("role", fingerprint.role)
                    put("parameters", fingerprint.parameters ?: JsonObject(emptyMap()))
                    put("title", initialTitle(fingerprint.text, attachmentTitle(fingerprint.images)))
                    put("message", message)
                },
            )
        }
        return UnconfirmedSend(fingerprint, agent, operation)
    }

    private suspend fun deliver(key: String, pending: UnconfirmedSend, retry: () -> Unit, focused: Boolean) {
        val fingerprint = pending.fingerprint
        try {
            // Saved before the request starts, so that a lost answer or a restart can still repeat it.
            suspend fun submit() {
                store.saveNow(snapshot())
                if (!isDeleted(pending.agentId)) write(pending.operation)
            }
            if (fingerprint.mode == Delivery.Stash.mode) createStash(key, ::submit) else submit()
            if (unconfirmed == pending) unconfirmed = null
            attachments.clear(key, fingerprint.images)
            val draft = drafts[key]
            if (draft != null && draft.text.text.trim().toString() == fingerprint.text) draft.text.clearText()
            save()
            if (fingerprint.agent == null && !isDeleted(pending.agentId)) {
                if (focused) focusOnOpen = pending.agentId
                mutableEvents.emit(ComposerEvent.Created(pending.agentId, fingerprint.role.orEmpty()))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Without an answer, or with a server error, Fleet may still have it. A 409 keeps it too.
            if (e is ApiError && e.status < 500 && e.status != 409 && unconfirmed == pending) {
                unconfirmed = null
                save()
            }
            // A deleted agent takes its draft with it.
            if (isDeleted(pending.agentId)) return
            if (fingerprint.images.isNotEmpty() && e is ApiError && e.status == 404 && e.code == "not_found") {
                messages.show("An attachment expired or was deleted. Remove it and attach it again.", agent = pending.agentId)
            } else {
                // Never let an old snackbar act on another draft, even after
                // a manual retry of this operation has succeeded.
                lateinit var notice: ShortMessage
                val action = ShortMessage.Action(RETRY) {
                    if (retryMessage === notice && !sending) {
                        if (fingerprint.mode == Delivery.Stash.mode &&
                            (drafts[key]?.text?.text?.toString()?.trim() != fingerprint.text || attachments.ready(key) != fingerprint.images)
                        ) {
                            messages.show("The draft changed. Choose Stash again to stash it.", agent = key)
                        } else retry()
                    }
                }
                notice = ShortMessage("${failureMessage(e)} Your draft is kept.", action, agent = pending.agentId)
                retryMessage = notice
                messages.show(notice)
            }
        } finally {
            sending = false
        }
    }

    /** Puts the unconfirmed send back into its draft and opens it. */
    private fun restore(blocked: UnconfirmedSend) {
        if (unconfirmed != blocked) return
        val fingerprint = blocked.fingerprint
        val key = fingerprint.agent ?: NEW_AGENT
        draft(key).text.setTextAndPlaceCursorAtEnd(fingerprint.text)
        attachments.restore(key, fingerprint.images)
        save()
        mutableEvents.tryEmit(ComposerEvent.Restored(fingerprint))
    }

    /** Forgets deleted agents: their drafts, attachments, unconfirmed send and messages. */
    private fun forget(agents: List<String>) {
        for (agent in agents) {
            drafts.remove(agent)?.saving?.cancel()
            savedTexts.remove(agent)
            attachments.forget(agent)
            if (unconfirmed?.agentId == agent) unconfirmed = null
            interruptingAgents.remove(agent)
            stoppingAgents.remove(agent)
        }
        if (retryMessage?.agent in agents) retryMessage = null
        messages.forget(agents)
        save()
    }

    private fun save() {
        if (loaded.isCompleted) store.save(snapshot())
    }

    private fun snapshot() = SavedDrafts(HashMap(savedTexts), attachments.saved(), unconfirmed)

    private companion object {
        const val BLOCKED = "An earlier send is still unconfirmed. Retry it before sending a different message."
        const val RESTORE = "Restore"
        const val RETRY = "Retry"
        const val SHARED_TOO_LONG = "The shared text is too long to add to this draft."
    }
}

/** The longest draft the composer takes, in characters. */
const val MAX_DRAFT_LENGTH = 200_000
