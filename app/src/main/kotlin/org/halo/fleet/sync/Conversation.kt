package org.halo.fleet.sync

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * One agent's conversation, merged from history pages, its reads and its
 * update and preview subscriptions.
 *
 * Mutate it from one thread, the main thread in the app, after decoding JSON
 * elsewhere. Readers collect [state] for durable content and [previewState]
 * for the response in progress. Both hold immutable snapshots, and streamed
 * text only changes [previewState], so durable content is not rebuilt for
 * each token.
 *
 * Each tool call's count of the agents it created comes from tool call
 * reads and updates and from events pages, never from events of the update
 * stream. The count read at the highest revision wins.
 */
class Conversation {

    private val events = VersionedMap<Event>(DecimalOrder)
    private val messages = VersionedMap<MessageRecord>()
    // Not part of history, pending work or the chat/Trace render input. Buffer
    // deltas during discovery, but expose nothing until a complete read succeeds.
    private val stashed = VersionedMap<MessageRecord>()
    private val mutableStash = MutableStateFlow<StashSnapshot?>(null)
    val stash = mutableStash.asStateFlow()

    private val tools = VersionedMap<ToolCallRecord>()
    private val counts = HashMap<String, SubagentCount>()
    private val loadedRanges = mutableListOf<LoadedRange>()

    var metadata: AgentDetails? = null
        private set
    var metadataRevision: String = "0"
        private set
    var activity: Activity = Activity()
        private set
    var activityRevision: String = "0"
        private set

    /** The index of the preview block that receives streamed text. */
    var previewBlock: Int? = null
        private set

    private var eventsCache: List<Event>? = emptyList()
    private var pendingMessagesCache: List<MessageRecord>? = emptyList()
    private var pendingToolCallsCache: List<ToolCallRecord>? = emptyList()
    private var subagentsCache: Map<String, Long>? = emptyMap()
    private var changed = false

    private val mutableState = MutableStateFlow(ConversationState(null, activity, emptyList(), emptyList(), emptyList(), emptyMap()))
    private val mutablePreview = MutableStateFlow<Preview?>(null)
    private var ended: EndedPreview? = null
    private val mutableView = MutableStateFlow(ConversationView(mutableState.value, null, null))

    val state: StateFlow<ConversationState> = mutableState.asStateFlow()
    val previewState: StateFlow<Preview?> = mutablePreview.asStateFlow()

    /** [state], [previewState] and [endedPreview] as of the end of each change, together. */
    val view: StateFlow<ConversationView> = mutableView.asStateFlow()

    val preview: Preview? get() = mutablePreview.value

    /**
     * A streaming preview that ended before what it streamed arrived, since
     * the two subscriptions arrive in either order. It stays until an event
     * commits it, another preview starts, the preview is cleared or
     * [releaseEndedPreview] ends it. A known stall or interrupt holds none.
     */
    val endedPreview: EndedPreview? get() = ended

    /** The history pages loaded, each with the read revision it was loaded at. */
    val ranges: List<LoadedRange> get() = loadedRanges.toList()

    /** Sets the metadata from `GET /agents/{id}`. */
    fun loadMetadata(agent: AgentDetails, revision: String) {
        metadata = agent
        metadataRevision = revision
        changed = true
        publish()
        publishView()
    }

    /** Sets the activity from `GET /agents/{id}/activity`. */
    fun loadActivity(activity: Activity, revision: String) {
        this.activity = activity
        activityRevision = revision
        changed = true
        publish()
        publishView()
    }

    /** Sets the pending messages from `GET /agents/{id}/messages`. */
    fun loadMessages(records: List<MessageRecord>, revision: String) {
        messages.snapshot(records, revision) { it.id }
        pendingMessagesCache = null
        changed = true
        publish()
        publishView()
    }

    /**
     * Merges a later read of `GET /agents/{id}/messages`, as after changing
     * queued messages. Messages it leaves out are no longer pending, unless
     * an update since says otherwise.
     */
    fun readMessages(records: List<MessageRecord>, revision: String) {
        if (messages.replace(records, revision) { it.id }) {
            pendingMessagesCache = null
            changed = true
        }
        publish()
        publishView()
    }

    fun readStash(records: List<MessageRecord>, revision: String) {
        stashed.replace(records.filter { it.status == RecordStatus.STASHED }, revision) { it.id }
        publishStash()
    }

    fun stashUnsupported() {
        mutableStash.value = StashSnapshot(null)
    }

    private fun publishStash() {
        val newest = stashed.values().sortedWith { a, b -> compareDecimal(b.position ?: "0", a.position ?: "0") }
        mutableStash.value = StashSnapshot(newest)
    }

    /** Sets the pending tool calls from `GET /agents/{id}/tool-calls`. */
    fun loadToolCalls(records: List<ToolCallRecord>, revision: String) {
        tools.snapshot(records, revision) { it.id }
        for (record in records) setCount(record.id, record.subagents, revision)
        pendingToolCallsCache = null
        changed = true
        publish()
        publishView()
    }

    /**
     * Merges a page of events read at [revision], from the oldest event up to
     * [until], the cursor it was loaded before, or to the end when null.
     */
    fun eventPage(page: List<Event>, revision: String, until: String? = null) {
        for (event in page) {
            setEvent(event, revision)
            val payload = event.payload
            if (payload is EventPayload.ModelResponse && !event.isDeleted) {
                for (block in payload.output) {
                    if (block is OutputBlock.ToolCall) setCount(block.id, event.subagents[block.id] ?: 0, revision)
                }
            }
        }
        val oldest = page.minOfWithOrNull(DecimalOrder) { it.cursor } ?: "0"
        loadedRanges += LoadedRange(oldest, until, revision)
        // The events first, so that a reader never sees the preview gone before what replaced it.
        publish()
        discardCommittedPreview()
        publishView()
    }

    /** Merges an update from the agent's subscription. */
    fun update(update: AgentUpdate, revision: String) {
        if (update.agent != null && compareDecimal(revision, metadataRevision) >= 0) {
            metadata = update.agent
            metadataRevision = revision
            changed = true
        }
        if (update.activity != null && compareDecimal(revision, activityRevision) >= 0) {
            activity = update.activity
            activityRevision = revision
            changed = true
        }
        for (message in update.messages) {
            if (messages.set(message.id, message.takeIf { it.status == RecordStatus.PENDING }, revision)) {
                pendingMessagesCache = null
                changed = true
            }
        }
        if (update.stash.isNotEmpty()) {
            for (message in update.stash) {
                stashed.set(message.id, message.takeIf { it.status == RecordStatus.STASHED }, revision)
            }
            if (mutableStash.value?.records != null) publishStash()
        }
        for (tool in update.toolCalls) {
            if (tools.set(tool.id, tool.takeIf { it.status == RecordStatus.PENDING }, revision)) {
                pendingToolCallsCache = null
                changed = true
            }
            setCount(tool.id, tool.subagents, revision)
        }
        for (event in update.events) {
            // A page read later than this update already holds what Fleet had then.
            if (loadedRanges.none { it.contains(event.cursor) && compareDecimal(revision, it.revision) < 0 }) {
                setEvent(event, revision)
            }
        }
        publish()
        discardCommittedPreview()
        publishView()
    }

    /** Applies an event of the preview subscription. */
    fun previewEvent(event: PreviewEvent) {
        val current = preview
        when (event) {
            is PreviewEvent.Replace -> {
                val status = event.preview.status
                mutablePreview.value = event.preview.takeIf { status == Preview.STREAMING || status == Preview.COMPACTING }
                ended = when {
                    preview != null -> null
                    current?.status == Preview.STREAMING && !activity.isStalled && !activity.interruptPending -> EndedPreview(current)
                    else -> ended
                }
                previewBlock = null
            }
            is PreviewEvent.Select -> if (current?.status == Preview.STREAMING) {
                previewBlock = event.index
                if (event.start != null) {
                    mutablePreview.value = current.copy(output = current.output.filter { it.index != event.index } + event.start)
                }
            }
            is PreviewEvent.Text -> if (current?.status == Preview.STREAMING) {
                val block = current.output.find { it.index == previewBlock }
                if (block != null) {
                    val appended = block.append(event.text)
                    mutablePreview.value = current.copy(output = current.output.map { if (it === block) appended else it })
                }
            }
        }
        discardCommittedPreview()
        publishView()
    }

    /** Forgets the preview, as when its subscription goes offline. */
    fun clearPreview() {
        mutablePreview.value = null
        ended = null
        previewBlock = null
        publishView()
    }

    /** Ends [ended] if it is still the [endedPreview], as once what it streamed has not arrived for a while. */
    fun releaseEndedPreview(ended: EndedPreview) {
        if (this.ended !== ended) return
        this.ended = null
        publishView()
    }

    /** The newest loaded event's cursor, or null. */
    fun latestCursor(): String? = events.descending().firstOrNull { it.value != null }?.value?.cursor

    /** Loaded events, oldest first. */
    fun orderedEvents(): List<Event> = eventsCache ?: events.values().also { eventsCache = it }

    /** Whether the model response that made tool call [id] is loaded. */
    fun hasToolCall(id: String): Boolean = orderedEvents().any { event ->
        val payload = event.payload
        payload is EventPayload.ModelResponse && payload.output.any { it is OutputBlock.ToolCall && it.id == id }
    }

    /** Messages not yet consumed, by position. A loaded input for a message consumes it. */
    fun pendingMessages(): List<MessageRecord> = pendingMessagesCache ?: run {
        val consumed = orderedEvents().mapNotNullTo(HashSet()) { (it.payload as? EventPayload.Input)?.messageId }
        messages.values()
            .filter { it.id !in consumed }
            .sortedWith { a, b -> compareDecimal(a.position ?: "0", b.position ?: "0") }
            .also { pendingMessagesCache = it }
    }

    /** Tool calls without a committed result. */
    fun pendingToolCalls(): List<ToolCallRecord> = pendingToolCallsCache ?: tools.values().also { pendingToolCallsCache = it }

    /** How many agents each tool call has created, for calls that created any. */
    fun subagents(): Map<String, Long> = subagentsCache ?: buildMap {
        for ((call, count) in counts) if (count.count > 0) put(call, count.count)
    }.also { subagentsCache = it }

    /** Keeps [count] for [call] unless a count read at a higher revision is known. */
    private fun setCount(call: String, count: Long, revision: String) {
        val known = counts[call]
        if (known != null && compareDecimal(revision, known.revision) < 0) return
        counts[call] = SubagentCount(count, revision)
        if ((known?.count ?: 0L) != count) {
            subagentsCache = null
            changed = true
        }
    }

    private fun setEvent(event: Event, revision: String) {
        if (events.set(event.cursor, event.takeUnless { it.isDeleted }, revision)) {
            eventsCache = null
            pendingMessagesCache = null
            changed = true
        }
    }

    /** Drops a preview, and one that ended, once an event after its input commits it, whichever stream arrived first. */
    private fun discardCommittedPreview() {
        if (preview?.let(::isCommitted) == true) {
            mutablePreview.value = null
            previewBlock = null
        }
        if (ended?.preview?.let(::isCommitted) == true) ended = null
    }

    private fun isCommitted(preview: Preview): Boolean = events.after(preview.inputCursor).any { record ->
        val event = record.value ?: return@any false
        preview.status == Preview.COMPACTING || event.payload?.type in committingTypes
    }

    private fun publishView() {
        mutableView.value = ConversationView(mutableState.value, preview, ended?.preview)
    }

    private fun publish() {
        if (!changed) return
        changed = false
        val loadedFrom = loadedRanges.minOfWithOrNull(DecimalOrder) { it.from } ?: "0"
        mutableState.value = ConversationState(metadata, activity, orderedEvents(), pendingMessages(), pendingToolCalls(), subagents(), loadedFrom)
    }

    private companion object {
        val committingTypes = setOf(EventPayload.MODEL_RESPONSE, EventPayload.COMPACTION, EventPayload.TURN_END)
    }
}

/** A completed stash read. Null records mean the endpoint is unavailable. */
data class StashSnapshot(val records: List<MessageRecord>?)

/** A preview that ended before what it streamed arrived, held for views as one hold of its own. */
class EndedPreview(val preview: Preview)

/**
 * What a view shows of a conversation, published together after each change
 * so that it never sees one part without the other: the durable [state], the
 * [preview] in progress and the [ended] preview it keeps showing meanwhile.
 */
class ConversationView(val state: ConversationState, val preview: Preview?, val ended: Preview?)

/** An immutable snapshot of a conversation's durable state. */
class ConversationState(
    val metadata: AgentDetails?,
    val activity: Activity,
    /** Loaded events, oldest first. Key list items by [Event.cursor]. */
    val events: List<Event>,
    /** Messages not yet consumed, by position. */
    val pendingMessages: List<MessageRecord>,
    /** Tool calls without a committed result. */
    val pendingToolCalls: List<ToolCallRecord>,
    /** How many agents each tool call has created, by call ID, for calls that created any. */
    val subagents: Map<String, Long> = emptyMap(),
    /** Where the history loaded in pages starts. Events before it arrived alone, outside any page. */
    val loadedFrom: String = "0",
)

/** A call's count of the agents it created, as read at [revision]. */
private class SubagentCount(val count: Long, val revision: String)

/** Events from [from] up to [until] (exclusive, or open when null) as read at [revision]. */
data class LoadedRange(val from: String, val until: String?, val revision: String) {
    fun contains(cursor: String): Boolean =
        compareDecimal(cursor, from) >= 0 && (until == null || compareDecimal(cursor, until) < 0)
}
