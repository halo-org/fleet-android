package org.halo.fleet.ui.agents

import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import org.halo.fleet.sync.Inbox
import org.halo.fleet.ui.theme.FleetTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** How the agent list shows and recomposes its rows. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h800dp")
class AgentListTest {

    @get:Rule
    val compose = createComposeRule()

    private fun row(id: String, title: String = "Agent $id", inbox: String = Inbox.PENDING) =
        AgentRowModel(id = id, title = title, roleTitle = "Assistant", inbox = inbox, time = 0L)

    private fun listing(rows: List<AgentRowModel>, pinned: List<AgentRowModel> = emptyList()) = AgentListContent(
        pinned = pinned,
        agents = rows,
        empty = null,
        working = 0,
        snoozed = 0,
        stalled = 0,
        loadMore = false,
        loadingMore = false,
        settledFailed = false,
    )

    /** How many times each row has composed. */
    private val counts = mutableMapOf<String, Int>()

    // Made once, outside composition, so that it is the same lambda however often the list recomposes.
    private val countingRow: @Composable (AgentRowModel, Boolean, () -> Unit, Modifier, (() -> Unit)?) -> Unit =
        { row, selected, onClick, modifier, onLongClick ->
            counts.merge(row.id, 1, Int::plus)
            AgentRow(row, selected, onClick, modifier, onLongClick)
        }

    private val quietMenu = RowMenu(available = { true }) { _, _, _, _ -> }

    @Test
    fun `a live update recomposes only the rows it changes`() {
        // Each update builds every row again, as the list's content does.
        val content = mutableStateOf(listing((1..5).map { row("$it") }))
        compose.setContent {
            FleetTheme(lightColorScheme()) {
                AgentLazyList(
                    content = content.value,
                    openAgent = "2",
                    returnTo = null,
                    listState = rememberLazyListState(),
                    bottom = 0.dp,
                    onOpenAgent = {},
                    onLoadSettled = {},
                    rowMenu = quietMenu,
                    onFocusedRowLeft = {},
                    rowContent = countingRow,
                )
            }
        }
        compose.waitForIdle()
        val settled = counts.toMap()

        // A new agent arrives at the top, and another is renamed.
        content.value = listing(listOf(row("6")) + (1..5).map { if (it == 3) row("3", title = "Renamed") else row("$it") })
        compose.waitForIdle()

        compose.onNodeWithText("Renamed").assertIsDisplayed()
        assertEquals(1, counts["6"])
        assertEquals(settled.getValue("3") + 1, counts["3"])
        assertEquals(settled - "3", counts - "3" - "6")
    }

    @Test
    fun `pinned rows say so without a heading`() {
        compose.setContent {
            FleetTheme(lightColorScheme()) {
                AgentLazyList(
                    content = listing(listOf(row("2")), pinned = listOf(row("1").copy(pinned = true))),
                    openAgent = null,
                    returnTo = null,
                    listState = rememberLazyListState(),
                    bottom = 0.dp,
                    onOpenAgent = {},
                    onLoadSettled = {},
                    rowMenu = null,
                    onFocusedRowLeft = {},
                )
            }
        }

        compose.onNodeWithText("Agent 1").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Ready, pinned"))
        compose.onNodeWithText("Agent 2").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Ready"))
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).assertCountEquals(0)
    }

    @Test
    fun `a long-press opens the row's menu while it is available, and closing it keeps the row`() {
        var available = false
        val menu = RowMenu(available = { available }) { agent, expanded, _, onClose ->
            if (expanded) Text("Menu of $agent", Modifier.clickable(onClick = onClose))
        }
        compose.setContent {
            FleetTheme(lightColorScheme()) {
                AgentLazyList(
                    content = listing(listOf(row("1"), row("2"))),
                    openAgent = null,
                    returnTo = null,
                    listState = rememberLazyListState(),
                    bottom = 0.dp,
                    onOpenAgent = {},
                    onLoadSettled = {},
                    rowMenu = menu,
                    onFocusedRowLeft = {},
                )
            }
        }

        compose.onNodeWithText("Agent 2").performTouchInput { longClick() }
        compose.onNodeWithText("Menu of 2").assertDoesNotExist()

        available = true
        compose.onNodeWithText("Agent 2").performTouchInput { longClick() }
        compose.onNodeWithText("Menu of 2").performClick()
        compose.onNodeWithText("Menu of 2").assertDoesNotExist()
        compose.onNodeWithText("Agent 2").assertIsDisplayed()
    }
}
