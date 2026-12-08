package org.halo.fleet.ui.usage

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasScrollToKeyAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeLeft
import org.halo.fleet.ui.theme.FleetTheme
import org.halo.fleet.ui.theme.fleetColorScheme
import org.halo.fleet.usage.Dimension
import org.halo.fleet.usage.Period
import org.halo.fleet.usage.UsageFilter
import org.halo.fleet.usage.UsageView
import org.halo.fleet.usage.modelKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What TalkBack reads on Usage, and what touching and its controls do. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h2000dp")
class UsageScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val done = mutableListOf<String>()
    private var shown by mutableStateOf<UsageState?>(null)

    private val actions = UsageActions(
        onBack = { done += "back" },
        onRefresh = { done += "refresh" },
        onPeriod = { done += "period $it" },
        onDimension = { done += "by $it" },
        onChoose = { done += "choose $it" },
        onClearFilter = { done += "clear" },
        onShowAll = { done += "all" },
        onToggleExact = { done += "exact" },
        onPull = { done += "pull" },
    )

    /** Shows [view], with each new view choosing its bars afresh, as the app does. */
    private fun show(view: UsageView, exact: Boolean = false) {
        shown = SampleUsage.state(view, exact = exact)
        compose.setContent {
            FleetTheme(fleetColorScheme(dark = false)) {
                shown?.let { UsageScreen(it, actions) }
            }
        }
    }

    /** The bar whose description starts with [time]. */
    private fun bar(time: String) = SemanticsMatcher("bar at $time") { node ->
        node.config.getOrElseNullable(SemanticsProperties.ContentDescription) { null }?.firstOrNull()?.startsWith(time) == true
    }

    /** Where bar [time] is, from bar [from]. */
    private fun offset(from: String, time: String): Offset {
        val a = compose.onNode(bar(from)).fetchSemanticsNode().boundsInRoot.center
        val b = compose.onNode(bar(time)).fetchSemanticsNode().boundsInRoot.center
        return b - a
    }

    private val week = SampleUsage.view(SampleUsage.data(Period.Week))

    @Test
    fun `the chart says what it shows, and each bar reads its figures, the last as so far`() {
        show(week)
        compose.onNodeWithContentDescription("Tokens by day. 7 of 7 days had usage.", substring = true).assertExists()
        compose.onNode(bar("Tue, Dec 8, so far, ")).assertExists()
        compose.onNode(bar("Wed, Dec 2, ")).assertIsNotSelected().performSemanticsAction(SemanticsActions.OnClick)
        compose.onNode(bar("Wed, Dec 2, ")).assertIsSelected()
        compose.onNodeWithContentDescription("62 million tokens. 61 million input", substring = true).assertExists()
    }

    @Test
    fun `exact figures are read exactly too`() {
        show(week, exact = true)
        compose.onNodeWithContentDescription("62,177,837 tokens. 61,424,401 input", substring = true).assertExists()
        compose.onNode(bar("Thu, Dec 3, 14,934,881 tokens, 27 calls, ")).assertExists()
    }

    @Test
    fun `a tap shows a bar, and a second tap puts it away`() {
        show(week)
        compose.onNode(bar("Mon, Dec 7, ")).performTouchInput { click(center) }
        compose.onNode(bar("Mon, Dec 7, ")).assertIsSelected()
        compose.onNode(bar("Mon, Dec 7, ")).performTouchInput { click(center) }
        compose.onNode(bar("Mon, Dec 7, ")).assertIsNotSelected()
        // A touch the system cancels is no tap.
        compose.onNode(bar("Mon, Dec 7, ")).performTouchInput {
            down(center)
            cancel()
        }
        compose.onNode(bar("Mon, Dec 7, ")).assertIsNotSelected()
    }

    @Test
    fun `sliding sideways follows the finger from its first move`() {
        show(week)
        val move = offset("Wed, Dec 2, ", "Mon, Dec 7, ")
        compose.onNode(bar("Wed, Dec 2, ")).performTouchInput {
            down(center)
            moveTo(center + move)
            up()
        }
        compose.onNode(bar("Mon, Dec 7, ")).assertIsSelected()
        compose.onNode(bar("Wed, Dec 2, ")).assertIsNotSelected()
    }

    @Test
    fun `bars still show after the chart is drawn again`() {
        show(week)
        compose.onNode(bar("Wed, Dec 2, ")).performTouchInput { click(center) }
        shown = SampleUsage.state(SampleUsage.view(SampleUsage.data(Period.Week), by = Dimension.Role))
        compose.waitForIdle()
        compose.onNode(bar("Mon, Dec 7, ")).performTouchInput { click(center) }
        compose.onNode(bar("Mon, Dec 7, ")).assertIsSelected()
    }

    @Test
    fun `tapping the total keeps the bar shown while its figures switch`() {
        show(week)
        compose.onNode(bar("Mon, Dec 7, ")).performTouchInput { click(center) }
        compose.onNodeWithContentDescription("62 million tokens. ", substring = true).performTouchInput { click(center) }
        assertEquals(listOf("exact"), done)
        compose.onNode(bar("Mon, Dec 7, ")).assertIsSelected()
        compose.onNodeWithText("Week").performTouchInput { click(center) }
        compose.onNode(bar("Mon, Dec 7, ")).assertIsNotSelected()
    }

    @Test
    fun `periods and dimensions are radio buttons, and rows choose a model`() {
        show(week)
        compose.onNodeWithText("Month").performClick()
        compose.onNodeWithText("Role").performClick()
        compose.onNodeWithContentDescription("gpt-5.2, ", substring = true).performClick()
        compose.onNodeWithContentDescription("Refresh").performClick()
        assertEquals(listOf("period Month", "by Role", "choose ${modelKey(SampleUsage.models[0])}", "refresh"), done)
    }

    @Test
    fun `a chosen model shows a chip that clears it, and no choice of dimension`() {
        val data = SampleUsage.data(Period.Week)
        show(SampleUsage.view(data, filter = UsageFilter(Dimension.Model, modelKey(SampleUsage.models[1]))))
        compose.onNodeWithText("Roles using claude-fable-5").assertExists()
        compose.onNodeWithText("Model").assertDoesNotExist()
        compose.onNodeWithContentDescription("Show all, not just claude-fable-5").performClick()
        assertEquals(listOf("clear"), done)
    }

    @Test
    fun `a period without usage says so, with no chart, and the chart returns with usage`() {
        show(week)
        shown = SampleUsage.state(SampleUsage.view(SampleUsage.data(Period.Week, empty = true)))
        compose.onNodeWithText("No usage").assertExists()
        compose.onNodeWithText("Fleet records usage from when it was updated to track it. Earlier use isn’t counted.").assertExists()
        compose.onNodeWithText("Tokens").assertDoesNotExist()
        compose.onNodeWithContentDescription("Tokens by day.", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Wed").assertDoesNotExist()
        shown = SampleUsage.state(week)
        compose.onNodeWithText("No usage").assertDoesNotExist()
        compose.onNodeWithContentDescription("Tokens by day. 7 of 7 days had usage.", substring = true).assertExists()
    }

    @Test
    fun `a role without usage in a period with other usage keeps its chip, and no chart`() {
        val day = SampleUsage.data(Period.Day)
        show(SampleUsage.view(day, filter = UsageFilter(Dimension.Role, "reviewer")))
        compose.onNodeWithText("None for reviewer in this period.").assertExists()
        compose.onNodeWithText("Tokens").assertDoesNotExist()
        compose.onNodeWithContentDescription("Tokens by hour.", substring = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Show all, not just reviewer").performClick()
        assertEquals(listOf("clear"), done)
        shown = SampleUsage.state(SampleUsage.view(day, by = Dimension.Role))
        compose.onNodeWithContentDescription("Tokens by hour.", substring = true).assertExists()
    }

    @Test
    fun `the first read shows the period, and says it is loading only once slow`() {
        shown = SampleUsage.state(null)
        compose.setContent {
            FleetTheme(fleetColorScheme(dark = false)) {
                shown?.let { UsageScreen(it, actions) }
            }
        }
        compose.onNodeWithText("Last 7 days").assertExists()
        compose.onNodeWithText("Loading…").assertDoesNotExist()
        compose.onNodeWithText("No usage").assertDoesNotExist()
        shown = SampleUsage.state(null, slow = true)
        compose.onNodeWithText("Loading…").assertExists()
        compose.onNodeWithText("Tokens").assertDoesNotExist()
    }

    @Test
    fun `pulling the page down reads it again, from the chart too, while sliding across the chart does not`() {
        show(week)
        compose.onNode(hasScrollToKeyAction()).performTouchInput { swipeDown(startY = top + 8f, endY = top + 600f) }
        compose.waitForIdle()
        assertEquals(listOf("pull"), done)
        done.clear()
        val chart = compose.onNodeWithContentDescription("Tokens by day.", substring = true)
        chart.performTouchInput { swipeLeft() }
        assertEquals(emptyList<String>(), done)
        chart.performTouchInput { swipeDown(endY = bottom + 400f) }
        compose.waitForIdle()
        assertEquals(listOf("pull"), done)
    }

    @Test
    fun `with a keyboard, Show all leaves focus on the first row it adds, where rows cannot be chosen too`() {
        val data = SampleUsage.data(Period.Month, modelCount = 7, roleCount = 12)
        val chosen = SampleUsage.view(data, filter = UsageFilter(Dimension.Model, modelKey(SampleUsage.models[0])))
        assertTrue(chosen.series.size > 10)
        shown = SampleUsage.state(chosen)
        lateinit var input: InputModeManager
        compose.setContent {
            input = LocalInputModeManager.current
            FleetTheme(fleetColorScheme(dark = false)) {
                shown?.let { UsageScreen(it, UsageActions({}, {}, {}, {}, {}, {}, onShowAll = { shown = shown!!.copy(showAll = true) }, onToggleExact = {})) }
            }
        }
        compose.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        compose.onNodeWithText("Show all ${chosen.series.size}").performClick()
        compose.onNode(hasScrollToKeyAction()).performScrollToIndex(12)
        compose.onNodeWithContentDescription("${chosen.series[8].name.name}, ", substring = true).assertIsFocused()
    }

    @Test
    fun `long lists show eight rows until Show all`() {
        show(SampleUsage.view(SampleUsage.data(Period.Week, modelCount = 7, roleCount = 12), by = Dimension.Role))
        compose.onNodeWithText("Show all 12").performClick()
        assertEquals(listOf("all"), done)
    }
}
