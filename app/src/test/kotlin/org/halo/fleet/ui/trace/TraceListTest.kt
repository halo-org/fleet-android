package org.halo.fleet.ui.trace

import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.halo.fleet.sync.AgentParent
import org.halo.fleet.sync.AgentSummary
import org.halo.fleet.sync.Inbox
import org.halo.fleet.sync.StallReason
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

/** How Trace opens rows, keeps them open and links to agents. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h700dp")
class TraceListTest {

    @get:Rule
    val compose = createComposeRule()

    private val images = BlobImages(fetch = { error("No images here") }, decoding = Dispatchers.Unconfined)
    private val opened = mutableListOf<String>()

    /** How many times each row has composed. */
    private val counts = mutableMapOf<String, Int>()

    // Made once, outside composition, so that it is the same lambda however often Trace recomposes.
    private val countingRow: @Composable (
        TraceRow, Boolean, BlobImages, Map<String, String>, (String) -> Unit, (String) -> Unit, (String) -> Unit, (TraceRow) -> Unit,
    ) -> Unit = { row, expanded, images, roleTitles, onToggle, onOpenAgent, onOpenImage, onRawEvents ->
        counts.merge(row.key, 1, Int::plus)
        TraceRowView(row, expanded, images, roleTitles, onToggle, onOpenAgent, onOpenImage, onRawEvents)
    }

    private fun show(trace: TraceState, roleTitles: Map<String, String> = emptyMap()) {
        compose.setContent {
            FleetTheme(lightColorScheme()) {
                TraceList(
                    trace = trace,
                    older = OlderHistory.None,
                    latestRequests = { 0 },
                    images = images,
                    roleTitles = roleTitles,
                    onToggleRow = { key -> trace.expanded = if (key in trace.expanded) trace.expanded - key else trace.expanded + key },
                    onOpenAgent = { opened += it },
                    onShowCall = {},
                    onRevealed = {},
                    onRetryChildren = {},
                    onLoadOlder = {},
                    onLeave = {},
                    rowContent = countingRow,
                )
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
    fun `opening a row recomposes that row and nothing else`() {
        val trace = TraceState()
        trace.rows = traceRows(listOf(input("1", "Read the notes"), response("2", call("a")), result("3", "a")))
        show(trace)
        val settled = counts.toMap()

        compose.onNodeWithContentDescription("Read the notes", substring = true).performClick()
        compose.waitForIdle()

        assertEquals(settled - "event:1", counts - "event:1")
        assertTrue(counts.getValue("event:1") > settled.getValue("event:1"))
    }

    @Test
    fun `an open row stays open while live updates change it and add rows`() {
        val trace = TraceState()
        val events = listOf(input("1", "Read the notes"), response("2", call("a", tool = "read")))
        trace.rows = traceRows(events, listOf(pending("a")))
        show(trace)

        compose.onNodeWithContentDescription("Tool call · read · Running · public/render.js", substring = true).performClick()
        compose.onNodeWithText("Running…").assertIsDisplayed()

        trace.rows = traceRows(events + result("3", "a", text = "The notes say hello") + end("4"))
        compose.waitForIdle()

        compose.onNodeWithText("The notes say hello").assertIsDisplayed()
        compose.onNodeWithText("Arguments").assertIsDisplayed()
        assertEquals(setOf("tool:a"), trace.expanded)
    }

    @Test
    fun `a call's agents link to them from its open row`() {
        val trace = TraceState()
        val child = AgentSummary(id = "20", parent = AgentParent("1", "a"), title = "Check auth", inbox = Inbox.BUSY)
        trace.rows = traceRows(listOf(response("2", call("a"))), listOf(pending("a")), children = listOf(child))
        trace.expanded = setOf("tool:a")
        show(trace)

        compose.onNodeWithContentDescription("Tool call · read · Running · public/render.js · 1 agent").assertIsDisplayed()
        compose.onNodeWithContentDescription("Check auth · Working", substring = true).performClick()
        assertEquals(listOf("20"), opened)
    }

    @Test
    fun `Raw events shows a row's events as received, as pretty JSON titled by their cursors`() {
        val trace = TraceState()
        trace.rows = traceRows(listOf(response("2", call("a")), result("3", "a", text = "The notes say hello")))
        trace.expanded = setOf("tool:a")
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
    fun `opening a row stops following new activity`() {
        val trace = TraceState()
        trace.rows = traceRows((1..40).map { input("$it", "Message $it") })
        show(trace)

        compose.onNodeWithContentDescription("Your message · Message 40").performClick()
        trace.rows = traceRows((1..60).map { input("$it", "Message $it") })
        compose.waitForIdle()

        compose.onNodeWithContentDescription("Your message · Message 40").assertIsDisplayed()
        compose.onNodeWithContentDescription("Your message · Message 60").assertIsNotDisplayed()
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
    fun `agent links and the running list name a titled agent's role`() {
        val trace = TraceState()
        val titled = AgentSummary(id = "20", role = "reviewer", parent = AgentParent("1", "a"), title = "Check auth", inbox = Inbox.BUSY)
        val untitled = AgentSummary(id = "100021", role = "reviewer", parent = AgentParent("1", "a"), inbox = Inbox.BUSY)
        val events = listOf(response("2", call("a", async = true)))
        val tools = listOf(pending("a", async = true))
        trace.rows = traceRows(events, tools, children = listOf(titled, untitled))
        trace.running = backgroundCalls(events, tools, listOf(titled, untitled))
        trace.expanded = setOf("tool:a")
        show(trace, roleTitles = mapOf("reviewer" to "Code reviewer"))

        // Once in the open row and once in the running list.
        assertEquals(2, compose.onAllNodesWithContentDescription("Check auth · Code reviewer · Working").fetchSemanticsNodes().size)
        assertEquals(2, compose.onAllNodesWithContentDescription("Code reviewer · 100021 · Working").fetchSemanticsNodes().size)
    }

    @Test
    fun `an untitled agent is already named after its role`() {
        val roles = mapOf("reviewer" to "Code reviewer")
        val agent = AgentSummary(id = "2", role = "reviewer")
        assertNull(linkRole(agent, roles))
        assertNull(linkRole(agent.copy(title = ""), roles))
        assertEquals("Code reviewer", linkRole(agent.copy(title = "Check auth"), roles))
        assertEquals("helper", linkRole(agent.copy(title = "Check auth", role = "helper"), roles))
        assertNull(linkRole(agent.copy(title = "Check auth", role = ""), roles))
    }

    @Test
    fun `agent links say whether an agent works, idles, waits or is stalled`() {
        val agent = AgentSummary(id = "2", inbox = Inbox.BUSY)
        assertEquals(AgentLinkStatus.Working, agentLinkStatus(agent))
        assertEquals(AgentLinkStatus.Idle, agentLinkStatus(agent.copy(inbox = Inbox.PENDING)))
        assertEquals(AgentLinkStatus.Interrupting, agentLinkStatus(agent.copy(interruptPending = true)))
        val stalled = agent.copy(stalled = StallReason("tool_not_found", role = "helper", tool = "bash"))
        assertEquals(AgentLinkStatus.Stalled, agentLinkStatus(stalled))
        assertEquals(AgentLinkStatus.Waiting(1_000, 2), agentLinkStatus(stalled.copy(stalledUntil = 1_000, stalledDescendants = 2)))
        assertEquals(AgentLinkStatus.StalledBelow(3), agentLinkStatus(agent.copy(stalledDescendants = 3)))
        assertEquals(AgentDot.Stalled, agentDot(stalled))
        assertEquals(AgentDot.Busy, agentDot(stalled.copy(stalledUntil = 1_000)))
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
