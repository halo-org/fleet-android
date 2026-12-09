package org.halo.fleet.ui

import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasContentDescriptionExactly
import androidx.compose.ui.unit.dp
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.halo.fleet.sync.AgentSummary
import org.halo.fleet.sync.Inbox
import org.halo.fleet.sync.StallNotice
import org.halo.fleet.sync.StallStatus
import org.halo.fleet.ui.actions.MenuContent
import org.halo.fleet.ui.actions.StatusMenu
import org.halo.fleet.ui.agents.AgentListContent
import org.halo.fleet.ui.agents.AgentListPane
import org.halo.fleet.ui.agents.AgentRowModel
import org.halo.fleet.ui.agents.Section
import org.halo.fleet.ui.conversation.BlobImages
import org.halo.fleet.ui.conversation.ChatItem
import org.halo.fleet.ui.conversation.ChatState
import org.halo.fleet.ui.conversation.LoadState
import org.halo.fleet.ui.conversation.OlderHistory
import org.halo.fleet.ui.conversation.ReadingPosition
import org.halo.fleet.ui.conversation.StallNoticeBar
import org.halo.fleet.ui.newagent.NewAgentContent
import org.halo.fleet.ui.newagent.NewAgentPage
import org.halo.fleet.ui.newagent.RoleChooser
import org.halo.fleet.ui.newagent.SampleRoles
import org.halo.fleet.ui.newagent.chooserOrder
import org.halo.fleet.ui.theme.FleetTheme
import org.halo.fleet.ui.trace.ExcerptText
import org.halo.fleet.ui.trace.TraceList
import org.halo.fleet.ui.trace.TraceState
import org.halo.fleet.ui.trace.ValueView
import org.halo.fleet.ui.trace.WithTraceDetails
import org.halo.fleet.ui.trace.backgroundCalls
import org.halo.fleet.ui.trace.call
import org.halo.fleet.ui.trace.pending
import org.halo.fleet.ui.trace.response
import org.halo.fleet.ui.trace.traceRows
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Where keyboard focus goes when the control that has it moves, goes or reveals something. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h800dp")
class FocusTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var inputMode: InputModeManager

    private fun show(content: @Composable () -> Unit) {
        compose.setContent {
            inputMode = LocalInputModeManager.current
            FleetTheme(lightColorScheme(), content)
        }
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
    }

    private fun SemanticsNodeInteraction.focus() = performSemanticsAction(SemanticsActions.RequestFocus)

    @Test
    fun `a focused row that moves to a section not showing sends focus to that section's button`() {
        val first = AgentRowModel("1", "Draft the release notes", "Writer", Inbox.PENDING, 0)
        val second = AgentRowModel("2", "Check the build", "Builder", Inbox.PENDING, 0)
        var content by mutableStateOf(listContent(listOf(first, second), mapOf("1" to Section.Ready, "2" to Section.Ready)))
        show {
            AgentListPane(
                content = content, section = Section.Ready, openAgent = null,
                connection = null, live = true, onChooseSection = {}, onOpenAgent = {}, onNewAgent = {},
                onLoadSettled = {}, onRetryConnection = {}, onOpenSettings = {},
            )
        }
        compose.onNode(hasText("Draft the release notes") and hasClickAction()).focus()

        content = listContent(listOf(second), mapOf("1" to Section.Working, "2" to Section.Ready), working = 1)
        compose.waitForIdle()

        compose.onNode(hasText("Working") and hasText("1") and hasClickAction()).assertIsFocused()
    }

    @Test
    fun `a focused row that moves to Ready from another section sends focus to Ready's item`() {
        val row = AgentRowModel("1", "Draft the release notes", "Writer", Inbox.BUSY, 0)
        var content by mutableStateOf(listContent(listOf(row), mapOf("1" to Section.Working), working = 1))
        show {
            AgentListPane(
                content = content, section = Section.Working, openAgent = null,
                connection = null, live = true, onChooseSection = {}, onOpenAgent = {}, onNewAgent = {},
                onLoadSettled = {}, onRetryConnection = {}, onOpenSettings = {},
            )
        }
        compose.onNode(hasText("Draft the release notes") and hasClickAction()).focus()

        content = listContent(emptyList(), mapOf("1" to Section.Ready))
        compose.waitForIdle()

        compose.onNode(hasText("Ready") and hasClickAction()).assertIsFocused()
    }

    private fun listContent(rows: List<AgentRowModel>, sections: Map<String, Section>, working: Int = 0) = AgentListContent(
        pinned = emptyList(), agents = rows, empty = null, working = working, snoozed = 0, stalled = 0,
        loadMore = false, loadingMore = false, settledFailed = false, sections = sections,
    )

    @Test
    fun `the role chooser moves with Home and End, and typing on a role searches`() {
        var query by mutableStateOf("")
        show { RoleChooser(SampleRoles.all, selected = "assistant", query = query, onQueryChange = { query = it }, onChoose = {}) }
        val first = compose.onNode(hasText("Assistant", substring = true) and hasClickAction())
        first.focus()

        first.performKeyInput { pressKey(Key.MoveEnd) }
        compose.waitForIdle()
        val last = chooserOrder(SampleRoles.all).last().label
        compose.onNode(hasText(last, substring = true) and hasClickAction()).assertIsFocused()

        compose.onNode(isFocused()).performKeyInput { pressKey(Key.MoveHome) }
        compose.waitForIdle()
        first.assertIsFocused()

        first.performKeyInput { pressKey(Key.R) }
        compose.waitForIdle()
        assertEquals("r", query)
        compose.onNode(hasSetTextAction()).assertIsFocused()
    }

    @Test
    fun `a shown call comes into view, and a finished running call passes focus to the next`() {
        val trace = TraceState()
        val events = (1..40).map { org.halo.fleet.ui.trace.input("$it", "Message $it") } +
            response("41", call("a", path("a.txt"), async = true, tool = "fetch"), call("b", path("b.txt"), async = true, tool = "search"))
        val both = listOf(pending("a", async = true), pending("b", async = true))
        trace.rows = traceRows(events, both)
        trace.running = backgroundCalls(events, both)
        show { Trace(trace) }

        trace.reveal = "tool:a"
        compose.waitForIdle()
        compose.onNode(hasContentDescription("Tool call · fetch", substring = true) and hasClickAction()).assertIsDisplayed()

        compose.onNodeWithContentDescription("a.txt · Show call", substring = true).focus()
        val one = listOf(pending("b", async = true))
        trace.rows = traceRows(events, one)
        trace.running = backgroundCalls(events, one)
        compose.waitForIdle()
        compose.onNodeWithContentDescription("b.txt · Show call", substring = true).assertIsFocused()
    }

    @Test
    fun `Trace opened at a call from its subagent focuses the call's row`() {
        val trace = TraceState()
        trace.rows = traceRows((1..40).map { org.halo.fleet.ui.trace.input("$it", "Message $it") } + response("41", call("a", tool = "fetch")))
        trace.restore = ReadingPosition(end = false, key = "tool:a", focusRow = true)
        var opened by mutableStateOf(false)
        show { if (opened) Trace(trace) }
        opened = true
        compose.waitForIdle()

        compose.onNode(hasContentDescription("Tool call · fetch", substring = true) and hasClickAction()).assertIsFocused()
    }

    @Test
    fun `choosing a role gives focus back to the role button`() {
        var page by mutableStateOf<NewAgentPage>(NewAgentPage.Loading)
        val roles = SampleRoles.all
        page = NewAgentPage.Ready(roles.first(), roles, org.halo.fleet.form.FieldForm(emptyList()))
        show { NewAgentContent(page = page, onChoose = { name -> page = NewAgentPage.Ready(roles.first { it.name == name }, roles, org.halo.fleet.form.FieldForm(emptyList())) }, onRetry = {}) }
        val button = compose.onNode(hasContentDescription("Change role: ", substring = true))
        button.focus()

        button.performKeyInput { pressKey(Key.Enter) }
        compose.waitForIdle()
        compose.onNode(hasText(roles.last().label, substring = true) and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()

        compose.onNode(hasContentDescription("Change role: ${roles.last().label}")).assertIsFocused()
    }

    /** The options sheet shows these rows. That a stopped send opens it is the view model's, and tested there. */
    @Test
    fun `an option that stops a send focuses its row`() {
        val form = SampleRoles.form(SampleRoles.reviewer)
        show { org.halo.fleet.ui.form.FieldSettingRows(form) }
        compose.runOnIdle {
            (form.fields.single { it.name == "max_files" }.control as org.halo.fleet.form.TextControl).edit("900")
            form.read()
        }
        compose.waitForIdle()

        compose.onNode(hasText("Enter 500 or less.", substring = true) and hasClickAction()).assertIsFocused()
        compose.runOnIdle { assertEquals(null, form.focusRequest) }
    }

    @Test
    @Config(qualifiers = "w1000dp-h800dp")
    fun `coming back from a call's subagents gives focus back to Subagents in the details pane`() = subagentsReturn()

    @Test
    fun `coming back from a call's subagents gives focus back to Subagents in the details sheet`() = subagentsReturn()

    @Test
    fun `focus comes back to Subagents in the pane when the window widened while the subagents showed`() = subagentsReturn(widen = true)

    /**
     * Opens a call's subagents from its details by keyboard, and comes back to the details as the agent's screen
     * does, on a window that has grown wide enough for the details pane if asked to [widen] meanwhile.
     */
    private fun subagentsReturn(widen: Boolean = false) {
        val trace = TraceState()
        trace.rows = traceRows(listOf(response("2", call("a", path("a.txt"), tool = "delegate"))), listOf(pending("a")), subagents = mapOf("a" to 2L))
        trace.showing = true
        trace.selected = "tool:a"
        val opened = mutableListOf<String>()
        var showing by mutableStateOf(true)
        var wide by mutableStateOf(false)
        show {
            val screens = rememberSaveableStateHolder()
            if (showing) {
                screens.SaveableStateProvider("agent") {
                    WithTraceDetails(
                        modifier = if (wide) Modifier.requiredWidth(1000.dp) else Modifier,
                        trace = trace,
                        images = BlobImages(fetch = { error("No images") }, decoding = Dispatchers.Unconfined),
                        onOpenSubagents = { opened += it; showing = false },
                        onClose = { trace.selected = null },
                    ) { Trace(trace) }
                }
            }
        }
        val subagents = compose.onNode(hasContentDescriptionExactly("Subagents") and hasClickAction())
        subagents.focus()

        subagents.performKeyInput { pressKey(Key.Enter) }
        compose.waitForIdle()
        assertEquals(listOf("a"), opened)

        wide = widen
        showing = true
        compose.waitForIdle()
        assertEquals("tool:a", trace.selected)
        if (widen) compose.onNodeWithContentDescription("Close details").assertExists()
        compose.onNode(hasContentDescriptionExactly("Subagents") and hasClickAction()).assertIsFocused()
    }

    @Test
    @Config(qualifiers = "w1000dp-h800dp")
    fun `opening a row's details moves focus into them, and closing them gives it back to the row`() {
        val trace = TraceState()
        trace.rows = traceRows(listOf(response("2", call("a", path("a.txt"), tool = "fetch"))), listOf(pending("a")))
        trace.showing = true
        show {
            WithTraceDetails(
                trace = trace,
                images = BlobImages(fetch = { error("No images") }, decoding = Dispatchers.Unconfined),
                onOpenSubagents = {},
                onClose = { trace.selected = null },
            ) { Trace(trace) }
        }
        val row = compose.onNode(hasContentDescription("Tool call · fetch", substring = true) and hasClickAction())
        row.focus()

        row.performKeyInput { pressKey(Key.Enter) }
        compose.waitForIdle()
        assertEquals("tool:a", trace.selected)
        compose.onNodeWithContentDescription("Close details").assertIsFocused()

        compose.onNode(isFocused()).performKeyInput { pressKey(Key.Escape) }
        compose.waitForIdle()
        assertEquals(null, trace.selected)
        row.assertIsFocused()
    }

    @Test
    fun `on a phone, opening a row's details moves focus into their sheet, and closing it gives focus back to the row`() {
        val trace = TraceState()
        trace.rows = traceRows(listOf(response("2", call("a", path("a.txt"), tool = "fetch"))), listOf(pending("a")))
        trace.showing = true
        show {
            WithTraceDetails(
                trace = trace,
                images = BlobImages(fetch = { error("No images") }, decoding = Dispatchers.Unconfined),
                onOpenSubagents = {},
                onClose = { trace.selected = null },
            ) { Trace(trace) }
        }
        val row = compose.onNode(hasContentDescription("Tool call · fetch", substring = true) and hasClickAction())
        row.focus()

        row.performKeyInput { pressKey(Key.Enter) }
        compose.waitForIdle()
        assertEquals("tool:a", trace.selected)
        row.assertIsNotFocused()

        // Escape reaches the sheet only from within it.
        compose.onRoot().performKeyInput { pressKey(Key.Escape) }
        compose.waitForIdle()
        assertEquals(null, trace.selected)
        row.assertIsFocused()
    }

    private fun path(path: String) = JsonObject(mapOf("path" to JsonPrimitive(path)))

    @Composable
    private fun Trace(trace: TraceState, onLeave: (ReadingPosition) -> Unit = {}) {
        TraceList(
            trace = trace,
            older = OlderHistory.None,
            latestRequests = { 0 },
            onSelectRow = { trace.selected = it },
            onShowCall = {},
            onRevealed = { trace.reveal = null },
            onLoadOlder = {},
            onLeave = onLeave,
        )
    }

    @Test
    fun `the agent menu starts on its first item, goes to its ends with Home and End, and Tab closes it`() {
        var menu by mutableStateOf(
            StatusMenu(
                inbox = Inbox.PENDING, until = null, pinned = false, rename = true, pin = true,
                restore = false, settle = true, snooze = true, stopBackground = false, delete = true,
            ),
        )
        var closed = 0
        show { MenuContent(menu, focusFirst = true, onClose = { closed++ }, onChoose = {}) }
        compose.onNode(hasText("Rename…") and hasClickAction()).assertIsFocused()

        compose.onNode(isFocused()).performKeyInput { pressKey(Key.MoveEnd) }
        compose.waitForIdle()
        compose.onNode(hasText("Delete agent…") and hasClickAction()).assertIsFocused()
        compose.onNode(isFocused()).performKeyInput { pressKey(Key.MoveHome) }
        compose.waitForIdle()
        compose.onNode(hasText("Rename…") and hasClickAction()).assertIsFocused()

        compose.onNode(isFocused()).performKeyInput { pressKey(Key.Tab) }
        assertEquals(1, closed)

        // The focused item going away closes the menu too.
        menu = menu.copy(rename = false)
        compose.waitForIdle()
        assertEquals(2, closed)
    }

    @Test
    fun `Right turns the agent menu to its snooze choices and Left turns it back`() {
        val menu = StatusMenu(
            inbox = Inbox.PENDING, until = null, pinned = false, rename = true, pin = true,
            restore = false, settle = true, snooze = true, stopBackground = false, delete = true,
        )
        var closed = 0
        show { MenuContent(menu, focusFirst = true, onClose = { closed++ }, onChoose = {}) }
        compose.onNode(hasText("Snooze") and hasClickAction()).focus()

        compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionRight) }
        compose.waitForIdle()
        compose.onNode(hasText("For an hour") and hasClickAction()).assertIsFocused()
        compose.onNode(isFocused()).performKeyInput { pressKey(Key.MoveEnd) }
        compose.waitForIdle()
        compose.onNode(hasText("Choose a time…") and hasClickAction()).assertIsFocused()

        compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionLeft) }
        compose.waitForIdle()
        compose.onNode(hasText("Snooze") and hasClickAction()).assertIsFocused()
        compose.onNodeWithText("For an hour").assertDoesNotExist()
        assertEquals(0, closed)
    }

    @Test
    fun `Show all passes focus to the full text`() {
        show { ExcerptText("x".repeat(13_000), code = true) }
        val button = compose.onNodeWithText("Show all 13,000 characters")
        button.focus()

        button.performClick()
        compose.waitForIdle()

        compose.onNode(isFocused()).assertExists()
        compose.onNodeWithText("Show all 13,000 characters").assertDoesNotExist()
    }

    @Test
    fun `Show more passes focus to the first row it revealed`() {
        show { ValueView(JsonArray((1..60).map { JsonPrimitive("item $it") })) }
        val button = compose.onNodeWithText("Show more (10 left)")
        button.focus()

        button.performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()

        compose.onNode(isFocused() and hasAnyDescendant(hasText("item 51"))).assertExists()
    }

    @Test
    fun `the stall notice sends focus to the header as it goes, and back to Retry if it returns`() {
        val stall = StallStatus(StallNotice(own = true, below = 0, reason = null, until = null), retrying = false)
        var chat by mutableStateOf(ChatState(load = LoadState.Ready, history = listOf(ChatItem.UserMessage("event:1", "Hello", emptyList()))))
        chat.stall = stall
        show {
            DetailScreen(title = "Agent", listShowing = false, stalled = 0, connection = null, live = true, onBack = {}, onRetryConnection = {}) {
                val focus = rememberStallFocus(chat)
                chat.stall?.let { StallNoticeBar(it, {}, focus.modifier, focus.retry) }
            }
        }
        compose.onNodeWithText("Retry").focus()

        chat.stall = null
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Back to agents").assertIsFocused()

        chat.stall = stall
        compose.waitForIdle()
        compose.onNodeWithText("Retry").assertIsFocused()
        compose.onNodeWithContentDescription("Back to agents").assertIsNotFocused()
    }
}
