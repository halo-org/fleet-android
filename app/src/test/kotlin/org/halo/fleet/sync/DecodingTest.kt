package org.halo.fleet.sync

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decodes responses captured from Fleet's sandbox, and payloads from newer servers. */
class DecodingTest {

    @Serializable
    private class Revised<T>(val revision: String, val update: T)

    @Serializable
    private class SseEvent(val type: String, val data: String)

    private inline fun <reified T> read(name: String): T = FleetJson.decodeFromString(resource(name))

    @Test
    fun `reads a collection page with snoozed and stalled agents`() {
        val page: AgentsPage = read("agents-page.json")
        val (snoozed, stalled) = page.agents.map { it as RootSummary }

        assertNull(page.next)
        assertEquals(Inbox.SNOOZED, snoozed.inbox)
        assertEquals(1796383511000, snoozed.until)
        assertNull(snoozed.title)
        assertEquals("21", snoozed.version)
        assertEquals(StallReason(kind = "model_error", model = "sandbox:scripted"), stalled.stalled)
        assertEquals("busy:1796379900772:33333333333333333333333333333333333", stalled.position)

        val list = AgentList()
        list.page(page.agents)
        assertEquals(listOf(stalled.id), list.snapshot.section(Inbox.PENDING, setOf(stalled.id)).map { it.id })
    }

    @Test
    fun `reads a child's state and parent, and a root's inbox`() {
        val page = FleetJson.decodeFromString(
            AgentsPage.serializer(),
            """
            {"agents": [
              {"id": "42", "role": "researcher", "title": null, "metadata_version": "1", "version": "17",
               "parent": {"agent": "1", "call": "call_1"}, "state": "ended", "since": 1765195200000,
               "interrupt_pending": false, "stalled": null, "stalled_until": null, "stalled_descendants": 0,
               "position": "ended:1765195200000:42"},
              {"id": "43", "parent": {"agent": "1", "call": "call_2"}, "state": "working"},
              {"id": "44", "parent": {"agent": "1", "call": "call_3"}, "state": "hibernating"},
              {"id": "1", "role": "assistant", "pinned": 5, "inbox": "busy", "since": 3, "position": "busy:3:1"}
            ], "next": null}
            """,
        )
        val (ended, working, unknown, root) = page.agents

        ended as ChildSummary
        assertEquals(AgentParent("1", "call_1"), ended.parent)
        assertEquals(ChildState.Ended, ended.state)
        assertEquals(1765195200000, ended.since)
        assertFalse(ended.state.live)
        assertEquals(ChildState.Working, (working as ChildSummary).state)
        // A state this app does not know yet reads as alive and idle.
        assertEquals(ChildState.Idle, (unknown as ChildSummary).state)
        root as RootSummary
        assertEquals(null, root.parent)
        assertEquals(Inbox.BUSY, root.inbox)
        assertEquals(5L, root.pinned)
    }

    @Test
    fun `reads agent metadata`() {
        val agent: AgentDetails = read("agent.json")

        assertEquals("11111111111111111111111111111111111", agent.id)
        assertEquals("assistant", agent.role)
        assertEquals("Capture", agent.title)
        assertTrue(agent.parameters.isEmpty())
        assertNull(agent.pinned)
    }

    @Test
    fun `reads a history page of every committed type`() {
        val events: List<Event> = read("events-page.json")
        val payloads = events.map { it.payload }

        assertEquals(listOf("4", "3", "2", "1", "0"), events.map { it.cursor })
        assertEquals(EventPayload.TurnEnd("completed"), payloads[0])
        assertEquals(listOf(OutputBlock.Text("End.")), (payloads[1] as EventPayload.ModelResponse).output)
        val result = payloads[2] as EventPayload.ToolResult
        assertTrue(result.output.isError)
        assertEquals("call_815785990be752a2", result.callId)
        val response = payloads[3] as EventPayload.ModelResponse
        assertEquals(OutputBlock.Reasoning(content = "Let me think."), response.output[0])
        val call = response.output[2] as OutputBlock.ToolCall
        assertEquals(JsonPrimitive("x.txt"), call.input["path"])
        assertFalse(call.isAsync)
        assertEquals(Provenance("sandbox", "scripted"), response.provenance)
        assertEquals("3", (payloads[4] as EventPayload.Input).messageId)
    }

    @Test
    fun `reads where messages came from, which an older Fleet leaves out`() {
        val events = FleetJson.decodeFromString(
            ListSerializer(Event.serializer()),
            """
            [
              {"cursor": "1", "status": "settled", "payload": {"type": "input", "message_id": "1",
                "origin": {"type": "tool_call", "call_id": "call_1"}, "content": [{"type": "text", "text": "Build failed"}]}},
              {"cursor": "2", "status": "settled", "payload": {"type": "input", "message_id": "2", "origin": {"type": "client"}, "content": []}},
              {"cursor": "3", "status": "settled", "payload": {"type": "input", "message_id": "3", "content": []}}
            ]
            """,
        )
        assertEquals(listOf("call_1", null, null), events.map { (it.payload as EventPayload.Input).origin.call })

        val messages = FleetJson.decodeFromString(
            ListSerializer(MessageRecord.serializer()),
            """
            [
              {"status": "pending", "position": "4", "id": "12", "mode": "queue",
                "content": [{"type": "text", "text": "Also check the docs"}], "origin": {"type": "client"}},
              {"status": "pending", "position": "9", "id": "14", "mode": "queue", "content": [],
                "origin": {"type": "tool_call", "call_id": "call_2"}},
              {"status": "deleted", "id": "13"}
            ]
            """,
        )
        assertEquals(listOf(null, "call_2", null), messages.map { it.origin.call })
        assertEquals(listOf("4", "9", null), messages.map { it.position })
    }

    @Test
    fun `replays an agent subscription`() {
        val updates: List<Revised<AgentUpdate>> = read("agent-updates.json")
        val log = Conversation()
        log.eventPage(emptyList(), "3")
        val seen = updates.map { (revision, update) ->
            log.update(update, revision)
            Triple(log.pendingToolCalls().map { it.tool }, log.pendingMessages().map { it.id }, log.activity.interruptPending)
        }

        assertEquals(listOf("delegate_async"), seen[0].first)
        assertEquals(listOf("10"), seen[1].second)
        assertEquals(emptyList<String>(), seen[2].second)
        assertTrue(seen[3].third)
        assertFalse(seen[4].third)
        val last = log.orderedEvents().last()
        assertEquals("9", last.cursor)
        assertEquals(EventPayload.TurnEnd("interrupted"), last.payload)
    }

    @Test
    fun `replays a collection subscription with a pin and a deletion`() {
        val updates: List<Revised<AgentsUpdate>> = read("agents-updates.json")
        val list = AgentList()
        val removed = updates.map { (revision, update) -> list.update(update, revision) }

        assertEquals(emptyList<String>(), removed[0])
        assertEquals(
            listOf("11111111111111111111111111111111111", "315401260178419108466479718129730669725"),
            removed[2],
        )
        assertTrue(list.isDeleted("315401260178419108466479718129730669725"))
        assertEquals(listOf("33333333333333333333333333333333333"), list.snapshot.all.map { it.id })
    }

    @Test
    fun `replays a preview subscription`() {
        val events: List<SseEvent> = read("preview-events.json")
        val log = Conversation()
        val previews = events.map { (type, data) ->
            log.previewEvent(checkNotNull(PreviewEvent.decode(type, data)))
            log.preview
        }

        assertEquals("Let me think.", previews[5]?.output?.single()?.text)
        assertEquals(
            listOf(
                PreviewBlock(0, "reasoning", text = "Let me think."),
                PreviewBlock(1, "text", text = "Two words."),
                PreviewBlock(2, "tool_call", id = "call_815785990be752a2", tool = "read"),
            ),
            previews[9]?.output,
        )
        assertNull(previews[10])
        assertEquals("End.", previews[13]?.output?.single()?.text)
        assertNull(previews.last())
        assertNull(PreviewEvent.decode("ping", ""))
    }

    @Test
    fun `reads a detached tool call and its compacted model input`() {
        val (detach, compaction) = read<List<Event>>("detached-events.json")

        val detached = detach.payload as EventPayload.ToolCallDetached
        assertEquals("call_1", detached.callId)
        assertEquals(
            listOf(ContentBlock.Text("Running in the background as task 786f."), ContentBlock.Image("9")),
            detached.output.content,
        )
        assertEquals("786f", (detached.output.structuredContent as kotlinx.serialization.json.JsonObject).string("task"))
        assertFalse(detached.output.isError)

        val compacted = compaction.payload as EventPayload.Compaction
        assertEquals(EventPayload.TOOL_CALL_DETACHED, compacted.input[0].string("type"))
        assertEquals(2, compacted.input.size)
        val pending = compacted.pendingToolCalls.single()
        assertEquals("call_1", pending.id)
        assertTrue(pending.isAsync)
    }

    @Test
    fun `keeps what a newer server sends that this app does not know`() {
        val events: List<Event> = read("unknown-events.json")
        val (response, handoff, input, malformed, deleted) = events

        val output = (response.payload as EventPayload.ModelResponse).output
        assertEquals(OutputBlock.Text("Hello"), output[0])
        val image = output[1] as OutputBlock.Unknown
        assertEquals("image_output", image.type)
        assertEquals(JsonPrimitive("9"), image.raw["blob_id"])
        assertEquals(JsonPrimitive("a"), response.raw["shard"])

        assertEquals(EventPayload.Unknown("handoff"), handoff.payload)
        assertEquals("reviewer", (handoff.raw["payload"] as kotlinx.serialization.json.JsonObject).string("target"))

        val content = (input.payload as EventPayload.Input).content
        assertEquals(ContentBlock.Text("Listen"), content[0])
        assertEquals("audio", (content[1] as ContentBlock.Unknown).type)

        assertEquals(EventPayload.Unknown(EventPayload.TURN_END), malformed.payload)
        assertTrue(deleted.isDeleted)
        assertNull(deleted.payload)

        val written = FleetJson.encodeToString(ListSerializer(Event.serializer()), events)
        assertEquals(FleetJson.parseToJsonElement(resource("unknown-events.json")), FleetJson.parseToJsonElement(written))
    }

    @Test
    fun `an unknown committed type still ends a compaction preview`() {
        val log = Conversation()
        log.previewEvent(PreviewEvent.Replace(Preview(Preview.COMPACTING, inputCursor = "7")))
        log.eventPage(read("unknown-events.json"), "11")

        assertNull(log.preview)
        assertEquals(listOf("7", "8", "9", "10"), log.orderedEvents().map { it.cursor })
    }

    private operator fun <T> Revised<T>.component1() = revision

    private operator fun <T> Revised<T>.component2() = update

    private operator fun SseEvent.component1() = type

    private operator fun SseEvent.component2() = data
}
