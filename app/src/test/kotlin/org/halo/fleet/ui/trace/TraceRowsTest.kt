package org.halo.fleet.ui.trace

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.halo.fleet.sync.Activity
import org.halo.fleet.sync.AgentUpdate
import org.halo.fleet.sync.Conversation
import org.halo.fleet.sync.ConversationState
import org.halo.fleet.sync.Event
import org.halo.fleet.sync.FleetJson
import org.halo.fleet.sync.Preview
import org.halo.fleet.sync.PreviewBlock
import org.halo.fleet.sync.PreviewEvent
import org.halo.fleet.sync.StallReason
import org.halo.fleet.sync.ToolCallRecord
import org.halo.fleet.sync.ToolOutput
import org.halo.fleet.sync.Turn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fleet Web's trace.test.mjs, case for case where it applies. */
class TraceRowsTest {

    @Test
    fun `splits model output in block order and attaches results to individual calls`() {
        val a = result("4", "a")
        val b = result("3", "b", isError = true, text = "Not found")
        val model = response("2", reasoning("Inspect files"), text("Checking"), call("a"), call("b"), text("Waiting"))
        val rows = traceRows(listOf(model, b, a))

        assertEquals(listOf(TraceKind.Reasoning, TraceKind.Text, TraceKind.Tool, TraceKind.Tool, TraceKind.Text), rows.map { it.kind })
        assertSame(a, rows[2].result)
        assertSame(b, rows[3].result)
        assertEquals(TraceStatus.Complete, rows[2].status)
        assertEquals(TraceStatus.Error, rows[3].status)
        assertSame(model, rows[2].event)
    }

    @Test
    fun `a selection lasts until its row has shown and gone`() {
        val before = traceRows(listOf(input("1", "Hi")))
        val withCall = traceRows(listOf(input("1", "Hi"), response("2", call("a"))))
        fun rendered(rows: List<TraceRow>) = RenderedTrace(rows, emptyList(), emptyList(), null, emptyList(), empty = false)
        val trace = TraceState()
        trace.selected = "tool:a"

        // A call still being found, as for Show call, is not there yet.
        trace.update(rendered(before))
        assertEquals("tool:a", trace.selected)
        trace.update(rendered(withCall))
        assertEquals("tool:a", trace.selected)
        trace.update(rendered(before))
        assertNull(trace.selected)
    }

    @Test
    fun `a streaming text row's details follow it as it commits, whichever stream arrives first`() {
        val asked = listOf(input("1", "Hi"))
        val answered = asked + response("2", text("Hello"))
        val streaming = preview("1", PreviewBlock(0, "text", text = "Hel"))

        // The update first: the committed row replaces the live one at once.
        val updateFirst = Handover(asked, streaming, select = "preview:1:0")
        updateFirst.show(answered, streaming)
        assertEquals("event:2:0", updateFirst.trace.selected)
        updateFirst.show(answered, null)
        assertEquals("event:2:0", updateFirst.trace.selected)

        // The preview's end first: the details keep the streamed row until its event arrives.
        val previewFirst = Handover(asked, streaming, select = "preview:1:0")
        previewFirst.show(asked, null)
        assertEquals("preview:1:0", previewFirst.trace.selected)
        assertEquals("Hel", previewFirst.trace.row("preview:1:0")?.text)
        previewFirst.show(answered, null)
        assertEquals("event:2:0", previewFirst.trace.selected)
        assertEquals("2", previewFirst.trace.row("event:2:0")?.event?.cursor)
        assertNull(previewFirst.trace.held)
    }

    @Test
    fun `a streaming call's details stay on its call through commit and result`() {
        val asked = listOf(input("1", "Hi"))
        val called = asked + response("2", call("a"))
        val streaming = preview("1", PreviewBlock(0, "tool_call", input = "{\"path\":", id = "a", tool = "read"))
        val handover = Handover(asked, streaming, select = "tool:a")

        handover.show(asked, null)
        assertEquals(TraceStatus.Generating, handover.trace.row("tool:a")?.status)
        handover.show(called, null, listOf(pending("a")))
        assertEquals(TraceStatus.Pending, handover.trace.row("tool:a")?.status)
        handover.show(called + result("3", "a", text = "Notes"), null)

        assertEquals("tool:a", handover.trace.selected)
        assertEquals("3", handover.trace.row("tool:a")?.result?.cursor)
    }

    @Test
    fun `a streaming row's details close when its preview goes and nothing will commit it`() {
        val asked = listOf(input("1", "Hi"))
        val streaming = preview("1", PreviewBlock(0, "text", text = "Hel"))
        fun closes(change: Handover.() -> Unit) = Handover(asked, streaming, select = "preview:1:0").run {
            change()
            assertNull(trace.selected)
            assertNull(trace.row("preview:1:0"))
        }

        closes { show(asked, null, activity = Activity(turn = Turn.ACTIVE, interruptPending = true)) }
        closes { show(asked, Preview(Preview.COMPACTING, "1")) }
        closes { show(asked, null, activity = Activity(turn = Turn.ACTIVE, stalled = StallReason("model_error"))) }
        closes { show(asked + end("2", "interrupted"), null, activity = Activity()) }
        // Held through a quiet moment, then committed without it.
        closes {
            show(asked, null)
            show(asked + response("2", call("a")), null)
        }
    }

    /** Trace showing [events] and [preview] while the turn runs, with the row [select] open. */
    private class Handover(events: List<Event>, preview: Preview?, select: String) {
        val trace = TraceState()
        private val renderer = TraceRenderer()

        init {
            show(events, preview)
            assertTrue(trace.live.any { it.key == select })
            trace.selected = select
        }

        fun show(events: List<Event>, preview: Preview?, tools: List<ToolCallRecord> = emptyList(), activity: Activity = Activity(turn = Turn.ACTIVE)) {
            trace.update(renderer.render(ConversationState(null, activity, events, emptyList(), tools), preview))
        }
    }

    @Test
    fun `results take precedence over stale pending snapshots`() {
        val rows = traceRows(listOf(response("1", call("a")), result("2", "a")), listOf(pending("a")))
        assertEquals(1, rows.size)
        assertEquals(TraceStatus.Complete, rows[0].status)
    }

    @Test
    fun `the same tool key survives preview, pending, and result transitions`() {
        val partial = preview("1", PreviewBlock(0, "tool_call", input = "{\"path\":\"pub", id = "a", tool = "read"))
        val generating = traceRows(emptyList(), preview = partial)[0]
        val model = response("2", call("a"))
        val awaiting = traceRows(listOf(model), listOf(pending("a")), partial)[0]
        val completed = traceRows(listOf(model, result("3", "a")), preview = partial)[0]

        assertEquals(TraceStatus.Generating, generating.status)
        assertEquals("{\"path\":\"pub", generating.summary)
        assertEquals(TraceStatus.Pending, awaiting.status)
        assertEquals(TraceStatus.Complete, completed.status)
        assertEquals(generating.key, awaiting.key)
        assertEquals(awaiting.key, completed.key)
        assertEquals(1, traceRows(listOf(model), listOf(pending("a")), partial).size)
    }

    @Test
    fun `calls to a toolkit's tools are labelled with the toolkit wherever they appear`() {
        val log = Conversation()
        log.previewEvent(PreviewEvent.Replace(Preview(Preview.STREAMING, "1")))
        log.previewEvent(PreviewEvent.Select(0, PreviewBlock(0, "tool_call", id = "a", toolkit = "linear", tool = "create_issue")))
        val live = traceRows(emptyList(), preview = log.preview)
        val done = result("3", "b")
        val rows = traceRows(
            listOf(
                response("2", call("a", toolkit = "linear", tool = "create_issue"), call("b", toolkit = "linear", tool = "create_issue"), call("c")),
                done,
            ),
        )
        val orphan = traceRows(
            listOf(result("4", "e")),
            listOf(pending("d").copy(toolkit = "github", tool = "create_issue"), pending("e").copy(toolkit = "linear", tool = "create_issue")),
        )
        val running = backgroundCalls(emptyList(), listOf(pending("f", async = true).copy(toolkit = "linear", tool = "create_issue")))

        assertEquals("linear · create_issue", live[0].name)
        assertEquals(listOf("linear · create_issue", "linear · create_issue", "read"), rows.map { it.name })
        assertEquals(listOf(null, done, null), rows.map { it.result })
        assertEquals(
            listOf("linear · create_issue" to TraceStatus.Complete, "github · create_issue" to TraceStatus.Pending),
            orphan.map { it.name to it.status },
        )
        assertEquals("linear · create_issue", running[0].name)
    }

    @Test
    fun `text and reasoning rows identify the preview they replace`() {
        val input = input("10", "Hello")
        val live = traceRows(listOf(input), preview = preview("10", PreviewBlock(0, "reasoning", text = "Consider"), PreviewBlock(1, "text", text = "Hi")))
        val settled = traceRows(listOf(input, response("11", reasoning("Consider"), text("Hi"))))

        assertEquals(live[1].key, settled[1].previewKey)
        assertEquals(live[2].key, settled[2].previewKey)
        assertEquals("event:11:0", settled[1].key)
    }

    @Test
    fun `orphan results merge into calls loaded later without changing identity`() {
        val output = result("9", "call:with/slashes")
        val orphan = traceRows(listOf(output))[0]
        val rows = traceRows(listOf(response("3", call("call:with/slashes")), end("4"), output))

        assertEquals(TraceKind.Tool, orphan.kind)
        assertEquals(TraceStatus.Complete, orphan.status)
        assertSame(output, orphan.result)
        assertEquals(RowNote.EarlierCallNotLoaded, orphan.note)
        assertEquals(orphan.key, rows[0].key)
        assertEquals("3", rows[0].event?.cursor)
        assertEquals(2, rows.size)
    }

    @Test
    fun `pending calls outside history remain visible without fabricated arguments`() {
        val row = traceRows(emptyList(), listOf(pending("a")))[0]
        assertEquals(TraceStatus.Pending, row.status)
        assertEquals("read", row.name)
        assertEquals(CallInput.NotLoaded, row.call?.input)
        assertEquals(RowNote.EarlierCallNotLoaded, row.note)
        assertEquals(0, traceRows(emptyList(), listOf(ToolCallRecord(status = "resolved", id = "a"))).size)
    }

    @Test
    fun `async calls outside history are left to the running list`() {
        assertEquals(emptyList<TraceRow>(), traceRows(emptyList(), listOf(pending("a", async = true))))
        assertEquals(false, backgroundCalls(emptyList(), listOf(pending("a", async = true)))[0].loaded)
    }

    @Test
    fun `pending calls show a stop of their own or of the turn`() {
        val events = listOf(response("1", call("a"), call("b", JsonObject(emptyMap()), async = true), call("c", JsonObject(emptyMap()), async = true)))
        val tools = listOf(pending("a"), pending("b", async = true), pending("c", async = true).copy(interruptPending = true))
        fun statuses(activity: Activity = Activity()) = traceRows(events, tools, activity = activity).map { it.status }

        assertEquals(listOf(TraceStatus.Pending, TraceStatus.Pending, TraceStatus.Stopping), statuses())
        assertEquals(listOf(TraceStatus.Stopping, TraceStatus.Pending, TraceStatus.Stopping), statuses(Activity(interruptPending = true)))
        assertEquals(
            listOf(TraceStatus.Stopping, TraceStatus.Stopping, TraceStatus.Stopping),
            statuses(Activity(interruptPending = true, interruptIncludesAsyncToolCalls = true)),
        )
    }

    @Test
    fun `missing results are not presented as still running`() {
        assertEquals(TraceStatus.Unavailable, traceRows(listOf(response("1", call("a")), end("2")))[0].status)
    }

    @Test
    fun `async calls remain pending across turn boundaries and resolve in place`() {
        val events = listOf(response("1", call("a", JsonObject(emptyMap()), async = true)), end("2"), response("3", text("Next turn")))
        val rows = traceRows(events, listOf(pending("a")))
        assertEquals(TraceStatus.Pending, rows[0].status)
        assertEquals(true, rows[0].call?.isAsync)
        assertEquals(RowNote.TurnCompleted, rows[1].note)
        val resolved = traceRows(events + result("4", "a"))
        assertEquals(rows[0].key, resolved[0].key)
        assertEquals(TraceStatus.Complete, resolved[0].status)
        assertEquals(rows.size, resolved.size)
    }

    @Test
    fun `detached calls run in the background with their interim output until their result`() {
        val detach = detached("2", "a")
        val events = listOf(response("1", call("a")), detach, response("3", text("Waiting")), end("4"))
        val running = traceRows(events, listOf(pending("a", async = true)), activity = Activity(interruptPending = true))

        assertEquals(listOf(TraceKind.Tool, TraceKind.Text, TraceKind.TurnEnd), running.map { it.kind })
        assertEquals(TraceStatus.Pending, running[0].status)
        assertSame(detach, running[0].detach)
        assertNull(running[0].result)
        assertEquals("a", backgroundCalls(events, listOf(pending("a", async = true))).single().id)

        val done = result("5", "a")
        val finished = traceRows(events + done)
        assertEquals(running[0].key, finished[0].key)
        assertEquals(TraceStatus.Complete, finished[0].status)
        assertSame(detach, finished[0].detach)
        assertSame(done, finished[0].result)
        assertEquals(listOf("1", "2", "5"), finished[0].rawEvents().map { it.cursor })
        assertEquals(running.size, finished.size)
        assertTrue(backgroundCalls(events + done, listOf(pending("a", async = true))).isEmpty())
    }

    @Test
    fun `a detach and result outside the loaded call share one row`() {
        val detach = detached("2", "a")
        val running = traceRows(listOf(detach), listOf(pending("a", async = true)))
        val finished = traceRows(listOf(detach, result("3", "a")))

        assertEquals(listOf("tool:a" to TraceStatus.Pending), running.map { it.key to it.status })
        assertEquals(listOf("tool:a" to TraceStatus.Complete), finished.map { it.key to it.status })
        assertEquals("2", finished.single().cursor)
        // Fleet's record may still say synchronous; the row is not shown twice.
        assertEquals(listOf("tool:a"), traceRows(listOf(detach), listOf(pending("a"))).map { it.key })
    }

    @Test
    fun `only a call's first detach counts`() {
        val first = detached("2", "a", text = "First")
        val rows = traceRows(listOf(detached("3", "a", text = "Second"), response("1", call("a")), first), listOf(pending("a", async = true)))
        assertSame(first, rows.single().detach)
    }

    @Test
    fun `background calls list running async calls oldest first, including unloaded ones`() {
        val events = listOf(
            response("5", call("b", obj("title" to "Review auth"), async = true), call("c", JsonObject(emptyMap()), async = true)),
            end("6"),
            response("7", call("d"), call("e", obj("command" to "sleep 60"), async = true)),
        )
        val tools = listOf("e", "c", "b", "old", "d").map { pending(it, async = it != "d") }
        val calls = backgroundCalls(events, tools)

        assertEquals(
            listOf(Triple("old", "", false), Triple("b", "Review auth", true), Triple("c", "", true), Triple("e", "sleep 60", true)),
            calls.map { Triple(it.id, it.summary, it.loaded) },
        )
        assertEquals("read", calls[0].name)
    }

    @Test
    fun `background calls leave as soon as the server or a loaded result resolves them`() {
        val events = listOf(response("1", call("a", async = true), call("b", async = true)))
        val running = listOf(pending("a", async = true), pending("b", async = true))
        assertEquals(2, backgroundCalls(events, running).size)
        assertEquals(listOf("b"), backgroundCalls(events + result("2", "a"), running).map { it.id })
        assertEquals(1, backgroundCalls(events, listOf(ToolCallRecord(status = "resolved", id = "a"), running[1])).size)
        assertEquals(emptyList<BackgroundCall>(), backgroundCalls(events, emptyList()))
    }

    @Test
    fun `background calls carry their own count of agents created, and nothing about the agents`() {
        val running = backgroundCalls(emptyList(), listOf(pending("a", async = true), pending("b", async = true)), mapOf("a" to 3L, "other" to 1L))
        assertEquals(listOf(3L, 0L), running.map { it.subagents })
    }

    @Test
    fun `compaction does not replay retained inputs or pending calls as new activity`() {
        val compaction = event(
            "4",
            buildJsonObject {
                put("type", "compaction")
                put("last_event", "3")
                put("input", buildJsonArray { add(buildJsonObject { put("type", "assistant"); put("output", JsonArray(listOf(callJson("a")))) }) })
                put("pending_tool_calls", JsonArray(listOf(callJson("a"))))
            },
        )
        val rows = traceRows(listOf(response("1", call("a")), compaction, result("5", "a")))
        assertEquals(listOf(TraceKind.Tool, TraceKind.Compaction), rows.map { it.kind })
        assertSame(compaction, rows[1].event)
        assertEquals(Compacted("3", 1), rows[1].compaction)
    }

    @Test
    fun `compaction activity does not invent trace output or hide pending async tools`() {
        val events = listOf(response("1", call("a", JsonObject(emptyMap()), async = true)), end("2"))
        val rows = traceRows(events, listOf(pending("a")), Preview(Preview.COMPACTING, "2"))
        assertEquals(listOf(TraceKind.Tool, TraceKind.TurnEnd), rows.map { it.kind })
        assertEquals(TraceStatus.Pending, rows[0].status)
    }

    @Test
    fun `provider tools do not wait for Fleet results or expose opaque payloads in summaries`() {
        val provider = buildJsonObject {
            put("type", "provider_tool_call")
            put("call_id", "a")
            put("name", "web_search")
            put("content", "Found references")
            put("payload", "opaque-provider-data")
        }
        val rows = traceRows(listOf(response("2", call("a"), provider)), listOf(pending("a")))
        assertEquals(TraceStatus.Pending, rows[0].status)
        assertEquals(TraceStatus.Provider, rows[1].status)
        assertEquals("Found references", rows[1].summary)
        assertNotEquals(rows[0].key, rows[1].key)
        val live = traceRows(emptyList(), preview = preview("1", PreviewBlock(0, "provider_tool_call", callId = "a", name = "web_search")))[0]
        assertEquals(TraceStatus.Running, live.status)
        assertEquals("", live.summary)
        assertEquals(rows[1].key, live.key)
    }

    @Test
    fun `reasoning retains readable content without rendering opaque data as text`() {
        val rows = traceRows(
            listOf(
                response(
                    "1",
                    buildJsonObject {
                        put("type", "reasoning")
                        put("content", JsonNull)
                        put("redacted_content", "secret-opaque")
                        put("attestation", "signature")
                    },
                ),
            ),
        )
        assertEquals(RowNote.ReasoningHidden, rows[0].note)
        assertEquals("", rows[0].text)
        assertTrue("secret-opaque" !in rows[0].summary)
    }

    @Test
    fun `reasoning without text yet reads as in progress while it streams`() {
        val live = traceRows(emptyList(), preview = preview("1", PreviewBlock(0, "reasoning")))[0]
        assertEquals(RowNote.Thinking, live.note)
        assertEquals(true, live.streaming)
    }

    @Test
    fun `newer response, compaction, and turn end events each suppress obsolete previews`() {
        val stale = preview("1", PreviewBlock(0, "text", text = "Old preview"))
        val compaction = event("2", buildJsonObject { put("type", "compaction"); put("last_event", "1"); put("input", JsonArray(emptyList())) })
        for (committed in listOf(response("2"), end("2"), compaction)) {
            assertEquals(1, traceRows(listOf(committed), preview = stale).size)
        }
    }

    @Test
    fun `preview blocks are sorted by index without modifying the preview`() {
        val live = preview("1", PreviewBlock(9, "text", text = "Later"), PreviewBlock(2, "text", text = "Earlier"))
        val before = live.copy()
        assertEquals(listOf("Earlier", "Later"), traceRows(emptyList(), preview = live).map { it.summary })
        assertEquals(before, live)
    }

    @Test
    fun `ordering and preview replacement preserve cursors beyond number precision`() {
        val first = "340282366920938463463374607431768211454"
        val second = "340282366920938463463374607431768211455"
        val rows = traceRows(
            listOf(response(second, text("Second")), response(first, text("First"))),
            preview = preview(first, PreviewBlock(0, "text", text = "Old preview")),
        )
        assertEquals(listOf("First", "Second"), rows.map { it.summary })
    }

    @Test
    fun `unknown events and blocks remain inspectable`() {
        val unknown = event("1", buildJsonObject { put("type", "future_event"); put("data", "value") })
        val rows = traceRows(
            listOf(unknown, response("2", buildJsonObject { put("type", "future_block"); put("data", "value") }), response("3")),
        )
        assertEquals(TraceKind.Unknown, rows[0].kind)
        assertSame(unknown, rows[0].event)
        assertEquals("future_event", rows[0].summary)
        assertEquals(TraceKind.Unknown, rows[1].kind)
        assertTrue("future_block" in rows[1].text)
        assertEquals(RowNote.NoVisibleOutput, rows[2].note)
    }

    @Test
    fun `revised and deleted events update derived rows without stale result status`() {
        val log = Conversation()
        val model = response("1", call("a"))
        log.eventPage(listOf(model, result("2", "a")), "3")
        log.update(AgentUpdate(events = listOf(result("2", "a", isError = true))), "4")
        assertEquals(TraceStatus.Error, traceRows(log.orderedEvents())[0].status)
        log.update(AgentUpdate(events = listOf(deleted("2"))), "5")
        log.eventPage(listOf(result("2", "a")), "3")
        assertEquals(TraceStatus.Unavailable, traceRows(log.orderedEvents())[0].status)
        log.update(AgentUpdate(events = listOf(deleted("1"))), "6")
        assertEquals(emptyList<TraceRow>(), traceRows(log.orderedEvents()))
    }

    @Test
    fun `deleting a call preserves its result as an orphan rather than hiding it`() {
        val rows = traceRows(listOf(deleted("1"), result("2", "a")))
        assertEquals(1, rows.size)
        assertEquals("tool:a", rows[0].key)
        assertEquals(TraceStatus.Complete, rows[0].status)
    }

    @Test
    fun `projection leaves source events and tool records untouched`() {
        val events = listOf(result("2", "a"), response("1", call("a")))
        val tools = listOf(pending("a"))
        val before = events.map { it.raw } to tools.toList()
        traceRows(events, tools)
        assertEquals(before, events.map { it.raw } to tools)
        assertEquals(listOf("2", "1"), events.map { it.cursor })
    }

    @Test
    fun `argument summaries handle common fields, JSON fragments, and generic objects`() {
        assertEquals("npm test", inputSummary(obj("command" to "npm test", "cwd" to "/workspace")))
        assertEquals("public/app.js", inputSummary(obj("file_path" to "public/app.js", "content" to "Long content")))
        assertEquals("public/app.js", inputSummary(CallInput.Streaming("{\"path\":\"public/app.js\"}")))
        assertEquals("{\"path\":", inputSummary(CallInput.Streaming("{\"path\":")))
        assertEquals("arbitrary 42", inputSummary(json("""{"arbitrary": 42}""")))
        assertEquals(
            "role helper · prompt Check it · images empty list",
            inputSummary(json("""{"role": "helper", "prompt": "Check it", "images": []}""")),
        )
        assertEquals("a, b", inputSummary(json("""{"path": ["a", "b"]}""")))
        assertEquals("Audit", inputSummary(obj("prompt" to "A long task", "title" to "Audit")))
        assertEquals("", inputSummary(CallInput.NotLoaded))
        assertEquals("first second", compactText("first\n  second"))
        assertEquals(240, compactText("x".repeat(500)).length)
    }

    @Test
    fun `result summaries support text, structured-only, empty, and error output`() {
        assertEquals(Outcome.Text("first second"), outputSummary(output("""{"content": [{"type": "text", "text": "first\nsecond"}]}""")))
        assertEquals(Outcome.Text("count 2"), outputSummary(output("""{"content": [], "structured_content": {"count": 2}}""")))
        assertEquals(Outcome.Empty, outputSummary(output("""{"content": [], "structured_content": {}}""")))
        assertEquals(Outcome.EmptyList, outputSummary(output("""{"content": [], "structured_content": []}""")))
        assertEquals(Outcome.EmptyText, outputSummary(output("""{"content": [], "structured_content": ""}""")))
        assertEquals(Outcome.NoOutput, outputSummary(output("""{"content": []}""")))
        assertEquals(Outcome.ToolError, outputSummary(output("""{"content": [], "is_error": true}""")))
    }

    @Test
    fun `counts belong to calls by ID, regardless of tool names or results`() {
        val rows = traceRows(listOf(response("1", call("a"), call("b")), result("2", "b")), listOf(pending("a")), subagents = mapOf("a" to 2L, "b" to 1L))

        assertEquals(2L, rows[0].subagents)
        assertEquals(TraceStatus.Pending, rows[0].status)
        assertEquals(1L, rows[1].subagents)
        assertEquals(TraceStatus.Complete, rows[1].status)
    }

    @Test
    fun `a running call outside loaded history counts its agents, and a finished one does once it loads`() {
        val counts = mapOf("old:call/1" to 4L, "b" to 1L)
        val latest = listOf(end("9"))

        val rows = traceRows(latest, listOf(pending("b")), subagents = counts)
        assertEquals(listOf("event:9" to 0L, "tool:b" to 1L), rows.map { it.key to it.subagents })

        val loaded = traceRows(listOf(response("1", call("old:call/1")), result("2", "old:call/1")) + latest, listOf(pending("b")), subagents = counts)
        assertEquals("tool:old:call/1" to 4L, loaded[0].key to loaded[0].subagents)
        assertEquals(TraceStatus.Complete, loaded[0].status)
    }

    @Test
    fun `rows other than calls, and calls that created none, count nothing`() {
        val rows = traceRows(listOf(input("1", "Hi"), response("2", text("On it"), call("a"))), subagents = mapOf("b" to 2L))
        assertEquals(listOf(0L, 0L, 0L), rows.map { it.subagents })
    }

    @Test
    fun `the projection splits history from the preview so tokens only rebuild preview rows`() {
        val history = TraceProjection(listOf(input("1", "Hi")), emptyList(), emptyMap(), Activity())
        val first = history.previewRows(preview("1", PreviewBlock(0, "text", text = "Hel")))
        val second = history.previewRows(preview("1", PreviewBlock(0, "text", text = "Hello")))
        assertEquals(listOf("Hel", "Hello"), (first + second).map { it.summary })
        assertEquals(first[0].key, second[0].key)
        assertNull(history.rows.single().status)
    }

    @Test
    fun `a message from a background task names the call that sent it`() {
        fun message(cursor: String, origin: JsonObject?) = event(
            cursor,
            buildJsonObject {
                put("type", "input")
                put("message_id", cursor)
                put("content", JsonArray(listOf(text("Build failed"))))
                if (origin != null) put("origin", origin)
            },
        )
        fun task(call: String) = buildJsonObject {
            put("type", "tool_call")
            put("call_id", call)
        }
        val rows = traceRows(
            listOf(
                response("1", call("watch", obj("url" to "https://ci.example.com"), async = true)),
                message("2", task("watch")),
                message("3", task("older")),
                message("4", task("gone")),
                message("5", buildJsonObject { put("type", "client") }),
                message("6", null),
            ),
            listOf(pending("older", async = true).copy(tool = "monitor")),
        )
        fun from(cursor: String) = rows.single { it.key == "event:$cursor" }.sentBy

        assertEquals(SendingCall("watch", "read", "https://ci.example.com"), from("2"))
        assertEquals(SendingCall("older", "monitor", ""), from("3"))
        assertEquals(SendingCall("gone"), from("4"))
        assertNull(from("5"))
        assertNull(from("6"))
        // The row names the call as Trace names it, and keeps the message as its summary.
        val row = rows.single { it.key == "event:2" }
        assertEquals("read", row.name)
        assertEquals("Build failed", row.summary)
        assertEquals(TraceKind.Input, row.kind)
    }

    private fun json(text: String): JsonObject = FleetJson.parseToJsonElement(text) as JsonObject

    private fun output(text: String): ToolOutput = FleetJson.decodeFromString(ToolOutput.serializer(), text)
}

private fun obj(vararg pairs: Pair<String, String>) = JsonObject(pairs.associate { it.first to JsonPrimitive(it.second) })

fun event(cursor: String, payload: JsonObject): Event = Event.from(
    buildJsonObject {
        put("cursor", cursor)
        put("status", "settled")
        put("payload", payload)
    },
)

fun deleted(cursor: String): Event = Event.from(buildJsonObject { put("cursor", cursor); put("status", "deleted") })

fun text(text: String): JsonObject = buildJsonObject { put("type", "text"); put("text", text) }

fun reasoning(content: String): JsonObject = buildJsonObject { put("type", "reasoning"); put("content", content) }

fun callJson(
    id: String,
    input: JsonObject = obj("path" to "public/render.js"),
    async: Boolean = false,
    toolkit: String? = null,
    tool: String = "read",
): JsonObject = buildJsonObject {
    put("type", "tool_call")
    put("id", id)
    if (toolkit != null) put("toolkit", toolkit)
    put("tool", tool)
    put("input", input)
    put("is_async", async)
}

fun call(id: String, input: JsonObject = obj("path" to "public/render.js"), async: Boolean = false, toolkit: String? = null, tool: String = "read") =
    callJson(id, input, async, toolkit, tool)

fun response(cursor: String, vararg output: JsonElement): Event = event(
    cursor,
    buildJsonObject {
        put("type", "model_response")
        put("output", JsonArray(output.toList()))
        put("provenance", buildJsonObject { put("provider_id", "sandbox"); put("model_id", "scripted") })
    },
)

fun result(cursor: String, callId: String, isError: Boolean = false, text: String = "Done"): Event = event(
    cursor,
    buildJsonObject {
        put("type", "tool_result")
        put("call_id", callId)
        put(
            "output",
            buildJsonObject {
                put("is_error", isError)
                put("content", JsonArray(listOf(text(text))))
                put("structured_content", JsonNull)
            },
        )
    },
)

fun detached(cursor: String, callId: String, isError: Boolean = false, text: String = "Running in the background."): Event = event(
    cursor,
    buildJsonObject {
        put("type", "tool_call_detached")
        put("call_id", callId)
        put("output", buildJsonObject { put("is_error", isError); put("content", JsonArray(listOf(text(text)))) })
    },
)

fun input(cursor: String, text: String): Event = event(
    cursor,
    buildJsonObject {
        put("type", "input")
        put("message_id", cursor)
        put("content", JsonArray(listOf(text(text))))
    },
)

fun end(cursor: String, reason: String = "completed"): Event = event(cursor, buildJsonObject { put("type", "turn_end"); put("reason", reason) })

fun pending(id: String, async: Boolean = false) = ToolCallRecord(status = "pending", id = id, tool = "read", isAsync = async)

fun preview(inputCursor: String, vararg blocks: PreviewBlock) = Preview(Preview.STREAMING, inputCursor, blocks.toList())
