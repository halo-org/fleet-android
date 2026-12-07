package org.halo.fleet.ui.agents

import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.graphics.toPixelMap
import org.junit.Assert.assertNotEquals
import org.halo.fleet.sync.Inbox
import org.halo.fleet.ui.theme.FleetTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** How the agent list's navigation bar switches between sections. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h800dp")
class AgentListPaneTest {

    @get:Rule
    val compose = createComposeRule()

    private var section by mutableStateOf(Section.Ready)
    private lateinit var back: OnBackPressedDispatcher

    private val rows = (1..40).map { AgentRowModel("$it", "Agent $it", "Assistant", Inbox.PENDING, 0L) }

    private fun show(working: Int = 0, snoozed: Int = 0, handlesBack: Boolean = true) {
        val content = AgentListContent(
            pinned = emptyList(), agents = rows, empty = null, working = working, snoozed = snoozed, stalled = 0,
            loadMore = false, loadingMore = false, settledFailed = false,
        )
        compose.setContent {
            back = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            FleetTheme(lightColorScheme()) {
                AgentListPane(
                    content = content, section = section, openAgent = null, connection = null, live = true,
                    onChooseSection = { section = it }, onOpenAgent = {}, onNewAgent = {}, onLoadSettled = {},
                    onRetryConnection = {}, onOpenSettings = {}, handlesBack = handlesBack,
                )
            }
        }
    }

    private val tab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)

    private fun item(label: String) = compose.onNode(hasText(label) and tab)

    @Test
    fun `choosing an item shows its section, and choosing it again keeps it`() {
        show()
        item("Ready").assertIsSelected()

        item("Snoozed").performClick()
        compose.waitForIdle()
        assertEquals(Section.Snoozed, section)
        item("Snoozed").assertIsSelected()
        item("Ready").assertIsNotSelected()

        item("Snoozed").performClick()
        compose.waitForIdle()
        assertEquals(Section.Snoozed, section)
    }

    @Test
    fun `back from another section returns to Ready`() {
        show()
        item("Settled").performClick()
        compose.waitForIdle()

        compose.runOnIdle { back.onBackPressed() }
        compose.waitForIdle()

        assertEquals(Section.Ready, section)
        item("Ready").assertIsSelected()
    }

    /** Starts a back gesture and moves it halfway. */
    private fun swipe() {
        compose.runOnIdle { back.dispatchOnBackStarted(BackEventCompat(0f, 400f, 0f, BackEventCompat.EDGE_LEFT)) }
        compose.runOnIdle { back.dispatchOnBackProgressed(BackEventCompat(0f, 400f, 0.5f, BackEventCompat.EDGE_LEFT)) }
        compose.waitForIdle()
    }

    @Test
    fun `a back gesture from another section returns to Ready, unless cancelled`() {
        section = Section.Snoozed
        show()

        swipe()
        compose.runOnIdle { back.dispatchOnBackCancelled() }
        compose.waitForIdle()
        assertEquals(Section.Snoozed, section)

        swipe()
        compose.runOnIdle { back.onBackPressed() }
        compose.waitForIdle()
        assertEquals(Section.Ready, section)
        item("Ready").assertIsSelected()
    }

    @Test
    fun `back is left to the screen over the list`() {
        section = Section.Working
        show(handlesBack = false)

        compose.runOnIdle { back.onBackPressed() }
        compose.waitForIdle()

        assertEquals(Section.Working, section)
    }

    @Test
    fun `choosing the section showing scrolls its list to the top`() {
        show()
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(30)
        compose.onNodeWithText("Agent 1").assertIsNotDisplayed()

        item("Ready").performClick()
        compose.waitForIdle()

        assertEquals(Section.Ready, section)
        compose.onNodeWithText("Agent 1").assertIsDisplayed()
    }

    @Test
    fun `Working and Snoozed show their counts as badges`() {
        show(working = 3, snoozed = 12)

        item("Working").assert(hasText("3"))
        item("Snoozed").assert(hasText("12"))
        item("Ready").assert(!hasText("3") and !hasText("12"))
    }

    @Test
    fun `an empty section has no badge`() {
        show(working = 0, snoozed = 2)

        item("Working").assert(!hasText("0"))
        item("Snoozed").assert(hasText("2"))
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `the bar's scrolled tint clears when another section opens at its top`() {
        show()
        fun barColor() = compose.onNodeWithContentDescription("Settings").captureToImage().toPixelMap()[1, 1]

        val clear = barColor()
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(20)
        compose.waitForIdle()
        assertNotEquals(clear, barColor())

        item("Settled").performClick()
        compose.waitForIdle()
        assertEquals(clear, barColor())
    }
}
