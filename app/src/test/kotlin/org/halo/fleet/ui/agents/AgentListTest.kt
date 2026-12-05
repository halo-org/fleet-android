package org.halo.fleet.ui.agents

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import org.halo.fleet.sync.Inbox
import org.halo.fleet.ui.theme.FleetTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** How the agent list recomposes its rows. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h800dp")
class AgentListTest {

    @get:Rule
    val compose = createComposeRule()

    private fun row(id: String, title: String = "Agent $id", inbox: String = Inbox.PENDING) =
        AgentRowModel(id = id, title = title, roleTitle = "Assistant", inbox = inbox, time = 0L)

    private fun listing(rows: List<AgentRowModel>) = AgentListContent(
        pinned = emptyList(),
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
                    onAgentActions = {},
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
}
