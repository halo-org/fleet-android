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

    /** Working subagents, then idle ones, with stalls, a wait, an interrupt and stalls below, then the ended ones. */
    @Test
    fun list() = capture("subagents_list", SampleSubagents.rows)

    /** The subagents of one call, named under the top bar as its Trace row names it, long enough to end in an ellipsis. */
    @Test
    fun call() = capture(
        "subagents_call",
        SampleSubagents.rows,
        scope = CallScope("call_review", "linear · delegate_async", "Review each module under src/ for session handling, rate limits and SQL injection"),
    )

    /** A call this session has not shown, as after process death, named by its ID. */
    @Test
    fun callUnknown() = capture(
        "subagents_call_unknown",
        SampleSubagents.rows,
        scope = CallScope("call_review"),
        only = setOf(Appearance.PhoneLight),
    )

    /** Nothing live, so the list starts with the ended heading. */
    @Test
    fun ended() = capture("subagents_ended", SubagentRows(ended = SampleSubagents.ended, loaded = true))

    @Test
    fun empty() = capture("subagents_empty", SubagentRows(loaded = true), only = LIGHT_AND_DARK)

    @Test
    fun loading() = capture(
        "subagents_loading",
        SubagentRows(loading = true, slow = true),
        only = setOf(Appearance.PhoneLight),
        // The loading indicator never rests.
        tolerance = 0.001f,
    )

    /** A first read that failed. */
    @Test
    fun failed() = capture("subagents_failed", SubagentRows(failed = true), only = LIGHT_AND_DARK)

    /** A later page that failed, below what loaded. */
    @Test
    fun failedMore() = capture(
        "subagents_failed_more",
        SubagentRows(SampleSubagents.idle, SampleSubagents.ended, loaded = true, more = true, failed = true),
        only = LIGHT_AND_DARK,
    )

    private fun capture(
        screen: String,
        rows: SubagentRows,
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
                                rows = rows,
                                roleTitles = SampleAgents.roleTitles,
                                parentTitle = parentTitle,
                                chrome = chrome,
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
