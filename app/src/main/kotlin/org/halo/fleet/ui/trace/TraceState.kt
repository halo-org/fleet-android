package org.halo.fleet.ui.trace

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.halo.fleet.sync.ChildSummary
import org.halo.fleet.sync.ConversationState
import org.halo.fleet.sync.Preview
import org.halo.fleet.sync.Turn
import org.halo.fleet.sync.compareDecimal
import org.halo.fleet.sync.isStalled
import org.halo.fleet.ui.conversation.ReadingPosition

/** What Trace says the agent is doing, below its rows. */
@Immutable
sealed interface TraceIndicator {
    data object Working : TraceIndicator

    data object Compacting : TraceIndicator

    data object Interrupting : TraceIndicator

    /** One synchronous tool runs, named by its label. */
    data class Running(val tool: String) : TraceIndicator

    data class RunningTools(val count: Int) : TraceIndicator
}

/** A steering message not taken in yet, as a line of Trace. */
@Immutable
data class PendingLine(val key: String, val text: String)

/**
 * Trace as the screen draws it. Like the chat, each part is its own snapshot
 * state, so a streamed token changes only [live].
 */
@Stable
class TraceState {
    /** Whether the agent shows Trace rather than chat. */
    var showing: Boolean by mutableStateOf(false)
        internal set

    /** Rows of loaded events and pending calls. */
    var rows: List<TraceRow> by mutableStateOf(emptyList())
        internal set

    /** Rows of the response in progress. */
    var live: List<TraceRow> by mutableStateOf(emptyList())
        internal set
    var pending: List<PendingLine> by mutableStateOf(emptyList())
        internal set
    var indicator: TraceIndicator? by mutableStateOf(null)
        internal set

    /** Async calls still running, listed at the end. */
    var running: List<BackgroundCall> by mutableStateOf(emptyList())
        internal set
    var empty: Boolean by mutableStateOf(false)
        internal set

    /**
     * The key of the row whose details are open. It stays selected through
     * updates, switching views and leaving the agent, and goes when its row does.
     */
    var selected: String? by mutableStateOf(null)
        internal set

    /** The selected preview row, kept for its details while the response it streamed in commits. */
    internal var held: HeldRow? by mutableStateOf(null)

    /** The cursor the response in [live] answers. */
    internal var liveCursor: String? = null

    /** The last read of the agent's children failed. */
    var childrenFailed: Boolean by mutableStateOf(false)
        internal set

    /** A row to bring into view, once, such as a call shown from the running list. */
    var reveal: String? by mutableStateOf(null)
        internal set

    /** Where to open Trace once it shows: null for its end. */
    var restore: ReadingPosition? = null
        internal set

    /** Reads where the reader is while Trace shows, for switching to chat. */
    internal var position: (() -> ReadingPosition)? = null
}

/** Trace for one conversation snapshot and preview. */
class RenderedTrace(
    val rows: List<TraceRow>,
    val live: List<TraceRow>,
    val pending: List<PendingLine>,
    val indicator: TraceIndicator?,
    val running: List<BackgroundCall>,
    val empty: Boolean,
    /** The cursor the response in [live] answers. */
    val liveCursor: String? = null,
    /** The newest loaded event's cursor. */
    val latest: String? = null,
    /** Whether a response in progress may still commit: the turn runs, without its own stall, an interrupt or a compaction. */
    val responding: Boolean = false,
)

/** How Trace names a tool call: its label, with its toolkit's alias, and its arguments on one line. */
@Immutable
data class CallName(val name: String, val summary: String)

/** How Trace named tool [call], from its row or the running list, or null when it showed neither or no label. */
fun RenderedTrace.callName(call: String): CallName? {
    val row = rows.find { it.key == "tool:$call" }
    row?.name?.takeIf { it.isNotEmpty() }?.let { return CallName(it, row.summary) }
    return running.find { it.id == call }?.takeIf { it.name.isNotEmpty() }?.let { CallName(it.name, it.summary) }
}

/** A preview row whose preview has gone, and the cursor its response answers. */
@Immutable
data class HeldRow(val row: TraceRow, val cursor: String)

/**
 * Shows [rendered], and keeps the open details on their row. A committed
 * row takes over the selection of the preview row it replaces, and a row
 * that showed and is gone takes the selection with it. A row that has not
 * shown yet, such as a call still being found, stays selected.
 *
 * Fleet's preview and update streams race, so a preview can go before the
 * event that commits it arrives. Its selected row is held for its details
 * until that event replaces it, or until nothing after the preview's input
 * can commit it.
 */
fun TraceState.update(rendered: RenderedTrace) {
    val key = selected
    val committed = key?.let { selected -> rendered.rows.firstOrNull { it.previewKey == selected } }
    val present = key != null && (rendered.rows.any { it.key == key } || rendered.live.any { it.key == key })
    val streamed = key?.let { selected -> live.find { it.key == selected } }
    val gone = streamed?.let { row -> liveCursor?.let { HeldRow(row, it) } } ?: held?.takeIf { it.row.key == key }
    val awaited = gone?.takeIf { rendered.responding && rendered.latest.let { it == null || compareDecimal(it, gone.cursor) <= 0 } }
    selected = when {
        key == null -> null
        committed != null -> committed.key
        present || awaited != null -> key
        gone != null || streamed != null || rows.any { it.key == key } -> null
        else -> key
    }
    held = awaited.takeIf { committed == null && !present }
    rows = rendered.rows
    live = rendered.live
    liveCursor = rendered.liveCursor
    pending = rendered.pending
    indicator = rendered.indicator
    running = rendered.running
    empty = rendered.empty
}

/** The row with [key] among history, the response in progress and a held preview row. */
fun TraceState.row(key: String): TraceRow? =
    rows.find { it.key == key } ?: live.find { it.key == key } ?: held?.row?.takeIf { it.key == key }

/**
 * Builds Trace from conversation snapshots, rebuilding history rows only when
 * the durable state or the children change, so that a streamed token only
 * builds the preview's rows. Use one per conversation, from one coroutine at a
 * time, off the main thread.
 */
class TraceRenderer {
    private var state: ConversationState? = null
    private var children: List<ChildSummary>? = null
    private var projection: TraceProjection? = null
    private var running: List<BackgroundCall> = emptyList()
    private var pending: List<PendingLine> = emptyList()

    fun render(state: ConversationState, preview: Preview?, children: List<ChildSummary>): RenderedTrace {
        if (state !== this.state || children !== this.children) {
            running = backgroundCalls(state.events, state.pendingToolCalls, children)
            projection = TraceProjection(state.events, state.pendingToolCalls, children, state.activity)
            if (this.state?.pendingMessages !== state.pendingMessages) {
                pending = state.pendingMessages.filter { it.mode != QUEUE }.map { message ->
                    PendingLine("message:${message.id}", contentText(message.content).replace(WHITESPACE, " ").take(PENDING_LENGTH))
                }
            }
            this.state = state
            this.children = children
        }
        val history = checkNotNull(projection)
        val live = history.previewRows(preview)
        val activity = state.activity
        val compacting = preview?.status == Preview.COMPACTING
        val tools = state.pendingToolCalls.filter { !it.isAsync }
        val working = activity.turn == Turn.ACTIVE || tools.isNotEmpty() || preview != null || activity.interruptPending
        val visible = (history.rows.asSequence() + live.asSequence()).any { row ->
            val running = row.status == TraceStatus.Pending || row.status == TraceStatus.Stopping
            // A detached call was made synchronous, but Fleet now reports it async.
            row.streaming || row.status == TraceStatus.Generating ||
                (running && row.call?.isAsync == false && state.pendingToolCalls.none { it.isAsync && it.id == row.call.id })
        }
        val indicator = when {
            !working || activity.isStalled -> null
            visible && !activity.interruptPending && !compacting -> null
            activity.interruptPending -> TraceIndicator.Interrupting
            compacting -> TraceIndicator.Compacting
            tools.size == 1 -> TraceIndicator.Running(toolLabel(tools[0].toolkit, tools[0].tool))
            tools.isNotEmpty() -> TraceIndicator.RunningTools(tools.size)
            else -> TraceIndicator.Working
        }
        val empty = state.events.isEmpty() && state.pendingMessages.isEmpty() && !working && running.isEmpty() && !activity.isStalled
        val responding = activity.turn == Turn.ACTIVE && activity.stalled == null && !activity.interruptPending && !compacting
        return RenderedTrace(
            history.rows,
            live,
            pending,
            indicator,
            running,
            empty,
            liveCursor = preview?.inputCursor?.takeIf { live.isNotEmpty() },
            latest = state.events.lastOrNull()?.cursor,
            responding = responding,
        )
    }

    private companion object {
        const val QUEUE = "queue"
        const val PENDING_LENGTH = 400
        val WHITESPACE = Regex("\\s+")
    }
}
