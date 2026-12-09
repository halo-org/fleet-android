package org.halo.fleet.ui

import android.provider.Settings
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.navigation3.runtime.NavBackStack
import org.halo.fleet.api.ConnectionState
import org.halo.fleet.api.Connectivity
import org.halo.fleet.api.SubscriptionStatus
import org.halo.fleet.sync.AgentList
import org.halo.fleet.sync.AgentListState
import org.halo.fleet.ui.agents.LocalClock
import org.halo.fleet.ui.agents.Section
import org.halo.fleet.ui.agents.agentListContent
import org.halo.fleet.ui.theme.FleetTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Open screens follow the app's state as it changes, without navigating, with the real navigation. */
@RunWith(RobolectricTestRunner::class)
class OpenScreenStateTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val withStalls = AgentListState(AgentList().apply { page(SampleAgents.all) }.snapshot, complete = true, status = SubscriptionStatus.Live)
    private val withoutStalls = AgentListState(AgentList().snapshot, complete = true, status = SubscriptionStatus.Live)

    private var connection by mutableStateOf(ConnectionState(Connectivity.Stage.Live, null))
    private var list by mutableStateOf(withStalls)
    private var roleTitles by mutableStateOf(mapOf("assistant" to "Assistant"))
    private var listHidden by mutableStateOf(false)
    private var unreachable by mutableStateOf(false)

    private lateinit var backStack: NavBackStack<Destination>
    private lateinit var back: OnBackPressedDispatcher

    private fun show(vararg open: Destination) {
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        backStack = NavBackStack(Destination.AgentList, *open)
        compose.setContent {
            back = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            CompositionLocalProvider(LocalClock provides SampleAgents.clock) {
                FleetTheme(lightColorScheme()) {
                    AgentNavigation(
                        backStack = backStack,
                        list = list,
                        roleTitles = roleTitles,
                        connection = connection,
                        section = Section.Ready,
                        onChooseSection = {},
                        onLoadSettled = {},
                        onRetryConnection = {},
                        listHidden = listHidden,
                        onToggleList = {},
                        agentScreen = { agent, chrome ->
                            val titles = roleTitles
                            Column {
                                Text("Agent ${agent.id}")
                                Text("Connection ${chrome.connection?.problem ?: "fine"}")
                                Text("Down ${chrome.connectionDown}")
                                Text("Stalled ${chrome.stalled}")
                                Text("List showing ${chrome.listShowing}")
                                Text("Role ${titles["assistant"]}")
                            }
                        },
                        newAgent = { Text("New agent page") },
                        settingsScreen = { Text("Unreachable $unreachable") },
                        roleScreen = { Text("Role page ${roleTitles["assistant"]}") },
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    private fun assertShows(text: String) {
        compose.onNodeWithText(text).assertExists()
    }

    private fun assertOpenAgentFollowsState() {
        show(Destination.Agent("1"))
        assertShows("Connection fine")
        assertShows("Down false")

        loseConnection()
        assertShows("Connection Lost")
        assertShows("Down true")

        assertShows("Stalled ${agentListContent(withStalls, Section.Ready, roleTitles, null).stalled}")
        list = withoutStalls
        compose.waitForIdle()
        assertShows("Stalled 0")

        roleTitles = mapOf("assistant" to "Helper")
        compose.waitForIdle()
        assertShows("Role Helper")
    }

    @Test
    @Config(qualifiers = PHONE)
    fun `an open agent on a phone follows the connection, stalls and role titles`() = assertOpenAgentFollowsState()

    @Test
    @Config(qualifiers = TABLET)
    fun `an open agent beside the list follows the connection, stalls and role titles`() {
        assertOpenAgentFollowsState()
        assertShows("List showing true")
        listHidden = true
        compose.waitForIdle()
        assertShows("List showing false")
    }

    @Test
    @Config(qualifiers = PHONE)
    fun `open settings follow the connection`() {
        show(Destination.Settings)
        assertShows("Unreachable false")
        unreachable = true
        compose.waitForIdle()
        assertShows("Unreachable true")
    }

    @Test
    @Config(qualifiers = PHONE)
    fun `an open new-agent page follows the connection`() {
        show(Destination.NewAgent)
        compose.onNodeWithText("Can’t reach Fleet", substring = true).assertDoesNotExist()
        loseConnection()
        assertPillShowsLost()
    }

    private fun frame() {
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }

    private fun settle() {
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
    }

    private fun swipeBack() {
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { back.dispatchOnBackStarted(BackEventCompat(0f, 800f, 0f, BackEventCompat.EDGE_LEFT)) }
        frame()
        for (step in 1..4) {
            compose.runOnIdle { back.dispatchOnBackProgressed(BackEventCompat(0f, 800f, 0.5f * step / 4, BackEventCompat.EDGE_LEFT)) }
            frame()
        }
        compose.runOnIdle { back.onBackPressed() }
        frame()
    }

    private fun loseConnection() {
        connection = ConnectionState(Connectivity.Stage.Lost, Connectivity.Problem.Lost)
        settle()
    }

    private fun assertPillShowsLost() {
        compose.onNodeWithText("Can’t reach Fleet", substring = true).assertExists()
    }

    @Test
    @Config(qualifiers = PHONE)
    fun `the list follows the connection after back from an agent`() {
        show(Destination.Agent("1"))
        compose.runOnIdle { back.onBackPressed() }
        settle()
        loseConnection()
        assertPillShowsLost()
    }

    @Test
    @Config(qualifiers = PHONE)
    fun `the list follows the connection after a back gesture from an agent`() {
        show(Destination.Agent("1"))
        swipeBack()
        settle()
        loseConnection()
        assertPillShowsLost()
    }

    @Test
    @Config(qualifiers = PHONE)
    fun `an agent opened again as back closes it follows the connection`() {
        show(Destination.Agent("1"))
        swipeBack()
        frame()
        compose.runOnIdle { backStack.add(Destination.Agent("1")) }
        settle()
        loseConnection()
        assertShows("Connection Lost")
    }

    @Test
    @Config(qualifiers = TABLET)
    fun `beside the list, an agent opened again as back closes it follows the connection`() {
        show(Destination.Agent("1"), Destination.Agent("2"))
        swipeBack()
        frame()
        compose.runOnIdle { backStack.add(Destination.Agent("2")) }
        settle()
        loseConnection()
        assertShows("Connection Lost")
        assertPillShowsLost()
    }

    @Test
    @Config(qualifiers = TABLET)
    fun `beside the list, an agent revealed by back follows the connection`() {
        show(Destination.Agent("1"), Destination.Agent("2"))
        swipeBack()
        settle()
        loseConnection()
        assertShows("Agent 1")
        assertShows("Connection Lost")
    }

    @Test
    @Config(qualifiers = TABLET)
    fun `the list and the new-agent page beside it follow the connection after back`() {
        show(Destination.Agent("1"))
        compose.runOnIdle { back.onBackPressed() }
        settle()
        loseConnection()
        assertPillShowsLost()
        assertShows("New agent page")
    }

    @Test
    @Config(qualifiers = TABLET)
    fun `an agent with the list hidden follows the connection after navigating`() {
        listHidden = true
        show(Destination.Agent("1"))
        compose.runOnIdle { backStack.add(Destination.Agent("2")) }
        settle()
        loseConnection()
        assertShows("Agent 2")
        assertShows("Connection Lost")
    }

    @Test
    @Config(qualifiers = PHONE)
    fun `a role page opened over an agent follows role titles`() {
        show(Destination.Agent("1"))
        compose.runOnIdle { backStack.add(Destination.Role("assistant")) }
        settle()
        roleTitles = mapOf("assistant" to "Helper")
        settle()
        assertShows("Role page Helper")
        compose.runOnIdle { back.onBackPressed() }
        settle()
        list = withoutStalls
        loseConnection()
        assertShows("Role Helper")
        assertShows("Stalled 0")
        assertShows("Connection Lost")
    }
}

private const val PHONE = "w411dp-h891dp-xxhdpi"
private const val TABLET = "w1280dp-h800dp-xhdpi"
