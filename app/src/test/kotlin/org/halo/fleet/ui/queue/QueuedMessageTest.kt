package org.halo.fleet.ui.queue

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.halo.fleet.sync.ContentBlock
import org.halo.fleet.sync.MessageOrigin
import org.halo.fleet.sync.MessageRecord
import org.halo.fleet.sync.RecordStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Queued messages as their one line by the composer, as Fleet Web's queue summary writes them. */
class QueuedMessageTest {

    @Test
    fun `text joins on one line and is cut to 400 characters`() {
        val content = listOf(ContentBlock.Text("First\n\n  line"), ContentBlock.Text("x".repeat(500)))
        val line = QueuedMessage("1", content)
        assertEquals(400, line.text.length)
        assertEquals("First line " + "x".repeat(389), line.text)
    }

    @Test
    fun `runs of any whitespace become one space, and the ends are trimmed`() {
        val content = listOf(ContentBlock.Text(" \u00A0Check\u2003the\tlogs\u3000"), ContentBlock.Text(""), ContentBlock.Text("\nagain "))
        assertEquals("Check the logs again", QueuedMessage("1", content).text)
    }

    @Test
    fun `a long message gives the same line`() {
        val text = "word ".repeat(40_000)
        assertEquals(text.trim().take(400), QueuedMessage("1", listOf(ContentBlock.Text(text))).text)
    }

    @Test
    fun `images and other blocks are counted`() {
        val content = listOf(
            ContentBlock.Image("5"),
            ContentBlock.Image("6"),
            ContentBlock.Unknown("document", buildJsonObject { put("type", "document") }),
        )
        val line = QueuedMessage("2", content)
        assertEquals("", line.text)
        assertEquals(2, line.images)
        assertEquals(1, line.others)
    }

    @Test
    fun `the queue keeps queued messages in Fleet's order, with the call that sent each`() {
        fun record(id: String, mode: String, origin: MessageOrigin?) =
            MessageRecord(RecordStatus.PENDING, id, position = id, mode = mode, content = listOf(ContentBlock.Text(id)), origin = origin)
        val queue = queuedMessages(
            listOf(
                record("1", "queue", MessageOrigin(MessageOrigin.TOOL_CALL, "watch")),
                record("2", "steer", null),
                record("3", "queue", MessageOrigin()),
                record("4", "queue", null),
            ),
        )
        assertEquals(listOf("1", "3", "4"), queue.map { it.id })
        assertEquals("watch", queue[0].call)
        assertTrue(queue[0].fromTask)
        assertNull(queue[1].call)
        // An older Fleet sends no origin.
        assertFalse(queue[2].fromTask)
    }
}
