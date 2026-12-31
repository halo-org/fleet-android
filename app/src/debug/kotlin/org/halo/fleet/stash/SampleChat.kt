package org.halo.fleet.stash

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.halo.fleet.sync.ContentBlock
import org.halo.fleet.ui.composer.Delivery
import org.halo.fleet.ui.composer.Draft
import org.halo.fleet.ui.composer.ShortMessages
import org.halo.fleet.ui.conversation.ChatItem
import org.halo.fleet.ui.conversation.ChatState
import org.halo.fleet.ui.conversation.ChatStatus
import org.halo.fleet.ui.conversation.Indicator
import org.halo.fleet.ui.conversation.LoadState
import org.halo.fleet.ui.conversation.parseMarkdown
import org.halo.fleet.ui.conversation.audioFiles
import org.halo.fleet.ui.conversation.galleryItems
import org.halo.fleet.ui.queue.QueuedMessage
import org.halo.fleet.ui.queue.messageText

internal enum class Layout(val label: String) {
    Row("A · Counted row"), Badge("B · Composer badge"), Peek("C · Inline preview"),
    Chip("I · Stash chip"), Tray("J · Pending tray"), Tail("K · Queue end cap"),
    Library("L · Message library"), Shelf("M · Draft shelf"),
}

internal const val FIRST_QUEUE = "Check downloads on mobile data."
internal const val FIRST_STASH = "Try a map of the whole coast."
internal const val DRAFT = "What happens if I run out of space?"

/** One disposable conversation. Nothing here talks to a Fleet session. */
internal class SampleChat(
    val id: String,
    val title: String,
    history: List<ChatItem>,
    working: Boolean = false,
    draftText: String = "",
    saved: List<String> = emptyList(),
) {
    private var next = 100
    val draft = Draft(id, TextFieldState(draftText), emptyList())
    val messages = ShortMessages()
    val chat = ChatState(LoadState.Ready, history = history, status = ChatStatus(if (working) Indicator.Working else null))
    val busy get() = chat.status.indicator != null
    var queue by mutableStateOf(if (working) listOf(message(FIRST_QUEUE)) else emptyList())
    var stash by mutableStateOf(saved.map(::message))

    private fun message(text: String) = message(listOf(ContentBlock.Text(text)))

    fun message(content: List<ContentBlock>) = QueuedMessage("${next++}", content)

    fun stashDraft() {
        val text = draft.text.text.toString()
        if (text.isBlank()) return
        stash = listOf(message(text)) + stash
        draft.text.clearText()
    }

    fun stashQueued(item: QueuedMessage) {
        queue = queue - item
        stash = listOf(item) + stash
    }

    fun edit(item: QueuedMessage, text: String) {
        val replacement = item.edited(listOf(ContentBlock.Text(text)))
        if (item in stash) stash = stash.map { if (it == item) replacement else it }
        else queue = queue.map { if (it == item) replacement else it }
    }

    fun delete(item: QueuedMessage) {
        stash = stash - item
    }

    fun release(item: QueuedMessage, mode: Delivery) {
        stash = stash - item
        deliver(message(item.content), mode)
    }

    fun send(mode: Delivery?) {
        val text = draft.text.text.toString()
        if (text.isBlank()) return
        draft.text.clearText()
        deliver(message(text), mode ?: Delivery.Steer)
    }

    fun deliver(item: QueuedMessage, mode: Delivery) {
        if (mode == Delivery.Queue && busy) {
            queue = queue + item
        } else {
            chat.history += ChatItem.UserMessage(
                "event:${item.id}", messageText(item.content), galleryItems(item.content), audioFiles(item.content),
            )
            chat.status = ChatStatus(Indicator.Working)
            chat.showLatest()
        }
    }
}

private fun reply(key: Int, text: String) = ChatItem.AgentReply("event:$key", parseMarkdown(text), text)

internal fun examples(idle: Boolean, typing: Boolean) = listOf(
    SampleChat(
        "1", "Offline maps",
        listOf(
            ChatItem.UserMessage("event:1", "Can we make offline maps work on a slow connection?", emptyList()),
            reply(2, "Right now a dropped connection restarts the whole download. **Saving each tile** as it arrives would let us pick up where we left off."),
            ChatItem.UserMessage("event:3", "Let’s do that. Test it in airplane mode halfway through a download.", emptyList()),
            reply(4, if (idle) "It resumed at 62% and finished without downloading any tiles twice."
                else "The first 620 tiles are on disk. I’ll cut the connection now, then check which tiles get requested when it comes back."),
        ),
        working = !idle,
        draftText = if (typing) DRAFT else "",
        saved = listOf(FIRST_STASH, "Add a way to clear old maps without deleting saved routes."),
    ),
    SampleChat("2", "Trail conditions near Point Reyes", listOf(reply(1, "Which trail are you planning to take?"))),
    SampleChat("3", "Review the Android release notes", listOf(reply(1, "I’ve shortened the notes to three highlights.")),
        saved = listOf("Mention the new offline mode.")),
    SampleChat("4", "Compare battery usage", listOf(reply(1, "The screen used more power than location tracking."))),
    SampleChat("5", "Plan the next field test", listOf(reply(1, "Do you want to test the coastal route again?"))),
).associateBy { it.id }
