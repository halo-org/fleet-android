package org.halo.fleet.ui.queue

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.halo.fleet.api.AttachmentFile
import org.halo.fleet.sync.ContentBlock
import org.halo.fleet.ui.composer.Attachments
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** Images being edited never belong to the agent's draft. */
@OptIn(ExperimentalCoroutinesApi::class)
class QueueEditTest {
    private val file = AttachmentFile("new.png", "image/png", 123) { error("Not read here") }

    @Test
    fun `adding audio preserves an unnamed video without inventing a filename`() = runTest {
        val original = ContentBlock.Attachment("4", "video/mp4")
        val message = QueuedMessage("2", listOf(original))
        val edit = QueueEdit("7", message, Attachments(backgroundScope, { _, _ -> "42" }, {}, {}, {}))
        assertNull(edit.content(message))
        edit.attach { listOf(AttachmentFile("call.wav", "audio/wav", 10) { error("Not read here") }) }
        runCurrent()
        assertEquals(listOf(original, ContentBlock.Attachment("42", "audio/wav", "call.wav")), edit.content(message))
    }

    @Test
    fun `a replacement waits for the upload and keeps every other attachment`() = runTest {
        val picked = CompletableDeferred<List<AttachmentFile>>()
        val result = CompletableDeferred<String>()
        val uploads = Attachments(backgroundScope, { _, _ -> result.await() }, {}, {}, {})
        val message = queued("2", "", images = 2, others = 1)
        val edit = QueueEdit("7", message, uploads)
        assertNull(edit.content(message))
        edit.remove(edit.draft.images.first())
        launch { edit.attach { picked.await() } }
        runCurrent()
        assertFalse(edit.canSave(message))
        picked.complete(listOf(file))
        runCurrent()
        assertFalse(edit.canSave(message))
        result.complete("3")
        runCurrent()
        assertTrue(edit.canSave(message))
        val content = checkNotNull(edit.content(message))
        assertEquals(listOf(ContentBlock.Image("2"), ContentBlock.Image("3"), message.content.last()), content)
        assertTrue(uploads.saved().isEmpty())
    }

    @Test
    fun `a failed upload blocks saving until it is retried or removed`() = runTest {
        val attempts = mutableListOf<String>()
        val uploads = Attachments(backgroundScope, { upload, _ ->
            attempts += upload.id
            if (attempts.size == 1) throw IOException("Offline")
            "42"
        }, {}, {}, {})
        val message = queued("2", "See this")
        val edit = QueueEdit("7", message, uploads)
        edit.attach { listOf(file) }
        runCurrent()
        assertFalse(edit.canSave(message))
        edit.retry(edit.draft.images.single())
        runCurrent()
        assertTrue(edit.canSave(message))
        assertEquals(attempts.first(), attempts.last())
        assertEquals(message.content + ContentBlock.Image("42"), edit.content(message))
    }

    @Test
    fun `ending an edit cancels unfinished uploads but never discards existing images`() = runTest {
        val discarded = mutableListOf<String>()
        val uploads = Attachments(backgroundScope, { _, _ -> awaitCancellation() }, { discarded += it }, {}, {})
        val message = queued("2", "", images = 1)
        val edit = QueueEdit("7", message, uploads)
        edit.attach { listOf(file) }
        runCurrent()
        val added = edit.draft.images.last()
        edit.close()
        runCurrent()
        assertTrue(added.job!!.isCancelled)
        assertEquals(listOf(added.upload!!.id), discarded)
    }
}
