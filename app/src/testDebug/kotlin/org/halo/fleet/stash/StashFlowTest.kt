package org.halo.fleet.stash

import androidx.compose.foundation.text.input.clearText
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.halo.fleet.sync.MessageOrigin
import org.halo.fleet.ui.composer.AttachmentStatus
import org.halo.fleet.ui.composer.Delivery
import org.halo.fleet.ui.conversation.ChatItem
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StashFlowTest {
    private fun TestScope.chat(fail: Boolean = false) =
        StashFlow(examples(idle = false, typing = true).getValue("1"), this, Scene.Mixed, fail)

    @Test fun `an incomplete attachment blocks sending and stashing, removal frees both`() = runTest {
        val flow = chat()
        val sample = flow.sample
        val history = sample.chat.history
        flow.attach(Fixture.Video, fail = true)
        val file = flow.draft.images.last()
        advanceTimeBy(800)
        assertTrue(file.status is AttachmentStatus.Uploading)
        flow.submit(null)
        advanceUntilIdle()
        assertTrue(file.status is AttachmentStatus.Failed)
        flow.submit(Delivery.Steer)
        flow.submit(Delivery.Queue)
        advanceUntilIdle()
        assertEquals(history, sample.chat.history)
        assertEquals(3, sample.stash.size)
        assertEquals(1, sample.queue.size)
        flow.uploads.remove(sample.id, file)
        assertTrue(flow.ready)
        flow.submit(Delivery.Steer)
        advanceUntilIdle()
        val sent = sample.chat.history.last() as ChatItem.UserMessage
        assertEquals(DRAFT, sent.text)
        assertEquals(Fixture.Sunset.id, sent.gallery.single().id)
        assertFalse(flow.hasDraft)
    }

    @Test fun `failed draft and release keep their sources and ignore double taps`() = runTest {
        val flow = chat(fail = true)
        flow.draft.text.clearText()
        flow.submit(null)
        flow.submit(Delivery.Queue)
        assertTrue(flow.hasDraft)
        advanceUntilIdle()
        assertEquals(Write.Stash, flow.failed)
        assertTrue(flow.ready)
        flow.submit(null)
        advanceUntilIdle()
        assertFalse(flow.hasDraft)
        val image = flow.sample.stash.first()
        assertEquals(listOf(Fixture.Sunset.block), image.content)
        flow.release(image, Delivery.Queue)
        advanceUntilIdle()
        assertTrue(image in flow.sample.stash)
        flow.release(image, Delivery.Queue)
        flow.release(image, Delivery.Steer)
        advanceUntilIdle()
        assertFalse(image in flow.sample.stash)
        assertEquals(2, flow.sample.queue.size)
        assertEquals(image.content, flow.sample.queue.last().content)
        assertNotEquals(image.id, flow.sample.queue.last().id)
    }

    @Test fun `cancel and failed save leave the original, even after removing a file`() = runTest {
        val flow = chat(fail = true)
        val item = flow.sample.stash.first()
        val draft = flow.draft.images.single()
        flow.open(Panel.Stash, item.id)
        flow.startEdit(item)
        val editor = checkNotNull(flow.edit)
        editor.remove(editor.draft.images.single())
        flow.submit(Delivery.Steer)
        flow.save()
        flow.endEdit()
        assertSame(editor, flow.edit)
        advanceUntilIdle()
        assertEquals(Write.Save, flow.failed)
        flow.attach(Fixture.Video, fail = false)
        advanceTimeBy(500)
        flow.save()
        assertFalse(flow.locked)
        flow.endEdit()
        advanceUntilIdle()
        assertEquals(Panel.Stash, flow.panel)
        assertSame(item, flow.sample.stash.first())
        assertSame(draft, flow.draft.images.single())
        assertEquals(DRAFT, flow.draft.text.text.toString())
    }

    @Test fun `only a client message can move to stash and its audio can steer without disturbing an upload`() = runTest {
        val flow = chat()
        val sample = flow.sample
        val client = sample.queue.single()
        val task = client.copy(id = "9", origin = MessageOrigin(MessageOrigin.TOOL_CALL, "call"))
        sample.queue += task
        flow.stashQueued(task)
        flow.stashQueued(client)
        advanceUntilIdle()
        assertEquals(listOf(task), sample.queue)
        assertEquals(client.content, sample.stash.first().content)
        val audio = sample.stash.first { it.content == listOf(Fixture.Audio.block) }
        flow.attach(Fixture.Map, fail = false)
        advanceTimeBy(300)
        flow.release(audio, Delivery.Steer)
        advanceTimeBy(800)
        assertEquals(Fixture.Audio.block, (sample.chat.history.last() as ChatItem.UserMessage).audio.single())
        assertFalse(flow.ready)
        advanceUntilIdle()
        assertTrue(flow.ready)
        assertEquals(2, flow.draft.images.size)
    }

    @Test fun `edit queued message with media, move then delete without sending`() = runTest {
        val flow = chat()
        val sample = flow.sample
        val history = sample.chat.history
        val queued = sample.queue.single()
        flow.open(Panel.Queue, queued.id)
        flow.startEdit(queued)
        flow.edit!!.draft.text.clearText()
        flow.attach(Fixture.Audio, fail = false)
        advanceUntilIdle()
        flow.save()
        advanceUntilIdle()
        assertEquals(Panel.Queue, flow.panel)
        assertEquals(2, sample.queue.single().content.size)
        flow.stashQueued(sample.queue.single())
        advanceUntilIdle()
        val first = sample.stash.first()
        assertEquals(1, first.images)
        assertEquals(1, first.others)
        flow.open(Panel.Stash, first.id)
        flow.remove(first)
        advanceUntilIdle()
        assertFalse(first in sample.stash)
        assertTrue(sample.queue.isEmpty())
        assertEquals(history, sample.chat.history)
    }

    @Test fun `stash preserves indentation and trailing newlines for the next edit`() = runTest {
        val flow = chat()
        val text = "    check(downloaded)\n"
        flow.draft.text.edit { replace(0, length, text) }
        flow.submit(null)
        advanceUntilIdle()
        flow.open(Panel.Stash)
        flow.startEdit(flow.sample.stash.first())
        assertEquals(text, flow.edit!!.draft.text.text.toString())
    }

    @Test fun `a rejected file leaves a visible reason after closing the picker`() = runTest {
        val flow = chat()
        flow.uploads.restore(flow.sample.id, List(20) { Fixture.Map.ref })
        flow.open(Panel.Picker)
        flow.attach(Fixture.Sunset, fail = false)
        assertNull(flow.panel)
        assertEquals("You can attach up to 20 files.", flow.sample.messages.current?.text)
    }

    @Test fun `a failed removal leaves the queue open for retry and the last removal closes it`() = runTest {
        val flow = chat(fail = true)
        val item = flow.queue.single()
        val photo = flow.draft.images.single()
        flow.open(Panel.Queue, item.id)
        flow.remove(item)
        advanceUntilIdle()
        assertEquals(Write.Remove, flow.failed)
        assertEquals(item, flow.queue.single())
        assertEquals(item.id, flow.expanded)
        flow.remove(item)
        advanceUntilIdle()
        assertNull(flow.panel)
        assertTrue(flow.queue.isEmpty())
        assertSame(photo, flow.draft.images.single())
        assertEquals(DRAFT, flow.draft.text.text.toString())
    }
}
