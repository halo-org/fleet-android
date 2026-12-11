package org.halo.fleet.ui.conversation

import androidx.compose.runtime.Immutable
import org.halo.fleet.sync.ContentBlock
import org.halo.fleet.sync.ConversationState
import org.halo.fleet.sync.Event
import org.halo.fleet.sync.EventPayload
import org.halo.fleet.sync.MessageOrigin
import org.halo.fleet.sync.MessageRecord
import org.halo.fleet.sync.OutputBlock
import org.halo.fleet.sync.Preview
import org.halo.fleet.sync.Turn
import org.halo.fleet.sync.call
import org.halo.fleet.sync.compareDecimal
import org.halo.fleet.sync.isStalled

/**
 * What the chat shows of a conversation. Reasoning, tool calls, tool results
 * without images, models and subagents belong to Trace and are not here.
 */
@Immutable
sealed interface ChatItem {
    /**
     * Stable across updates: `event:<cursor>`, `event:<cursor>:<run>` for a
     * response's later runs of text, `message:<id>`, `fold:<cursor>`, or
     * [PREVIEW] and `preview:<run>` for the response in progress.
     */
    val key: String

    /** The user's message, with its images' blob IDs. */
    data class UserMessage(override val key: String, val text: String, val images: List<String>) : ChatItem

    /**
     * A message one of the agent's tool calls sent, such as a monitor
     * reporting a failed build: a quiet note rather than the user's own.
     */
    data class TaskMessage(override val key: String, val text: String, val images: List<String>) : ChatItem

    /**
     * A run of the agent's text as Markdown, with [copyText] once it is
     * finished. A response shows each run of text between tools the model
     * ran itself as a reply of its own.
     */
    data class AgentReply(override val key: String, val blocks: List<MarkdownBlock>, val copyText: String?) : ChatItem {
        val streaming: Boolean get() = copyText == null
    }

    /** Images a tool returned. */
    data class ToolImages(override val key: String, val images: List<String>) : ChatItem

    data class Marker(override val key: String, val kind: MarkerKind) : ChatItem

    /**
     * The agent's messages before a completed turn's final reply, folded
     * under one line. Keyed `fold:<cursor>` by the event after it.
     */
    data class Fold(override val key: String, val items: List<ChatItem>) : ChatItem

    companion object {
        const val PREVIEW = "preview"
    }
}

enum class MarkerKind { Compacted, Interrupted }

/** The line under the conversation that says the agent is busy. */
enum class Indicator { Working, Compacting, Interrupting }

/** What the chat says about the agent besides its messages. */
@Immutable
data class ChatStatus(
    val indicator: Indicator? = null,
    /** Async tool calls run on after the turn. */
    val background: Boolean = false,
    /** Nothing to show at all: “No messages yet”. */
    val empty: Boolean = false,
)

/** What the composer needs to know about the agent's turn. */
@Immutable
data class TurnState(
    /** An active turn or a pending synchronous tool call can be interrupted. Async calls outlive the turn. */
    val interruptible: Boolean = false,
    val interruptPending: Boolean = false,
)

/**
 * A message queued for the next turn, as one line by the composer: up to
 * 400 characters of its text, and how many images and other attachments
 * it has. [call] is the tool call that sent it, or null for the user's own.
 */
@Immutable
data class QueuedMessage(val id: String, val text: String, val images: Int, val others: Int, val call: String? = null) {
    /** Sent by one of the agent's own tool calls, a background task. */
    val fromTask: Boolean get() = call != null
}

/** The chat for one conversation snapshot and preview. */
class RenderedChat(
    val history: List<ChatItem>,
    /** The response in progress, a reply for each run of its text. */
    val preview: List<ChatItem.AgentReply>,
    /** Steering messages not taken in yet. Queued ones wait by the composer instead. */
    val pending: List<ChatItem>,
    val status: ChatStatus,
    /** Keys new at the end since the last render while nothing stood in for them, which rise into place. */
    val rising: Set<String>,
    val turn: TurnState = TurnState(),
    val queued: List<QueuedMessage> = emptyList(),
    /** The cursor the response in progress follows, which the response that answers it comes after. */
    val previewAfter: String? = null,
)

/**
 * Turns conversation snapshots into chat items, parsing each event's Markdown
 * once and reusing items whose event did not change. Use one per
 * conversation, from one coroutine at a time, off the main thread.
 */
class ChatRenderer {
    private var cache = HashMap<String, Pair<Event, List<ChatItem>>>()
    private var lastEvents: List<Event>? = null
    private var lastPending: List<MessageRecord>? = null
    private var history: List<ChatItem> = emptyList()
    private var pending: List<ChatItem> = emptyList()
    private var queued: List<QueuedMessage> = emptyList()
    private var rendered: RenderedChat? = null

    /**
     * The chat for [state] and the [preview] in progress. A preview that
     * [ended] before what it streamed arrived shows in its place meanwhile,
     * without counting as work.
     */
    fun render(state: ConversationState, preview: Preview?, ended: Preview? = null): RenderedChat {
        val previous = rendered
        if (state.events !== lastEvents) {
            lastEvents = state.events
            val next = HashMap<String, Pair<Event, List<ChatItem>>>(state.events.size)
            history = foldTurns(
                state.events.map { event ->
                    val cached = cache[event.cursor]?.takeIf { it.first === event }
                    (cached ?: (event to chatItems(event))).also { next[event.cursor] = it }
                },
                from = state.loadedFrom,
            )
            cache = next
        }
        if (state.pendingMessages !== lastPending) {
            lastPending = state.pendingMessages
            pending = state.pendingMessages.filter { it.mode != QUEUE }.map { message ->
                inputMessage("message:${message.id}", message.content, message.origin)
            }
            queued = state.pendingMessages.filter { it.mode == QUEUE }.map { queuedMessage(it.id, it.content, it.origin.call) }
        }
        // The two streams arrive apart, so a preview may already be answered by an event here.
        val current = preview?.takeUnless { it.isCommittedBy(state.events) }
        val shown = current ?: ended?.takeUnless { it.isCommittedBy(state.events) }
        val previewItems = shown?.let(::previewReplies).orEmpty()
        val status = status(state, current, previewItems.lastOrNull()?.streaming == true)
        val rising = if (previous == null || previous.preview.isNotEmpty() || previous.pending.isNotEmpty()) {
            emptySet()
        } else {
            val known = HashSet<String>()
            for (item in previous.history) {
                known += item.key
                if (item is ChatItem.Fold) item.items.mapTo(known) { it.key }
            }
            val lastKnown = history.indexOfLast { item -> item.key in known || item is ChatItem.Fold && item.items.any { it.key in known } }
            history.drop(lastKnown + 1).mapTo(HashSet()) { it.key } +
                pending.filter { item -> previous.pending.none { it.key == item.key } }.map { it.key }
        }
        val turn = TurnState(
            interruptible = state.metadata != null &&
                (state.activity.turn == Turn.ACTIVE || state.pendingToolCalls.any { !it.isAsync }),
            interruptPending = state.activity.interruptPending,
        )
        return RenderedChat(history, previewItems, pending, status, rising, turn, queued, shown?.inputCursor).also { rendered = it }
    }

    /** The working indicator shows unless text streams at the end of the response, as [streaming] says. */
    private fun status(state: ConversationState, preview: Preview?, streaming: Boolean): ChatStatus {
        val activity = state.activity
        val compacting = preview?.status == Preview.COMPACTING
        // Async calls can outlive the turn, so they do not count as work.
        val working = activity.turn == Turn.ACTIVE ||
            state.pendingToolCalls.any { !it.isAsync } ||
            preview != null ||
            activity.interruptPending
        val stalled = activity.isStalled
        val indicator = when {
            !working || stalled -> null
            streaming && !activity.interruptPending && !compacting -> null
            activity.interruptPending -> Indicator.Interrupting
            compacting -> Indicator.Compacting
            else -> Indicator.Working
        }
        val finished = state.events.mapNotNullTo(HashSet()) { (it.payload as? EventPayload.ToolResult)?.callId }
        val background = state.pendingToolCalls.any { it.isAsync && it.id !in finished }
        return ChatStatus(
            indicator = indicator,
            background = background && !working,
            empty = state.events.isEmpty() && state.pendingMessages.isEmpty() && !working && !background && !stalled,
        )
    }

    private companion object {
        const val QUEUE = "queue"
    }
}

/** A queued message as its one line by the composer, as Fleet Web's `queuedSummary` writes it. */
fun queuedMessage(id: String, content: List<ContentBlock>, call: String? = null): QueuedMessage {
    val text = content.filterIsInstance<ContentBlock.Text>().joinToString(" ") { it.text }
        .replace(whitespace, " ")
        .trim()
    return QueuedMessage(
        id = id,
        text = text.take(QUEUED_TEXT_LENGTH),
        images = content.count { it is ContentBlock.Image },
        others = content.count { it !is ContentBlock.Text && it !is ContentBlock.Image },
        call = call,
    )
}

private val whitespace = Regex("[\\s\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF]+")
private const val QUEUED_TEXT_LENGTH = 400

/**
 * The chat items for an event, none for what only Trace shows. A response
 * has a reply for each run of its text: text blocks one after another,
 * apart from tools the model ran itself and other blocks between them.
 */
fun chatItems(event: Event): List<ChatItem> {
    val key = "event:${event.cursor}"
    val item = when (val payload = event.payload) {
        is EventPayload.Input -> inputMessage(key, payload.content, payload.origin)
        is EventPayload.ModelResponse -> {
            return textRuns(payload.output) { (it as? OutputBlock.Text)?.text }.mapIndexedNotNull { run, texts ->
                agentReply(if (run == 0) key else "$key:$run", texts, copyText = texts.joinToString("\n\n"))
            }
        }
        is EventPayload.ToolResult -> imageIds(payload.output.content).takeIf { it.isNotEmpty() }?.let { ChatItem.ToolImages(key, it) }
        // The interim output is for the model. Trace shows it with its call.
        is EventPayload.ToolCallDetached -> null
        is EventPayload.Compaction -> ChatItem.Marker(key, MarkerKind.Compacted)
        is EventPayload.TurnEnd -> if (payload.reason == INTERRUPTED) ChatItem.Marker(key, MarkerKind.Interrupted) else null
        else -> null
    }
    return listOfNotNull(item)
}

/** The runs of text among [blocks], whose text [text] gives and is null for blocks that are not text. */
private fun <T> textRuns(blocks: List<T>, text: (T) -> String?): List<List<String>> {
    val runs = ArrayList<MutableList<String>>()
    var inRun = false
    for (block in blocks) {
        val value = text(block)
        if (value != null && !inRun) runs += ArrayList<String>()
        if (value != null) runs.last() += value
        inRun = value != null
    }
    return runs
}

/**
 * The chat items of [entries], events with their items, oldest first. A
 * completed turn folds the agent's messages before its final reply, the
 * last run of text of its last response, and an interrupted turn those
 * before its marker once another turn has begun, as Fleet Web's
 * `chatItems` does. Messages the agent received, the user's or a
 * background task's, and compaction markers stay outside folds and split
 * them. Events before [from], where the history loaded in pages starts,
 * belong to no known turn.
 */
fun foldTurns(entries: List<Pair<Event, List<ChatItem>>>, from: String = "0"): List<ChatItem> {
    val items = ArrayList<ChatItem>(entries.size)
    var start = entries.indexOfFirst { compareDecimal(it.first.cursor, from) >= 0 }.takeIf { it >= 0 } ?: entries.size
    entries.subList(0, start).flatMapTo(items) { it.second }
    val last = entries.indexOfLast { (event, _) -> event.payload.begins }
    entries.forEachIndexed { index, (event, _) ->
        if (index >= start && event.payload is EventPayload.TurnEnd) {
            foldTurn(entries.subList(start, index + 1), items, superseded = last > index)
            start = index + 1
        }
    }
    entries.subList(start, entries.size).flatMapTo(items) { it.second }
    return items
}

/** Whether this begins a turn, unlike the result of a call that outlived the turn before. */
private val EventPayload?.begins: Boolean
    get() = this is EventPayload.Input || this is EventPayload.ModelResponse || this is EventPayload.Compaction

private fun foldTurn(turn: List<Pair<Event, List<ChatItem>>>, items: MutableList<ChatItem>, superseded: Boolean) {
    val response = turn.indexOfLast { it.first.payload is EventPayload.ModelResponse }
    val end = turn.last().first.payload as EventPayload.TurnEnd
    // The fold ends at the final reply, or at an interrupted turn's marker once another turn has begun, which stay.
    val final = when {
        end.reason == INTERRUPTED && superseded -> turn.lastIndex
        end.reason == COMPLETED && response >= 0 && turn[response].second.isNotEmpty() -> response
        else -> {
            turn.flatMapTo(items) { it.second }
            return
        }
    }
    var run = ArrayList<ChatItem>()
    turn.forEachIndexed { index, (event, eventItems) ->
        val stays = event.payload is EventPayload.Input || event.payload is EventPayload.Compaction
        if (index < final && !stays) {
            run += eventItems
            return@forEachIndexed
        }
        if (index == final) run += eventItems.dropLast(1)
        if (index <= final && run.isNotEmpty()) {
            items += ChatItem.Fold("fold:${event.cursor}", run)
            run = ArrayList()
        }
        items += if (index == final) eventItems.takeLast(1) else eventItems
    }
}

/**
 * The keys in [preview] of the replies in progress that followed [after],
 * by the keys of the replies in [history] that took their place: those of
 * the newest response, when it came after them, run by run.
 */
internal fun streamedKeys(history: List<ChatItem>, preview: List<String>, after: String?): Map<String, String> {
    if (preview.isEmpty() || after == null) return emptyMap()
    val replies = history.flatMap { if (it is ChatItem.Fold) it.items else listOf(it) }.filterIsInstance<ChatItem.AgentReply>()
    val newest = replies.lastOrNull()?.key?.let(::eventCursor)?.takeIf { compareDecimal(it, after) > 0 } ?: return emptyMap()
    val keys = replies.mapTo(HashSet()) { it.key }
    return preview.mapNotNull { key ->
        val run = key.removePrefix(ChatItem.PREVIEW)
        "$EVENT$newest$run".takeIf { it in keys }?.let { it to key }
    }.toMap()
}

/** The cursor in `event:<cursor>` or `event:<cursor>:<run>`. */
internal fun eventCursor(key: String): String? = key.takeIf { it.startsWith(EVENT) }?.removePrefix(EVENT)?.substringBefore(':')

/**
 * The response in progress, as a reply for each run of its text that has
 * some. A run that another block follows has ended, and can be copied
 * while the rest streams. The text still streaming reads as it will once
 * complete, as [streamingMarkdown] makes it.
 */
fun previewReplies(preview: Preview): List<ChatItem.AgentReply> {
    if (preview.status != Preview.STREAMING) return emptyList()
    val blocks = preview.output.sortedBy { it.index }
    val runs = textRuns(blocks) { block -> block.text.takeIf { block.type == TEXT } }
    val ended = blocks.lastOrNull()?.type != TEXT
    return runs.mapIndexedNotNull { run, texts ->
        val key = if (run == 0) ChatItem.PREVIEW else "${ChatItem.PREVIEW}:$run"
        if (run < runs.lastIndex || ended) {
            agentReply(key, texts, texts.joinToString("\n\n"))
        } else {
            agentReply(key, texts.dropLast(1) + streamingMarkdown(texts.last()), copyText = null)
        }
    }
}

private fun agentReply(key: String, texts: List<String>, copyText: String?): ChatItem.AgentReply? {
    val blocks = texts.filter(String::isNotEmpty).flatMap(::parseMarkdown)
    return if (blocks.isEmpty()) null else ChatItem.AgentReply(key, blocks, copyText)
}

/** A message the agent received: the user's own, or one from a background task. */
private fun inputMessage(key: String, content: List<ContentBlock>, origin: MessageOrigin?): ChatItem {
    // Blocks the chat cannot show are named, as in “[document]”.
    val text = content.filter { it !is ContentBlock.Image }.joinToString("\n\n") { block ->
        if (block is ContentBlock.Text) block.text else "[${block.type}]"
    }
    return if (origin.call != null) ChatItem.TaskMessage(key, text, imageIds(content)) else ChatItem.UserMessage(key, text, imageIds(content))
}

/** Blob IDs of the images in [content]. Anything but 1 to 39 digits is skipped, as Fleet Web does. */
fun imageIds(content: List<ContentBlock>): List<String> =
    content.filterIsInstance<ContentBlock.Image>().map { it.blobId }.filter { it.length in 1..39 && it.all(Char::isAsciiDigit) }

private fun Char.isAsciiDigit(): Boolean = this in '0'..'9'

/** Whether a loaded event after the preview's input ends it, as [org.halo.fleet.sync.Conversation] decides. */
private fun Preview.isCommittedBy(events: List<Event>): Boolean {
    for (event in events.asReversed()) {
        if (compareDecimal(event.cursor, inputCursor) <= 0) return false
        if (status == Preview.COMPACTING || event.payload?.type in committingTypes) return true
    }
    return false
}

private val committingTypes = setOf(EventPayload.MODEL_RESPONSE, EventPayload.COMPACTION, EventPayload.TURN_END)
private const val INTERRUPTED = "interrupted"
private const val COMPLETED = "completed"
private const val TEXT = "text"
private const val EVENT = "event:"
