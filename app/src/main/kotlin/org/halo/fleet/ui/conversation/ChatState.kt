package org.halo.fleet.ui.conversation

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
    preview: ChatItem.AgentReply? = null,
    pending: List<ChatItem> = emptyList(),
    status: ChatStatus = ChatStatus(),
    older: OlderHistory = OlderHistory.None,
    restore: ReadingPosition? = null,
) {
    var load: LoadState by mutableStateOf(load)
        internal set
    var metadata: AgentDetails? by mutableStateOf(metadata)
        internal set
    var history: List<ChatItem> by mutableStateOf(history)
        internal set
    var preview: ChatItem.AgentReply? by mutableStateOf(preview)
        internal set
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
    val shown: List<ChatItem> by derivedStateOf {
        val folds = folds
        this.history.flatMap { item -> if (item is ChatItem.Fold && item.key in folds) listOf(item) + item.items else listOf(item) }
    }

    fun toggleFold(key: String) {
        folds = if (key in folds) folds - key else folds + key
    }

    /**
     * Shows [next] as the history. A fold waits to form while the reader,
     * scrolled back, has one of its messages in view, so nothing they read
     * moves, and its final response stays whole.
     */
    internal fun showHistory(next: List<ChatItem>) {
        if (next === rendered) return
        rendered = next
        val reading = reading
        if (reading == null) {
            history = next
            return
        }
        val known = history.mapTo(HashSet()) { it.key }
        // The newest reply's earlier text showed in the reply in progress.
        val newest = (next.lastOrNull() as? ChatItem.AgentReply)?.key
        val read = { item: ChatItem ->
            reading(item.key) || item.key == "$newest$EARLIER" && reading(ChatItem.PREVIEW)
        }
        val whole = HashMap<String, ChatItem.AgentReply>()
        history = next.flatMap { item ->
            when {
                item is ChatItem.Fold && item.key !in known && item.items.any(read) -> item.items.filter { earlier ->
                    val reply = earlier.key.removeSuffix(EARLIER)
                    if (earlier is ChatItem.AgentReply && reply != earlier.key) whole[reply] = earlier
                    reply == earlier.key
                }
                item is ChatItem.AgentReply && item.key in whole -> listOf(whole.getValue(item.key).joinedWith(item))
                else -> listOf(item)
            }
        }
    }

    /** The history as last rendered, before any fold waited. */
    private var rendered: List<ChatItem>? = null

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

    /** Messages waiting for the next turn, shown by the composer. */
    var queued: List<QueuedMessage> by mutableStateOf(emptyList())
        internal set

    /** Counts requests to glide to the end and follow, such as sending a message. */
    var latestRequests: Int by mutableIntStateOf(0)
        private set

    /** Glides to the end and resumes following, as after sending. */
    fun showLatest() {
        latestRequests++
    }

    /** Keys that arrived live at the end and rise into place. */
    var rising: Set<String> by mutableStateOf(emptySet())
        internal set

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

/** This text before a reply and the [reply], as the one response they are. */
private fun ChatItem.AgentReply.joinedWith(reply: ChatItem.AgentReply) = ChatItem.AgentReply(
    reply.key,
    blocks + reply.blocks,
    copyText = listOfNotNull(copyText, reply.copyText).joinToString("\n\n"),
)

private const val EARLIER = ":earlier"
