package org.halo.fleet.ui.conversation

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.halo.fleet.sync.ContentBlock
import org.junit.Assert.assertEquals
import org.junit.Test

/** Queued messages as their one line by the composer, as Fleet Web's `queuedSummary` writes them. */
class QueuedMessageTest {

    @Test
    fun `text joins on one line and is cut to 400 characters`() {
        val content = listOf(ContentBlock.Text("First\n\n  line"), ContentBlock.Text("x".repeat(500)))
        val line = queuedMessage("1", content)
        assertEquals(400, line.text.length)
        assertEquals("First line " + "x".repeat(389), line.text)
    }

    @Test
    fun `images and other blocks are counted`() {
        val content = listOf(
            ContentBlock.Image("5"),
            ContentBlock.Image("6"),
            ContentBlock.Unknown("document", buildJsonObject { put("type", "document") }),
        )
        assertEquals(QueuedMessage("2", "", images = 2, others = 1), queuedMessage("2", content))
    }
}
