package org.halo.fleet.ui.trace

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.halo.fleet.sync.Activity
import org.halo.fleet.sync.AgentParent
import org.halo.fleet.sync.AgentSummary
import org.halo.fleet.sync.ConversationState
import org.halo.fleet.sync.Event
import org.halo.fleet.sync.Inbox
import org.halo.fleet.sync.Preview
import org.halo.fleet.sync.PreviewBlock
import org.halo.fleet.sync.StallReason
import org.halo.fleet.sync.Turn
import org.halo.fleet.ui.conversation.BlobImages
import org.halo.fleet.ui.conversation.OlderHistory
import org.halo.fleet.ui.conversation.ReadingPosition
import org.halo.fleet.ui.stallReason
import org.halo.fleet.ui.theme.FleetTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.halo.fleet.sync.RootSummary
import org.halo.fleet.sync.ChildSummary
import org.halo.fleet.sync.ChildState

/** How Trace selects rows, shows their details and leads to the agents a call created. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h700dp")
class TraceListTest {

    @get:Rule
    val compose = createComposeRule()

    private val images = BlobImages(fetch = { error("No images here") }, decoding = Dispatchers.Unconfined)
    private val opened = mutableListOf<String>()
    private lateinit var back: OnBackPressedDispatcher

    /** How many times each row has composed. */
    private val counts = mutableMapOf<String, Int>()

    // Made once, outside composition, so that it is the same lambda however often Trace recomposes.
    private val countingRow: @Composable (TraceRow, Boolean, (String) -> Unit) -> Unit = { row, selected, onSelect ->
        counts.merge(row.key, 1, Int::plus)
        TraceRowView(row, selected, onSelect)
    }

    /** Trace with its details, as the agent's screen shows them, and an [onScreenBack] below them. */
    private fun show(
        trace: TraceState,
        onScreenBack: (() -> Unit)? = null,
        onBeside: (Boolean) -> Unit = {},
    ) {
        trace.showing = true
        compose.setContent {
            back = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            FleetTheme(lightColorScheme()) {
                BackHandler(enabled = onScreenBack != null) { onScreenBack?.invoke() }
                WithTraceDetails(
                    trace = trace,
                    images = images,
                    onOpenSubagents = { opened += it },
                    onClose = { trace.selected = null },
                    onBeside = onBeside,
                ) {
                    TraceList(
                        trace = trace,
                        older = OlderHistory.None,
                        latestRequests = { 0 },
                        onSelectRow = { trace.selected = it },
                        onShowCall = {},
                        onRevealed = {},
                        onLoadOlder = {},
                        onLeave = {},
                        rowContent = countingRow,
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun `a live update recomposes only the rows it changes`() {
        val trace = TraceState()
        val events = listOf(input("1", "Read the notes"), response("2", call("a")), result("3", "a"))
        trace.rows = traceRows(events)
        show(trace)
        val settled = counts.toMap()

        // Rows are built again from the events, as each update does.
        trace.rows = traceRows(events + response("4", call("b", tool = "write")), listOf(pending("b")))
        compose.waitForIdle()

        assertEquals(settled, counts.filterKeys { it in settled })
        assertEquals(1, counts["tool:b"])
    }

    @Test
    fun `selecting a row recomposes that row and nothing else`() {
        val trace = TraceState()
        trace.rows = traceRows(listOf(input("1", "Read the notes"), response("2", call("a")), result("3", "a")))
        show(trace)
        val settled = counts.toMap()

        compose.onNodeWithContentDescription("Read the notes", substring = true).performClick()
        compose.waitForIdle()

        assertEquals("event:1", trace.selected)
        assertEquals(settled - "event:1", counts - "event:1")
        assertTrue(counts.getValue("event:1") > settled.getValue("event:1"))
    }

    @Test
    fun `on a phone a row's details open in a sheet and follow live updates`() {
        val trace = TraceState()
        val events = listOf(input("1", "Read the notes"), response("2", call("a", tool = "read")))
        trace.rows = traceRows(events, listOf(pending("a")))
        show(trace)

        compose.onNodeWithContentDescription("Tool call · read · Running · public/render.js", substring = true).performClick()
        compose.onNodeWithText("Running…").assertIsDisplayed()
        compose.onNodeWithContentDescription("Close details").assertDoesNotExist()

        trace.rows = traceRows(events + result("3", "a", text = "The notes say hello") + end("4"))
        compose.waitForIdle()

        compose.onNodeWithText("The notes say hello").assertIsDisplayed()
        compose.onNodeWithText("Arguments").assertIsDisplayed()
        assertEquals("tool:a", trace.selected)
    }

    @Test
    fun `details go when their row does`() {
        val trace = TraceState()
        trace.rows = traceRows(listOf(response("2", call("a", tool = "read"))), listOf(pending("a")))
        trace.selected = "tool:a"
        show(trace)
        compose.onNodeWithText("Arguments").assertIsDisplayed()

        trace.rows = traceRows(listOf(input("1", "Read the notes")))
        compose.waitForIdle()

        compose.onNodeWithText("Arguments").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w1000dp-h700dp")
    fun `on a wide screen details open beside Trace, another row replaces them, and closing returns to Trace alone`() {
        val trace = TraceState()
        trace.rows = traceRows(listOf(input("1", "Read the notes"), response("2", call("a", tool = "read")), result("3", "a", text = "The notes say hello")))
        show(trace)

        compose.onNodeWithContentDescription("Tool call · read", substring = true).performClick()
        compose.onNodeWithText("The notes say hello").assertIsDisplayed()
        compose.onNodeWithContentDescription("Close details").assertIsDisplayed()

        compose.onNodeWithContentDescription("Your message · Read the notes").performClick()
        compose.waitForIdle()
        assertEquals("event:1", trace.selected)
        compose.onNodeWithText("The notes say hello").assertDoesNotExist()
        compose.onNodeWithText("Read the notes").assertIsDisplayed()

        compose.onNodeWithContentDescription("Close details").performClick()
        compose.waitForIdle()
        assertNull(trace.selected)
        compose.onNodeWithContentDescription("Close details").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w1000dp-h700dp")
    fun `a streaming row's details pane stays open as its response commits after the preview ends`() {
        val trace = TraceState()
        val renderer = TraceRenderer()
        val active = Activity(turn = Turn.ACTIVE)
        val asked = listOf(input("1", "Read the notes"))
        fun render(events: List<Event>, preview: Preview?) =
            trace.update(renderer.render(ConversationState(null, active, events, emptyList(), emptyList()), preview))
        render(asked, preview("1", PreviewBlock(0, "text", text = "The notes")))
        trace.selected = "preview:1:0"
        val beside = mutableListOf<Boolean>()
        show(trace, onBeside = { beside += it })
        compose.onNodeWithText("Raw events").assertDoesNotExist()

        compose.runOnIdle { render(asked, null) }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Close details").assertIsDisplayed()

        compose.runOnIdle { render(asked + response("2", text("The notes say hello")), null) }
        compose.waitForIdle()
        compose.onNodeWithText("The notes say hello").assertIsDisplayed()
        compose.onNodeWithText("Raw events").assertIsDisplayed()
        assertEquals(listOf(true), beside)
    }

    @Test
    @Config(qualifiers = "w1000dp-h700dp")
    fun `back closes the details pane before it leaves Trace`() {
        val trace = TraceState()
        trace.rows = traceRows(listOf(input("1", "Read the notes")))
        trace.selected = "event:1"
        var screenBacks = 0
        show(trace, onScreenBack = { screenBacks++ })

        compose.runOnIdle { back.onBackPressed() }
        compose.waitForIdle()
        assertNull(trace.selected)
        assertEquals(0, screenBacks)

        compose.runOnIdle { back.onBackPressed() }
        compose.waitForIdle()
        assertEquals(1, screenBacks)
    }

    @Test
    fun `a call that created agents counts them and opens its Subagents screen from its details`() {
        val trace = TraceState()
        trace.rows = traceRows(listOf(response("2", call("a"))), listOf(pending("a")), subagents = mapOf("a" to 3))
        trace.selected = "tool:a"
        show(trace)

        compose.onNodeWithContentDescription("Tool call · read · Running · public/render.js · 3 subagents").assertIsDisplayed()
        compose.onNodeWithText("Tool call · Running").assertIsDisplayed()
        val subagents = compose.onNodeWithContentDescription("Subagents")
        subagents.assert(SemanticsMatcher("is labelled with the count") { it.config[SemanticsActions.OnClick].label == "Show the 3 subagents this call created" })
        subagents.performClick()
        assertEquals(listOf("a"), opened)
    }

    @Test
    fun `a call without agents offers no Subagents, and no details list agents`() {
        val trace = TraceState()
        trace.rows = traceRows(listOf(response("2", call("a")), result("3", "a")), subagents = mapOf("other" to 2))
        trace.selected = "tool:a"
        show(trace)

        compose.onNodeWithContentDescription("Tool call · read · Completed · public/render.js · Done").assertIsDisplayed()
        compose.onNodeWithContentDescription("Subagents").assertDoesNotExist()
        compose.onNodeWithText("subagent", substring = true).assertDoesNotExist()
    }

    @Test
    fun `a first subagent arriving while a call's details show leads to it there`() {
        val trace = TraceState()
        val events = listOf(response("2", call("a")))
        trace.rows = traceRows(events, listOf(pending("a")))
        trace.selected = "tool:a"
        show(trace)
        compose.onNodeWithContentDescription("Subagents").assertDoesNotExist()

        trace.rows = traceRows(events, listOf(pending("a")), subagents = mapOf("a" to 1))
        compose.waitForIdle()

        compose.onNodeWithContentDescription("Subagents").assertIsDisplayed().performClick()
        assertEquals(listOf("a"), opened)
    }

    @Test
    fun `one subagent is counted in the singular`() {
        val trace = TraceState()
        trace.rows = traceRows(listOf(response("2", call("a")), result("3", "a")), subagents = mapOf("a" to 1))
        show(trace)

        compose.onNodeWithContentDescription("1 subagent", substring = true).assertIsDisplayed()
    }

    @Test
    fun `a count arriving or growing leaves the row's height as it was`() {
        val trace = TraceState()
        val events = listOf(response("2", call("a")))
        trace.rows = traceRows(events, listOf(pending("a")))
        show(trace)
        val before = compose.onNodeWithContentDescription("Tool call", substring = true).fetchSemanticsNode().boundsInRoot

        trace.rows = traceRows(events, listOf(pending("a")), subagents = mapOf("a" to 1))
        compose.waitForIdle()
        val counted = compose.onNodeWithContentDescription("Tool call", substring = true).fetchSemanticsNode().boundsInRoot
        trace.rows = traceRows(events, listOf(pending("a")), subagents = mapOf("a" to 12))
        compose.waitForIdle()
        val grown = compose.onNodeWithContentDescription("Tool call", substring = true).fetchSemanticsNode().boundsInRoot

        assertEquals(before, counted)
        assertEquals(before, grown)
    }

    @Test
    fun `a large batch of completed calls leaves the running call being read in place`() {
        val trace = TraceState()
        trace.rows = traceRows(listOf(input("1", "First")))
        trace.running = (1..1000).map { BackgroundCall("$it", "read", "worker-$it", true) }
        trace.restore = ReadingPosition(end = false, key = "running:500")
        show(trace)
        val row = compose.onNodeWithContentDescription("worker-500 · Show call", substring = true)
        val list = compose.onNode(hasScrollToIndexAction())
        list.performTouchInput { down(center); moveBy(Offset(0f, 65f)) }
        val top = row.assertIsDisplayed().fetchSemanticsNode().positionInRoot
        trace.running = trace.running.drop(450)
        compose.waitForIdle()
        assertEquals(top, row.fetchSemanticsNode().positionInRoot)
        list.performTouchInput { cancel() }
        compose.waitForIdle()
        assertEquals(top, row.fetchSemanticsNode().positionInRoot)
    }

    @Test
    fun `opening while older history is loading observes the next page becoming available`() {
        val trace = TraceState()
        trace.rows = traceRows(listOf(input("10", "First")))
        val older = mutableStateOf(OlderHistory.Loading)
        var loads = 0
        compose.setContent { TraceList(trace, older.value, { 0 }, {}, {}, {}, { loads++ }, {}) }
        compose.waitForIdle()
        older.value = OlderHistory.Available
        compose.waitForIdle()
        assertEquals(1, loads)
    }

    @Test
    fun `running background calls show their count and no agents`() {
        val trace = TraceState()
        val events = listOf(response("2", call("a", async = true)))
        val tools = listOf(pending("a", async = true))
        trace.rows = traceRows(events, tools, subagents = mapOf("a" to 2))
        trace.running = backgroundCalls(events, tools, mapOf("a" to 2))
        show(trace)

        compose.onNodeWithContentDescription("read · public/render.js · 2 subagents · Show call").assertIsDisplayed()
        compose.onNodeWithContentDescription("Subagents").assertDoesNotExist()
    }

    @Test
    fun `a silent turn keeps the response and tool result and names the reason in Trace`() {
        val trace = TraceState()
        val response = response("1", text("Checking."), call("a"))
        val result = result("2", "a")
        val end = end("3", "tool_requested")
        trace.rows = traceRows(listOf(response, result, end))
        show(trace)

        assertEquals("Checking.", trace.rows.first().text)
        assertEquals(listOf(response, result), trace.rows[1].rawEvents())
        assertEquals(listOf(end), trace.rows.last().rawEvents())
        compose.onNodeWithContentDescription("Turn ended · Ended at tool’s request").assertIsDisplayed()
    }

    @Test
    fun `a refusal replaces the preview and opens to the provider message and model`() {
        val refusal = event("2", buildJsonObject {
            put("type", "turn_end")
            put("reason", "refused")
            put("message", "Request declined.")
            putJsonObject("provenance") { put("provider_id", "sandbox"); put("model_id", "scripted") }
            putJsonObject("usage") { put("input", 42); put("output", 0) }
        })
        val trace = TraceState()
        trace.rows = traceRows(listOf(refusal), preview = preview("1", PreviewBlock(0, "text", text = "Partial")))
        show(trace)

        assertEquals(listOf(refusal), trace.rows.single().rawEvents())
        compose.onNodeWithContentDescription("Turn ended · Request refused").performClick()
        compose.onNodeWithText("Request declined.").assertIsDisplayed()
        compose.onNodeWithText("scripted · Events 2").assertIsDisplayed()
    }

    @Test
    fun `Raw events shows a row's events as received, as pretty JSON titled by their cursors`() {
        val trace = TraceState()
        trace.rows = traceRows(listOf(response("2", call("a")), result("3", "a", text = "The notes say hello")))
        trace.selected = "tool:a"
        show(trace)

        compose.onNodeWithText("Raw events").performClick()
        // The JSON is written off the main thread.
        compose.waitUntil { compose.onAllNodesWithText("\"type\": \"tool_result\"", substring = true).fetchSemanticsNodes().isNotEmpty() }

        compose.onNodeWithText("Events 2, 3").assertIsDisplayed()
        compose.onNodeWithText("\"type\": \"tool_result\"", substring = true).assertIsDisplayed()
        compose.onNodeWithText("\"call_id\": \"a\"", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Copy events").assertIsDisplayed()
    }

    @Test
    fun `long text inside a value shows an excerpt until asked for all of it`() {
        compose.setContent {
            FleetTheme(lightColorScheme()) {
                ValueView(JsonObject(mapOf("log" to JsonPrimitive("x".repeat(13_000)), "status" to JsonPrimitive("ok"))))
            }
        }

        compose.onNodeWithText("x".repeat(12_000)).assertExists()
        compose.onNodeWithText("Show all 13,000 characters").performClick()
        compose.onNodeWithText("x".repeat(13_000)).assertExists()
    }

    @Test
    fun `selecting a row stops following new activity`() {
        val trace = TraceState()
        trace.rows = traceRows((1..40).map { input("$it", "Message $it") })
        show(trace)

        compose.onNodeWithContentDescription("Your message · Message 40").performClick()
        trace.selected = null
        trace.rows = traceRows((1..60).map { input("$it", "Message $it") })
        compose.waitForIdle()

        compose.onNodeWithContentDescription("Your message · Message 40").assertIsDisplayed()
        compose.onNodeWithContentDescription("Your message · Message 60").assertIsNotDisplayed()
    }

    @Test
    fun `revealing a call near the end keeps the selected row in view`() {
        val trace = TraceState()
        val events = (1..99).map { input("$it", "Message $it") } + response("100", call("a", async = true))
        trace.rows = traceRows(events)
        show(trace)
        trace.selected = "tool:a"
        trace.reveal = "tool:a"
        compose.waitForIdle()
        assertEquals(false, trace.position?.invoke()?.end)
        trace.rows = traceRows(events + (101..125).map { input("$it", "Message $it") })
        compose.waitForIdle()
        assertEquals(false, trace.position?.invoke()?.end)
    }

    @Test
    fun `history above an active drag keeps the same trace row in place`() {
        val trace = TraceState()
        val events = (201..300).map { input("$it", "Message $it") }
        trace.rows = traceRows(listOf(input("1", "Message 1")) + events)
        trace.restore = ReadingPosition(end = false, key = "event:204")
        show(trace)
        val list = compose.onNode(hasScrollToIndexAction())
        val row = compose.onNodeWithContentDescription("Your message · Message 204")
        list.performTouchInput { down(center); moveBy(Offset(0f, 65f)) }
        val before = row.getUnclippedBoundsInRoot()
        trace.rows = traceRows((1..200).map { input("$it", "Message $it") } + events)
        compose.waitForIdle()
        assertEquals(before, row.getUnclippedBoundsInRoot())
        list.performTouchInput { cancel() }
        compose.waitForIdle()
        assertEquals(before, row.getUnclippedBoundsInRoot())
    }

    @Test
    fun `Trace opens at the row it was asked to show`() {
        val trace = TraceState()
        val events = (1..80).map { input("$it", "Message $it") }
        trace.rows = traceRows(events)
        trace.restore = ReadingPosition(end = false, key = "event:5")
        show(trace)

        compose.onNodeWithContentDescription("Your message · Message 5").assertIsDisplayed()
    }

    @Test
    fun `an untitled agent is already named after its role`() {
        val roles = mapOf("reviewer" to "Code reviewer")
        val agent = ChildSummary(id = "2", parent = AgentParent("1", "a"), role = "reviewer")
        assertNull(linkRole(agent, roles))
        assertNull(linkRole(agent.copy(title = ""), roles))
        assertEquals("Code reviewer", linkRole(agent.copy(title = "Check auth"), roles))
        assertEquals("helper", linkRole(agent.copy(title = "Check auth", role = "helper"), roles))
        assertNull(linkRole(agent.copy(title = "Check auth", role = ""), roles))
    }

    @Test
    fun `agent links say whether an agent works, idles, has ended, waits or is stalled`() {
        val agent = ChildSummary(id = "2", parent = AgentParent("1", "a"), state = ChildState.Working)
        assertEquals(AgentLinkStatus.Working, agentLinkStatus(agent))
        assertEquals(AgentLinkStatus.Idle, agentLinkStatus(agent.copy(state = ChildState.Idle)))
        assertEquals(AgentLinkStatus.Ended, agentLinkStatus(agent.copy(state = ChildState.Ended)))
        assertEquals(AgentDot.Ended, agentDot(agent.copy(state = ChildState.Ended)))
        // A closing scope keeps the agent working or idle, interrupting, until its work stops.
        assertEquals(AgentLinkStatus.Interrupting, agentLinkStatus(agent.copy(interruptPending = true)))
        assertEquals(AgentLinkStatus.Interrupting, agentLinkStatus(agent.copy(state = ChildState.Idle, interruptPending = true)))
        val stalled = agent.copy(stalled = StallReason("tool_not_found", role = "helper", tool = "bash"))
        assertEquals(AgentLinkStatus.Stalled, agentLinkStatus(stalled))
        assertEquals(AgentLinkStatus.Waiting(1_000, 2), agentLinkStatus(stalled.copy(stalledUntil = 1_000, stalledDescendants = 2)))
        assertEquals(AgentLinkStatus.StalledBelow(3), agentLinkStatus(agent.copy(stalledDescendants = 3)))
        assertEquals(AgentDot.Stalled, agentDot(stalled))
        assertEquals(AgentDot.Busy, agentDot(stalled.copy(stalledUntil = 1_000)))
    }

    @Test
    fun `an ended agent reads ended though its interrupt is still pending`() {
        val agent = ChildSummary(id = "2", parent = AgentParent("1", "a"), state = ChildState.Ended, interruptPending = true)
        assertEquals(AgentLinkStatus.Ended, agentLinkStatus(agent))
        assertEquals(AgentDot.Ended, agentDot(agent))
    }

    @Test
    fun `stall reasons are worded from their kind and names`() {
        val resources = RuntimeEnvironment.getApplication().resources
        assertEquals(
            "Role “helper” uses tool “bash”, which doesn’t exist.",
            stallReason(resources, StallReason("tool_not_found", role = "helper", tool = "bash")),
        )
        assertEquals(
            "Model “gpt” is unavailable until then.",
            stallReason(resources, StallReason("model_error", model = "gpt"), until = "then"),
        )
        assertEquals(
            "A call to unknown tool “linear · create_issue” can’t be answered until its tool provider is fixed.",
            stallReason(resources, StallReason("unknown_tool_error", toolkit = "linear", alias = "create_issue")),
        )
        assertNull(stallReason(resources, StallReason("model_not_found", role = "helper")))
        assertNull(stallReason(resources, StallReason("future_kind", role = "helper")))
    }
}
