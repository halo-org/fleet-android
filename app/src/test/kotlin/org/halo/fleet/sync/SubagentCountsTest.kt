package org.halo.fleet.sync

import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * How many agents each tool call created, merged from tool call reads,
 * update stream changes and events pages, keeping the count read at the
 * highest revision.
 */
class SubagentCountsTest {

    /** A settled response calling [calls], with the counts an events page gives them. */
    private fun response(cursor: String, vararg calls: String, counts: String = ""): Event {
        val output = calls.joinToString(",") { """{"type": "tool_call", "id": "$it", "tool": "delegate", "is_async": false, "input": {}}""" }
        val subagents = if (counts.isEmpty()) "" else """, "subagents": {$counts}"""
        return Event.from(
            FleetJson.parseToJsonElement(
                """{"status": "settled", "cursor": "$cursor", "payload": {"type": "model_response", "output": [$output]}$subagents}""",
            ) as JsonObject,
        )
    }

    private fun pending(id: String, subagents: Long = 0) = ToolCallRecord(status = RecordStatus.PENDING, id = id, tool = "delegate", subagents = subagents)

    private fun resolved(id: String, subagents: Long = 0) = ToolCallRecord(status = "resolved", id = id, subagents = subagents)

    private fun decodeUpdate(json: String) = FleetJson.decodeFromString(AgentUpdate.serializer(), json)

    @Test
    fun `reads the counts of tool call records and events pages, leaving out zero`() {
        val update = decodeUpdate(
            """{"tool_calls": [
                {"status": "pending", "id": "a", "tool": "delegate", "is_async": true, "interrupt_pending": false, "subagents": 3},
                {"status": "resolved", "id": "b", "subagents": 2},
                {"status": "resolved", "id": "c"}
            ]}""",
        )
        assertEquals(listOf(3L, 2L, 0L), update.toolCalls.map { it.subagents })
        assertEquals(mapOf("a" to 4L), response("1", "a", "b", counts = """"a": 4, "b": 0""").subagents)
        assertEquals(emptyMap<String, Long>(), response("1", "a").subagents)
    }

    @Test
    fun `a call keeps its count once it resolves`() {
        val log = Conversation()
        log.loadToolCalls(listOf(pending("a", 1)), "10")
        log.update(AgentUpdate(toolCalls = listOf(pending("a", 2))), "11")
        assertEquals(mapOf("a" to 2L), log.state.value.subagents)

        log.update(AgentUpdate(toolCalls = listOf(resolved("a", 3))), "12")

        assertEquals(emptyList<ToolCallRecord>(), log.state.value.pendingToolCalls)
        assertEquals(mapOf("a" to 3L), log.state.value.subagents)
    }

    @Test
    fun `an events page read later than an update wins, and one read earlier does not`() {
        val log = Conversation()
        log.update(AgentUpdate(toolCalls = listOf(resolved("a", 2))), "11")

        log.eventPage(listOf(response("5", "a", counts = """"a": 1""")), "9")
        assertEquals(mapOf("a" to 2L), log.state.value.subagents)

        log.eventPage(listOf(response("5", "a", counts = """"a": 4""")), "13")
        assertEquals(mapOf("a" to 4L), log.state.value.subagents)
    }

    @Test
    fun `an update newer than an events page wins over it`() {
        val log = Conversation()
        log.eventPage(listOf(response("5", "a", counts = """"a": 1""")), "10")

        log.update(AgentUpdate(toolCalls = listOf(pending("a", 2))), "11")

        assertEquals(mapOf("a" to 2L), log.state.value.subagents)
    }

    @Test
    fun `a call missing from its page's counts has created none as of that page`() {
        val log = Conversation()
        log.update(AgentUpdate(toolCalls = listOf(pending("a", 0))), "8")
        log.eventPage(listOf(response("5", "a", "b", counts = """"b": 2""")), "10")

        assertEquals(mapOf("b" to 2L), log.state.value.subagents)
        log.update(AgentUpdate(toolCalls = listOf(pending("a", 1))), "9")
        assertEquals(mapOf("b" to 2L), log.state.value.subagents)
    }

    @Test
    fun `events of the update stream carry no counts and change none`() {
        val log = Conversation()
        log.eventPage(listOf(response("5", "a", counts = """"a": 2""")), "10")

        // The same event, as the update stream sends it, at a later revision.
        log.update(AgentUpdate(events = listOf(response("5", "a"))), "12")

        assertEquals(mapOf("a" to 2L), log.state.value.subagents)
    }

    @Test
    fun `a count for a call outside loaded history is kept until its event loads`() {
        val log = Conversation()
        log.loadToolCalls(listOf(pending("old", 5)), "20")
        log.eventPage(listOf(input("30")), "20")
        assertEquals(mapOf("old" to 5L), log.state.value.subagents)

        log.eventPage(listOf(response("4", "old", counts = """"old": 5""")), "21", until = "30")

        assertEquals(mapOf("old" to 5L), log.state.value.subagents)
    }

    @Test
    fun `an unchanged count keeps the same counts, so rows built from them stay equal`() {
        val log = Conversation()
        log.update(AgentUpdate(toolCalls = listOf(pending("a", 2))), "11")
        val before = log.state.value.subagents

        log.update(AgentUpdate(toolCalls = listOf(resolved("a", 2))), "13")

        assertSame(before, log.state.value.subagents)
    }
}
