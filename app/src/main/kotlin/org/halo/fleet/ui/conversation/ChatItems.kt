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
    /** Stable across updates: `event:<cursor>`, `message:<id>` or [PREVIEW]. */
    val key: String

    /** The user's message, with its images' blob IDs. */
    data class UserMessage(override val key: String, val text: String, val images: List<String>) : ChatItem

    /** The agent's text as Markdown, with [copyText] once it is finished. */
    data class AgentReply(override val key: String, val blocks: List<MarkdownBlock>, val copyText: String?) : ChatItem {
        val streaming: Boolean get() = copyText == null
    }

    /** Images a tool returned. */
    data class ToolImages(override val key: String, val images: List<String>) : ChatItem

    data class Marker(override val key: String, val kind: MarkerKind) : ChatItem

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

/** The chat for one conversation snapshot and preview. */
class RenderedChat(
    val history: List<ChatItem>,
    val preview: ChatItem.AgentReply?,
    /** Steering messages not taken in yet. Queued ones wait by the composer instead. */
    val pending: List<ChatItem>,
    val status: ChatStatus,
    /** Keys new at the end since the last render while nothing stood in for them, which rise into place. */
    val rising: Set<String>,
)

/**
 * Turns conversation snapshots into chat items, parsing each event's Markdown
 * once and reusing items whose event did not change. Use one per
 * conversation, from one coroutine at a time, off the main thread.
 */
class ChatRenderer {
    private var cache = HashMap<String, Pair<Event, ChatItem?>>()
    private var lastEvents: List<Event>? = null
    private var lastPending: List<MessageRecord>? = null
    private var history: List<ChatItem> = emptyList()
    private var pending: List<ChatItem> = emptyList()
    private var rendered: RenderedChat? = null

    fun render(state: ConversationState, preview: Preview?): RenderedChat {
        val previous = rendered
        if (state.events !== lastEvents) {
            lastEvents = state.events
            val next = HashMap<String, Pair<Event, ChatItem?>>(state.events.size)
            history = state.events.mapNotNull { event ->
                val cached = cache[event.cursor]?.takeIf { it.first === event }
                val entry = cached ?: (event to chatItem(event))
                next[event.cursor] = entry
                entry.second
            }
            cache = next
        }
        if (state.pendingMessages !== lastPending) {
            lastPending = state.pendingMessages
            pending = state.pendingMessages.filter { it.mode != QUEUE }.map { message ->
                userMessage("message:${message.id}", message.content)
            }
        }
        // The two streams arrive apart, so a preview may already be answered by an event here.
        val current = preview?.takeUnless { it.isCommittedBy(state.events) }
        val previewItem = current?.let(::previewReply)
        val status = status(state, current, previewItem != null)
        val rising = if (previous == null || previous.preview != null || previous.pending.isNotEmpty()) {
            emptySet()
        } else {
            val known = previous.history.mapTo(HashSet()) { it.key }
            val lastKnown = history.indexOfLast { it.key in known }
            history.drop(lastKnown + 1).mapTo(HashSet()) { it.key } +
                pending.filter { item -> previous.pending.none { it.key == item.key } }.map { it.key }
        }
        return RenderedChat(history, previewItem, pending, status, rising).also { rendered = it }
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
        is EventPayload.Compaction -> ChatItem.Marker(key, MarkerKind.Compacted)
        is EventPayload.TurnEnd -> if (payload.reason == INTERRUPTED) ChatItem.Marker(key, MarkerKind.Interrupted) else null
        else -> null
    }
}

/** A streaming preview's text blocks in order, as a reply in progress, or null while it has no text. */
fun previewReply(preview: Preview): ChatItem.AgentReply? {
    if (preview.status != Preview.STREAMING) return null
    val texts = preview.output.sortedBy { it.index }.filter { it.type == TEXT }.map { it.text }
    return agentReply(ChatItem.PREVIEW, texts, copyText = null)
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
private const val TEXT = "text"
