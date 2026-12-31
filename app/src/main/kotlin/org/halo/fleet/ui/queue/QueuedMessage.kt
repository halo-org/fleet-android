package org.halo.fleet.ui.queue

import androidx.compose.runtime.Immutable
import org.halo.fleet.api.AttachmentLimits
import org.halo.fleet.sync.ContentBlock
import org.halo.fleet.sync.MessageOrigin
import org.halo.fleet.sync.MessageRecord
import org.halo.fleet.sync.fromTask

/**
 * A message queued for the next turn. By the composer it is one line: up
 * to 400 characters of its [text], and how many [images] and [others] it
 * has, as Fleet Web's queue summary writes them. The line is made when
 * first shown.
 */
@Immutable
data class QueuedMessage(
    val id: String,
    val content: List<ContentBlock>,
    val origin: MessageOrigin? = null,
    /** Removing it has started, and Fleet has not answered yet. */
    val removing: Boolean = false,
) {
    val text: String by lazy(LazyThreadSafetyMode.NONE) { oneLine(content) }
    val images: Int = content.count { it is ContentBlock.Image || it is ContentBlock.Attachment && it.mediaType in AttachmentLimits.images }
    val others: Int = content.count { it !is ContentBlock.Text } - images

    /** Sent by one of the agent's own tool calls, a background task. */
    val fromTask: Boolean get() = origin.fromTask

    // Before origins were added, messages without an origin were from clients.
    val canStash get() = !removing && (origin == null || origin.type == MessageOrigin.CLIENT)

    /** This message with its content as an edit leaves it. */
    fun edited(content: List<ContentBlock>): QueuedMessage = copy(content = content)
}

/**
 * The queued messages among [pending], in Fleet's order, reusing those of
 * [previous] whose content is unchanged, so that their lines are not made
 * again.
 */
fun queuedMessages(pending: List<MessageRecord>, previous: List<QueuedMessage> = emptyList()): List<QueuedMessage> {
    val known = previous.associateBy { it.id }
    return pending.filter { it.mode == QUEUE }.map { record ->
        known[record.id]?.takeIf { it.content === record.content && it.origin == record.origin && !it.removing }
            ?: QueuedMessage(record.id, record.content, record.origin)
    }
}

/** Trace shows the full queue. Chat shows only the user's messages. */
@Immutable
class QueueView(val all: List<QueuedMessage>, val trace: Boolean) {
    val visible = if (trace) all else all.filterNot { it.fromTask }

    /** Moving down stops just after the last row passed, before any hidden messages that follow it. */
    fun moveTarget(id: String, before: String?): String? {
        if (visible.size == all.size) return before
        val from = visible.indexOfFirst { it.id == id }
        val end = if (before == null) visible.size else visible.indexOfFirst { it.id == before }
        if (from < 0 || end <= from + 1) return before
        val passed = visible[end - 1]
        return all.getOrNull(all.indexOf(passed) + 1)?.id
    }
}

/**
 * The text blocks of [content] on one line: joined by spaces, each run of
 * whitespace one space, trimmed and cut to [QUEUED_TEXT_LENGTH]. Only as
 * much text is read as the line can show, so a long message costs no more.
 */
private fun oneLine(content: List<ContentBlock>): String {
    val line = StringBuilder()
    var space = false
    for (block in content) {
        if (block !is ContentBlock.Text) continue
        if (line.isNotEmpty()) space = true
        for (char in block.text) {
            if (line.length >= READ_LENGTH) return line.toString().trim().take(QUEUED_TEXT_LENGTH)
            if (char.isSpace()) {
                space = true
            } else {
                if (space && line.isNotEmpty()) line.append(' ')
                space = false
                line.append(char)
            }
        }
    }
    return line.toString().trim().take(QUEUED_TEXT_LENGTH)
}

/** The whitespace Fleet Web collapses: `\s` and the Unicode spaces. */
private fun Char.isSpace(): Boolean = this in " \t\n\u000B\u000C\r\u00A0\u1680\u2028\u2029\u202F\u205F\u3000\uFEFF" || this in '\u2000'..'\u200A'

private const val QUEUE = "queue"
private const val QUEUED_TEXT_LENGTH = 400

/** Enough of the text to fill the line once trimmed. */
private const val READ_LENGTH = QUEUED_TEXT_LENGTH * 2
