package org.halo.fleet.ui.conversation

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue
import org.halo.fleet.ui.queue.QueuedMessage
import org.halo.fleet.sync.Activity
import org.halo.fleet.sync.AgentDetails
import org.halo.fleet.sync.StallStatus

/** Whether the conversation can be shown. */
@Immutable
sealed interface LoadState {
    /** Loading, and [slow] once it has taken long enough to say so. */
    data class Loading(val slow: Boolean = false) : LoadState

    data object Ready : LoadState

    data class Failed(val notFound: Boolean) : LoadState

    data object Deleted : LoadState
}

/** Earlier history, loaded a page at a time. */
enum class OlderHistory { None, Available, Loading, Failed }

/**
 * Where the reader was in a conversation: at its end, or at the item with
 * [key] scrolled [offset] pixels past its top. [cursor] is the first event
 * in view, which places the reader in the other view, chat or Trace, when
 * [key] is not there. [oldest] is the oldest cursor loaded, or `0` when
 * everything was. [trace] and [selected] say whether Trace showed and
 * which row's details were open, and [folds] which folds were open in
 * chat. [focusRow] gives focus to the row at [key], as for a call opened
 * from its subagent.
 */
@Immutable
data class ReadingPosition(
    val end: Boolean,
    val key: String? = null,
    val offset: Int = 0,
    val oldest: String? = null,
    val cursor: String? = null,
    val trace: Boolean = false,
    val selected: String? = null,
    val focusRow: Boolean = false,
    val folds: Set<String> = emptySet(),
)

/**
 * Where to show the reader after switching between chat and Trace: exactly
 * where the other view was left when the reader has not scrolled since, and
 * otherwise at the start of the first event that was in view.
 */
fun switchedPosition(here: ReadingPosition, saved: ReadingPosition?, unmoved: Boolean): ReadingPosition = when {
    unmoved && saved != null -> saved
    here.end || here.cursor == null -> ReadingPosition(end = true)
    else -> ReadingPosition(end = false, cursor = here.cursor)
}

/**
 * The chat as the screen draws it. Each part is its own snapshot state, so a
 * streamed token changes only [preview] and recomposes only what reads it.
 */
@Stable
class ChatState(
    load: LoadState = LoadState.Loading(),
    metadata: AgentDetails? = null,
    history: List<ChatItem> = emptyList(),
    preview: List<ChatItem.AgentReply> = emptyList(),
    pending: List<ChatItem> = emptyList(),
    status: ChatStatus = ChatStatus(),
    older: OlderHistory = OlderHistory.None,
    restore: ReadingPosition? = null,
) {
    /** Supplied by an open agent. */
    internal var navigation: MessageNavigation? = null

    var load: LoadState by mutableStateOf(load)
        internal set
    var metadata: AgentDetails? by mutableStateOf(metadata)
        internal set
    private var rendered by mutableStateOf(history, referentialEqualityPolicy())
    private var waiting by mutableStateOf(emptySet<String>())
    private val visibleHistory by derivedStateOf { deferFolds(rendered) }
    var history: List<ChatItem>
        get() = visibleHistory
        internal set(value) { rendered = value }

    /** An older run of history loaded by cursor. Only join it to the live tail once they meet. */
    private var span by mutableStateOf<HistorySpan?>(null)
    internal var earlier: HistorySpan?
        get() = span
        set(value) {
            if (span?.run !== value?.run) waiting = emptySet()
            span = value
            if (folds.isNotEmpty()) resolveOpenFolds(combined)
        }
    internal var loadedFrom by mutableStateOf<String?>(null)
    // Trace and chat finish rendering independently. Paging can be done before
    // the last inputs are on screen and the ruler can use a local scale.
    internal var lastPageFrom by mutableStateOf<String?>(null)
    internal val partialHistory: Boolean get() = older != OlderHistory.None || lastPageFrom != null && lastPageFrom != loadedFrom
    private var start by mutableStateOf<HistoryStart?>(null)
    private val combined by derivedStateOf { earlier?.history(rendered, loadedFrom, start) ?: rendered }
    // A new seek leaves the old viewport, including any folds waiting on it.
    internal fun timelineFor(target: HistorySpan?) = target?.history(rendered, loadedFrom, start) ?: rendered
    internal val timeline by derivedStateOf { if (earlier == null) this.history else deferFolds(combined) }
    internal val hasGap: Boolean get() = earlier?.separated(loadedFrom) == true

    /** Either side can fill the gap. Keep the provisional key through an
     * unfinished live turn until the following event gives the fold its key. */
    private fun resolveOpenFolds(rows: List<ChatItem>) {
        if (folds.none { it.startsWith("fold:event:") }) return
        // Prepending can change the first child of an unfinished fold. Its old
        // first child still identifies the open group, even in the middle.
        val open = folds.filter { it.startsWith("fold:event:") }.associateBy { it.removePrefix("fold:") }
        for (item in rows) {
            if (item !is ChatItem.Fold) continue
            val partial = item.items.firstNotNullOfOrNull { open[it.key] } ?: continue
            if (partial != item.key) folds = folds - partial + item.key
        }
    }

    /** The response in progress, a reply for each run of its text. */
    var preview: List<ChatItem.AgentReply> by mutableStateOf(preview)
        internal set

    /** The cursor the response in progress follows. */
    internal var previewAfter: String? = null
    var pending: List<ChatItem> by mutableStateOf(pending)
        internal set
    var status: ChatStatus by mutableStateOf(status)
        internal set
    var older: OlderHistory by mutableStateOf(older)
        internal set

    /** Keys of the folds that are open. */
    var folds: Set<String> by mutableStateOf(emptySet())
        internal set

    /** [history] as the list shows it, with each open fold's messages after it. */
    val shown: List<ChatItem> by derivedStateOf { showing(this.history) }

    internal fun showing(rows: List<ChatItem>): List<ChatItem> = if (folds.isEmpty()) rows else rows.flatMap { item ->
        if (item is ChatItem.Fold && item.key in folds) listOf(item) + item.items else listOf(item)
    }

    fun toggleFold(key: String) {
        folds = if (key in folds) folds - key else folds + key
    }

    /**
     * Shows [next] as the history. A fold waits to form while the reader,
     * scrolled back, has one of its messages in view, so nothing they read
     * moves. The newest response's replies showed in progress until now.
     */
    internal fun showHistory(next: List<ChatItem>, first: HistoryStart? = null, from: String? = loadedFrom) {
        if (next === rendered && first === start && from == loadedFrom) return
        val reading = reading
        val previous = timeline
        loadedFrom = from
        start = first
        rendered = next
        val joined = if (earlier == null) next else combined
        resolveOpenFolds(joined)
        if (reading == null || hasGap) {
            waiting = emptySet()
            return
        }
        // A newly finished turn can include messages from both sides of a jump.
        val known = previous.mapTo(HashSet()) { it.key }
        val streamed = streamedKeys(joined, preview.map { it.key }, previewAfter)
        val read = { item: ChatItem -> reading(item.key) || streamed[item.key]?.let(reading) == true }
        waiting = joined.mapNotNullTo(HashSet()) { item ->
            if (item is ChatItem.Fold && item.key !in known && item.key !in folds && item.items.any(read)) item.key else null
        }
    }

    private fun deferFolds(rows: List<ChatItem>) = if (waiting.isEmpty()) rows else rows.flatMap { item ->
        if (item is ChatItem.Fold && item.key in waiting) item.items else listOf(item)
    }

    /** What the composer needs to know about the agent's turn. */
    var turn: TurnState by mutableStateOf(TurnState())
        internal set

    /** What Fleet last reported the agent doing. */
    var activity: Activity by mutableStateOf(Activity())
        internal set

    /** An active turn or pending tool calls, which deleting the agent stops. */
    var working: Boolean by mutableStateOf(false)
        internal set

    /** The stall notice and whether a retry of it is settling, or null when nothing is stalled. */
    var stall: StallStatus? by mutableStateOf(null)
        internal set

    /** Whether the agent has created a subagent, which the menu's **Subagents** lists. */
    var hasSubagents: Boolean by mutableStateOf(false)
        internal set

    /** Messages waiting for the next turn, in Fleet's order, shown by the composer. */
    var queued: List<QueuedMessage> by mutableStateOf(emptyList())

    /** Null until this agent's stash endpoint is known to work. */
    var stash: List<QueuedMessage>? by mutableStateOf(null)
        internal set

    /** Counts requests to glide to the end and follow, such as sending a message. */
    var latestRequests: Int by mutableIntStateOf(0)
        private set

    /** Glides to the end and resumes following, as after sending. */
    fun showLatest() {
        latestRequests++
    }

    /** Keys that arrived live at the end in the last second, which rise into place as they first show. */
    var rising: Set<String> by mutableStateOf(emptySet())
        internal set

    /** Says that the item with [key] has started to rise, so that it does not rise again if it shows again. */
    fun rose(key: String) {
        if (key in rising) rising -= key
    }

    /** Where to open the conversation once it is ready: null for its end. */
    var restore: ReadingPosition? = restore
        internal set

    /** Reads where the reader is while the chat shows, for switching to Trace. */
    internal var position: (() -> ReadingPosition)? = null

    /**
     * Whether the reader, scrolled back from the end, has the item with a
     * key in view, while the chat shows. [ChatItem.PREVIEW] stands for the
     * reply in progress before its last run of text.
     */
    internal var reading: ((String) -> Boolean)? = null
}

/** Where each agent was left, for the rest of the session. */
class ReadingPositions {
    private val positions = HashMap<String, ReadingPosition>()

    operator fun get(agent: String): ReadingPosition? = positions[agent]

    operator fun set(agent: String, position: ReadingPosition) {
        positions[agent] = position
    }

    fun forget(agents: Collection<String>) {
        positions.keys.removeAll(agents.toSet())
    }
}
