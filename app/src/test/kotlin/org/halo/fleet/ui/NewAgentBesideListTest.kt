package org.halo.fleet.ui

import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.material3.adaptive.layout.calculatePaneScaffoldDirective
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation3.runtime.NavBackStack
import org.halo.fleet.api.ConnectionState
import org.halo.fleet.api.Connectivity
import org.halo.fleet.api.SubscriptionStatus
import org.halo.fleet.sync.AgentList
import org.halo.fleet.sync.AgentListState
import org.halo.fleet.ui.agents.LocalClock
import org.halo.fleet.ui.agents.Section
import org.halo.fleet.ui.theme.FleetTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The new-agent page beside the list on a wide window with nothing open, with the real navigation. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = TABLET)
class NewAgentBesideListTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val list = AgentListState(AgentList().apply { page(SampleAgents.all) }.snapshot, complete = true, status = SubscriptionStatus.Live)
    private val backStack = NavBackStack<Destination>(Destination.AgentList)
    private val composerFocus = FocusRequester()
    private lateinit var back: OnBackPressedDispatcher

    private fun show() {
        compose.setContent {
            back = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            CompositionLocalProvider(LocalClock provides SampleAgents.clock) {
                FleetTheme(lightColorScheme()) { Navigation() }
            }
        }
        compose.waitForIdle()
    }

    /** The list and a new-agent page whose Send creates agent 7, as the signed-in app opens it. */
    @OptIn(ExperimentalMaterial3AdaptiveApi::class)
    @Composable
    private fun Navigation() {
        val twoPane = calculatePaneScaffoldDirective(currentWindowAdaptiveInfo()).maxHorizontalPartitions > 1
        AgentNavigation(
            backStack = backStack,
            list = list,
            roleTitles = SampleAgents.roleTitles,
            connection = ConnectionState(Connectivity.Stage.Live, null),
            section = Section.Ready,
            onChooseSection = {},
            onLoadSettled = {},
            onRetryConnection = {},
            onFocusNewAgent = { composerFocus.requestFocus() },
            agentScreen = { agent, _ -> Text("Agent ${agent.id}") },
            newAgent = {
                Column {
                    BasicTextField(remember { TextFieldState() }, Modifier.focusRequester(composerFocus).testTag("composer"))
                    Button(onClick = { backStack.openCreated("7", twoPane) }) { Text("Send") }
                }
            },
        )
    }

    @Test
    fun `with nothing open, the new-agent page shows beside the list without taking focus`() {
        show()
        compose.onNodeWithText("New agent").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back to agents", substring = true).assertDoesNotExist()
        compose.onNodeWithTag("composer").assertIsNotFocused()
        assertEquals(listOf(Destination.AgentList), backStack.toList())
    }

    @Test
    fun `New agent focuses the page beside the list instead of opening another`() {
        show()
        compose.onNodeWithContentDescription("New agent").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("composer").assertIsFocused()
        assertEquals(listOf(Destination.AgentList), backStack.toList())
    }

    @Test
    fun `with an agent open, New agent opens the page in its place`() {
        backStack.add(Destination.Agent(SampleAgents.READY))
        show()
        compose.onNodeWithContentDescription("New agent").performClick()
        compose.waitForIdle()
        assertEquals(listOf(Destination.AgentList, Destination.NewAgent), backStack.toList())
    }

    @Test
    fun `sending opens the created agent, and back returns to the new-agent page`() {
        show()
        compose.onNodeWithText("Send").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Agent 7").assertIsDisplayed()
        assertEquals(listOf(Destination.AgentList, Destination.Agent("7")), backStack.toList())

        compose.runOnUiThread { back.onBackPressed() }
        compose.waitForIdle()
        assertEquals(listOf(Destination.AgentList), backStack.toList())
        compose.onNodeWithText("Send").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = PHONE)
    fun `a phone shows the list alone, and New agent opens the page over it`() {
        show()
        compose.onNodeWithText("Send").assertDoesNotExist()
        compose.onNodeWithContentDescription("New agent").performClick()
        compose.waitForIdle()
        assertEquals(listOf(Destination.AgentList, Destination.NewAgent), backStack.toList())
        compose.onNodeWithText("Send").assertIsDisplayed()
    }
}

private const val PHONE = "w411dp-h891dp-xxhdpi"
private const val TABLET = "w1280dp-h800dp-xhdpi"
