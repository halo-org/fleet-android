package org.halo.fleet.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** Behavior the app adds around Fleet Web's state, and the snapshots it publishes. */
class MergingTest {

    private fun Conversation.preview(type: String, data: String) = previewEvent(checkNotNull(PreviewEvent.decode(type, data)))

    @Test
    fun `compares decimals by value`() {
        assertEquals(0, compareDecimal("0", ""))
        assertEquals(0, compareDecimal("007", "7"))
        assertEquals(-1, compareDecimal("9", "10"))
        assertEquals(1, compareDecimal("20", "19"))
        assertEquals(0, compareDecimal("123", "123"))
        assertEquals("2", minimumDecimal(listOf("13", "2", "10")))
    }

    @Test
    fun `orders pending messages by position as numbers`() {
        val log = Conversation()
        log.loadMessages(listOf(pendingMessage("a", "10"), pendingMessage("b", "9"), pendingMessage("c")), "1")

        assertEquals(listOf("c", "b", "a"), log.pendingMessages().map { it.id })
    }

    @Test
    fun `a consumed message leaves the pending messages`() {
        val log = Conversation()
        log.loadMessages(listOf(pendingMessage("5", "1")), "1")
        log.update(AgentUpdate(messages = listOf(MessageRecord(status = "consumed", id = "5"))), "2")

        assertEquals(emptyList<MessageRecord>(), log.state.value.pendingMessages)
    }

    @Test
    fun `the latest cursor skips deleted events`() {
        val log = Conversation()
        assertNull(log.latestCursor())
        log.eventPage(listOf(input("10"), input("9")), "3")
        log.update(AgentUpdate(events = listOf(deleted("10"))), "4")

        assertEquals("9", log.latestCursor())
    }

    @Test
    fun `deleting a subagent's tree removes its root and the root's other subagents`() {
        val list = AgentList()
        list.page(
            listOf(
                summary("1").copy(id = "1"),
                summary("1").copy(id = "2").under(AgentParent("1", "a")),
                summary("1").copy(id = "3").under(AgentParent("2", "b")),
                summary("1").copy(id = "4").under(AgentParent("1", "c")),
                summary("1").copy(id = "5"),
            ),
        )

        assertEquals(listOf("1", "2", "3", "4"), list.deleteTree("3", parent = "2"))
        assertEquals(listOf("5"), list.snapshot.all.map { it.id })
        assertEquals(listOf("9"), list.deleteTree("9", parent = null))
    }

    @Test
    fun `the newest metadata wins by metadata version, not by feed`() {
        val summary = summary("40").copy(title = "From the list", metadataVersion = "6")
        val details = AgentDetails(id = "7", title = "From the agent", metadataVersion = "5")

        assertEquals("From the list", newestMetadata(summary, details)?.title)
        assertEquals("From the agent", newestMetadata(summary, details.copy(metadataVersion = "6"))?.title)
        assertEquals(details, newestMetadata(null, details))
        assertEquals(summary, newestMetadata(summary, null))
    }

    @Test
    fun `a response preview that ends before its response stays for views until an event commits it`() {
        val log = Conversation()
        val streaming = """{"status":"streaming","input_cursor":"4","output":[{"index":0,"type":"text","text":"Hello"}]}"""
        log.preview("preview", streaming)
        log.preview("preview", """{"status":"idle"}""")
        val first = checkNotNull(log.endedPreview)
        log.update(AgentUpdate(activity = Activity(turn = Turn.ACTIVE)), "5")

        assertNull(log.view.value.preview)
        assertEquals("Hello", log.view.value.ended?.output?.single()?.text)

        // Another attempt that ends the same way is a hold of its own.
        log.preview("preview", streaming)
        log.preview("preview", """{"status":"idle"}""")
        log.releaseEndedPreview(first)
        assertEquals("Hello", log.view.value.ended?.output?.single()?.text)

        log.update(AgentUpdate(events = listOf(event("5", EventPayload.MODEL_RESPONSE))), "6")
        assertNull(log.view.value.ended)
    }

    @Test
    fun `streamed text changes only the preview`() {
        val log = Conversation()
        log.eventPage(listOf(input("4")), "5")
        log.preview("preview", """{"status":"streaming","input_cursor":"4","output":[{"index":0,"type":"text","text":""}]}""")
        log.preview("preview_block", """{"index":0}""")
        val durable = log.state.value
        val events = durable.events

        log.preview("preview_text", "Hello")
        log.preview("preview_text", " there")

        assertSame(durable, log.state.value)
        assertEquals("Hello there", log.previewState.value?.output?.single()?.text)

        log.update(AgentUpdate(events = listOf(event("5", EventPayload.MODEL_RESPONSE))), "6")

        assertNotSame(events, log.state.value.events)
        assertSame(events[0], log.state.value.events[0])
        assertNull(log.previewState.value)
    }

    @Test
    fun `an update that changes nothing publishes nothing`() {
        val log = Conversation()
        log.eventPage(listOf(input("4")), "5")
        log.loadActivity(Activity(), "5")
        val durable = log.state.value

        log.update(AgentUpdate(events = listOf(input("4")), activity = Activity(turn = Turn.ACTIVE)), "3")

        assertSame(durable, log.state.value)
    }

    @Test
    fun `a new preview block takes its index's place and starts empty`() {
        val log = Conversation()
        log.preview("preview", """{"status":"streaming","input_cursor":"1","output":[{"index":0,"type":"text","text":"Old"},{"index":1,"type":"text","text":"Next"}]}""")
        log.preview("preview_block", """{"index":0,"type":"reasoning"}""")
        log.preview("preview_text", "Why")

        assertEquals(
            listOf(PreviewBlock(1, "text", text = "Next"), PreviewBlock(0, "reasoning", text = "Why")),
            log.preview?.output,
        )
    }
}
