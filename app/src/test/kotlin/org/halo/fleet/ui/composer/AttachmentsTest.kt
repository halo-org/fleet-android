package org.halo.fleet.ui.composer

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.AttachmentFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The images of drafts: limits, the upload queue, retrying and removing. */
@OptIn(ExperimentalCoroutinesApi::class)
class AttachmentsTest {

    @Test
    fun `file providers sometimes label M4A as MPEG audio`() {
        assertEquals("audio/mp4", attachmentType("audio/mpeg", "recording.M4A"))
        assertEquals("audio/mpeg", attachmentType("audio/mpeg", "track.mp3"))
        assertEquals("audio/wav", attachmentType("audio/vnd.wave", "call.wav"))
    }

    private val notices = mutableListOf<String>()
    private val started = mutableListOf<String>()
    private val discarded = mutableListOf<String>()
    private val answers = mutableMapOf<String, CompletableDeferred<String>>()

    private fun TestScope.attachments() = Attachments(
        backgroundScope,
        upload = { upload, onProgress ->
            started += upload.id
            onProgress(0.5f)
            answers.getOrPut(upload.id) { CompletableDeferred() }.await()
        },
        discard = { discarded += it },
        notify = { notices += it },
        changed = {},
    )

    private fun image(name: String, size: Long = 100, type: String = "image/png") =
        AttachmentFile(name, type, size) { error("Not read here") }

    @Test
    fun `images outside Fleet's limits are left out with Fleet Web's reasons`() = runTest {
        val attachments = attachments()
        attachments.add(
            "7",
            listOf(
                image("a.svg", type = "image/svg+xml"),
                image("empty.png", size = 0),
                image("huge.png", size = 11L * 1024 * 1024),
                image("ok.png"),
            ),
        )
        assertEquals(
            listOf(
                "Attach a PNG, JPEG, GIF, WebP, WAV, MP3, M4A or MP4 file.",
                "Images must be between 1 byte and 10 MiB.",
                "Images must be between 1 byte and 10 MiB.",
            ),
            notices,
        )
        assertEquals(listOf("ok.png"), attachments.of("7").map { it.name })
    }

    @Test
    fun `a message takes at most 20 images and 40 MiB`() = runTest {
        val attachments = attachments()
        attachments.add("7", List(5) { image("big$it.png", size = 9L * 1024 * 1024) })
        assertEquals(listOf("Attachments can total up to 40 MiB per message."), notices)
        assertEquals(4, attachments.of("7").size)

        notices.clear()
        attachments.add("8", List(22) { image("small$it.png") })
        assertEquals(listOf("You can attach up to 20 files."), notices)
        assertEquals(20, attachments.of("8").size)
    }

    @Test
    fun `two uploads run at a time and the rest wait their turn`() = runTest {
        val attachments = attachments()
        attachments.add("7", listOf(image("a.png"), image("b.png"), image("c.png")))
        runCurrent()
        val (a, b, c) = attachments.of("7")
        assertEquals(AttachmentStatus.Uploading(0.5f), a.status)
        assertEquals(AttachmentStatus.Uploading(0.5f), b.status)
        assertEquals(AttachmentStatus.Queued, c.status)
        assertTrue(attachments.pending("7"))

        answers.getValue(started[0]).complete("41")
        runCurrent()
        assertEquals(AttachmentStatus.Ready("41"), a.status)
        assertEquals(AttachmentStatus.Uploading(0.5f), c.status)

        answers.getValue(started[1]).complete("42")
        answers.getValue(started[2]).complete("43")
        runCurrent()
        assertFalse(attachments.pending("7"))
        assertEquals(listOf("41", "42", "43"), attachments.ready("7").map { it.blobId })
        assertEquals(mapOf("7" to attachments.ready("7")), attachments.saved())
    }

    @Test
    fun `a failed upload shows its error and Retry resumes the same upload`() = runTest {
        val attachments = attachments()
        attachments.add("7", listOf(image("a.png")))
        runCurrent()
        val image = attachments.of("7").single()
        val id = started.single()
        answers.getValue(id).completeExceptionally(ApiError(500, null, "Storage is full."))
        runCurrent()
        assertEquals(AttachmentStatus.Failed("Storage is full."), image.status)
        assertTrue(attachments.saved().isEmpty())

        answers[id] = CompletableDeferred("44")
        attachments.retry(image)
        runCurrent()
        assertEquals(listOf(id, id), started)
        assertEquals(AttachmentStatus.Ready("44"), image.status)
    }

    @Test
    fun `removing an image stops its upload and discards it`() = runTest {
        val attachments = attachments()
        attachments.add("7", listOf(image("a.png"), image("b.png")))
        runCurrent()
        val first = attachments.of("7").first()
        attachments.remove("7", first)
        runCurrent()
        assertEquals(listOf(started[0]), discarded)
        assertEquals(listOf("b.png"), attachments.of("7").map { it.name })

        // Images restored from a draft are Fleet's to keep.
        attachments.restore("8", listOf(AttachmentRef("9", "saved.png", 3)))
        attachments.remove("8", attachments.of("8").single())
        runCurrent()
        assertEquals(1, discarded.size)
    }

    @Test
    fun `forgetting a deleted agent's draft cancels its uploads`() = runTest {
        val attachments = attachments()
        attachments.add("7", listOf(image("a.png"), image("b.png"), image("c.png")))
        runCurrent()
        attachments.forget("7")
        runCurrent()
        assertEquals(3, discarded.size)
        assertTrue(attachments.of("7").isEmpty())
        // The queued one never started.
        assertEquals(2, started.size)
    }
}
