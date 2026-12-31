package org.halo.fleet.ui.conversation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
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
import kotlinx.coroutines.flow.emptyFlow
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
import org.halo.fleet.api.WriteOperation
import org.halo.fleet.api.failureMessage
import org.halo.fleet.ui.queue.queuedMessages
import org.halo.fleet.ui.queue.QueuedMessage
import org.halo.fleet.sync.Activity
import org.halo.fleet.sync.AgentCollection
import org.halo.fleet.sync.AgentDetails
import org.halo.fleet.sync.AgentSummary
import org.halo.fleet.sync.AgentUpdate
import org.halo.fleet.sync.AgentsPage
import org.halo.fleet.sync.Conversation
import org.halo.fleet.sync.ConversationState
import org.halo.fleet.sync.Event
import org.halo.fleet.sync.FleetJson
import org.halo.fleet.sync.KnownAgents
import org.halo.fleet.sync.MessageRecord
import org.halo.fleet.sync.PreviewEvent
import org.halo.fleet.sync.Resume
import org.halo.fleet.sync.StallNotice
import org.halo.fleet.sync.StallReport
import org.halo.fleet.sync.ToolCallRecord
import org.halo.fleet.sync.Turn
import org.halo.fleet.sync.findStalled
import org.halo.fleet.sync.needsAttention
import org.halo.fleet.sync.link
import org.halo.fleet.sync.readAgent
import org.halo.fleet.sync.rememberAncestors
import org.halo.fleet.sync.stallNotice
import org.halo.fleet.ui.actions.AgentRead
import org.halo.fleet.sync.compareDecimal
import org.halo.fleet.sync.minimumDecimal
import org.halo.fleet.ui.trace.RenderedTrace
import org.halo.fleet.ui.trace.TraceRenderer
import org.halo.fleet.ui.trace.TraceState
import org.halo.fleet.ui.trace.update
import java.net.URLEncoder
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * One open agent, as Fleet Web's `openAgent` and `loadOlder` keep it: five
 * reads in parallel, then the agent's update stream from the smallest of
 * their revisions and its preview stream, with earlier history a page at a
 * time. [chat] and [trace] are what the screen draws. Trace counts the
 * agents each call created as Fleet reports them, without reading the
 * agents. Whether the agent has any subagents at all is read once as it
 * opens, and those counts keep it current, since the agent's own stream
 * reports each new subagent in its creating call's count.
 *
 * The conversation and its revision belong to [cache], so an agent this
 * session already holds shows at once, as it was last drawn, and is not read
 * again. It follows Fleet between [start] and [stop], which the screen ties
 * to the activity being started, and the cache may keep its update stream
 * running once it stops. Starting again resumes the update stream after the
 * last revision applied. A 404 reset means the agent was deleted, and its
 * tree leaves [agents]. Any other reset reloads the conversation, keeping
 * what it showed in view until the new one is ready. Each of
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
    /** Sends writes, such as resuming a stall. */
    private val write: suspend (WriteOperation) -> ApiResponse = { error("No writes here") },
    /** Agents read elsewhere, such as after a rename, to merge by revision. */
    reads: Flow<AgentRead> = emptyFlow(),
    /** Shows a short message about this agent, such as a failed retry. */
    private val onMessage: (String) -> Unit = {},
    /** Hears the root to keep marked stalled while the notice shows, or null. */
    private val onStallHeld: (root: String?) -> Unit = {},
    /** Agents seen outside the list: this one as it changes, and a parent the list does not hold, read to name it. */
    private val known: KnownAgents = KnownAgents(),
    private val decoding: CoroutineDispatcher = Dispatchers.Default,
    private val slowAfter: Duration = 1.seconds,
    /** Conversations kept for the session, which this one comes from and goes back to. */
    private val cache: ConversationCache = ConversationCache(scope, follow, agents, positions, decoding),
) : ViewModel(scope) {

    private val saved = positions[agent]

    val chat = ChatState(restore = saved?.takeUnless { it.trace }).apply { folds = saved?.folds.orEmpty() }

    val trace = TraceState()

    internal val navigation = MessageNavigation(MessageIndex(agent, read, decoding), ::readerMoved)

    private val cached = cache.take(agent)
    private var historyGeneration = cached.historyGeneration

    private var conversation by cached::conversation

    /** The last agent revision applied, or null until the conversation has loaded and after a reset. */
    private var revision by cached::revision
    private var oldest by cached::oldest
    private var hasOlder by cached::hasOlder
    private var started = false
    private var running: Job? = null
    private var rendering: Job? = null

    /** The arrival each key that arrived live last came with, which ends its rising after a while. */
    private val arrivals = HashMap<String, Any>()
    private var tracing: Job? = null
    private var queuing: Job? = null
    private var loadingOlder: Job? = null

    /** How far back a conversation reloaded after a reset loads, to keep the history the reader had. */
    private var reloadTo by cached::reloadTo

    /** The collection's generation when the parent was read, since its title may have changed unseen. */
    private var parentRead: Int? = null
    private var findingCall: Job? = null

    /** Whether a read has answered if the agent has subagents, since it opened or the stream last started afresh. */
    private var subagentsRead = false
    private var readingSubagents: Job? = null

    private val resume = Resume(agent)
    private var stallSearch: StallSearch? = null

    /** The stalled agent found by the last search that finished, as last read. */
    private var stalledFound: StalledAgent? = null

    /** How many agents below were stalled when last looked at. */
    private var stalledCount = 0L
    private var stallMarked = false

    /** Whether the conversation failed to load since it last loaded, with no stream to cover the time between. */
    private var loadFailed = false
    private var stalling: Job? = null

    /** Where chat and Trace were left when switching between them, and whether the reader scrolled since. */
    private var chatLeft: ReadingPosition? = null
    private var traceLeft: ReadingPosition? = null
    private var moved = false

    init {
        chat.navigation = navigation
        chat.earlier = cached.earlier
        trace.showing = saved?.trace == true
        trace.selected = saved?.selected
        if (trace.showing) trace.restore = saved
        // Opened at a call, Trace shows its details, unless the reader is coming back to them.
        if (call != null && !(saved?.trace == true && saved.selected == "tool:$call")) {
            trace.showing = true
            trace.selected = "tool:$call"
            trace.restore = ReadingPosition(end = false, key = "tool:$call", focusRow = true)
        }
        if (cached.loaded) showCached()
        chat.hasSubagents = cached.hasSubagents
        viewModelScope.launch {
            retries.collect { if (started && revision == null && chat.load != LoadState.Deleted) reload() }
        }
        viewModelScope.launch {
            reads.collect { read ->
                val revision = read.revision
                if (read.agent.id == agent && this@ConversationModel.revision != null && revision != null) {
                    conversation.update(AgentUpdate(agent = read.agent), revision)
                }
            }
        }
        viewModelScope.launch {
            // A rebuilt collection may have lost the parent read into it.
            agents.state.map { it.generation }.distinctUntilChanged().collect { nameParent(conversation.metadata) }
        }
    }

    /** Starts following Fleet, loading the conversation first if it has not loaded. */
    fun start() {
        if (!started) cache.attach(cached)
        if (historyGeneration != cached.historyGeneration) invalidateHistory()
        // The cache may have found its stream refused while it was away.
        if (revision == null && cached.loaded) askSubagentsAgain()
        started = true
        if (running == null && chat.load != LoadState.Deleted) running = viewModelScope.launch { run() }
        readSubagents()
        updateStall()
    }

    private fun foundSubagents() {
        chat.hasSubagents = true
        cached.hasSubagents = true
    }

    /**
     * Asks again whether the agent has a subagent, unless it is known to.
     * A subagent created while the stream was down by a call that has since
     * finished outside the history that reloads would go unseen otherwise.
     */
    private fun askSubagentsAgain() {
        if (chat.hasSubagents) return
        readingSubagents?.cancel()
        subagentsRead = false
        if (started) readSubagents()
    }

    /** Reads whether the agent has a subagent, until a read has said so or it is known. */
    private fun readSubagents() {
        if (subagentsRead || chat.hasSubagents || readingSubagents?.isActive == true) return
        if (chat.load == LoadState.Deleted || agents.isDeleted(agent)) return
        readingSubagents = viewModelScope.launch {
            try {
                val response = read("/agents?parent=$agent&limit=1")
                val page = withContext(decoding) { FleetJson.decodeFromJsonElement(AgentsPage.serializer(), response.data ?: JsonNull) }
                if (page.agents.isNotEmpty()) foundSubagents()
                subagentsRead = true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The next start asks again.
            }
        }
    }

    /** Stops following Fleet. The chat keeps what it shows, apart from a response in progress. */
    fun stop() {
        navigation.reset()
        if (started) cache.detach(cached)
        started = false
        running?.cancel()
        running = null
        if (loadingOlder?.isActive == true) {
            loadingOlder?.cancel()
            chat.older = OlderHistory.Available
        }
        readingSubagents?.cancel()
        findingCall?.cancel()
        stallSearch?.job?.cancel()
        stallSearch = null
        conversation.clearPreview()
        onStreamStatus(null)
    }

    private fun invalidateHistory() {
        // Keep the old chat visible, but never map a new index onto its stale inputs.
        navigation.historyReady = false
        navigation.reset()
        chat.earlier = null
        historyGeneration = cached.historyGeneration
    }

    /** Loads the conversation again from scratch, as for **Retry**. */
    fun reload() {
        cached.discardEarlier()
        invalidateHistory()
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
                if (!hasOlder) chat.lastPageFrom = oldest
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
        val saved = position.copy(
            oldest = if (hasOlder) oldest else "0",
            trace = trace.showing,
            selected = trace.selected,
            folds = chat.folds,
        )
        if (historyGeneration == cached.historyGeneration) cached.earlier = chat.earlier.takeUnless { saved.end }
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
        navigation.reset()
        if (here != null) {
            if (trace.showing) traceLeft = here else chatLeft = here
            val target = switchedPosition(here, if (show) traceLeft else chatLeft, unmoved = !moved)
            if (show) trace.restore = target else {
                if (target.end || target.cursor?.let { cursor -> oldest?.let { compareDecimal(cursor, it) >= 0 } } == true) chat.earlier = null
                chat.restore = target
            }
            moved = false
        }
        trace.showing = show
    }

    /** Notes that the reader scrolled, so switching views keeps the event in view rather than the old place. */
    fun readerMoved() {
        moved = true
    }

    /** Opens the details of the Trace row [key], in place of any that were open. */
    fun selectRow(key: String) {
        trace.selected = key
    }

    /** Closes the open row's details. */
    fun closeDetails() {
        trace.selected = null
    }

    /** Opens a call's details and brings its row into view, loading earlier history until the call is found. */
    fun showCall(call: String) {
        val key = "tool:$call"
        findingCall?.cancel()
        findingCall = viewModelScope.launch {
            while (!conversation.hasToolCall(call) && hasOlder && revision != null) {
                loadOlder()
                loadingOlder?.join()
                if (chat.older == OlderHistory.Failed) return@launch
            }
            if (conversation.hasToolCall(call)) {
                trace.selected = key
                trace.reveal = key
            }
        }
    }

    /** Says that Trace has brought [key] into view. */
    fun revealed(key: String) {
        if (trace.reveal == key) trace.reveal = null
    }

    /**
     * Resumes the agent and everything stalled below it, for **Retry**. The
     * notice stays in place until Fleet reports how it went. A second press
     * while it settles sends nothing.
     */
    fun retryStall() {
        if (revision == null) return
        val log = conversation
        val own = log.activity.stalled != null
        val snapshot = stallSnapshot(log, currentNotice(log))
        // Started at once, so that the notice says it is retrying before anything is sent.
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                val read = resume.send(snapshot, own, write, read) ?: return@launch
                val activity = withContext(decoding) {
                    FleetJson.decodeFromJsonElement(Activity.serializer(), read.data ?: JsonNull)
                }
                // Merged like any update, so newer live activity wins.
                if (log === conversation && read.revision != null) log.update(AgentUpdate(activity = activity), read.revision)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onMessage(if (resume.operation != null) RETRY_UNCONFIRMED else failureMessage(e))
            } finally {
                // What the retry left stalled below may stall for another reason, so the search starts over.
                searchStallAgain()
                updateStall()
            }
        }
        updateStall()
    }

    override fun onCleared() {
        if (started) cache.detach(cached)
        started = false
        cache.release(cached)
        onStreamStatus(null)
        onStallHeld(null)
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
                cached.mustReload()
                invalidateHistory()
                askSubagentsAgain()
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
            // A read after changes to queued messages may have come while these were read, and be newer.
            cached.messagesRead?.let { log.readMessages(it.records, it.revision) }
            log.loadActivity(events.activity, activity.revisionOrZero)
            resume.reloaded(activity.revisionOrZero)
            log.loadToolCalls(events.tools, tools.revisionOrZero)
            // Kept apart until ready, since the cache may still show the conversation this replaces.
            var first = events.history.lastOrNull()?.cursor
            var more = events.history.size == PAGE_SIZE
            val saved = reloadTo ?: positions[agent]?.oldest
            while (more && (saved != null && compareDecimal(first!!, saved) > 0 || call != null && !log.hasToolCall(call))) {
                val cursor = first!!
                val page = readEvents(cursor)
                log.eventPage(page.events, page.revision, cursor)
                first = page.events.lastOrNull()?.cursor
                more = page.events.size == PAGE_SIZE
            }
            oldest = first
            hasOlder = more
            reloadTo = null
            cached.loaded = true
            revision = minimumDecimal(listOf(details, history, messages, activity, tools).map { it.revisionOrZero })
            chat.older = if (hasOlder) OlderHistory.Available else OlderHistory.None
            show(log)
            // No stream covered the time since the failure, so the answer read then may be out of date.
            if (loadFailed) askSubagentsAgain()
            loadFailed = false
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            loadFailed = true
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
        // Start after the initial reads: the stream resumes at or before this
        // snapshot. A missing or slow optional endpoint never delays chat.
        val log = conversation
        val stash = launch {
            if (log.metadata?.parent == null && log.stash.value == null) discoverStash(log)
        }
        val preview = launch { followPreview(log) }
        cached.followUpdates(follow, decoding, ::invalidateHistory, onStreamStatus)
        // The stream ends without a reset only when Fleet refused the token, which ends the session.
        preview.cancel()
        stash.cancel()
    }

    private suspend fun discoverStash(log: Conversation) {
        var backoff = 1_000L
        while (true) {
            try {
                val response = read("/agents/$agent/stash")
                val records = withContext(decoding) {
                    FleetJson.decodeFromJsonElement(ListSerializer(MessageRecord.serializer()), response.data ?: JsonNull)
                }
                log.readStash(records, response.revisionOrZero)
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiError) {
                if (e.status == 403 || e.status == 404 || e.status == 405) {
                    log.stashUnsupported()
                    return
                }
            } catch (_: java.io.IOException) {
                // Try again even if the subscription itself has stayed connected.
            } catch (_: Exception) {
                log.stashUnsupported()
                return
            }
            delay(backoff)
            backoff = (backoff * 2).coerceAtMost(60_000L)
        }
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
                    is PreviewEvent -> {
                        val held = log.endedPreview
                        log.previewEvent(update)
                        val ended = log.endedPreview
                        // Chat shows it until what it streamed arrives on the other stream, but not for long.
                        if (ended != null && ended !== held) {
                            viewModelScope.launch {
                                delay(PREVIEW_HOLD)
                                log.releaseEndedPreview(ended)
                            }
                        }
                    }
                }
            }
    }

    private fun deleted() {
        invalidateHistory()
        val removed = agents.deleteTree(agent, conversation.metadata?.parent?.agent)
        positions.forget(removed + agent)
        cache.forget(removed + agent)
        chat.load = LoadState.Deleted
        chat.stall = null
        onStreamStatus(null)
        onStallHeld(null)
    }

    /** Draws [log] from now on, building the chat off the main thread. */
    private fun show(log: Conversation) {
        // A search names an activity revision of one conversation, so another conversation searches again. What it found
        // keeps its place meanwhile.
        if (log !== conversation) searchStallAgain()
        conversation = log
        chat.lastPageFrom = null
        rendering?.cancel()
        val renderer = ChatRenderer()
        rendering = viewModelScope.launch {
            // The state flow drops what the renderer has no time for. Each render it makes reaches the chat, since
            // what arrived live is told once, against the render before.
            log.view
                .map { view -> view.state to renderer.render(view.state, view.preview, view.ended) }
                .flowOn(decoding)
                .collect { (state, rendered) ->
                    if (log === conversation) cached.chat = state to rendered
                    showChat(state, rendered)
                    if (log === conversation && revision != null && state.events === log.state.value.events) {
                        navigation.historyReady = true
                    }
                }
        }
        // Queued messages follow the conversation at once rather than through the renderer, so that what a read of them
        // shows lands together with the changes to them that it ends.
        queuing?.cancel()
        queuing = viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            launch(start = CoroutineStart.UNDISPATCHED) {
                // During a stream reset keep the prior list (and any edit) until
                // the replacement read completes, just as we keep the chat.
                log.stash.collect { snapshot ->
                    if (snapshot != null) chat.stash = snapshot.records?.map { QueuedMessage(it.id, it.content) }
                }
            }
            log.state.map { it.pendingMessages }.distinctUntilChanged { a, b -> a === b }.collect { chat.queued = queuedMessages(it, chat.queued) }
        }
        stalling?.cancel()
        stalling = viewModelScope.launch {
            // The root's summary decides whether a waiting notice marks it, so collection updates count.
            combine(log.state, log.previewState, agents.state) { _, _, _ -> }.collect { updateStall() }
        }
        tracing?.cancel()
        val traceRenderer = TraceRenderer()
        tracing = viewModelScope.launch {
            combine(log.state, log.previewState) { state, preview -> state to preview }
                .conflate()
                .map { (state, preview) -> traceRenderer.render(state, preview) to state.subagents.isNotEmpty() }
                .flowOn(decoding)
                .conflate()
                .collect { (rendered, created) ->
                    if (log === conversation) cached.trace = rendered
                    trace.update(rendered)
                    // A call that created agents shows that there are some.
                    if (created && !chat.hasSubagents) foundSubagents()
                }
        }
    }

    private fun showChat(state: ConversationState, rendered: RenderedChat) {
        chat.metadata = state.metadata
        nameParent(state.metadata)
        chat.activity = state.activity
        chat.working = state.activity.turn == Turn.ACTIVE || state.pendingToolCalls.isNotEmpty()
        chat.showHistory(rendered.history, rendered.start, state.loadedFrom)
        chat.preview = rendered.preview
        chat.previewAfter = rendered.previewAfter
        chat.pending = rendered.pending
        chat.status = rendered.status
        // Renders can come closer together than frames, so the next one must not undo a message's arrival before it shows.
        if (rendered.rising.isNotEmpty()) arrive(rendered.rising)
        chat.turn = rendered.turn
        chat.load = LoadState.Ready
    }

    /** Marks [keys] as arrived live for a while, so that each rises as it first shows, unless they arrive again. */
    private fun arrive(keys: Set<String>) {
        val arrival = Any()
        for (key in keys) arrivals[key] = arrival
        chat.rising += keys
        viewModelScope.launch {
            delay(ARRIVING)
            val gone = keys.filterTo(HashSet()) { arrivals[it] === arrival }
            arrivals -= gone
            chat.rising -= gone
        }
    }

    /**
     * Shows the conversation as this session last drew it, at once, then
     * draws it as it is now. A response in progress then is left out, since
     * the preview stream starts afresh.
     */
    private fun showCached() {
        navigation.historyReady = false
        cached.chat?.let { (state, rendered) ->
            showChat(state, RenderedChat(rendered.history, emptyList(), rendered.pending, rendered.status, emptySet(), rendered.turn, start = rendered.start))
            chat.queued = queuedMessages(state.pendingMessages)
        }
        cached.trace?.let { rendered ->
            trace.update(
                RenderedTrace(
                    rendered.rows,
                    emptyList(),
                    rendered.pending,
                    rendered.indicator,
                    rendered.running,
                    rendered.empty,
                    latest = rendered.latest,
                    responding = rendered.responding,
                ),
            )
        }
        chat.older = if (hasOlder) OlderHistory.Available else OlderHistory.None
        show(conversation)
        val call = call
        if (call != null && revision != null && !conversation.hasToolCall(call)) showCall(call)
    }

    /** Shows the stall notice for the conversation as it is, held in place while a retry settles. */
    private fun updateStall() {
        if (revision == null) return
        val log = conversation
        val status = resume.status(stallSnapshot(log, currentNotice(log)))
        chat.stall = status.takeIf { it.notice != null }
        // The list keeps the root's mark for as long as the notice holds through a retry.
        // A notice that only waits for a deadline marks nothing by itself.
        val root = root(log)
        val notice = status.notice
        stallMarked = if (status.retrying) {
            stallMarked
        } else {
            notice != null && (!notice.waiting || root?.let { agents.state.value.agents[it] }?.needsAttention == true)
        }
        onStallHeld(root.takeIf { stallMarked })
    }

    private fun currentNotice(log: Conversation): StallNotice? =
        stallNotice(log.activity, stalledDescendant(log))

    private fun stallSnapshot(log: Conversation, notice: StallNotice?): Resume.Snapshot {
        val state = log.state.value
        return Resume.Snapshot(
            revision = log.activityRevision,
            notice = notice,
            latest = log.latestCursor(),
            preview = log.preview,
            work = state.activity.turn == Turn.ACTIVE || state.pendingToolCalls.isNotEmpty() || state.pendingMessages.isNotEmpty(),
        )
    }

    /**
     * A stalled agent below this one, as a search for the current activity
     * found it. Any change to the activity starts a new search, since a
     * change below can leave the count as it was, and so does a retry. Until
     * the search ends, the agent found before keeps its place unless the
     * count fell, as it does when that agent recovers. A stalled agent's
     * reason or deadline can change while it stays stalled, which Fleet
     * reports nothing of here, so the agent found is read again each minute
     * while the notice names it, as Fleet Web does. A failed search tries
     * again after a minute.
     */
    private fun stalledDescendant(log: Conversation): StallReport? {
        val activity = log.activity
        val count = activity.stalledDescendants.coerceAtLeast(0)
        if (count < stalledCount) stalledFound = null
        stalledCount = count
        if (activity.stalled != null || count == 0L) {
            stallSearch?.job?.cancel()
            stallSearch = null
            return null
        }
        val search = stallSearch
        if (started && (search == null || search.revision != log.activityRevision)) {
            search?.job?.cancel()
            searchStalled(log.activityRevision)
        }
        val current = stallSearch
        val found = if (current == null || !current.done) stalledFound else current.found
        return found?.report?.takeIf { it.stalled != null }
    }

    private fun searchStalled(revision: String) {
        val search = StallSearch(revision)
        stallSearch = search
        search.job = viewModelScope.launch {
            try {
                val found = findStalled(agent, ::stalledChildren)?.let { StalledAgent(it.id, it) }
                search.found = found
                stalledFound = found
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The notice keeps its general line.
                search.found = null
            }
            search.done = true
            if (stallSearch === search) updateStall()
            var found = search.found
            if (found == null) {
                delay(STALL_RECHECK)
                if (stallSearch === search) {
                    stallSearch = null
                    updateStall()
                }
                return@launch
            }
            while (found?.report?.stalled != null) {
                delay(STALL_RECHECK)
                found = readStalled(found) ?: continue
                search.found = found
                stalledFound = found
                updateStall()
            }
        }
    }

    /** Reads [found]'s stall again, or null when the read fails and the notice keeps what it said. */
    private suspend fun readStalled(found: StalledAgent): StalledAgent? = try {
        val response = read("/agents/${found.id}/activity")
        StalledAgent(found.id, withContext(decoding) { FleetJson.decodeFromJsonElement(Activity.serializer(), response.data ?: JsonNull) })
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /** Forgets the last search, so that the notice's next update starts another. What it found keeps its place meanwhile. */
    private fun searchStallAgain() {
        stallSearch?.job?.cancel()
        stallSearch = null
    }

    /** The root of this agent's tree, once its chain of parents is known. */
    private fun root(log: Conversation): String? {
        val agents = agents.state.value.agents
        var id = agent
        var parent = log.metadata?.parent ?: agents[agent]?.parent
        val seen = mutableSetOf(id)
        while (parent != null) {
            id = parent.agent
            if (!seen.add(id)) return null
            val above = agents[id] ?: known[id] ?: return null
            parent = above.parent
        }
        return id
    }

    /** Every child of [parent] that is stalled or has stalled agents below it, page by page, by ID as the search takes them. */
    private suspend fun stalledChildren(parent: String): List<AgentSummary> {
        val children = ArrayList<AgentSummary>()
        var next: String? = null
        do {
            val from = next?.let { "&from=${URLEncoder.encode(it, Charsets.UTF_8)}" }.orEmpty()
            val response = read("/agents?parent=$parent&stalled=true&limit=$PAGE_SIZE$from")
            val page = withContext(decoding) { FleetJson.decodeFromJsonElement(AgentsPage.serializer(), response.data ?: JsonNull) }
            children += page.agents
            next = page.next
        } while (next != null)
        return children.sortedWith { a, b -> compareDecimal(a.id, b.id) }
    }

    /** A search for a stalled agent below, for one activity revision. */
    private class StallSearch(val revision: String) {
        var job: Job? = null
        var done = false
        var found: StalledAgent? = null
    }

    /** A stalled agent found below, and its stall as last read. */
    private class StalledAgent(val id: String, val report: StallReport)


    /**
     * Keeps this agent's metadata known, and reads its parent once for each
     * rebuild of the collection while the collection does not hold it.
     * Then it makes sure its chain of parents is known, reading any that
     * is not, so that this agent closes when its root is deleted. A parent
     * Fleet no longer has, or one already deleted, takes this agent with it.
     */
    private fun nameParent(metadata: AgentDetails?) {
        metadata ?: return
        if (!known.link(metadata, agents)) return
        val parent = metadata.parent?.agent ?: return
        val list = agents.state.value
        if (parentRead == list.generation) return
        parentRead = list.generation
        val unlisted = list.agents[parent] == null
        viewModelScope.launch {
            try {
                if (unlisted && known.readAgent(parent, agents, read, decoding) == null) return@launch
                known.rememberAncestors(parent, agents, read, decoding)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Without it, the parent is named by its ID.
            }
        }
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

    private companion object {
        const val PAGE_SIZE = 100
        const val RETRY_UNCONFIRMED = "Could not confirm the retry. Try again."
        val STALL_RECHECK = 1.minutes
        val PREVIEW_HOLD = 1.seconds
        val ARRIVING = 1.seconds
    }
}
