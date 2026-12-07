package org.halo.fleet.ui

import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.navigation3.runtime.NavBackStack
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import org.halo.fleet.api.ConnectionState
import org.halo.fleet.api.Connectivity
import org.halo.fleet.api.SubscriptionStatus
import org.halo.fleet.sync.AgentList
import org.halo.fleet.sync.AgentListState
import org.halo.fleet.ui.actions.statusMenu
import org.halo.fleet.ui.agents.LocalClock
import org.halo.fleet.ui.agents.Section
import org.halo.fleet.ui.conversation.ConversationBody
import org.halo.fleet.ui.theme.FleetTheme
import org.halo.fleet.ui.theme.fleetColorScheme
import org.halo.fleet.ui.trace.TraceState
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Partway through two transitions on a phone: an agent coming forward over
 * the list along the shared axis, and the list's rows crossfading in place
 * from Ready to Working.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = RobolectricDeviceQualifiers.Pixel7)
class TransitionScreenshotTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val list = AgentListState(AgentList().apply { page(SampleAgents.all) }.snapshot, complete = true, status = SubscriptionStatus.Live)
    private val backStack = NavBackStack<Destination>(Destination.AgentList)
    private var section by mutableStateOf(Section.Ready)

    /** The transitions only run with animations on, which other tests in the same run may have turned off. */
    @Before
    fun animate() {
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    }

    @Test
    fun openingAgent() = capture("transition_open_agent_phone_light", millis = 144) { backStack.add(Destination.Agent(SampleAgents.READY)) }

    @Test
    fun switchingSection() = capture("transition_section_phone_light", millis = 48) { section = Section.Working }

    /** Shows the list, makes [change] and captures the screen [millis] after the frame that starts its transition. */
    private fun capture(screen: String, millis: Long, change: () -> Unit) {
        compose.setContent {
            CompositionLocalProvider(LocalClock provides SampleAgents.clock) {
                FleetTheme(fleetColorScheme(dark = false)) { Navigation() }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.runOnIdle(change)
        repeat(((2 * FRAME + millis) / FRAME).toInt()) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
        }
        compose.onRoot().captureRoboImage("src/test/screenshots/$screen.png")
    }

    @Composable
    private fun Navigation() {
        val chat = remember { SampleConversation.markdown() }
        AgentNavigation(
            backStack = backStack,
            list = list,
            roleTitles = SampleAgents.roleTitles,
            connection = ConnectionState(Connectivity.Stage.Live, null),
            section = section,
            onChooseSection = { section = it },
            onLoadSettled = {},
            onRetryConnection = {},
            newAgent = { Text("") },
            agentScreen = { agent, chrome ->
                AgentScreenContent(
                    chat,
                    remember { TraceState() },
                    agent.id,
                    list.agents,
                    SampleAgents.roleTitles,
                    chrome,
                    onShowTrace = {},
                    menu = statusMenu(list.agents[agent.id], null),
                ) {
                    ConversationBody(
                        chat = chat,
                        images = SampleConversation.images,
                        connectionDown = false,
                        onRetry = {},
                        onLoadOlder = {},
                        onLeave = {},
                    )
                }
            },
        )
    }
}

private const val FRAME = 16L
