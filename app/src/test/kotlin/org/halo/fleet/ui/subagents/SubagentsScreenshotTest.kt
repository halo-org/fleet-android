package org.halo.fleet.ui.subagents

import android.provider.Settings
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.navigation3.runtime.NavBackStack
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziComposeOptions
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import org.halo.fleet.api.ConnectionState
import org.halo.fleet.api.Connectivity
import org.halo.fleet.api.SubscriptionStatus
import org.halo.fleet.sync.AgentList
import org.halo.fleet.sync.AgentListState
import org.halo.fleet.ui.AgentNavigation
import org.halo.fleet.ui.Destination
import org.halo.fleet.ui.SampleAgents
import org.halo.fleet.ui.ScreenshotTest.Appearance
import org.halo.fleet.ui.agents.LocalClock
import org.halo.fleet.ui.agents.Section
import org.halo.fleet.ui.theme.FleetTheme
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

/**
 * An agent's Subagents screen over the agent, as navigation shows it: on a
 * phone alone, and on a tablet in the pane beside the agent list.
 */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SubagentsScreenshotTest(private val appearance: Appearance) {

    @Before
    fun configure() {
        RuntimeEnvironment.setQualifiers(appearance.qualifiers)
        if (appearance.night) RuntimeEnvironment.setQualifiers("+night")
        RuntimeEnvironment.setFontScale(appearance.fontScale)
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
    }

    /** Working subagents first, then idle ones, with stalls, a wait, an interrupt and stalls below. */
    @Test
    fun live() = capture("subagents_live", SubagentView.Live, live = SampleSubagents.live)

    /** The subagents of one call, named under the tabs as its Trace row names it, long enough to end in an ellipsis. */
    @Test
    fun call() = capture(
        "subagents_call",
        SubagentView.Live,
        live = SampleSubagents.live,
        scope = CallScope("call_review", "linear · delegate_async", "Review each module under src/ for session handling, rate limits and SQL injection"),
    )

    /** A call this session has not shown, as after process death, named by its ID. */
    @Test
    fun callUnknown() = capture(
        "subagents_call_unknown",
        SubagentView.Live,
        live = SampleSubagents.live,
        scope = CallScope("call_review"),
        only = setOf(Appearance.PhoneLight),
    )

    @Test
    fun ended() = capture("subagents_ended", SubagentView.Ended, ended = SampleSubagents.endedRows, only = LIGHT_AND_DARK)

    @Test
    fun empty() = capture("subagents_empty", SubagentView.Live, live = SubagentRows(loaded = true), only = LIGHT_AND_DARK)

    @Test
    fun emptyEnded() = capture("subagents_empty_ended", SubagentView.Ended, ended = SubagentRows(loaded = true), only = setOf(Appearance.PhoneLight))

    @Test
    fun loading() = capture(
        "subagents_loading",
        SubagentView.Live,
        live = SubagentRows(loading = true, slow = true),
        only = setOf(Appearance.PhoneLight),
        // The loading indicator never rests.
        tolerance = 0.001f,
    )

    /** A first read that failed. */
    @Test
    fun failed() = capture("subagents_failed", SubagentView.Live, live = SubagentRows(failed = true), only = LIGHT_AND_DARK)

    /** A later page that failed, below what loaded. */
    @Test
    fun failedMore() = capture(
        "subagents_failed_more",
        SubagentView.Ended,
        ended = SubagentRows(SampleSubagents.ended, loaded = true, more = true, failed = true),
        only = LIGHT_AND_DARK,
    )

    private fun capture(
        screen: String,
        view: SubagentView,
        live: SubagentRows = SubagentRows(),
        ended: SubagentRows = SubagentRows(),
        parentTitle: String = "Summarize customer feedback",
        scope: CallScope? = null,
        only: Set<Appearance> = Appearance.entries.toSet(),
        tolerance: Float = 0f,
    ) {
        assumeTrue(appearance in only)
        captureRoboImage(
            "src/test/screenshots/${screen}_${appearance.fileSuffix}.png",
            roborazziOptions = RoborazziOptions(compareOptions = RoborazziOptions.CompareOptions(changeThreshold = tolerance)),
            roborazziComposeOptions = RoborazziComposeOptions { },
        ) {
            CompositionLocalProvider(LocalClock provides SampleAgents.clock) {
                FleetTheme(appearance.colorScheme) {
                    val list = AgentList().apply { page(SampleAgents.all) }
                    val state = AgentListState(list.snapshot, complete = true, status = SubscriptionStatus.Live)
                    val backStack = remember {
                        NavBackStack<Destination>(
                            Destination.AgentList,
                            Destination.Agent(SampleAgents.READY),
                            Destination.Subagents(SampleAgents.READY, scope?.id),
                        )
                    }
                    AgentNavigation(
                        backStack = backStack,
                        list = state,
                        roleTitles = SampleAgents.roleTitles,
                        connection = ConnectionState(Connectivity.Stage.Live, null),
                        section = Section.Ready,
                        onChooseSection = {},
                        onLoadSettled = {},
                        onRetryConnection = {},
                        agentScreen = { _, _ -> },
                        subagentsScreen = { _, chrome ->
                            SubagentsContent(
                                view = view,
                                live = live,
                                ended = ended,
                                roleTitles = SampleAgents.roleTitles,
                                parentTitle = parentTitle,
                                chrome = chrome,
                                onChooseView = {},
                                onLoad = {},
                                scope = scope,
                            )
                        },
                    )
                }
            }
        }
    }

    private val Appearance.fileSuffix: String
        get() = name.replace(Regex("(?<=.)([A-Z])"), "_$1").lowercase()

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun appearances() = Appearance.entries.map { arrayOf(it) }

        private val LIGHT_AND_DARK = setOf(Appearance.PhoneLight, Appearance.PhoneDark, Appearance.TabletLight, Appearance.TabletDark)
    }
}
