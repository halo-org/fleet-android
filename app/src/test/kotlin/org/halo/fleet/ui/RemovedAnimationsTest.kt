package org.halo.fleet.ui

import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.navigation3.runtime.NavBackStack
import org.halo.fleet.api.ConnectionState
import org.halo.fleet.api.Connectivity
import org.halo.fleet.api.SubscriptionStatus
import org.halo.fleet.sync.AgentList
import org.halo.fleet.sync.AgentListState
import org.halo.fleet.sync.Inbox
import org.halo.fleet.ui.agents.AgentListContent
import org.halo.fleet.ui.agents.AgentListPane
import org.halo.fleet.ui.agents.AgentRowModel
import org.halo.fleet.ui.agents.LocalClock
import org.halo.fleet.ui.agents.Section
import org.halo.fleet.ui.theme.FleetTheme
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * With the system's remove-animations setting, which gives Compose a motion
 * duration scale of 0, screens and sections change in the next frame.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class RemovedAnimationsTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>(effectContext = NoMotion)

    @Before
    fun removeAnimations() {
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
    }

    /**
     * Makes [change] and lets the few frames pass that compose it, start the
     * navigation's transition, end it and remove what it replaced.
     */
    private fun next(change: () -> Unit) {
        compose.mainClock.autoAdvance = false
        compose.runOnIdle(change)
        repeat(4) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
        }
    }

    @Test
    fun `an agent opens at once`() {
        val list = AgentListState(AgentList().apply { page(SampleAgents.all) }.snapshot, complete = true, status = SubscriptionStatus.Live)
        val backStack = NavBackStack<Destination>(Destination.AgentList)
        compose.setContent {
            CompositionLocalProvider(LocalClock provides SampleAgents.clock) {
                FleetTheme(lightColorScheme()) {
                    AgentNavigation(
                        backStack = backStack, list = list, roleTitles = SampleAgents.roleTitles,
                        connection = ConnectionState(Connectivity.Stage.Live, null), section = Section.Ready,
                        onChooseSection = {}, onLoadSettled = {}, onRetryConnection = {},
                        agentScreen = { _, _ -> Box(Modifier.fillMaxSize().background(Color.Red).testTag(SCREEN)) },
                    )
                }
            }
        }
        compose.waitForIdle()

        next { backStack.add(Destination.Agent(SampleAgents.READY)) }
        assertEquals(0f, compose.onNodeWithTag(SCREEN).fetchSemanticsNode().positionInRoot.x)
        compose.onNodeWithText("Release checklist for 2.4").assertDoesNotExist()
    }

    @Test
    fun `a section shows at once`() {
        var section by mutableStateOf(Section.Ready)
        compose.setContent {
            FleetTheme(lightColorScheme()) {
                val rows = (1..5).map { AgentRowModel("${section.name}$it", "${section.name} $it", "Assistant", Inbox.PENDING, 0L) }
                AgentListPane(
                    content = AgentListContent(
                        pinned = emptyList(), agents = rows, empty = null, working = 0, snoozed = 0, stalled = 0,
                        loadMore = false, loadingMore = false, settledFailed = false,
                    ),
                    section = section, openAgent = null, connection = null, live = true,
                    onChooseSection = { section = it }, onOpenAgent = {}, onNewAgent = {}, onLoadSettled = {},
                    onRetryConnection = {}, onOpenSettings = {},
                )
            }
        }
        compose.waitForIdle()
        val rest = compose.onNodeWithText("Ready 1").fetchSemanticsNode().boundsInRoot

        next { section = Section.Working }
        assertEquals(rest, compose.onNodeWithText("Working 1").fetchSemanticsNode().boundsInRoot)
        compose.onNodeWithText("Ready 1").assertDoesNotExist()
    }
}

private object NoMotion : MotionDurationScale {
    override val scaleFactor = 0f
}

private const val SCREEN = "screen"
