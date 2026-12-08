package org.halo.fleet.ui.actions

import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.halo.fleet.sync.Inbox
import org.halo.fleet.ui.theme.FleetTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The status menu's items, and its snooze choices on a page of their own. */
@RunWith(RobolectricTestRunner::class)
class StatusMenuContentTest {

    @get:Rule
    val compose = createComposeRule()

    private val idle = StatusMenu(
        inbox = Inbox.PENDING, until = null, pinned = false, rename = true, pin = true,
        restore = false, settle = true, snooze = true, stopBackground = false, delete = true,
    )

    @Test
    fun `Snooze turns the menu to its choices, and back returns`() {
        val chosen = mutableListOf<MenuAction>()
        compose.setContent { FleetTheme(lightColorScheme()) { MenuContent(idle, focusFirst = false, onClose = {}, onChoose = { chosen += it }) } }

        compose.onNodeWithText("Snooze").performClick()
        compose.onNodeWithText("Settle").assertDoesNotExist()
        compose.onNodeWithText("Until tomorrow morning").assertExists()
        compose.onNodeWithContentDescription("Back").assertExists()

        compose.onNodeWithText("Snooze").performClick()
        compose.onNodeWithText("Until tomorrow morning").assertDoesNotExist()
        compose.onNodeWithText("Settle").performClick()

        compose.onNodeWithText("Snooze").performClick()
        compose.onNodeWithText("For three hours").performClick()
        assertEquals(listOf(MenuAction.Settle, MenuAction.SnoozeThreeHours), chosen)
    }

    @Test
    fun `the snooze choices give way when the agent can no longer snooze`() {
        var menu by mutableStateOf(idle)
        compose.setContent { FleetTheme(lightColorScheme()) { MenuContent(menu, focusFirst = false, onClose = {}, onChoose = {}) } }
        compose.onNodeWithText("Snooze").performClick()

        menu = menu.copy(inbox = Inbox.BUSY, settle = false, snooze = false)

        compose.onNodeWithText("For an hour").assertDoesNotExist()
        compose.onNodeWithText("Rename…").assertExists()
        compose.onNodeWithText("Snooze").assertDoesNotExist()
    }

    @Test
    fun `a subagent's menu offers its own subagents once it has some`() {
        val chosen = mutableListOf<MenuAction>()
        var menu by mutableStateOf(StatusMenu.viewOnly(trace = false))
        compose.setContent { FleetTheme(lightColorScheme()) { MenuContent(menu, focusFirst = false, onClose = {}, onChoose = { chosen += it }) } }
        compose.onNodeWithText("Show trace").assertExists()
        compose.onNodeWithText("Subagents").assertDoesNotExist()

        menu = StatusMenu.viewOnly(trace = false, subagents = true)
        compose.onNodeWithText("Subagents").performClick()

        assertEquals(listOf(MenuAction.ShowSubagents), chosen)
        compose.onNodeWithText("Rename…").assertDoesNotExist()
    }
}
