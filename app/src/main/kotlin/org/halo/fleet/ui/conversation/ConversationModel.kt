package org.halo.fleet.ui.conversation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonNull
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.api.ServerSentEvent
import org.halo.fleet.api.SubscriptionStatus
import org.halo.fleet.api.SubscriptionUpdate
import org.halo.fleet.sync.Activity
import org.halo.fleet.sync.AgentCollection
import org.halo.fleet.sync.AgentDetails
import org.halo.fleet.sync.AgentUpdate
import org.halo.fleet.sync.Conversation
import org.halo.fleet.sync.Event
import org.halo.fleet.sync.FleetJson
import org.halo.fleet.sync.MessageRecord
import org.halo.fleet.sync.PreviewEvent
import org.halo.fleet.sync.ToolCallRecord
import org.halo.fleet.sync.compareDecimal
import org.halo.fleet.sync.minimumDecimal
import org.halo.fleet.ui.trace.TraceRenderer
import org.halo.fleet.ui.trace.TraceRow
import org.halo.fleet.ui.trace.TraceState
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * One open agent, as Fleet Web's `openAgent` and `loadOlder` keep it: five
 * reads in parallel, then the agent's update stream from the smallest of
 * their revisions and its preview stream, with earlier history a page at a
 * time. [chat] and [trace] are what the screen draws. While Trace shows, the
 * agent's children are read into [agents], once for each rebuild of the
 * collection.
 *
 * It follows Fleet between [start] and [stop], which the screen ties to the
 * activity being started. Starting again resumes the update stream after the
 * last revision applied. A 404 reset means the agent was deleted, and its
 * tree leaves [agents]. Any other reset reloads the conversation. Each of
 * [retries], such as **Retry now** or a regained network, reloads a
 * conversation that has not loaded.
 *
 * Use it from the main thread. Responses are decoded and the chat is built on
 * [decoding].
 */
class ConversationModel(
    val agent: String,
    /** A tool call to load history back to, when the agent was opened at one. */
    private val call: String?,
    private val read: suspend (path: String) -> ApiResponse,
    private val follow: (path: String, after: String?) -> Flow<SubscriptionUpdate>,
    private val agents: AgentCollection,
    private val positions: ReadingPositions,
    /** Hears the update stream's status once the conversation has loaded, and null when it stops. */
    private val onStreamStatus: (SubscriptionStatus?) -> Unit,
    retries: Flow<Unit>,
    scope: CoroutineScope,
    /** Hears that Fleet answered 404 for the agent while loading it. */
    private val onMissing: () -> Unit = {},
    private val decoding: CoroutineDispatcher = Dispatchers.Default,
    private val slowAfter: Duration = 1.seconds,
) : ViewModel(scope) {

    private val saved = positions[agent]

    val chat = ChatState(restore = saved?.takeUnless { it.trace })

    val trace = TraceState()

    private var conversation = Conversation()

    /** The last agent revision applied, or null until the conversation has loaded. */
    private var revision: String? = null
    private var oldest: String? = null
    private var hasOlder = false
    private var started = false
    private var running: Job? = null
    private var rendering: Job? = null
    private var tracing: Job? = null
    private var loadingOlder: Job? = null

    /** How far back a conversation reloaded after a reset loads, to keep the history the reader had. */
    private var reloadTo: String? = null

    /** The collection's generation that the children were read into, or null to read them again. */
    private var childrenRead: Int? = null
    private var readingChildren: Job? = null
    private var findingCall: Job? = null

    /** Where chat and Trace were left when switching between them, and whether the reader scrolled since. */
    private var chatLeft: ReadingPosition? = null
    private var traceLeft: ReadingPosition? = null
    private var moved = false

    init {
        trace.showing = saved?.trace == true
        trace.expanded = saved?.expanded.orEmpty()
        if (trace.showing) trace.restore = saved
        // Opened at a call, Trace shows it open, unless the reader is coming back to it.
        if (call != null && !(saved?.trace == true && "tool:$call" in saved.expanded)) {
            trace.showing = true
            trace.expanded += "tool:$call"
            trace.restore = ReadingPosition(end = false, key = "tool:$call")
        }
        viewModelScope.launch {
            retries.collect { if (started && revision == null && chat.load != LoadState.Deleted) reload() }
        }
        viewModelScope.launch {
            // A rebuilt collection has lost the children read into it.
            agents.state.map { it.generation }.distinctUntilChanged().collect { if (trace.showing) loadChildren() }
        }
    }

    /** Starts following Fleet, loading the conversation first if it has not loaded. */
    fun start() {
        started = true
        if (running == null && chat.load != LoadState.Deleted) running = viewModelScope.launch { run() }
        if (trace.showing) loadChildren()
    }

    /** Stops following Fleet. The chat keeps what it shows, apart from a response in progress. */
    fun stop() {
        started = false
        running?.cancel()
        running = null
        if (loadingOlder?.isActive == true) {
            loadingOlder?.cancel()
            chat.older = OlderHistory.Available
        }
        if (readingChildren?.isActive == true) childrenRead = null
        readingChildren?.cancel()
        findingCall?.cancel()
        conversation.clearPreview()
        onStreamStatus(null)
    }

    /** Loads the conversation again from scratch, as for **Retry**. */
    fun reload() {
        running?.cancel()
        running = null
        revision = null
        if (started) start()
    }

    /** Loads the page of history before the oldest loaded event, or retries a failed one. */
    fun loadOlder() {
        val cursor = oldest ?: return
        if (!hasOlder || revision == null || loadingOlder?.isActive == true) return
        val log = conversation
        chat.older = OlderHistory.Loading
        loadingOlder = viewModelScope.launch {
            try {
                val page = readEvents(cursor)
                if (log !== conversation) return@launch
                // Earlier results can finish background calls, but never start them.
                log.eventPage(page.events, page.revision, cursor)
                oldest = page.events.lastOrNull()?.cursor
                hasOlder = page.events.size == PAGE_SIZE
                chat.older = if (hasOlder) OlderHistory.Available else OlderHistory.None
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (log === conversation) chat.older = OlderHistory.Failed
            }
        }
    }

    /** Remembers where the reader left the chat, for when it opens again this session. */
    fun leave(position: ReadingPosition) {
        // The chat also goes when Trace takes its place, which is not leaving the agent.
        if (trace.showing) return
        chat.restore = remember(position)
    }

    /** Remembers where the reader left Trace, for when it opens again this session. */
    fun leaveTrace(position: ReadingPosition) {
        if (!trace.showing) return
        trace.restore = remember(position)
    }

    private fun remember(position: ReadingPosition): ReadingPosition {
        if (revision == null || chat.load == LoadState.Deleted) return position
        val saved = position.copy(oldest = if (hasOlder) oldest else "0", trace = trace.showing, expanded = trace.expanded)
        positions[agent] = saved
        // The screen may come back without the model going, as after rotation.
        return saved
    }

    /**
     * Shows Trace or chat, keeping the same event in view. Switching back
     * without scrolling in between returns to the exact place.
     */
    fun showTrace(show: Boolean) {
        if (show == trace.showing) return
        val here = (if (trace.showing) trace.position else chat.position)?.invoke()
        if (here != null) {
            if (trace.showing) traceLeft = here else chatLeft = here
            val target = switchedPosition(here, if (show) traceLeft else chatLeft, unmoved = !moved)
            if (show) trace.restore = target else chat.restore = target
            moved = false
        }
        trace.showing = show
        if (show) loadChildren()
    }

    /** Notes that the reader scrolled, so switching views keeps the event in view rather than the old place. */
    fun readerMoved() {
        moved = true
    }

    /** Opens or closes a Trace row. */
    fun toggleRow(key: String) {
        trace.expanded = if (key in trace.expanded) trace.expanded - key else trace.expanded + key
    }

    /** Opens a call's row and brings it into view, loading earlier history until the call is found. */
    fun showCall(call: String) {
        val key = "tool:$call"
        trace.expanded += key
        findingCall?.cancel()
        findingCall = viewModelScope.launch {
            while (!conversation.hasToolCall(call) && hasOlder && revision != null) {
                loadOlder()
                loadingOlder?.join()
                if (chat.older == OlderHistory.Failed) return@launch
            }
            if (conversation.hasToolCall(call)) trace.reveal = key
        }
    }

    /** Says that Trace has brought [key] into view. */
    fun revealed(key: String) {
        if (trace.reveal == key) trace.reveal = null
    }

    /** Reads the agent's children into the collection, unless they were read since it was rebuilt. Retries a failure. */
    fun loadChildren() {
        val generation = agents.state.value.generation
        if (!started || (childrenRead == generation && !trace.childrenFailed)) return
        readingChildren?.cancel()
        childrenRead = generation
        trace.childrenFailed = false
        readingChildren = viewModelScope.launch {
            try {
                agents.loadChildren(agent)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (agents.state.value.generation == generation) trace.childrenFailed = true
            }
        }
    }

    override fun onCleared() {
        onStreamStatus(null)
    }

    private suspend fun run() {
        while (true) {
            if (revision == null && !open()) return
            try {
                followAgent()
                return
            } catch (reset: StreamReset) {
                // The stream of a deleted agent ends, and reconnecting finds it gone.
                if (reset.status == 404) return deleted()
                reloadTo = if (hasOlder) oldest else "0"
                revision = null
            }
        }
    }

    /** Reads the conversation. Returns whether it loaded. */
    private suspend fun open(): Boolean = coroutineScope {
        if (agents.isDeleted(agent)) {
            chat.load = LoadState.Deleted
            return@coroutineScope false
        }
        // A conversation reloaded after a reset stays in view until the new one is ready.
        if (chat.load != LoadState.Ready) chat.load = LoadState.Loading()
        val slow = launch {
            delay(slowAfter)
            if (chat.load is LoadState.Loading) chat.load = LoadState.Loading(slow = true)
        }
        try {
            val base = "/agents/$agent"
            // In a scope of their own, so that a failed read is an error here rather than the end of everything.
            val (details, history, messages, activity, tools) = coroutineScope {
                listOf(
                    base,
                    "$base/events?direction=backward&limit=$PAGE_SIZE",
                    "$base/messages",
                    "$base/activity",
                    "$base/tool-calls",
                ).map { async { read(it) } }.awaitAll()
            }
            val events = withContext(decoding) { decode(details, history, messages, activity, tools) }
            val log = Conversation()
            log.loadMetadata(events.metadata, details.revisionOrZero)
            log.eventPage(events.history, history.revisionOrZero)
            log.loadMessages(events.messages, messages.revisionOrZero)
            log.loadActivity(events.activity, activity.revisionOrZero)
            log.loadToolCalls(events.tools, tools.revisionOrZero)
            oldest = events.history.lastOrNull()?.cursor
            hasOlder = events.history.size == PAGE_SIZE
            val saved = reloadTo ?: positions[agent]?.oldest
            while (hasOlder && (saved != null && compareDecimal(oldest!!, saved) > 0 || call != null && !log.hasToolCall(call))) {
                val cursor = oldest!!
                val page = readEvents(cursor)
                log.eventPage(page.events, page.revision, cursor)
                oldest = page.events.lastOrNull()?.cursor
                hasOlder = page.events.size == PAGE_SIZE
            }
            reloadTo = null
            revision = minimumDecimal(listOf(details, history, messages, activity, tools).map { it.revisionOrZero })
            chat.older = if (hasOlder) OlderHistory.Available else OlderHistory.None
            show(log)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val notFound = (e as? ApiError)?.status == 404
            chat.load = when {
                agents.isDeleted(agent) -> LoadState.Deleted
                else -> LoadState.Failed(notFound)
            }
            // A message can never reach an agent that does not exist.
            if (notFound) onMissing()
            false
        } finally {
            slow.cancel()
        }
    }

    private suspend fun followAgent(): Unit = coroutineScope {
        val log = conversation
        val preview = launch { followPreview(log) }
        follow("/agents/$agent/subscription", revision)
            .mapNotNull { update ->
                when (update) {
                    is SubscriptionUpdate.Status, is SubscriptionUpdate.Reset -> update
                    is ServerSentEvent ->
                        if (update.type != "update" || update.id == null) {
                            null
                        } else {
                            Revised(update.id, FleetJson.decodeFromString(AgentUpdate.serializer(), update.data))
                        }
                }
            }
            .flowOn(decoding)
            .collect { update ->
                when (update) {
                    is SubscriptionUpdate.Status -> onStreamStatus(update.status)
                    is SubscriptionUpdate.Reset -> throw StreamReset(update.status)
                    is Revised -> {
                        log.update(update.update, update.revision)
                        revision = update.revision
                    }
                }
            }
        // The stream ends without a reset only when Fleet refused the token, which ends the session.
        preview.cancel()
    }

    private suspend fun followPreview(log: Conversation) {
        follow("/agents/$agent/preview/subscription", null)
            .mapNotNull { update ->
                when (update) {
                    is SubscriptionUpdate.Status -> update
                    is SubscriptionUpdate.Reset -> null
                    is ServerSentEvent -> PreviewEvent.decode(update.type, update.data)
                }
            }
            .flowOn(decoding)
            .collect { update ->
                when (update) {
                    is SubscriptionUpdate.Status -> if (update.status == SubscriptionStatus.Offline) log.clearPreview()
                    is PreviewEvent -> log.previewEvent(update)
                }
            }
    }

    private fun deleted() {
        val removed = agents.deleteTree(agent, conversation.metadata?.parent?.agent)
        positions.forget(removed + agent)
        chat.load = LoadState.Deleted
        onStreamStatus(null)
    }

    /** Draws [log] from now on, building the chat off the main thread. */
    private fun show(log: Conversation) {
        conversation = log
        rendering?.cancel()
        val renderer = ChatRenderer()
        rendering = viewModelScope.launch {
            combine(log.state, log.previewState) { state, preview -> state to preview }
                .conflate()
                .map { (state, preview) -> state.metadata to renderer.render(state, preview) }
                .flowOn(decoding)
                .conflate()
                .collect { (metadata, rendered) ->
                    chat.metadata = metadata
                    chat.history = rendered.history
                    chat.preview = rendered.preview
                    chat.pending = rendered.pending
                    chat.status = rendered.status
                    chat.rising = rendered.rising
                    chat.turn = rendered.turn
                    chat.queued = rendered.queued
                    chat.load = LoadState.Ready
                }
        }
        tracing?.cancel()
        val traceRenderer = TraceRenderer()
        val children = agents.state.map { it.agents.children(agent) }.distinctUntilChanged()
        tracing = viewModelScope.launch {
            combine(log.state, log.previewState, children) { state, preview, agents -> Triple(state, preview, agents) }
                .conflate()
                .map { (state, preview, agents) -> traceRenderer.render(state, preview, agents) }
                .flowOn(decoding)
                .conflate()
                .collect { rendered ->
                    trace.rows = rendered.rows
                    trace.live = rendered.live
                    trace.pending = rendered.pending
                    trace.indicator = rendered.indicator
                    trace.running = rendered.running
                    trace.empty = rendered.empty
                    trace.expanded = handOver(trace.expanded, rendered.rows)
                }
        }
    }

    /** A committed row takes over the open state of the preview row it replaces. */
    private fun handOver(expanded: Set<String>, rows: List<TraceRow>): Set<String> {
        var open = expanded
        for (row in rows) {
            val preview = row.previewKey ?: continue
            if (preview in open) open = open - preview + row.key
        }
        return open
    }

    private suspend fun readEvents(before: String): EventPage {
        val response = read("/agents/$agent/events?direction=backward&limit=$PAGE_SIZE&from=$before")
        val events = withContext(decoding) {
            FleetJson.decodeFromJsonElement(ListSerializer(Event.serializer()), response.data ?: JsonNull)
        }
        return EventPage(events, response.revisionOrZero)
    }

    private fun decode(
        details: ApiResponse,
        history: ApiResponse,
        messages: ApiResponse,
        activity: ApiResponse,
        tools: ApiResponse,
    ) = Reads(
        FleetJson.decodeFromJsonElement(AgentDetails.serializer(), details.data ?: JsonNull),
        FleetJson.decodeFromJsonElement(ListSerializer(Event.serializer()), history.data ?: JsonNull),
        FleetJson.decodeFromJsonElement(ListSerializer(MessageRecord.serializer()), messages.data ?: JsonNull),
        FleetJson.decodeFromJsonElement(Activity.serializer(), activity.data ?: JsonNull),
        FleetJson.decodeFromJsonElement(ListSerializer(ToolCallRecord.serializer()), tools.data ?: JsonNull),
    )

    private val ApiResponse.revisionOrZero: String get() = revision ?: "0"

    private class Reads(
        val metadata: AgentDetails,
        val history: List<Event>,
        val messages: List<MessageRecord>,
        val activity: Activity,
        val tools: List<ToolCallRecord>,
    )

    private class EventPage(val events: List<Event>, val revision: String)

    private class Revised(val revision: String, val update: AgentUpdate)

    /** Fleet cannot resume the stream, with this status. */
    private class StreamReset(val status: Int) : Exception()

    private companion object {
        const val PAGE_SIZE = 100
    }
}
