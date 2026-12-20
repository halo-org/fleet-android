package org.halo.fleet.ui.trace

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.halo.fleet.sync.Activity
import org.halo.fleet.sync.ContentBlock
import org.halo.fleet.sync.ConversationState
import org.halo.fleet.sync.Event
import org.halo.fleet.sync.MessageOrigin
import org.halo.fleet.sync.MessageRecord
import org.halo.fleet.sync.Preview
import org.halo.fleet.sync.PreviewBlock
import org.halo.fleet.sync.StallReason
import org.halo.fleet.sync.ToolCallRecord
import org.halo.fleet.sync.Turn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** What Trace says besides its rows, and what open rows show. */
class TraceRendererTest {

    private fun state(
        events: List<Event> = emptyList(),
        tools: List<ToolCallRecord> = emptyList(),
        activity: Activity = Activity(),
        messages: List<MessageRecord> = emptyList(),
    ) = ConversationState(null, activity, events, messages, tools)

    private fun indicator(state: ConversationState, preview: Preview? = null) = TraceRenderer().render(state, preview).indicator

    @Test
    fun `the indicator names the synchronous tools that run, unless their rows already show it`() {
        val active = Activity(turn = Turn.ACTIVE)
        // Results already loaded while Fleet still reports the calls pending: no row shows them running.
        val finished = listOf(response("1", call("a", toolkit = "linear", tool = "create_issue"), call("b")), result("2", "a"), result("3", "b"))
        val issue = pending("a").copy(toolkit = "linear", tool = "create_issue")
        assertEquals(TraceIndicator.Running("linear · create_issue"), indicator(state(finished, listOf(issue), active)))
        assertEquals(TraceIndicator.RunningTools(2), indicator(state(finished, listOf(issue, pending("b")), active)))
        assertEquals(TraceIndicator.Working, indicator(state(activity = active)))
        // A running synchronous row says it already.
        assertNull(indicator(state(listOf(response("1", call("a"))), listOf(pending("a")), active)))
        // Async calls alone are not work.
        assertNull(indicator(state(tools = listOf(pending("a", async = true)))))
    }

    @Test
    fun `interrupting and compacting show even while activity is visible, and a stall hides the indicator`() {
        val running = state(listOf(response("1", call("a"))), listOf(pending("a")), Activity(turn = Turn.ACTIVE, interruptPending = true))
        assertEquals(TraceIndicator.Interrupting, indicator(running))
        assertEquals(TraceIndicator.Compacting, indicator(state(listOf(input("1", "Hi"))), Preview(Preview.COMPACTING, "1")))
        assertNull(indicator(state(activity = Activity(turn = Turn.ACTIVE, stalled = StallReason("role_not_found", role = "x")))))
    }

    @Test
    fun `steering messages show as pending lines of up to 400 characters, and queued ones do not`() {
        val long = "word ".repeat(200)
        val messages = listOf(
            MessageRecord("pending", "1", "1", "steer", listOf(ContentBlock.Text("Check\n\nthe  build"))),
            MessageRecord("pending", "2", "2", "steer", listOf(ContentBlock.Text(long))),
            MessageRecord("pending", "3", "3", "queue", listOf(ContentBlock.Text("Later"))),
        )
        val pending = TraceRenderer().render(state(messages = messages), null).pending
        assertEquals(listOf("message:1", "message:2"), pending.map { it.key })
        assertEquals("Check the build", pending[0].text)
        assertEquals(400, pending[1].text.length)
    }

    @Test
    fun `a pending message from a background task says so`() {
        val messages = listOf(
            MessageRecord("pending", "1", "1", "steer", listOf(ContentBlock.Text("Deploy done")), MessageOrigin(MessageOrigin.TOOL_CALL, "watch")),
            MessageRecord("pending", "2", "2", "steer", listOf(ContentBlock.Text("Mine"))),
        )
        val pending = TraceRenderer().render(state(messages = messages), null).pending
        assertEquals(listOf(true, false), pending.map { it.fromTask })
    }

    @Test
    fun `a streamed token rebuilds only the preview's rows`() {
        val renderer = TraceRenderer()
        val durable = state(listOf(input("1", "Hi")))
        val first = renderer.render(durable, preview("1", PreviewBlock(0, "text", text = "Hel")))
        val second = renderer.render(durable, preview("1", PreviewBlock(0, "text", text = "Hello")))
        assertSame(first.rows, second.rows)
        assertEquals("Hello", second.live.single().summary)
    }

    @Test
    fun `text rows say when they are being written or empty`() {
        assertEquals(RowNote.Writing, traceRows(emptyList(), preview = preview("1", PreviewBlock(0, "text"))).single().note)
        assertEquals(RowNote.EmptyResponse, traceRows(listOf(response("1", text(" ")))).single().note)
        assertEquals(RowNote.EmptyMessage, traceRows(listOf(input("1", ""))).single().note)
    }

    @Test
    fun `an open tool row shows its arguments, result and structured output, copied in full and as JSON`() {
        val call = response("1", call("a", JsonObject(mapOf("count" to JsonPrimitive(2)))))
        val output = event(
            "2",
            org.halo.fleet.sync.FleetJson.parseToJsonElement(
                """{"type": "tool_result", "call_id": "a", "output": {"content": [{"type": "text", "text": "Two"}, {"type": "image", "blob_id": "7"}, {"type":"attachment","media_type":"video/mp4","blob_id":"9"}], "structured_content": {"n": 2}}}""",
            ) as JsonObject,
        )
        val sections = detailSections(traceRows(listOf(call, output)).single())
        assertEquals(listOf(SectionKind.Arguments, SectionKind.Result, SectionKind.StructuredOutput), sections.map { it.kind })
        assertEquals("{\n  \"count\": 2\n}", sections[0].copy?.value)
        assertEquals(SectionBody.Code("Two"), sections[1].body)
        assertEquals(listOf("7", "9"), sections[1].gallery.map { it.id })
        assertEquals("9", sections[1].gallery.last().video?.blobId)
        assertEquals("{\n  \"n\": 2\n}", sections[2].copy?.value)
    }

    @Test
    fun `an open detached call shows its background output before its result`() {
        fun detach(isError: Boolean) = event(
            "2",
            org.halo.fleet.sync.FleetJson.parseToJsonElement(
                """{"type": "tool_call_detached", "call_id": "a", "output": {"content": [{"type": "text", "text": "Task 7"}, {"type": "image", "blob_id": "8"}], "structured_content": {"task": 7}, "is_error": $isError}}""",
            ) as JsonObject,
        )
        val call = response("1", call("a"))
        val running = detailSections(traceRows(listOf(call, detach(false)), listOf(pending("a", async = true))).single())
        assertEquals(
            listOf(SectionKind.Arguments, SectionKind.Detached, SectionKind.DetachedStructuredOutput, SectionKind.Result),
            running.map { it.kind },
        )
        assertEquals(SectionBody.Code("Task 7"), running[1].body)
        assertEquals(listOf("8"), running[1].gallery.map { it.id })
        assertEquals("{\n  \"task\": 7\n}", running[2].copy?.value)
        assertEquals(SectionBody.Note(SectionNote.Running), running[3].body)

        val finished = detailSections(traceRows(listOf(call, detach(true), result("3", "a", text = "Built"))).single())
        assertEquals(
            listOf(SectionKind.Arguments, SectionKind.DetachedError, SectionKind.DetachedStructuredOutput, SectionKind.Result),
            finished.map { it.kind },
        )
        assertEquals(SectionBody.Code("Built"), finished[3].body)
    }

    @Test
    fun `a detached call does not hide the working indicator`() {
        val active = Activity(turn = Turn.ACTIVE)
        val events = listOf(response("1", call("a")), detached("2", "a"))
        assertEquals(TraceIndicator.Working, indicator(state(events, listOf(pending("a", async = true)), active)))
    }

    @Test
    fun `other open rows show their text as prose, and provider rows say what they lack`() {
        fun body(row: TraceRow) = detailSections(row).single().body
        assertEquals(SectionBody.Prose("First line\nSecond line"), body(traceRows(listOf(input("1", "First line\nSecond line"))).single()))
        assertEquals(SectionBody.Prose("Done.\n\nNext"), body(traceRows(listOf(response("2", text("Done.\n\nNext")))).single()))
        assertEquals(SectionBody.Prose("Weighing it"), body(traceRows(listOf(response("3", reasoning("Weighing it")))).single()))

        val streaming = traceRows(emptyList(), preview = preview("1", PreviewBlock(0, "provider_tool_call", callId = "p", name = "web_search"))).single()
        assertEquals(SectionBody.Note(SectionNote.ProviderRunning), body(streaming))
        val empty = buildJsonObject {
            put("type", "provider_tool_call")
            put("call_id", "p")
            put("name", "web_search")
        }
        assertEquals(SectionBody.Note(SectionNote.ProviderNoContent), body(traceRows(listOf(response("4", empty))).single()))
    }

    @Test
    fun `an open tool row says what it waits for`() {
        fun notes(row: TraceRow) = detailSections(row).map { (it.body as? SectionBody.Note)?.note }
        assertEquals(listOf(SectionNote.ArgumentsNotLoaded, SectionNote.Running), notes(traceRows(emptyList(), listOf(pending("a"))).single()))
        assertEquals(
            listOf(SectionNote.WaitingForArguments),
            notes(traceRows(emptyList(), preview = preview("1", PreviewBlock(0, "tool_call", id = "a", tool = "read"))).single()),
        )
        assertEquals(listOf(null, SectionNote.ResultUnavailable), notes(traceRows(listOf(response("1", call("a")))).single()))
        val errored = traceRows(listOf(response("1", call("a")), result("2", "a", isError = true, text = ""))).single()
        assertEquals(listOf(SectionKind.Arguments, SectionKind.Error), detailSections(errored).map { it.kind })
        assertEquals(SectionNote.NoOutput, (detailSections(errored)[1].body as SectionBody.Note).note)
    }

    @Test
    fun `the running list ends Trace even while the turn goes on`() {
        val rendered = TraceRenderer().render(
            state(listOf(response("1", call("a", async = true))), listOf(pending("a", async = true)), Activity(turn = Turn.ACTIVE)),
            null,
        )
        assertEquals(listOf("a"), rendered.running.map { it.id })
        assertTrue(!rendered.empty)
    }
}
