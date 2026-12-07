package org.halo.fleet.ui

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.material3.adaptive.layout.calculatePaneScaffoldDirective
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSerializable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.unit.DpRect
import org.halo.fleet.R
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.serialization.NavBackStackSerializer
import org.halo.fleet.api.ConnectionState
import org.halo.fleet.api.Connectivity
import org.halo.fleet.api.SubscriptionStatus
import org.halo.fleet.sync.AgentList
import org.halo.fleet.sync.AgentListState
import org.halo.fleet.ui.agents.LocalClock
import org.halo.fleet.ui.agents.Section
import org.halo.fleet.ui.theme.FleetTheme
import org.halo.fleet.ui.trace.TraceState
import org.halo.fleet.ui.trace.WithTraceDetails
import org.halo.fleet.ui.trace.input
import org.halo.fleet.ui.trace.traceRows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Hiding and showing the agent list beside the open screen, with the motion of the real navigation. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = LANDSCAPE_PHONE)
class ListToggleTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val list = AgentListState(AgentList().apply { page(SampleAgents.all) }.snapshot, complete = true, status = SubscriptionStatus.Offline)

    /** The open agent's Trace, whose selected row's details show beside or over it. */
    private val trace = TraceState().apply {
        showing = true
        rows = traceRows(listOf(input("1", "Read the notes")))
    }

    /** The toggle that Ctrl+B flips, as the signed-in app's shortcut does. */
    private lateinit var toggle: ListToggle

    /** Shows the list and [open] as the signed-in app does, on the current activity. */
    private fun show(vararg open: Destination) = compose.runOnUiThread {
        compose.activity.setContent { Navigation(*open) }
    }

    @OptIn(ExperimentalMaterial3AdaptiveApi::class)
    @androidx.compose.runtime.Composable
    private fun Navigation(vararg open: Destination) {
        val backStack = rememberSerializable(serializer = NavBackStackSerializer(Destination.serializer())) {
            NavBackStack(Destination.AgentList, *open)
        }
        val listToggle = rememberListToggle(backStack).also { toggle = it }
        val twoPane = calculatePaneScaffoldDirective(currentWindowAdaptiveInfo()).maxHorizontalPartitions > 1
        CompositionLocalProvider(LocalClock provides SampleAgents.clock) {
            FleetTheme(lightColorScheme()) {
                AgentNavigation(
                    backStack = backStack,
                    list = list,
                    roleTitles = SampleAgents.roleTitles,
                    connection = ConnectionState(Connectivity.Stage.Live, null),
                    section = Section.Ready,
                    onChooseSection = {},
                    onLoadSettled = {},
                    onRetryConnection = {},
                    listHidden = twoPane && listToggle.hidden,
                    onToggleList = if (twoPane) listToggle::toggle else null,
                    agentScreen = { agent, chrome ->
                        val beside = remember { BesideDetails { trace.selected = null } }
                        WithTraceDetails(
                            trace = trace,
                            images = SampleConversation.images,
                            roleTitles = emptyMap(),
                            onOpenAgent = {},
                            onClose = { trace.selected = null },
                            listMakesRoom = chrome.listMakesRoom,
                            onBeside = { chrome.onDetailsBeside(beside, it) },
                        ) {
                            DetailScreen(
                                title = "Agent ${agent.id}",
                                listShowing = chrome.listShowing,
                                stalled = chrome.stalled,
                                connection = chrome.connection,
                                live = chrome.live,
                                onBack = chrome.onBack,
                                onRetryConnection = chrome.onRetryConnection,
                                // A subagent's own way up, as its screen has.
                                navigationIcon = if (agent.id == SUBAGENT) {
                                    { IconButton(onClick = {}) { Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Back to parent") } }
                                } else {
                                    null
                                },
                            )
                        }
                    },
                    newAgent = { Text("Choose a role") },
                )
            }
        }
    }

    private fun tap(description: String) {
        compose.onNodeWithContentDescription(description, substring = true).performClick()
        compose.waitForIdle()
    }

    private fun assertListShowing() {
        compose.onNodeWithContentDescription("Hide agent list").assertIsDisplayed()
        compose.onNodeWithContentDescription("Show agent list", substring = true).assertDoesNotExist()
    }

    private fun assertListHidden() {
        compose.onNodeWithContentDescription("Show agent list", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Hide agent list").assertDoesNotExist()
    }

    private fun hideAndShowTwice(vararg open: Destination) {
        show(*open)
        compose.waitForIdle()
        repeat(2) {
            tap("Hide agent list")
            assertListHidden()
            tap("Show agent list")
            assertListShowing()
        }
    }

    @Test
    fun `hiding the list alone opens a new agent beside it`() {
        hideAndShowTwice()
        compose.onNodeWithText("Choose a role").assertIsDisplayed()
    }

    @Test
    fun `the list hides and shows beside an open agent`() = hideAndShowTwice(Destination.Agent(SampleAgents.READY))

    @Test
    fun `the list hides and shows beside the new-agent page`() = hideAndShowTwice(Destination.NewAgent)

    @Test
    @Config(qualifiers = WIDE_TABLET)
    fun `the list hides and shows beside an open agent on a wide tablet`() = hideAndShowTwice(Destination.Agent(SampleAgents.READY))

    /** The one toggle, whichever way it points. */
    private fun toggleBounds(): DpRect {
        compose.onAllNodesWithContentDescription("agent list", substring = true).assertCountEquals(1)
        return compose.onNodeWithContentDescription("agent list", substring = true).getBoundsInRoot()
    }

    /** Where the open screen's title and the list's Settings button are, while they show. */
    private fun panes(): List<Any> = listOf(
        compose.onNodeWithText("Agent ${SampleAgents.READY}").getBoundsInRoot(),
        compose.onAllNodesWithContentDescription("Settings").fetchSemanticsNodes().map { it.boundsInRoot },
    )

    /** Taps the toggle and checks that it stays put while the panes are partway through sliding. */
    private fun tapMidSlide(description: String, at: DpRect) {
        val before = panes()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription(description, substring = true).performClick()
        repeat(PARTWAY_FRAMES) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
        }
        assertEquals(at, toggleBounds())
        val partway = panes()
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertNotEquals("the panes have moved", before, partway)
        assertNotEquals("the panes are still moving", panes(), partway)
    }

    @Test
    @Config(qualifiers = WIDE_TABLET)
    fun `one toggle stays put while the list slides away and back`() {
        show(Destination.Agent(SampleAgents.READY))
        compose.waitForIdle()
        val shown = toggleBounds()

        tapMidSlide("Hide agent list", shown)
        assertListHidden()
        assertEquals(shown, toggleBounds())

        tapMidSlide("Show agent list", shown)
        assertListShowing()
        assertEquals(shown, toggleBounds())
    }

    @Test
    @Config(qualifiers = WIDE_TABLET)
    fun `a screen's own way back sits beside the toggle while the list is hidden`() {
        show(Destination.Agent(SampleAgents.READY), Destination.Agent(SUBAGENT))
        compose.waitForIdle()
        tap("Hide agent list")

        val toggle = toggleBounds()
        val up = compose.onNodeWithContentDescription("Back to parent").assertIsDisplayed().getBoundsInRoot()
        assertEquals(toggle.left + ListToggleSlotWidth, up.left)
        assertEquals(toggle.right - toggle.left, up.right - up.left)
        assertEquals(toggle.top, up.top)
        assertEquals(toggle.bottom, up.bottom)
        // The toggle lines up with the bar's title.
        val title = compose.onNodeWithText("Agent $SUBAGENT").getBoundsInRoot()
        assertEquals(((toggle.top + toggle.bottom) / 2).value, ((title.top + title.bottom) / 2).value, 0.5f)
    }

    @Test
    @Config(qualifiers = WIDE_TABLET)
    fun `the toggle comes first to the keyboard, then the list`() {
        show(Destination.Agent(SampleAgents.READY))
        compose.waitForIdle()
        val toggle = compose.onNodeWithContentDescription("Hide agent list")
        toggle.performSemanticsAction(SemanticsActions.RequestFocus)
        toggle.assertIsFocused()

        toggle.performKeyInput { pressKey(Key.Tab) }
        compose.onNodeWithContentDescription("Settings").assertIsFocused()
        compose.onNode(isFocused()).performKeyInput {
            withKeyDown(Key.ShiftLeft) { pressKey(Key.Tab) }
        }
        toggle.assertIsFocused()
    }

    @Test
    @Config(qualifiers = PHONE)
    fun `phones have no toggle, only the way back`() {
        show(Destination.Agent(SampleAgents.READY))
        compose.waitForIdle()
        compose.onAllNodesWithContentDescription("agent list", substring = true).assertCountEquals(0)
        compose.onNodeWithContentDescription("Back to agents", substring = true).assertIsDisplayed()
    }

    @Test
    fun `a hidden list stays hidden through rotation, and a narrow window shows the screen alone`() {
        show(Destination.Agent(SampleAgents.READY))
        compose.waitForIdle()
        tap("Hide agent list")

        rotateTo(SMALL_LANDSCAPE)
        compose.onNodeWithContentDescription("Back to agents", substring = true).assertIsDisplayed()

        rotateTo(LANDSCAPE_PHONE)
        assertListHidden()
        tap("Show agent list")
        assertListShowing()
    }

    @Test
    fun `the list steps aside while Trace details show beside an agent, and showing it closes them`() {
        show(Destination.Agent(SampleAgents.READY))
        compose.waitForIdle()

        compose.runOnIdle { trace.selected = "event:1" }
        compose.waitForIdle()
        assertListHidden()
        compose.onNodeWithContentDescription("Close details").assertIsDisplayed()

        tap("Show agent list")
        assertNull(trace.selected)
        assertListShowing()
    }

    @Test
    fun `showing a hidden list beside Trace details closes them in one tap`() {
        show(Destination.Agent(SampleAgents.READY))
        compose.waitForIdle()
        tap("Hide agent list")
        compose.runOnIdle { trace.selected = "event:1" }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Close details").assertIsDisplayed()

        tap("Show agent list")
        assertNull(trace.selected)
        assertListShowing()
    }

    @Test
    fun `Ctrl+B showing a hidden list beside Trace details closes them too`() {
        show(Destination.Agent(SampleAgents.READY))
        compose.waitForIdle()
        tap("Hide agent list")
        compose.runOnIdle { trace.selected = "event:1" }
        compose.waitForIdle()

        compose.runOnIdle { toggle.toggle() }
        compose.waitForIdle()
        assertNull(trace.selected)
        assertListShowing()
    }

    @Test
    @Config(qualifiers = WIDE_TABLET)
    fun `showing a hidden list on a wide tablet keeps Trace details open`() {
        show(Destination.Agent(SampleAgents.READY))
        compose.waitForIdle()
        tap("Hide agent list")
        compose.runOnIdle { trace.selected = "event:1" }
        compose.waitForIdle()

        tap("Show agent list")
        assertListShowing()
        compose.onNodeWithContentDescription("Close details").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = WIDE_TABLET)
    fun `a wide tablet shows the list, Trace and its details side by side`() {
        show(Destination.Agent(SampleAgents.READY))
        compose.waitForIdle()

        compose.runOnIdle { trace.selected = "event:1" }
        compose.waitForIdle()
        assertListShowing()
        compose.onNodeWithContentDescription("Close details").assertIsDisplayed()
    }

    private fun rotateTo(qualifiers: String) {
        RuntimeEnvironment.setQualifiers(qualifiers)
        compose.activityRule.scenario.recreate()
        show(Destination.Agent(SampleAgents.READY))
        compose.waitForIdle()
    }
}

private const val LANDSCAPE_PHONE = "w915dp-h412dp-land-xxhdpi"
private const val SMALL_LANDSCAPE = "w780dp-h360dp-land"
private const val WIDE_TABLET = "w1280dp-h800dp-xhdpi"
private const val PHONE = "w411dp-h891dp-xxhdpi"

/** Any agent's screen with its own way up, as a subagent's has. */
private const val SUBAGENT = "100000000000000000000000000000000099"

/** Partway through the panes' slide. */
private const val PARTWAY_FRAMES = 8
