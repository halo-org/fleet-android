package org.halo.fleet.stash

import org.halo.fleet.ui.composer.Delivery
import org.halo.fleet.ui.conversation.ChatItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SampleChatTest {
    @Test fun idleStashStaysPrivateUntilReleased() {
        val agents = examples(idle = true, typing = true)
        val chat = agents.getValue("1")
        val history = chat.chat.history
        chat.stashDraft()
        assertFalse(chat.busy)
        assertTrue(chat.queue.isEmpty())
        assertTrue(agents.getValue("2").stash.isEmpty())
        assertEquals(history, chat.chat.history)
        chat.edit(chat.stash.first(), "Test low storage.")
        chat.release(chat.stash.first(), Delivery.Steer)
        assertEquals("Test low storage.", (chat.chat.history.last() as ChatItem.UserMessage).text)
        assertEquals(2, chat.stash.size)
        assertEquals(1, chat.chat.latestRequests)
    }

    @Test fun queuedMessageCanBeSetAsideAndDeletedWithoutSending() {
        val chat = examples(idle = false, typing = true).getValue("1")
        val history = chat.chat.history
        val saved = chat.stash
        chat.stashQueued(chat.queue.single())
        assertTrue(chat.queue.isEmpty())
        chat.delete(chat.stash.first())
        assertEquals(saved, chat.stash)
        assertEquals(history, chat.chat.history)
        assertEquals(DRAFT, chat.draft.text.text.toString())
    }
}
