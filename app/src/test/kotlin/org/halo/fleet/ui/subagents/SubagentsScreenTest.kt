package org.halo.fleet.ui.subagents

import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.performScrollToIndex
import org.halo.fleet.sync.AgentParent
import org.halo.fleet.sync.ChildState
import org.halo.fleet.sync.ChildSummary
import org.halo.fleet.ui.DetailChrome
import org.halo.fleet.ui.SampleAgents
import org.halo.fleet.ui.agents.LocalClock
import org.halo.fleet.ui.theme.FleetTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the Subagents screen tells screen readers, what its rows and buttons do, and how it holds still. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h800dp")
class SubagentsScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val opened = mutableListOf<String>()
    private var loads = 0
    private var rows by mutableStateOf(SampleSubagents.rows)

    private var parentTitle by mutableStateOf("Summarize customer feedback")
    private var scope by mutableStateOf<CallScope?>(null)
    private var showAll = 0

    private fun show() = compose.setContent { Screen() }

    @Composable
    private fun Screen() {
        val chrome = DetailChrome(
            listShowing = false,
            stalled = 0,
            connection = null,
            live = true,
            connectionDown = false,
            onBack = {},
            onRetryConnection = {},
            onOpenSubagent = { opened += it },
        )
        CompositionLocalProvider(LocalClock provides SampleAgents.clock) {
            FleetTheme(lightColorScheme()) {
                SubagentsContent(
                    rows = rows,
                    roleTitles = SampleAgents.roleTitles,
                    parentTitle = parentTitle,
                    chrome = chrome,
                    onLoad = { loads++ },
                    scope = scope,
                    onShowAll = { showAll++ },
                )
            }
        }
    }

    @Test
    fun `screen readers hear the pane, its title as a heading, and each subagent as one statement`() {
        show()

        val panes = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.PaneTitle)).fetchSemanticsNodes()
        assertEquals(listOf("Subagents of Summarize customer feedback"), panes.map { it.config[SemanticsProperties.PaneTitle] })
        compose.onNode(hasTextExactly("Subagents").and(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))).assertExists()
        compose.onNodeWithContentDescription("Back to Summarize customer feedback").assertExists()
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup)).assertDoesNotExist()
        compose.onNodeWithContentDescription("Check token service · Code reviewer · Stalled · Role “reviewer” uses tool “semgrep”, which doesn’t exist.").assertExists()
        compose.onNodeWithContentDescription("Researcher · 000003 · Interrupting… · 14m").assertExists()
        compose.onNodeWithContentDescription("Plan the migration · Assistant · 2 subagents stalled").assertExists()
    }

    @Test
    fun `a call's subagents name the call to screen readers, and its chip shows all of them`() {
        scope = CallScope("call_7", "linear · delegate", "Check auth")
        show()

        val panes = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.PaneTitle)).fetchSemanticsNodes()
        assertEquals(
            listOf("Subagents of Summarize customer feedback created by linear · delegate Check auth"),
            panes.map { it.config[SemanticsProperties.PaneTitle] },
        )
        compose.onNode(hasTextExactly("Subagents").and(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))).assertExists()
        val chip = compose.onNodeWithContentDescription("Created by linear · delegate Check auth")
        chip.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        chip.assert(SemanticsMatcher("is labelled Show all subagents") { it.config[SemanticsActions.OnClick].label == "Show all subagents" })

        chip.performClick()
        assertEquals(1, showAll)
    }

    @Test
    fun `a call this session has not shown is named by its ID`() {
        scope = CallScope("call_7")
        show()

        compose.onNodeWithContentDescription("Created by Call call_7").assertIsDisplayed()
    }

    @Test
    fun `all of an agent's subagents show no scope`() {
        show()

        compose.onNodeWithContentDescription("Created by", substring = true).assertDoesNotExist()
    }

    @Test
    fun `a row opens its subagent`() {
        show()

        compose.onNodeWithContentDescription("Check queries · Code reviewer · Working · 2m").performClick()

        assertEquals(listOf(SampleSubagents.working.first().id), opened)
    }

    @Test
    fun `the ended rows follow the live ones under a heading, which shows only with ended rows`() {
        rows = SubagentRows(SampleSubagents.working.take(2), SampleSubagents.ended.take(1), loaded = true)
        show()

        val heading = compose.onNode(hasTextExactly("Ended").and(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)))
        val lastLive = compose.onNode(hasContentDescription("Check token service ·", substring = true)).fetchSemanticsNode().boundsInRoot
        val headingBounds = heading.fetchSemanticsNode().boundsInRoot
        val firstEnded = compose.onNode(hasContentDescription("Check auth ·", substring = true)).fetchSemanticsNode().boundsInRoot
        assertTrue(lastLive.bottom <= headingBounds.top && headingBounds.bottom <= firstEnded.top)

        // With nothing live, the list starts with the heading.
        rows = SubagentRows(ended = SampleSubagents.ended.take(1), loaded = true)
        compose.waitForIdle()
        assertTrue(heading.fetchSemanticsNode().boundsInRoot.bottom <= compose.onNode(hasContentDescription("Check auth ·", substring = true)).fetchSemanticsNode().boundsInRoot.top)

        rows = SubagentRows(SampleSubagents.working.take(2), loaded = true)
        compose.waitForIdle()
        compose.onNodeWithText("Ended").assertDoesNotExist()
    }

    @Test
    fun `a subagent that ends moves under the heading`() {
        val first = child("3", ChildState.Working, 3)
        val second = child("2", ChildState.Working, 2)
        val ended = child("1", ChildState.Ended, 1)
        rows = SubagentRows(listOf(first, second), listOf(ended), loaded = true)
        show()

        rows = SubagentRows(listOf(second), listOf(first.copy(state = ChildState.Ended, since = NOW), ended), loaded = true)
        compose.waitForIdle()

        val heading = compose.onNode(hasTextExactly("Ended")).fetchSemanticsNode().boundsInRoot
        val moved = compose.onNode(hasContentDescription("Row 3 ·", substring = true)).fetchSemanticsNode().boundsInRoot
        val stayed = compose.onNode(hasContentDescription("Row 2 ·", substring = true)).fetchSemanticsNode().boundsInRoot
        assertTrue(stayed.bottom <= heading.top && heading.bottom <= moved.top)
    }

    @Test
    fun `everything read and nothing to show is one empty state`() {
        rows = SubagentRows(loaded = true)
        show()

        compose.onNodeWithText("No subagents").assertIsDisplayed()
        compose.onNodeWithText("Ended").assertDoesNotExist()
    }

    @Test
    @OptIn(ExperimentalTestApi::class)
    fun `coming back with a keyboard, focus returns to the subagent left`() {
        var showing by mutableStateOf(true)
        lateinit var inputMode: InputModeManager
        compose.setContent {
            inputMode = LocalInputModeManager.current
            val screens = rememberSaveableStateHolder()
            if (showing) screens.SaveableStateProvider("subagents") { Screen() }
        }
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        compose.onNode(hasScrollAction()).performScrollToNode(hasContentDescription("Check auth ·", substring = true))
        val row = compose.onNodeWithContentDescription("Check auth · Code reviewer · Ended · 6m")
        row.performSemanticsAction(SemanticsActions.RequestFocus)
        row.performKeyInput { pressKey(Key.Enter) }
        assertEquals(listOf(SampleSubagents.ended.first().id), opened)

        // The subagent opens over the list, and back returns to it.
        showing = false
        compose.waitForIdle()
        showing = true
        compose.waitForIdle()

        row.assertIsFocused()
    }

    @Test
    fun `Load more reads the next page, and waits while one loads`() {
        show()

        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Load more"))
        compose.onNodeWithText("Load more").performClick()
        assertEquals(1, loads)

        rows = rows.copy(loading = true)
        compose.onNodeWithText("Load more").assertIsNotEnabled()
    }

    @Test
    fun `two thousand subagents scroll, and rows moving above the reader leave the rows in view where they are`() {
        val children = (2_000 downTo 1).map { child("$it", ChildState.Working, it.toLong()) }
        rows = SubagentRows(children, loaded = true)
        show()

        compose.onNode(hasScrollAction()).performScrollToIndex(1_000)
        compose.waitForIdle()
        val reading = compose.onNode(hasContentDescription("Row 1000 ·", substring = true))
        val before = reading.fetchSemanticsNode().positionInRoot

        // The ten newest end and leave for rows not yet read, and a new one arrives at the top.
        rows = SubagentRows(listOf(child("3000", ChildState.Working, 3_000)) + children.drop(10), loaded = true)
        compose.waitForIdle()

        assertEquals(before, reading.fetchSemanticsNode().positionInRoot)
    }

    @Test
    fun `a list at its top stays there as subagents arrive`() {
        val children = (200 downTo 1).map { child("$it", ChildState.Working, it.toLong()) }
        rows = SubagentRows(children, loaded = true)
        show()

        rows = SubagentRows(listOf(child("300", ChildState.Working, 300)) + children, loaded = true)
        compose.waitForIdle()

        compose.onNode(hasContentDescription("Row 300 ·", substring = true)).assertIsDisplayed()
    }

    @Test
    fun `a reader's row stays in place when hundreds of rows above it go at once`() {
        val children = (2_000 downTo 1).map { child("$it", ChildState.Working, it.toLong()) }
        rows = SubagentRows(children, loaded = true)
        show()
        compose.onNode(hasScrollAction()).performScrollToIndex(1_000)
        compose.waitForIdle()
        val reading = compose.onNode(hasContentDescription("Row 1000 ·", substring = true))
        val before = reading.fetchSemanticsNode().positionInRoot

        rows = SubagentRows(children.drop(300), loaded = true)
        compose.waitForIdle()

        assertEquals(before, reading.fetchSemanticsNode().positionInRoot)
    }

    @Test
    fun `a row in view that moves to the end of the live rows leaves the rows after it where they are`() {
        val children = (200 downTo 1).map { child("$it", ChildState.Working, it.toLong()) }
        rows = SubagentRows(children, loaded = true)
        show()
        compose.onNode(hasScrollAction()).performScrollToIndex(60)
        compose.waitForIdle()
        val moving = children[60]
        val next = compose.onNode(hasContentDescription("${children[61].title} ·", substring = true))
        val before = next.fetchSemanticsNode().positionInRoot

        // The row at the top of the view goes idle, to the end of the live rows.
        rows = SubagentRows(children - moving + moving.copy(state = ChildState.Idle), loaded = true)
        compose.waitForIdle()

        assertEquals(before, next.fetchSemanticsNode().positionInRoot)
    }

    @Test
    fun `a reader's row above the heading stays in place as a live row above it ends`() {
        val live = (130 downTo 101).map { child("$it", ChildState.Working, it.toLong()) }
        val ended = (100 downTo 51).map { child("$it", ChildState.Ended, it.toLong()) }
        rows = SubagentRows(live, ended, loaded = true)
        show()
        // The last live row at the top, with the heading and ended rows under it.
        compose.onNode(hasScrollAction()).performScrollToIndex(live.lastIndex)
        compose.waitForIdle()
        val reading = compose.onNode(hasContentDescription("Row 101 ·", substring = true))
        val before = reading.fetchSemanticsNode().positionInRoot

        // The newest live row, out of view above, ends and joins the ended rows at their top.
        val ending = live.first()
        rows = SubagentRows(live.drop(1), listOf(ending.copy(state = ChildState.Ended, since = NOW)) + ended, loaded = true)
        compose.waitForIdle()

        assertEquals(before, reading.fetchSemanticsNode().positionInRoot)
    }

    @Test
    fun `after process death, the row left at the top returns there however many rows arrived above it`() {
        val live = (230 downTo 221).map { child("$it", ChildState.Working, it.toLong()) }
        val ended = (220 downTo 1).map { child("$it", ChildState.Ended, it.toLong()) }
        rows = SubagentRows(live, ended, loaded = true)
        val restoration = StateRestorationTester(compose)
        restoration.setContent { Screen() }
        // Ended row 120 at the top.
        compose.onNode(hasScrollAction()).performScrollToIndex(live.size + 1 + 100)
        compose.waitForIdle()
        val reading = compose.onNode(hasContentDescription("Row 120 ·", substring = true))
        val before = reading.fetchSemanticsNode().positionInRoot

        // The process dies, ten subagents start meanwhile, and the pages are read again.
        rows = SubagentRows(loading = true)
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        val started = (240 downTo 231).map { child("$it", ChildState.Working, it.toLong()) }
        rows = SubagentRows(started + live, ended, loaded = true)
        compose.waitForIdle()

        assertEquals(before, reading.fetchSemanticsNode().positionInRoot)
    }

    @Test
    fun `after process death, a list left at its top stays there as subagents arrive`() {
        val live = (30 downTo 1).map { child("$it", ChildState.Working, it.toLong()) }
        rows = SubagentRows(live, loaded = true)
        val restoration = StateRestorationTester(compose)
        restoration.setContent { Screen() }

        rows = SubagentRows(loading = true)
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        rows = SubagentRows(listOf(child("31", ChildState.Working, 31)) + live, loaded = true)
        compose.waitForIdle()

        compose.onNode(hasContentDescription("Row 31 ·", substring = true)).assertIsDisplayed()
    }

    @Test
    fun `pages read again after process death return to the place left`() {
        val children = (200 downTo 1).map { child("$it", ChildState.Working, it.toLong()) }
        rows = SubagentRows(children, loaded = true)
        val restoration = StateRestorationTester(compose)
        restoration.setContent { Screen() }
        compose.onNode(hasScrollAction()).performScrollToIndex(141)
        compose.waitForIdle()

        // The process dies, and the screen waits while its pages are read again.
        rows = SubagentRows(loading = true)
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        rows = SubagentRows(children, loaded = true)
        compose.waitForIdle()

        compose.onNode(hasContentDescription("Row 59 ·", substring = true)).assertIsDisplayed()
        compose.onNode(hasContentDescription("Row 200 ·", substring = true)).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w600dp-h320dp", fontScale = 2f)
    fun `Retry stays within reach in a short window with large text`() {
        rows = SubagentRows(failed = true)
        show()

        compose.onNodeWithText("Retry").performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun `the bar shows its title alone, and its way back and pane title name the agent as it is renamed`() {
        show()
        compose.onNodeWithText("Summarize customer feedback").assertDoesNotExist()
        compose.onNodeWithContentDescription("Back to Summarize customer feedback").assertExists()

        parentTitle = "Triage customer feedback"
        compose.waitForIdle()

        compose.onNodeWithContentDescription("Back to Triage customer feedback").assertExists()
        val panes = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.PaneTitle)).fetchSemanticsNodes()
        assertEquals(listOf("Subagents of Triage customer feedback"), panes.map { it.config[SemanticsProperties.PaneTitle] })
    }

    @Test
    fun `a list whose rows have all moved on reads on by itself, once each time, and not after a failure`() {
        rows = SubagentRows(loaded = true, more = true)
        show()
        compose.waitForIdle()

        assertEquals(1, loads)
        compose.onNodeWithText("Load more").assertDoesNotExist()
        compose.onNodeWithText("No subagents").assertDoesNotExist()

        // Nothing changes for the list, so nothing more is read.
        parentTitle = "Triage customer feedback"
        compose.waitForIdle()
        assertEquals(1, loads)

        // The page read held nothing to show either, so it reads the next.
        rows = rows.copy(loading = true)
        compose.waitForIdle()
        rows = rows.copy(loading = false, reads = 1)
        compose.waitForIdle()
        assertEquals(2, loads)

        // So too when a read ends before the screen draws it loading.
        rows = rows.copy(reads = 2)
        compose.waitForIdle()
        assertEquals(3, loads)

        // A failed read waits for Retry.
        rows = rows.copy(failed = true, reads = 3)
        compose.waitForIdle()
        assertEquals(3, loads)
        compose.onNodeWithText("Could not load subagents.").assertIsDisplayed()
        compose.onNodeWithText("Retry").performClick()
        assertEquals(4, loads)
    }

    private fun child(id: String, state: ChildState, order: Long) = ChildSummary(
        id = id,
        parent = AgentParent(SampleAgents.READY, "call"),
        role = "helper",
        title = "Row $id",
        state = state,
        since = NOW - order * 1_000,
        position = "${state.name.lowercase()}:$order:$id",
    )

    private fun hasTextExactly(text: String) = SemanticsMatcher.expectValue(SemanticsProperties.Text, listOf(androidx.compose.ui.text.AnnotatedString(text)))

    private companion object {
        const val NOW = 1796328000000L
    }
}
