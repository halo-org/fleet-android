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
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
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
import androidx.compose.ui.test.performScrollToIndex
import org.halo.fleet.sync.AgentParent
import org.halo.fleet.sync.ChildState
import org.halo.fleet.sync.ChildSummary
import org.halo.fleet.ui.DetailChrome
import org.halo.fleet.ui.SampleAgents
import org.halo.fleet.ui.agents.LocalClock
import org.halo.fleet.ui.theme.FleetTheme
import org.junit.Assert.assertEquals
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
    private val loads = mutableListOf<SubagentView>()
    private var view by mutableStateOf(SubagentView.Live)
    private var live by mutableStateOf(SampleSubagents.live)
    private var ended by mutableStateOf(SampleSubagents.endedRows)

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
                    view = view,
                    live = live,
                    ended = ended,
                    roleTitles = SampleAgents.roleTitles,
                    parentTitle = parentTitle,
                    chrome = chrome,
                    onChooseView = { view = it },
                    onLoad = { loads += it },
                    scope = scope,
                    onShowAll = { showAll++ },
                )
            }
        }
    }

    @Test
    fun `screen readers hear the pane, the views as tabs, and each subagent as one statement`() {
        show()

        val panes = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.PaneTitle)).fetchSemanticsNodes()
        assertEquals(listOf("Subagents of Summarize customer feedback"), panes.map { it.config[SemanticsProperties.PaneTitle] })
        compose.onNode(hasTextExactly("Subagents").and(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))).assertExists()
        compose.onNodeWithContentDescription("Back to Summarize customer feedback").assertExists()
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab).and(hasTextExactly("Live"))).assertIsSelected()
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab).and(hasTextExactly("Ended"))).assertIsNotSelected()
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
    fun `a row opens its subagent, and Ended shows when chosen`() {
        show()

        compose.onNodeWithContentDescription("Check queries · Code reviewer · Working · 2m").performClick()
        compose.onNodeWithText("Ended").performClick()
        compose.waitForIdle()

        assertEquals(listOf(SampleSubagents.working.first().id), opened)
        assertEquals(SubagentView.Ended, view)
        compose.onNodeWithContentDescription("Check auth · Code reviewer · Ended · 6m").assertExists()
    }

    @Test
    fun `Load more reads the shown view's next page, and waits while one loads`() {
        show()

        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Load more"))
        compose.onNodeWithText("Load more").performClick()
        assertEquals(listOf(SubagentView.Live), loads)

        live = live.copy(loading = true)
        compose.onNodeWithText("Load more").assertIsNotEnabled()
    }

    @Test
    fun `two thousand subagents scroll, and rows moving above the reader leave the rows in view where they are`() {
        val rows = (2_000 downTo 1).map { child("$it", ChildState.Working, it.toLong()) }
        live = SubagentRows(rows, loaded = true)
        show()

        compose.onNode(hasScrollAction()).performScrollToIndex(1_000)
        compose.waitForIdle()
        val reading = compose.onNode(hasContentDescription("Row 1000 ·", substring = true))
        val before = reading.fetchSemanticsNode().positionInRoot

        // The ten newest end and leave Live, and a new one arrives at the top.
        live = SubagentRows(listOf(child("3000", ChildState.Working, 3_000)) + rows.drop(10), loaded = true)
        compose.waitForIdle()

        assertEquals(before, reading.fetchSemanticsNode().positionInRoot)
    }

    @Test
    fun `a list at its top stays there as subagents arrive`() {
        val rows = (200 downTo 1).map { child("$it", ChildState.Working, it.toLong()) }
        live = SubagentRows(rows, loaded = true)
        show()

        live = SubagentRows(listOf(child("300", ChildState.Working, 300)) + rows, loaded = true)
        compose.waitForIdle()

        compose.onNode(hasContentDescription("Row 300 ·", substring = true)).assertIsDisplayed()
    }

    @Test
    fun `a reader's row stays in place when hundreds of rows above it go at once`() {
        val rows = (2_000 downTo 1).map { child("$it", ChildState.Working, it.toLong()) }
        live = SubagentRows(rows, loaded = true)
        show()
        compose.onNode(hasScrollAction()).performScrollToIndex(1_000)
        compose.waitForIdle()
        val reading = compose.onNode(hasContentDescription("Row 1000 ·", substring = true))
        val before = reading.fetchSemanticsNode().positionInRoot

        live = SubagentRows(rows.drop(300), loaded = true)
        compose.waitForIdle()

        assertEquals(before, reading.fetchSemanticsNode().positionInRoot)
    }

    @Test
    fun `a row in view that moves to the other end of Live leaves the rows after it where they are`() {
        val rows = (200 downTo 1).map { child("$it", ChildState.Working, it.toLong()) }
        live = SubagentRows(rows, loaded = true)
        show()
        compose.onNode(hasScrollAction()).performScrollToIndex(60)
        compose.waitForIdle()
        val moving = rows[60]
        val next = compose.onNode(hasContentDescription("${rows[61].title} ·", substring = true))
        val before = next.fetchSemanticsNode().positionInRoot

        // The row at the top of the view goes idle, to the end of Live.
        live = SubagentRows(rows - moving + moving.copy(state = ChildState.Idle), loaded = true)
        compose.waitForIdle()

        assertEquals(before, next.fetchSemanticsNode().positionInRoot)
    }

    @Test
    fun `pages read again after process death return to the place left`() {
        val rows = (200 downTo 1).map { child("$it", ChildState.Working, it.toLong()) }
        live = SubagentRows(rows, loaded = true)
        val restoration = StateRestorationTester(compose)
        restoration.setContent { Screen() }
        compose.onNode(hasScrollAction()).performScrollToIndex(141)
        compose.waitForIdle()

        // The process dies, and the screen waits while its pages are read again.
        live = SubagentRows(loading = true)
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        live = SubagentRows(rows, loaded = true)
        compose.waitForIdle()

        compose.onNode(hasContentDescription("Row 59 ·", substring = true)).assertIsDisplayed()
        compose.onNode(hasContentDescription("Row 200 ·", substring = true)).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w600dp-h320dp", fontScale = 2f)
    fun `Retry stays within reach in a short window with large text`() {
        live = SubagentRows(failed = true)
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
    fun `a view whose rows have all moved on reads on by itself, once each time, and not after a failure`() {
        live = SubagentRows(loaded = true, more = true)
        show()
        compose.waitForIdle()

        assertEquals(listOf(SubagentView.Live), loads)
        compose.onNodeWithText("Load more").assertDoesNotExist()
        compose.onNodeWithText("No live subagents").assertDoesNotExist()

        // Nothing changes for the view, so nothing more is read.
        ended = SubagentRows(loaded = true)
        compose.waitForIdle()
        assertEquals(listOf(SubagentView.Live), loads)

        // The page read held nothing for Live either, so it reads the next.
        live = live.copy(loading = true)
        compose.waitForIdle()
        live = live.copy(loading = false, reads = 1)
        compose.waitForIdle()
        assertEquals(2, loads.size)

        // So too when a read ends before the screen draws it loading.
        live = live.copy(reads = 2)
        compose.waitForIdle()
        assertEquals(3, loads.size)

        // A failed read waits for Retry.
        live = live.copy(failed = true, reads = 3)
        compose.waitForIdle()
        assertEquals(3, loads.size)
        compose.onNodeWithText("Could not load subagents.").assertIsDisplayed()
        compose.onNodeWithText("Retry").performClick()
        assertEquals(listOf(SubagentView.Live), loads.distinct())
        assertEquals(4, loads.size)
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
