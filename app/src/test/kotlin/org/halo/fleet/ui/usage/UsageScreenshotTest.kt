package org.halo.fleet.ui.usage

import android.provider.Settings
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.navigation3.runtime.NavBackStack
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
import org.halo.fleet.usage.Dimension
import org.halo.fleet.usage.Period
import org.halo.fleet.usage.UsageData
import org.halo.fleet.usage.UsageFilter
import org.halo.fleet.usage.UsageRow
import org.halo.fleet.usage.modelKey
import org.halo.fleet.usage.periodBuckets
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

/**
 * Usage in every appearance, beside the agent list on tablets, and its
 * periods, states and edge cases on a light phone. Tall captures show the
 * whole page.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UsageScreenshotTest(private val appearance: Appearance) {

    @Before
    fun configure() {
        RuntimeEnvironment.setQualifiers(appearance.qualifiers)
        if (appearance.night) RuntimeEnvironment.setQualifiers("+night")
        RuntimeEnvironment.setFontScale(appearance.fontScale)
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
    }

    private val week = SampleUsage.view(SampleUsage.data(Period.Week))

    /** The week, beside the agent list on tablets. */
    @Test
    fun usage() = capture("usage") {
        val backStack = remember { NavBackStack<Destination>(Destination.AgentList, Destination.Settings, Destination.Usage) }
        AgentNavigation(
            backStack = backStack,
            list = AgentListState(AgentList().apply { page(SampleAgents.all) }.snapshot, complete = true, status = SubscriptionStatus.Live),
            roleTitles = SampleAgents.roleTitles,
            connection = ConnectionState(Connectivity.Stage.Live, null),
            section = Section.Ready,
            onChooseSection = {},
            onLoadSettled = {},
            onRetryConnection = {},
            agentScreen = { _, _ -> },
            usageScreen = { UsageScreen(SampleUsage.state(week), SampleUsage.actions) },
        )
    }

    /** The whole week's page, down to compaction. */
    @Test
    fun usageWeekFull() = capture("usage_week_full", only = setOf(Appearance.PhoneLight, Appearance.PhoneDark, Appearance.PhoneWallpaper, Appearance.PhoneLargeFont), tall = true) {
        UsageScreen(SampleUsage.state(week), SampleUsage.actions)
    }

    @Test
    fun usageDay() = capture("usage_day", tall = true) {
        UsageScreen(SampleUsage.state(SampleUsage.view(SampleUsage.data(Period.Day))), SampleUsage.actions)
    }

    @Test
    fun usageMonth() = capture("usage_month", only = setOf(Appearance.PhoneLight, Appearance.PhoneDark, Appearance.TabletLight), tall = true) {
        UsageScreen(SampleUsage.state(SampleUsage.view(SampleUsage.data(Period.Month))), SampleUsage.actions)
    }

    @Test
    fun usageYear() = capture("usage_year", only = setOf(Appearance.PhoneLight, Appearance.PhoneDark, Appearance.PhoneLargeFont), tall = true) {
        UsageScreen(SampleUsage.state(SampleUsage.view(SampleUsage.data(Period.Year))), SampleUsage.actions)
    }

    /** A bar's figures beside it, the others dimmed and the same bar picked out in the cache trend. */
    @Test
    fun usageSelected() = capture("usage_selected", tall = true) {
        UsageScreen(SampleUsage.state(week), SampleUsage.actions, selection = remember { BarSelection().apply { choose(4) } })
    }

    /** The bar in progress, whose figures are so far, with exact figures. */
    @Test
    fun usageSelectedLast() = capture("usage_selected_last", only = setOf(Appearance.PhoneLight)) {
        UsageScreen(SampleUsage.state(week, exact = true), SampleUsage.actions, selection = remember { BarSelection().apply { choose(6) } })
    }

    @Test
    fun usageDaySelected() = capture("usage_day_selected", only = setOf(Appearance.PhoneLight, Appearance.PhoneLargeFont)) {
        UsageScreen(SampleUsage.state(SampleUsage.view(SampleUsage.data(Period.Day))), SampleUsage.actions, selection = remember { BarSelection().apply { choose(2) } })
    }

    @Test
    fun usageRoles() = capture("usage_roles", only = setOf(Appearance.PhoneLight), tall = true) {
        UsageScreen(SampleUsage.state(SampleUsage.view(SampleUsage.data(Period.Week), by = Dimension.Role)), SampleUsage.actions)
    }

    /** One model chosen: its roles, and the chip that clears it. */
    @Test
    fun usageFiltered() = capture("usage_filtered", only = setOf(Appearance.PhoneLight, Appearance.PhoneDark, Appearance.PhoneLargeFont), tall = true) {
        val data = SampleUsage.data(Period.Week)
        val filter = UsageFilter(Dimension.Model, modelKey(SampleUsage.models[1]))
        UsageScreen(SampleUsage.state(SampleUsage.view(data, filter = filter)), SampleUsage.actions)
    }

    @Test
    fun usageFilteredEmpty() = capture("usage_filtered_empty", only = setOf(Appearance.PhoneLight)) {
        val data = SampleUsage.data(Period.Day)
        UsageScreen(SampleUsage.state(SampleUsage.view(data, filter = UsageFilter(Dimension.Role, "reviewer"))), SampleUsage.actions)
    }

    /** Seven models, one unknown and two of one ID, and eight roles: the five largest and Other, and a long name. */
    @Test
    fun usageMany() = capture("usage_many", only = setOf(Appearance.PhoneLight, Appearance.PhoneDark, Appearance.PhoneLargeFont, Appearance.TabletLight), tall = true) {
        UsageScreen(SampleUsage.state(SampleUsage.view(SampleUsage.data(Period.Month, modelCount = 7, roleCount = 8, unknown = true))), SampleUsage.actions)
    }

    /** Twelve roles: eight listed, with Show all. */
    @Test
    fun usageManyRoles() = capture("usage_many_roles", only = setOf(Appearance.PhoneLight), tall = true) {
        UsageScreen(SampleUsage.state(SampleUsage.view(SampleUsage.data(Period.Week, modelCount = 7, roleCount = 12), by = Dimension.Role)), SampleUsage.actions)
    }

    /** A new Fleet: one bar of one model, and no input read from cache. */
    @Test
    fun usageOneBar() = capture("usage_one_bar", only = setOf(Appearance.PhoneLight), tall = true) {
        val buckets = periodBuckets(Period.Month, SampleUsage.now, SampleUsage.zone)
        val rows = listOf(UsageRow(29, modelKey(SampleUsage.models[1]), "coder", false, 412_000, 9_800, 0, 14))
        UsageScreen(SampleUsage.state(SampleUsage.view(UsageData(Period.Month, SampleUsage.zone, buckets, rows))), SampleUsage.actions)
    }

    /** A huge bar beside tiny ones, which still show, and output without input. */
    @Test
    fun usageTinyBesideHuge() = capture("usage_tiny_beside_huge", only = setOf(Appearance.PhoneLight), tall = true) {
        val buckets = periodBuckets(Period.Week, SampleUsage.now, SampleUsage.zone)
        val model = modelKey(SampleUsage.models[0])
        val rows = listOf(
            UsageRow(1, model, "coder", false, 0, 40, 0, 1),
            UsageRow(3, model, "coder", false, 0, 48_000_000_000, 0, 9_400),
            UsageRow(5, model, "coder", false, 0, 900, 0, 2),
        )
        UsageScreen(SampleUsage.state(SampleUsage.view(UsageData(Period.Week, SampleUsage.zone, buckets, rows))), SampleUsage.actions)
    }

    @Test
    fun usageEmpty() = capture("usage_empty", only = setOf(Appearance.PhoneLight, Appearance.PhoneDark, Appearance.TabletLight)) {
        UsageScreen(SampleUsage.state(SampleUsage.view(SampleUsage.data(Period.Week, empty = true))), SampleUsage.actions)
    }

    @Test
    fun usageUnrecorded() = capture("usage_unrecorded", only = setOf(Appearance.PhoneLight)) {
        val data = SampleUsage.data(Period.Week)
        UsageScreen(SampleUsage.state(SampleUsage.view(UsageData(data.period, data.zone, data.buckets, null))), SampleUsage.actions)
    }

    @Test
    fun usageError() = capture("usage_error", only = setOf(Appearance.PhoneLight, Appearance.PhoneDark)) {
        UsageScreen(SampleUsage.state(null, failure = "Fleet could not read usage."), SampleUsage.actions)
    }

    /** A later read, once slow: what it replaces stays, dimmed. */
    @Test
    fun usageReloading() = capture("usage_reloading", only = setOf(Appearance.PhoneLight)) {
        UsageScreen(SampleUsage.state(week, period = Period.Month, slow = true), SampleUsage.actions)
    }

    /** A later read from a period without usage, once slow: its summary stays, dimmed, with no chart. */
    @Test
    fun usageEmptyReloading() = capture("usage_empty_reloading", only = setOf(Appearance.PhoneLight)) {
        UsageScreen(SampleUsage.state(SampleUsage.view(SampleUsage.data(Period.Week, empty = true)), period = Period.Month, slow = true), SampleUsage.actions)
    }

    /** A 360 dp phone at the largest font, with exact figures. */
    @Test
    fun usageNarrow() {
        assumeTrue(appearance == Appearance.PhoneLargeFont)
        RuntimeEnvironment.setQualifiers("+w360dp-h780dp")
        capture("usage_narrow", tall = true) {
            UsageScreen(SampleUsage.state(week, exact = true), SampleUsage.actions, selection = remember { BarSelection().apply { choose(1) } })
        }
    }

    /** Nearly a trillion tokens, exactly, on the same phone: the unit and the share wrap rather than overflow. */
    @Test
    fun usageNarrowHuge() {
        assumeTrue(appearance == Appearance.PhoneLargeFont)
        RuntimeEnvironment.setQualifiers("+w360dp-h780dp")
        capture("usage_narrow_huge", tall = true) {
            val buckets = periodBuckets(Period.Week, SampleUsage.now, SampleUsage.zone)
            val rows = listOf(
                UsageRow(6, modelKey(SampleUsage.models[0]), "coder", false, 900_000_000_000, 99_999_999_999, 0, 120_000),
                UsageRow(5, modelKey(SampleUsage.models[1]), "coder", false, 0, 10, 0, 1),
            )
            UsageScreen(SampleUsage.state(SampleUsage.view(UsageData(Period.Week, SampleUsage.zone, buckets, rows)), exact = true), SampleUsage.actions)
        }
    }

    private fun capture(screen: String, only: Set<Appearance>? = null, tall: Boolean = false, content: @Composable () -> Unit) {
        assumeTrue(only == null || appearance in only)
        // A tall window shows the whole page in one image.
        if (tall && !appearance.name.startsWith("Tablet")) RuntimeEnvironment.setQualifiers("+h${if (appearance.fontScale > 1f) 2600 else 1800}dp")
        captureRoboImage("src/test/screenshots/${screen}_${appearance.fileSuffix}.png") {
            // The agent list beside Usage on tablets tells its times by a fixed clock.
            CompositionLocalProvider(LocalClock provides SampleAgents.clock) {
                FleetTheme(appearance.colorScheme) { Surface(content = content) }
            }
        }
    }

    private val Appearance.fileSuffix: String
        get() = name.replace(Regex("(?<=.)([A-Z])"), "_$1").lowercase()

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun appearances() = Appearance.entries.map { arrayOf(it) }
    }
}
