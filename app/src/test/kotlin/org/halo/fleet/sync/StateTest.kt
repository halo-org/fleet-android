package org.halo.fleet.sync

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The cases of Fleet Web's test/state.test.mjs, one for one. */
class StateTest {

    private fun Conversation.preview(type: String, data: String) = previewEvent(checkNotNull(PreviewEvent.decode(type, data)))

    private fun preview(data: String): Preview = FleetJson.decodeFromString(Preview.serializer(), data)

    private fun eventJson(json: String): Event = Event.from(Json.parseToJsonElement(json) as JsonObject)

    private fun ids(agents: List<AgentSummary>) = agents.map { it.id }

    @Test
    fun `merges collection pages without replacing newer updates`() {
        val list = AgentList()
        list.update(AgentsUpdate(agents = listOf(summary("12", Inbox.SETTLED))), "12")
        list.page(listOf(summary("8")))

        assertEquals(0, list.snapshot.section(Inbox.PENDING).size)
        assertEquals(1, list.snapshot.section(Inbox.SETTLED).size)

        list.update(AgentsUpdate(removed = listOf("7")), "13")
        list.page(listOf(summary("12")))

        assertEquals(0, list.snapshot.all.size)
    }

    @Test
    fun `pinned agents leave their section in pin order until snoozed`() {
        val list = AgentList()
        list.page(
            listOf(
                summary("1").copy(id = "1", pinned = 20),
                summary("2", Inbox.BUSY).copy(id = "2", pinned = 10),
                summary("3").copy(id = "3"),
                summary("4", Inbox.SNOOZED).copy(id = "4", pinned = 5),
            ),
        )

        assertEquals(listOf("2", "1"), ids(list.snapshot.pinned()))
        assertEquals(listOf("3"), ids(list.snapshot.section(Inbox.PENDING)))
        assertEquals(emptyList<String>(), ids(list.snapshot.section(Inbox.BUSY)))
        assertEquals(listOf("4"), ids(list.snapshot.section(Inbox.SNOOZED)))
    }

    @Test
    fun `stalled roots lead the chats from any section, and pins keep their place`() {
        val list = AgentList()
        fun agent(id: String, inbox: String, since: Long, pinned: Long? = null) =
            summary("10", inbox).copy(id = id, since = since, position = "$inbox:$since:$id", pinned = pinned)
        list.page(
            listOf(
                agent("1", Inbox.PENDING, 50),
                agent("2", Inbox.BUSY, 30),
                agent("3", Inbox.SNOOZED, 40),
                agent("4", Inbox.SETTLED, 20),
                agent("5", Inbox.BUSY, 60, pinned = 1),
                agent("6", Inbox.BUSY, 70),
            ),
        )
        val stalled = setOf("2", "3", "4", "5")

        assertEquals(listOf("5"), ids(list.snapshot.pinned()))
        assertEquals(listOf("3", "2", "4", "1"), ids(list.snapshot.section(Inbox.PENDING, stalled)))
        assertEquals(listOf("6"), ids(list.snapshot.section(Inbox.BUSY, stalled)))
        assertEquals(emptyList<String>(), ids(list.snapshot.section(Inbox.SNOOZED, stalled)))
        assertEquals(emptyList<String>(), ids(list.snapshot.section(Inbox.SETTLED, stalled)))
    }

    @Test
    fun `snapshots reject replayed messages, including ones absent from the snapshot`() {
        val log = Conversation()
        log.loadMessages(emptyList(), "10")
        log.update(AgentUpdate(messages = listOf(pendingMessage("2"))), "9")
        log.update(AgentUpdate(messages = listOf(pendingMessage("3"))), "10")

        assertEquals(emptyList<MessageRecord>(), log.pendingMessages())

        log.update(AgentUpdate(messages = listOf(pendingMessage("4", position = "1"))), "11")

        assertEquals("4", log.pendingMessages()[0].id)
    }

    @Test
    fun `committed inputs replace queued messages even when their streams arrive separately`() {
        val log = Conversation()
        log.loadMessages(listOf(pendingMessage("5", position = "1")), "2")
        log.update(AgentUpdate(events = listOf(input("8", "5"))), "3")

        assertEquals(emptyList<MessageRecord>(), log.pendingMessages())
    }

    @Test
    fun `merges overlapping history and preserves later edits and deletions`() {
        val log = Conversation()
        log.eventPage(listOf(input("20"), input("19")), "8")
        log.update(AgentUpdate(events = listOf(deleted("19"))), "12")
        log.eventPage(listOf(input("19"), input("18")), "10", "20")
        log.update(AgentUpdate(events = listOf(input("19"))), "9")

        assertEquals(listOf("18", "20"), log.orderedEvents().map { it.cursor })
    }

    @Test
    fun `appends preview fragments and ignores previews already committed`() {
        val log = Conversation()
        val preview = """{"status":"streaming","input_cursor":"4","output":[{"index":0,"type":"text","text":"Hello"}]}"""
        log.preview("preview", preview)
        log.preview("preview_block", """{"index":0}""")
        log.preview("preview_text", ", world\n")

        assertEquals("Hello, world\n", log.preview?.output?.get(0)?.text)

        log.update(AgentUpdate(events = listOf(event("5", EventPayload.MODEL_RESPONSE))), "6")
        log.preview("preview", preview)

        assertNull(log.preview)
    }

    @Test
    fun `compaction replaces response previews without accumulating output or history`() {
        val log = Conversation()
        val streaming = """{"status":"streaming","input_cursor":"4","output":[{"index":0,"type":"text","text":"Hello"}]}"""
        val compacting = """{"status":"compacting","input_cursor":"4"}"""
        log.preview("preview", streaming)
        log.preview("preview_block", """{"index":0}""")
        log.preview("preview", compacting)
        log.preview("preview_block", """{"index":0,"type":"text"}""")
        log.preview("preview_text", "Ignored")

        assertEquals(preview(compacting), log.preview)
        assertNull(log.previewBlock)
        assertEquals(Turn.IDLE, log.activity.turn)
        assertEquals(emptyList<Event>(), log.orderedEvents())

        log.preview("preview", streaming)
        assertEquals(preview(streaming), log.preview)
        log.preview("preview", """{"status":"idle"}""")
        assertNull(log.preview)
    }

    @Test
    fun `committed events supersede compaction regardless of subscription ordering`() {
        val compacting = """{"status":"compacting","input_cursor":"4"}"""
        for (type in listOf("input", "model_response", "tool_result", "compaction", "turn_end")) {
            val log = Conversation()
            log.preview("preview", compacting)
            log.eventPage(listOf(event("5", type)), "6")
            assertNull(type, log.preview)

            log.preview("preview", compacting)
            assertNull(type, log.preview)
        }
    }

    @Test
    fun `compaction previews survive stale interrupt activity`() {
        val log = Conversation()
        val compacting = """{"status":"compacting","input_cursor":"5"}"""

        log.preview("preview", compacting)
        log.update(AgentUpdate(activity = Activity(turn = Turn.IDLE, interruptPending = true)), "6")
        assertEquals(preview(compacting), log.preview)

        log.preview("preview", compacting)
        assertEquals(preview(compacting), log.preview)

        log.update(
            AgentUpdate(
                activity = Activity(turn = Turn.IDLE, interruptPending = false),
                events = listOf(event("5", EventPayload.TURN_END)),
            ),
            "7",
        )
        assertEquals(preview(compacting), log.preview)

        log.preview("preview", """{"status":"idle"}""")
        assertNull(log.preview)
    }

    @Test
    fun `provider-tool preview fragments append to readable content`() {
        val log = Conversation()
        log.preview("preview", """{"status":"streaming","input_cursor":"1","output":[]}""")
        log.preview("preview_block", """{"index":2,"type":"provider_tool_call","call_id":"search","name":"web_search"}""")
        log.preview("preview_text", "Found ")
        log.preview("preview_block", """{"index":2}""")
        log.preview("preview_text", "references")
        assertEquals("Found references", log.preview?.output?.get(0)?.content)

        log.preview(
            "preview",
            """
            {"status":"streaming","input_cursor":"1","output":[
              {"index":2,"type":"provider_tool_call","call_id":"search","name":"web_search","content":"Replacement"}
            ]}
            """,
        )
        log.preview("preview_block", """{"index":2}""")
        log.preview("preview_text", " content")
        assertEquals("Replacement content", log.preview?.output?.get(0)?.content)
    }

    @Test
    fun `tool preview fragments remain partial JSON until committed`() {
        val log = Conversation()
        log.preview("preview", """{"status":"streaming","input_cursor":"1","output":[]}""")
        log.preview("preview_block", """{"index":0,"type":"tool_call","id":"a","tool":"read"}""")
        log.preview("preview_text", """{"path":""")
        log.preview("preview_text", """"file"}""")
        assertEquals("""{"path":"file"}""", log.preview?.output?.get(0)?.input)
        assertEquals(0, log.orderedEvents().size)
    }

    @Test
    fun `history pages also discard previews superseded by committed events`() {
        val log = Conversation()
        log.preview("preview", """{"status":"streaming","input_cursor":"1","output":[]}""")
        log.eventPage(listOf(event("2", EventPayload.MODEL_RESPONSE)), "3")
        assertNull(log.preview)
    }

    @Test
    fun `a tool call is loaded with its model response, not its result`() {
        val log = Conversation()
        val output = """{"is_error":false,"content":[],"structured_content":null}"""
        log.eventPage(
            listOf(eventJson("""{"cursor":"9","status":"settled","payload":{"type":"tool_result","call_id":"a","output":$output}}""")),
            "10",
        )
        assertFalse(log.hasToolCall("a"))

        val call = """{"type":"tool_call","id":"a","tool":"agent","input":{},"is_async":true}"""
        log.eventPage(
            listOf(eventJson("""{"cursor":"2","status":"settled","payload":{"type":"model_response","output":[$call]}}""")),
            "10",
            "9",
        )
        assertTrue(log.hasToolCall("a"))
    }

    @Test
    fun `metadata edits respect snapshot watermarks and preserve explicit title clears`() {
        val log = Conversation()
        log.loadMetadata(AgentDetails(id = "7", title = "Snapshot", metadataVersion = "9"), "12")
        log.update(AgentUpdate(agent = AgentDetails(id = "7", title = "Stale", metadataVersion = "9")), "9")
        assertEquals("Snapshot", log.metadata?.title)
        log.update(AgentUpdate(agent = AgentDetails(id = "7", title = null, metadataVersion = "13")), "13")
        log.update(AgentUpdate(agent = AgentDetails(id = "7", title = "Old title", metadataVersion = "11")), "11")
        assertNull(log.metadata?.title)
        assertEquals("13", log.metadata?.metadataVersion)
        assertEquals("13", log.metadataRevision)
    }

    @Test
    fun `bootstrap can receive activity before the current metadata version`() {
        val log = Conversation()
        log.update(AgentUpdate(activity = Activity(turn = Turn.IDLE, interruptPending = false)), "1")
        assertNull(log.metadata)
        log.update(AgentUpdate(agent = AgentDetails(id = "7", title = "Renamed", metadataVersion = "5")), "5")
        assertEquals("Renamed", log.metadata?.title)
        assertEquals("1", log.activityRevision)
    }

    @Test
    fun `orders cursors beyond JavaScript number precision`() {
        assertEquals(
            -1,
            compareDecimal("340282366920938463463374607431768211454", "340282366920938463463374607431768211455"),
        )
    }

    @Test
    fun `child summaries stay out of every sidebar section and pins`() {
        val list = AgentList()
        val children = listOf(Inbox.PENDING, Inbox.BUSY, Inbox.SNOOZED, Inbox.SETTLED).mapIndexed { i, inbox ->
            summary("10", inbox).copy(id = "${i + 2}", pinned = 1, parent = AgentParent("1", "delegate"))
        }
        list.page(listOf(summary("1")))
        list.update(AgentsUpdate(agents = children), "10")

        assertEquals(emptyList<AgentSummary>(), list.snapshot.pinned())
        assertEquals(listOf("7"), ids(list.snapshot.section(Inbox.PENDING)))
        for (inbox in listOf(Inbox.BUSY, Inbox.SNOOZED, Inbox.SETTLED)) {
            assertEquals(emptyList<AgentSummary>(), list.snapshot.section(inbox))
        }
        assertEquals(children, list.snapshot.children("1"))
        assertEquals(emptyList<AgentSummary>(), list.snapshot.children("7"))
    }

    @Test
    fun `child pages cannot replace newer collection updates or resurrect removed children`() {
        val list = AgentList()
        val child = summary("8").copy(parent = AgentParent("1", "a"))
        val current = child.copy(version = "12", inbox = Inbox.BUSY, title = "Working")
        list.update(AgentsUpdate(agents = listOf(current)), "12")
        list.page(listOf(child))
        assertEquals(listOf(current), list.snapshot.children("1"))

        list.update(AgentsUpdate(removed = listOf(child.id)), "13")
        list.page(listOf(current))
        assertEquals(emptyList<AgentSummary>(), list.snapshot.children("1"))
    }

    @Test
    fun `child lists include only direct children and order large IDs without loss of precision`() {
        val list = AgentList()
        val small = "340282366920938463463374607431768211454"
        val large = "340282366920938463463374607431768211455"
        list.page(
            listOf(
                summary("1").copy(id = large, parent = AgentParent("1", "a")),
                summary("1").copy(id = "3", parent = AgentParent(large, "a")),
                summary("1").copy(id = small, parent = AgentParent("1", "b")),
            ),
        )
        assertEquals(listOf(small, large), ids(list.snapshot.children("1")))
        assertEquals(listOf("3"), ids(list.snapshot.children(large)))
    }

    @Test
    fun `a deleted agent and its subagents stay gone after stale pages and updates`() {
        val list = AgentList()
        val child = summary("8").copy(id = "9", parent = AgentParent("7", "a"))
        val grandchild = summary("8").copy(id = "10", parent = AgentParent("9", "b"))
        list.page(listOf(summary("8"), child, grandchild, summary("8").copy(id = "11")))

        assertEquals(listOf("7", "9", "10"), list.delete("7"))
        assertEquals(emptyList<String>(), list.delete("7"))
        list.page(listOf(summary("8"), child))
        list.update(AgentsUpdate(agents = listOf(summary("12", Inbox.BUSY))), "12")
        assertEquals(listOf("11"), ids(list.snapshot.all))

        // The collection reports the deletion later, and only what it hadn't reported counts as new.
        assertEquals(listOf("11"), list.update(AgentsUpdate(removed = listOf("7", "9", "10", "11")), "13"))
        assertEquals(emptyList<AgentSummary>(), list.snapshot.all)

        val reloaded = list.rebuild()
        reloaded.page(listOf(summary("8"), summary("8").copy(id = "11")))
        assertEquals(emptyList<AgentSummary>(), reloaded.snapshot.all)
    }

    @Test
    fun `late subagent summaries under a deleted parent stay gone`() {
        val list = AgentList()
        list.page(listOf(summary("8")))
        list.delete("7")
        list.update(AgentsUpdate(agents = listOf(summary("9").copy(id = "8", parent = AgentParent("7", "a")))), "9")
        list.page(listOf(summary("9").copy(id = "10", parent = AgentParent("8", "b"))))

        assertEquals(emptyList<AgentSummary>(), list.snapshot.all)
        assertEquals(listOf("7", "8", "10"), list.snapshot.deleted.toList())
    }
}
