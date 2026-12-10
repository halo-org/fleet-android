package org.halo.fleet.ui.conversation

import androidx.compose.runtime.Immutable
import org.halo.fleet.sync.ContentBlock
import org.halo.fleet.sync.ConversationState
import org.halo.fleet.sync.Event
import org.halo.fleet.sync.EventPayload
import org.halo.fleet.sync.MessageRecord
import org.halo.fleet.sync.OutputBlock
import org.halo.fleet.sync.Preview
import org.halo.fleet.sync.Turn
import org.halo.fleet.sync.compareDecimal
import org.halo.fleet.sync.isStalled

/**
 * What the chat shows of a conversation. Reasoning, tool calls, tool results
 * without images, models and subagents belong to Trace and are not here.
 */
@Immutable
sealed interface ChatItem {
    /** Stable across updates: `event:<cursor>`, `event:<cursor>:earlier`, `message:<id>`, `fold:<cursor>` or [PREVIEW]. */
    val key: String

    /** The user's message, with its images' blob IDs. */
    data class UserMessage(override val key: String, val text: String, val images: List<String>) : ChatItem

    /**
     * The agent's text as Markdown, with [copyText] once it is finished. In
     * a reply in progress, [replyFrom] is where among [blocks] the text
     * after the last tool the model ran begins, which a final reply keeps.
     */
    data class AgentReply(
        override val key: String,
        val blocks: List<MarkdownBlock>,
        val copyText: String?,
        val replyFrom: Int = 0,
    ) : ChatItem {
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
 * it has.
 */
@Immutable
data class QueuedMessage(val id: String, val text: String, val images: Int, val others: Int)

/** The chat for one conversation snapshot and preview. */
class RenderedChat(
    val history: List<ChatItem>,
    val preview: ChatItem.AgentReply?,
    /** Steering messages not taken in yet. Queued ones wait by the composer instead. */
    val pending: List<ChatItem>,
    val status: ChatStatus,
    /** Keys new at the end since the last render while nothing stood in for them, which rise into place. */
    val rising: Set<String>,
    val turn: TurnState = TurnState(),
    val queued: List<QueuedMessage> = emptyList(),
)

/**
 * Turns conversation snapshots into chat items, parsing each event's Markdown
 * once and reusing items whose event did not change. Use one per
 * conversation, from one coroutine at a time, off the main thread.
 */
class ChatRenderer {
    private var cache = HashMap<String, Pair<Event, ChatItem?>>()
    private var splits = HashMap<String, Pair<Event, Pair<ChatItem, ChatItem>?>>()
    private var lastEvents: List<Event>? = null
    private var lastPending: List<MessageRecord>? = null
    private var history: List<ChatItem> = emptyList()
    private var pending: List<ChatItem> = emptyList()
    private var queued: List<QueuedMessage> = emptyList()
    private var rendered: RenderedChat? = null

    fun render(state: ConversationState, preview: Preview?): RenderedChat {
        val previous = rendered
        if (state.events !== lastEvents) {
            lastEvents = state.events
            val next = HashMap<String, Pair<Event, ChatItem?>>(state.events.size)
            val nextSplits = HashMap<String, Pair<Event, Pair<ChatItem, ChatItem>?>>()
            history = foldTurns(
                state.events.map { event ->
                    val cached = cache[event.cursor]?.takeIf { it.first === event }
                    (cached ?: (event to chatItem(event))).also { next[event.cursor] = it }
                },
                from = state.loadedFrom,
                split = { event ->
                    val cached = splits[event.cursor]?.takeIf { it.first === event }
                    (cached ?: (event to splitReply(event))).also { nextSplits[event.cursor] = it }.second
                },
            )
            cache = next
            splits = nextSplits
        }
        if (state.pendingMessages !== lastPending) {
            lastPending = state.pendingMessages
            pending = state.pendingMessages.filter { it.mode != QUEUE }.map { message ->
                userMessage("message:${message.id}", message.content)
            }
            queued = state.pendingMessages.filter { it.mode == QUEUE }.map { queuedMessage(it.id, it.content) }
        }
        // The two streams arrive apart, so a preview may already be answered by an event here.
        val current = preview?.takeUnless { it.isCommittedBy(state.events) }
        val previewItem = current?.let(::previewReply)
        val status = status(state, current, previewItem != null)
        val rising = if (previous == null || previous.preview != null || previous.pending.isNotEmpty()) {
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
        return RenderedChat(history, previewItem, pending, status, rising, turn, queued).also { rendered = it }
    }

    private fun status(state: ConversationState, preview: Preview?, previewShown: Boolean): ChatStatus {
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
            previewShown && !activity.interruptPending && !compacting -> null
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
fun queuedMessage(id: String, content: List<ContentBlock>): QueuedMessage {
    val text = content.filterIsInstance<ContentBlock.Text>().joinToString(" ") { it.text }
        .replace(whitespace, " ")
        .trim()
    return QueuedMessage(
        id = id,
        text = text.take(QUEUED_TEXT_LENGTH),
        images = content.count { it is ContentBlock.Image },
        others = content.count { it !is ContentBlock.Text && it !is ContentBlock.Image },
    )
}

private val whitespace = Regex("[\\s\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF]+")
private const val QUEUED_TEXT_LENGTH = 400

/** The chat item for an event, or null for what only Trace shows. */
fun chatItem(event: Event): ChatItem? {
    val key = "event:${event.cursor}"
    return when (val payload = event.payload) {
        is EventPayload.Input -> userMessage(key, payload.content)
        is EventPayload.ModelResponse -> {
            val texts = payload.output.filterIsInstance<OutputBlock.Text>().map { it.text }
            agentReply(key, texts, copyText = texts.joinToString("\n\n"))
        }
        is EventPayload.ToolResult -> imageIds(payload.output.content).takeIf { it.isNotEmpty() }?.let { ChatItem.ToolImages(key, it) }
        // The interim output is for the model. Trace shows it with its call.
        is EventPayload.ToolCallDetached -> null
        is EventPayload.Compaction -> ChatItem.Marker(key, MarkerKind.Compacted)
        is EventPayload.TurnEnd -> if (payload.reason == INTERRUPTED) ChatItem.Marker(key, MarkerKind.Interrupted) else null
        else -> null
    }
}

/**
 * The chat items of [entries], events with their items, oldest first. A
 * completed turn folds the agent's messages before its final reply, as
 * Fleet Web's `chatItems` does, with the text of the final response that
 * [split] finds before its reply. The user's messages and compaction
 * markers stay outside folds and split them. Events before [from], where
 * the history loaded in pages starts, belong to no known turn.
 */
fun foldTurns(
    entries: List<Pair<Event, ChatItem?>>,
    from: String = "0",
    split: (Event) -> Pair<ChatItem, ChatItem>? = ::splitReply,
): List<ChatItem> {
    val items = ArrayList<ChatItem>(entries.size)
    var start = entries.indexOfFirst { compareDecimal(it.first.cursor, from) >= 0 }.takeIf { it >= 0 } ?: entries.size
    entries.subList(0, start).mapNotNullTo(items) { it.second }
    entries.forEachIndexed { index, (event, _) ->
        if (index >= start && event.payload is EventPayload.TurnEnd) {
            foldTurn(entries.subList(start, index + 1), items, split)
            start = index + 1
        }
    }
    entries.subList(start, entries.size).mapNotNullTo(items) { it.second }
    return items
}

private fun foldTurn(turn: List<Pair<Event, ChatItem?>>, items: MutableList<ChatItem>, split: (Event) -> Pair<ChatItem, ChatItem>?) {
    val final = turn.indexOfLast { it.first.payload is EventPayload.ModelResponse }
    val end = turn.last().first.payload as EventPayload.TurnEnd
    if (end.reason != COMPLETED || final < 0 || turn[final].second == null) {
        turn.mapNotNullTo(items) { it.second }
        return
    }
    val (earlier, reply) = split(turn[final].first) ?: (null to turn[final].second)
    var run = ArrayList<ChatItem>()
    turn.forEachIndexed { index, (event, item) ->
        val stays = event.payload is EventPayload.Input || event.payload is EventPayload.Compaction
        if (index < final && !stays) {
            item?.let(run::add)
            return@forEachIndexed
        }
        if (index == final) earlier?.let(run::add)
        if (index <= final && run.isNotEmpty()) {
            items += ChatItem.Fold("fold:${event.cursor}", run)
            run = ArrayList()
        }
        (if (index == final) reply else item)?.let(items::add)
    }
}

/**
 * Where a reply begins among a response's blocks, whose text [text] gives
 * and is null for blocks that are not text: at its last run of text, after
 * the last tool the model ran itself.
 */
private fun <T> replyStart(blocks: List<T>, text: (T) -> String?): Int {
    var start = blocks.indexOfLast { text(it)?.isNotBlank() == true }
    while (start > 0 && text(blocks[start - 1]) != null) start--
    return start.coerceAtLeast(0)
}

/**
 * The final response [event] as the text it shows before its reply,
 * keyed `event:<cursor>:earlier`, and its reply, or null when nothing it
 * shows comes before the reply.
 */
fun splitReply(event: Event): Pair<ChatItem, ChatItem>? {
    val output = (event.payload as? EventPayload.ModelResponse)?.output ?: return null
    val texts = output.map { (it as? OutputBlock.Text)?.text }
    val start = replyStart(texts) { it }
    val earlier = texts.subList(0, start).filterNotNull()
    val reply = texts.subList(start, texts.size).filterNotNull()
    val key = "event:${event.cursor}"
    val earlierItem = agentReply("$key:earlier", earlier, copyText = earlier.joinToString("\n\n")) ?: return null
    val replyItem = agentReply(key, reply, copyText = reply.joinToString("\n\n")) ?: return null
    return earlierItem to replyItem
}

/** A streaming preview's text blocks in order, as a reply in progress, or null while it has no text. */
fun previewReply(preview: Preview): ChatItem.AgentReply? {
    if (preview.status != Preview.STREAMING) return null
    val texts = preview.output.sortedBy { it.index }.map { block -> block.text.takeIf { block.type == TEXT } }
    val start = replyStart(texts) { it }
    val earlier = texts.subList(0, start).filterNotNull().filter(String::isNotEmpty).flatMap(::parseMarkdown)
    val reply = texts.subList(start, texts.size).filterNotNull().filter(String::isNotEmpty).flatMap(::parseMarkdown)
    val blocks = earlier + reply
    val from = if (reply.isEmpty()) 0 else earlier.size
    return if (blocks.isEmpty()) null else ChatItem.AgentReply(ChatItem.PREVIEW, blocks, copyText = null, replyFrom = from)
}

private fun agentReply(key: String, texts: List<String>, copyText: String?): ChatItem.AgentReply? {
    val blocks = texts.filter(String::isNotEmpty).flatMap(::parseMarkdown)
    return if (blocks.isEmpty()) null else ChatItem.AgentReply(key, blocks, copyText)
}

private fun userMessage(key: String, content: List<ContentBlock>): ChatItem.UserMessage {
    // Blocks the chat cannot show are named, as in “[document]”.
    val text = content.filter { it !is ContentBlock.Image }.joinToString("\n\n") { block ->
        if (block is ContentBlock.Text) block.text else "[${block.type}]"
    }
    return ChatItem.UserMessage(key, text, imageIds(content))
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
