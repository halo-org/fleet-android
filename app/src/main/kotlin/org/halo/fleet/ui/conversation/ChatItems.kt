package org.halo.fleet.ui.conversation

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable
import org.halo.fleet.api.AttachmentLimits
import org.halo.fleet.api.isBlobId
import org.halo.fleet.sync.ContentBlock
import org.halo.fleet.sync.ConversationState
import org.halo.fleet.sync.Event
import org.halo.fleet.sync.EventPayload
import org.halo.fleet.sync.MessageOrigin
import org.halo.fleet.sync.MessageRecord
import org.halo.fleet.sync.OutputBlock
import org.halo.fleet.sync.Preview
import org.halo.fleet.sync.Turn
import org.halo.fleet.sync.compareDecimal
import org.halo.fleet.sync.fromTask
import org.halo.fleet.sync.isStalled

/**
 * What the chat shows of a conversation. Reasoning, tool calls, tool results
 * without attachments, models and subagents belong to Trace and are not here.
 */
@Immutable
sealed interface ChatItem {
    /**
     * Stable across updates: `event:<cursor>`, `event:<cursor>:<run>` for a
     * response's later runs of text, `message:<id>`, `fold:<cursor>`, or
     * [PREVIEW] and `preview:<run>` for the response in progress.
     */
    val key: String

    /** The user's message, with its attachments. */
    data class UserMessage(override val key: String, val text: String, val gallery: List<GalleryItem>, val audio: List<ContentBlock.Attachment> = emptyList()) : ChatItem

    /**
     * A run of the agent's text as Markdown, with [copyText] once it is
     * finished. A response shows each run of text between tools the model
     * ran itself as a reply of its own.
     */
    data class AgentReply(override val key: String, val blocks: List<MarkdownBlock>, val copyText: String?) : ChatItem {
        val streaming: Boolean get() = copyText == null
    }

    /** Attachments a tool returned. */
    data class ToolImages(override val key: String, val gallery: List<GalleryItem>, val audio: List<ContentBlock.Attachment> = emptyList()) : ChatItem

    data class Marker(override val key: String, val kind: MarkerKind) : ChatItem

    data class Refusal(override val key: String, val message: String) : ChatItem

    /**
     * The agent's messages before a completed turn's final reply, folded
     * under one line. Keyed `fold:<cursor>` by the event after it, or by
     * its first message until that event loads across a history gap.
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

/** The chat for one conversation snapshot and preview. */
class RenderedChat internal constructor(
    val history: List<ChatItem>,
    /** The response in progress, a reply for each run of its text. */
    val preview: List<ChatItem.AgentReply>,
    /** Steering messages not taken in yet. Queued ones wait by the composer instead. */
    val pending: List<ChatItem>,
    val status: ChatStatus,
    /** Keys new at the end since the last render while nothing stood in for them, which rise into place. */
    val rising: Set<String>,
    val turn: TurnState = TurnState(),
    /** The cursor the response in progress follows, which the response that answers it comes after. */
    val previewAfter: String? = null,
    internal val start: HistoryStart? = null,
)

/**
 * Turns conversation snapshots into chat items, parsing each event's Markdown
 * once and reusing items whose event did not change. Use one per
 * conversation, from one coroutine at a time, off the main thread.
 */
class ChatRenderer {
    private var cache = HashMap<String, Pair<Event, List<ChatItem>>>()
    private var start: HistoryStart? = null
    private var lastEvents: List<Event>? = null
    private var lastPending: List<MessageRecord>? = null
    private var history: List<ChatItem> = emptyList()
    private var pending: List<ChatItem> = emptyList()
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
            val entries = state.events.map { event ->
                val cached = cache[event.cursor]?.takeIf { it.first === event }
                (cached ?: (event to chatItems(event))).also { next[event.cursor] = it }
            }
            start = HistoryStart(entries, state.loadedFrom)
            history = foldTurns(entries, from = state.loadedFrom)
            cache = next
        }
        if (state.pendingMessages !== lastPending) {
            lastPending = state.pendingMessages
            pending = state.pendingMessages.filter { it.mode != QUEUE }.mapNotNull { message ->
                inputMessage("message:${message.id}", message.content, message.origin)
            }
        }
        // The two streams arrive apart, so a preview may already be answered by an event here.
        val current = preview?.takeUnless { it.isCommittedBy(state.events) }
        val shown = current ?: ended?.takeUnless { it.isCommittedBy(state.events) }
        val previewItems = shown?.let(::previewReplies).orEmpty()
        val status = status(state, current, previewItems)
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
        return RenderedChat(history, previewItems, pending, status, rising, turn, shown?.inputCursor, start).also { rendered = it }
    }

    /** The working indicator shows unless text streams at the end of the response. */
    private fun status(state: ConversationState, preview: Preview?, replies: List<ChatItem.AgentReply>): ChatStatus {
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
            replies.lastOrNull()?.streaming == true && !activity.interruptPending && !compacting -> null
            activity.interruptPending -> Indicator.Interrupting
            compacting -> Indicator.Compacting
            else -> Indicator.Working
        }
        val finished = state.events.mapNotNullTo(HashSet()) { (it.payload as? EventPayload.ToolResult)?.callId }
        val background = state.pendingToolCalls.any { it.isAsync && it.id !in finished }
        return ChatStatus(
            indicator = indicator,
            background = background && !working,
            empty = history.isEmpty() && replies.isEmpty() && !working && !background && !stalled && state.pendingMessages.all { it.origin.fromTask },
        )
    }

    private companion object {
        const val QUEUE = "queue"
    }
}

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
        is EventPayload.ToolResult -> {
            val gallery = galleryItems(payload.output.content)
            val audio = audioFiles(payload.output.content)
            if (gallery.isEmpty() && audio.isEmpty()) null else ChatItem.ToolImages(key, gallery, audio)
        }
        // The interim output is for the model. Trace shows it with its call.
        is EventPayload.ToolCallDetached -> null
        is EventPayload.Compaction -> ChatItem.Marker(key, MarkerKind.Compacted)
        is EventPayload.TurnEnd -> when (payload.reason) {
            EventPayload.TurnEnd.INTERRUPTED -> ChatItem.Marker(key, MarkerKind.Interrupted)
            EventPayload.TurnEnd.REFUSED -> ChatItem.Refusal(key, payload.message)
            else -> null
        }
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

/** The first turn of the contiguous live range may start on a page reached by a jump.
 * Keep its parsed rows so the join never needs to render Markdown or scan the live log. */
internal class HistoryStart(entries: List<Pair<Event, List<ChatItem>>>, from: String) {
    val last = entries.lastOrNull()?.first?.cursor
    val turn: List<Pair<Event, List<ChatItem>>>
    val resume: String?
    val laterTurn: Boolean

    init {
        val first = entries.indexOfFirst { compareDecimal(it.first.cursor, from) >= 0 }.takeIf { it >= 0 } ?: entries.size
        var end = first
        while (end < entries.size) {
            val payload = entries[end++].first.payload
            if (payload is EventPayload.TurnEnd && payload.reason != EventPayload.TurnEnd.TOOL_REQUESTED) break
        }
        turn = entries.subList(first, end).toList()
        resume = entries.getOrNull(end)?.first?.cursor
        laterTurn = entries.subList(end, entries.size).any { it.first.payload.begins }
    }
}

/**
 * The chat items of [entries], events with their items, oldest first. A
 * completed turn folds the agent's messages before its final reply, the
 * last run of text of its last response. A tool-requested end carries messages
 * forward but not a candidate final reply. Interrupted and refused turns fold
 * up to their marker once another turn has begun, as Fleet Web's
 * `chatItems` does. User messages and compaction markers stay outside
 * folds and split them. Events before [from], where the history loaded
 * in pages starts, belong to no known turn. Across a [gap], keep the
 * unresolved run expandable without picking a final reply. At the live
 * end, leave it visible as usual.
 */
internal fun foldTurns(
    entries: List<Pair<Event, List<ChatItem>>>,
    from: String = "0",
    gap: Boolean = false,
    laterTurn: Boolean = false,
): List<ChatItem> {
    val items = ArrayList<ChatItem>(entries.size)
    val first = entries.indexOfFirst { compareDecimal(it.first.cursor, from) >= 0 }.takeIf { it >= 0 } ?: entries.size
    entries.subList(0, first).flatMapTo(items) { it.second }
    var start = first
    val last = entries.indexOfLast { (event, _) -> event.payload.begins }
    var response = -1
    for (index in first until entries.size) {
        val payload = entries[index].first.payload
        if (payload is EventPayload.ModelResponse) response = index - start
        if (payload !is EventPayload.TurnEnd) continue
        if (payload.reason != EventPayload.TurnEnd.TOOL_REQUESTED) {
            foldTurn(entries.subList(start, index + 1), items, response, superseded = laterTurn || last > index)
            start = index + 1
        }
        response = -1
    }
    val tail = entries.subList(start, entries.size)
    if (gap) foldBefore(tail, items, tail.size) else tail.flatMapTo(items) { it.second }
    return items
}

/** Whether this begins a turn, unlike the result of a call that outlived the turn before. */
private val EventPayload?.begins: Boolean
    get() = this is EventPayload.Input || this is EventPayload.ModelResponse || this is EventPayload.Compaction

private fun foldTurn(turn: List<Pair<Event, List<ChatItem>>>, items: MutableList<ChatItem>, response: Int, superseded: Boolean) {
    val end = turn.last().first.payload as EventPayload.TurnEnd
    val final = when {
        superseded && (end.reason == EventPayload.TurnEnd.INTERRUPTED || end.reason == EventPayload.TurnEnd.REFUSED) -> turn.lastIndex
        end.reason == EventPayload.TurnEnd.COMPLETED && response >= 0 && turn[response].second.isNotEmpty() -> response
        else -> {
            turn.flatMapTo(items) { it.second }
            return
        }
    }
    foldBefore(turn, items, final)
}

private fun foldBefore(turn: List<Pair<Event, List<ChatItem>>>, items: MutableList<ChatItem>, final: Int) {
    var run = ArrayList<ChatItem>()
    turn.forEachIndexed { index, (event, eventItems) ->
        val stays = eventItems.isNotEmpty() && (event.payload is EventPayload.Input || event.payload is EventPayload.Compaction)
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
    if (run.isNotEmpty()) items += ChatItem.Fold("fold:${run.first().key}", run)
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

/** Only Trace shows messages from the agent's own tool calls. */
private fun inputMessage(key: String, content: List<ContentBlock>, origin: MessageOrigin?): ChatItem.UserMessage? {
    if (origin.fromTask) return null
    // Blocks the chat cannot show are named, as in “[document]”.
    val text = content.filterNot { it.isMedia }.joinToString("\n\n") { block ->
        if (block is ContentBlock.Text) block.text else "[${block.type}]"
    }
    return ChatItem.UserMessage(key, text, galleryItems(content), audioFiles(content))
}

/** A photo or a playable video in the order it appeared in the message. */
@Immutable
@Serializable
data class GalleryItem(val id: String, val video: ContentBlock.Attachment? = null)

internal fun galleryItems(content: List<ContentBlock>): List<GalleryItem> =
    content.mapNotNull { block ->
        when {
            block is ContentBlock.Image -> GalleryItem(block.blobId)
            block is ContentBlock.Attachment && block.mediaType in AttachmentLimits.images -> GalleryItem(block.blobId)
            block is ContentBlock.Attachment && block.mediaType == "video/mp4" -> GalleryItem(block.blobId, block)
            else -> null
        }
    }.filter { isBlobId(it.id) }.distinctBy { it.id }

internal val ContentBlock.isMedia: Boolean
    get() = this is ContentBlock.Image || this is ContentBlock.Attachment && mediaType in AttachmentLimits.types

internal fun audioFiles(content: List<ContentBlock>): List<ContentBlock.Attachment> =
    content.filterIsInstance<ContentBlock.Attachment>()
        .filter { it.mediaType in AttachmentLimits.media && it.mediaType != "video/mp4" && isBlobId(it.blobId) }
        .distinctBy { it.blobId }

/** Whether a loaded event after the preview's input ends it, as [org.halo.fleet.sync.Conversation] decides. */
private fun Preview.isCommittedBy(events: List<Event>): Boolean {
    for (event in events.asReversed()) {
        if (compareDecimal(event.cursor, inputCursor) <= 0) return false
        if (status == Preview.COMPACTING || event.payload?.type in committingTypes) return true
    }
    return false
}

private val committingTypes = setOf(EventPayload.MODEL_RESPONSE, EventPayload.COMPACTION, EventPayload.TURN_END)
private const val TEXT = "text"
private const val EVENT = "event:"
