package org.halo.fleet.ui

import kotlinx.serialization.json.JsonObject
import org.halo.fleet.sync.AgentParent
import org.halo.fleet.sync.AgentSummary
import org.halo.fleet.sync.Event
import org.halo.fleet.sync.FleetJson
import org.halo.fleet.sync.Inbox
import org.halo.fleet.sync.Preview
import org.halo.fleet.sync.PreviewBlock
import org.halo.fleet.sync.StallReason
import org.halo.fleet.sync.ToolCallRecord
import org.halo.fleet.ui.conversation.ReadingPosition
import org.halo.fleet.ui.trace.TraceIndicator
import org.halo.fleet.ui.trace.TraceState
import org.halo.fleet.ui.trace.backgroundCalls
import org.halo.fleet.ui.trace.callJson
import org.halo.fleet.ui.trace.end
import org.halo.fleet.ui.trace.event
import org.halo.fleet.ui.trace.input
import org.halo.fleet.ui.trace.reasoning
import org.halo.fleet.ui.trace.response
import org.halo.fleet.ui.trace.text
import org.halo.fleet.ui.trace.traceRows
import org.halo.fleet.sync.ChildSummary
import org.halo.fleet.sync.ChildState

/** An agent's Trace with something of everything, shaped like the sandbox's events, for screenshots. */
object SampleTrace {
    private const val NOW = 1796328000000L
    private const val MINUTE = 60_000L
    private const val PARENT = SampleAgents.READY

    const val AUTH = "100000000000000000000000000000000021"
    const val QUERIES = "100000000000000000000000000000000022"
    const val TOKENS = "100000000000000000000000000000000023"
    const val BENCHMARKS = "100000000000000000000000000000000024"

    private fun json(text: String): JsonObject = FleetJson.parseToJsonElement(text) as JsonObject

    private fun toolResult(cursor: String, call: String, output: String): Event =
        event(cursor, json("""{"type": "tool_result", "call_id": "$call", "output": $output}"""))

    private val history: List<Event> = listOf(
        input("1", "Review the auth module and the database queries, then file issues for what you find."),
        response(
            "2",
            reasoning("The auth module is large. I'll check the build first, then split the review between two helpers."),
            callJson("call_build", json("""{"command": "./gradlew test", "cwd": "/workspace"}"""), tool = "bash"),
            callJson(
                "call_auth",
                json("""{"role": "reviewer", "prompt": "Review src/auth for session handling and rate limits.", "title": "Check auth"}"""),
                tool = "delegate",
            ),
            callJson(
                "call_queries",
                json("""{"role": "reviewer", "prompt": "Review the SQL in src/db for injection and N+1 queries.", "task": "queries", "title": "Check queries"}"""),
                async = true,
                tool = "delegate_async",
            ),
        ),
        toolResult(
            "3",
            "call_build",
            """{"content": [{"type": "text", "text": "> Task :app:test\n\nBUILD SUCCESSFUL in 41s\n128 tests completed, 0 failed\n"}]}""",
        ),
        toolResult(
            "4",
            "call_auth",
            """{"content": [{"type": "text", "text": "Auth looks sound. Session tokens are not rotated after a password change, and the login rate limit counts per IP only."}]}""",
        ),
        response(
            "5",
            text("The build passes. Filing the session token issue now."),
            callJson(
                "call_issue",
                json(
                    """{"title": "Rotate session tokens after a password change", "team": "SEC", "priority": 2,
                    "labels": ["auth", "security"], "description": "Sessions created before a password change stay valid until they expire. Rotate them when the password changes, and sign out other devices."}""",
                ),
                toolkit = "linear",
                tool = "create_issue",
            ),
        ),
        toolResult(
            "6",
            "call_issue",
            """{"content": [], "structured_content": {"id": "SEC-142", "state": "Triage", "url": "https://linear.app/acme/issue/SEC-142", "assignee": null}}""",
        ),
        response(
            "7",
            callJson("call_search", json("""{"pattern": "rate_limit", "path": "src"}"""), tool = "grep"),
        ),
        toolResult("8", "call_search", """{"content": [{"type": "text", "text": "No such tool: grep"}], "is_error": true}"""),
        response("9", text("Filed SEC-142. The query review goes on in the background, and I'll report when it is done.")),
        end("10"),
        event("11", json("""{"type": "compaction", "last_event": "10", "input": [{}, {}, {}]}""")),
        input("12", "Also check the token service while you wait."),
        response("13", reasoning("Start another reviewer for the token service, and one for benchmarks.")),
        response(
            "14",
            callJson("call_tokens", json("""{"role": "reviewer", "prompt": "Review the token service.", "task": "tokens", "title": "Check token service"}"""), async = true, tool = "delegate_async"),
            callJson("call_bench", json("""{"role": "researcher", "prompt": "Run the nightly benchmarks.", "task": "bench", "title": "Fetch nightly benchmarks"}"""), async = true, tool = "delegate_async"),
        ),
        end("15", reason = "interrupted"),
    )

    private val tools = listOf("call_queries", "call_tokens", "call_bench").map {
        ToolCallRecord(status = "pending", id = it, tool = "delegate_async", isAsync = true)
    } + ToolCallRecord(status = "pending", id = "call_older", tool = "bash", isAsync = true)

    val children = listOf(
        child(AUTH, "call_auth", "Check auth", ChildState.Idle, NOW - 14 * MINUTE),
        child(QUERIES, "call_queries", "Check queries", ChildState.Working, NOW - 9 * MINUTE),
        child(TOKENS, "call_tokens", "Check token service", ChildState.Idle, NOW - 4 * MINUTE).copy(
            stalled = StallReason("tool_not_found", role = "reviewer", tool = "semgrep"),
        ),
        child(BENCHMARKS, "call_bench", "Fetch nightly benchmarks", ChildState.Idle, NOW - 3 * MINUTE).copy(
            stalled = StallReason("model_error", model = "openai:gpt"),
            stalledUntil = NOW + 2 * 60 * MINUTE + 5 * MINUTE,
        ),
    )

    /** How many agents each call created, as Fleet counts them. */
    val counts = mapOf("call_auth" to 1L, "call_queries" to 12L, "call_tokens" to 1L, "call_bench" to 2L)

    private fun child(id: String, call: String, title: String, state: ChildState, since: Long) = ChildSummary(
        id = id,
        role = "reviewer",
        parent = AgentParent(PARENT, call),
        title = title,
        version = "10",
        state = state,
        since = since,
        position = "${state.name.lowercase()}:$since:$id",
    )

    private fun state(events: List<Event>, selected: String? = null, restore: ReadingPosition? = null) = TraceState().apply {
        showing = true
        rows = traceRows(events, tools, subagents = counts)
        running = backgroundCalls(events, tools, counts)
        this.selected = selected
        this.restore = restore
    }

    /** From its first message. */
    fun top(selected: String? = null) = state(history, selected, restore = ReadingPosition(end = false, key = "event:1"))

    /** From its first message, with a toolkit call's arguments and structured output open beside it. */
    fun issue() = top(selected = "tool:call_issue")

    /** At its end: markers, the interrupted turn and the calls still running, with their counts of agents. */
    fun end() = state(history)

    /** A call's arguments and text output open. */
    fun details() = state(history, selected = "tool:call_build", restore = ReadingPosition(end = false, key = "tool:call_build"))

    /** A message from a background task, with the way to the call that sent it. */
    fun task() = state(
        history + listOf(
            response("16", callJson("call_watch", json("""{"url": "https://ci.example.com/nightly"}"""), async = true, tool = "monitor")),
            event(
                "17",
                json(
                    """{"type": "input", "message_id": "17", "origin": {"type": "tool_call", "call_id": "call_watch"},
                    "content": [{"type": "text", "text": "The nightly build failed: :app:lintDebug found 2 unused strings."}]}""",
                ),
            ),
        ),
        selected = "event:17",
        restore = ReadingPosition(end = false, key = "event:12"),
    )

    /** The details of a call that created an agent, with **Subagents**. */
    fun subagents() = state(history, selected = "tool:call_auth", restore = ReadingPosition(end = false, key = "tool:call_auth"))

    /** A response streaming in: reasoning, text and a call whose arguments are still being written. */
    fun streaming() = TraceState().apply {
        showing = true
        val events = history.take(1)
        val preview = Preview(
            Preview.STREAMING,
            "1",
            listOf(
                PreviewBlock(0, "reasoning", text = "Checking which files touch sessions"),
                PreviewBlock(1, "text", text = "Looking at the auth module first."),
                PreviewBlock(2, "tool_call", input = "{\"command\": \"rg -n session src/au", id = "call_live", tool = "bash"),
            ),
        )
        rows = traceRows(events)
        live = traceRows(events, preview = preview).drop(rows.size)
        pending = listOf(org.halo.fleet.ui.trace.PendingLine("message:9", "Skip the generated code under build/."))
    }

    /** A subagent's own Trace: what it was asked, and its work so far. */
    fun child() = TraceState().apply {
        showing = true
        rows = traceRows(
            listOf(
                input("1", "Review the SQL in src/db for injection and N+1 queries."),
                response("2", callJson("c1", json("""{"path": "src/db/orders.sql"}"""), tool = "read")),
                toolResult("3", "c1", """{"content": [{"type": "text", "text": "SELECT * FROM orders WHERE customer_id = ?"}]}"""),
                response("4", callJson("c2", json("""{"path": "src/db/customers.sql"}"""), tool = "read")),
            ),
            listOf(ToolCallRecord(status = "pending", id = "c2", tool = "read")),
        )
        indicator = TraceIndicator.Working
    }
}
