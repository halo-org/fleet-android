package org.halo.fleet.ui.settings

import android.content.ComponentName
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.navigation3.runtime.NavBackStack
import androidx.test.core.app.ActivityScenario
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.halo.fleet.api.ConnectionState
import org.halo.fleet.api.Connectivity
import org.halo.fleet.api.SubscriptionStatus
import org.halo.fleet.notifications.NotificationState
import org.halo.fleet.notifications.NotificationStatus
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode

/**
 * Settings in every appearance, beside the agent list on tablets, its
 * notification states and the keyboard shortcuts on a light phone.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsScreenshotTest(private val appearance: Appearance) {

    @get:Rule
    val compose = createEmptyComposeRule()

    @Before
    fun configure() {
        RuntimeEnvironment.setQualifiers(appearance.qualifiers)
        if (appearance.night) RuntimeEnvironment.setQualifiers("+night")
        RuntimeEnvironment.setFontScale(appearance.fontScale)
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
    }

    @Test
    fun settings() = capture("settings") { Settings(NotificationState(NotificationStatus.On)) }

    /** A Fleet that stores skills offers them between Roles and Providers. */
    @Test
    fun settingsSkills() = capture("settings_skills", only = Appearance.PhoneLight) {
        Settings(NotificationState(NotificationStatus.On), skills = true)
    }

    /** A Fleet that records usage offers it after Providers. */
    @Test
    fun settingsUsage() = capture("settings_usage", only = Appearance.PhoneLight) {
        Settings(NotificationState(NotificationStatus.On), skills = true, usage = true)
    }

    @Test
    fun settingsUnreachable() = capture("settings_unreachable", only = Appearance.PhoneLight) {
        Settings(NotificationState(), unreachable = true)
    }

    @Test
    fun notificationsOff() = capture("settings_notifications_off", only = Appearance.PhoneLight) {
        Settings(NotificationState(NotificationStatus.Off))
    }

    @Test
    fun notificationsBusy() = capture("settings_notifications_busy", only = Appearance.PhoneLight) {
        Settings(NotificationState(NotificationStatus.Off, busy = true))
    }

    @Test
    fun notificationsNoPushApp() = capture("settings_notifications_no_push_app", only = Appearance.PhoneLight) {
        Settings(NotificationState(NotificationStatus.NoPushService))
    }

    @Test
    fun notificationsBlocked() = capture("settings_notifications_blocked", only = Appearance.PhoneLight) {
        Settings(NotificationState(NotificationStatus.Blocked))
    }

    @Test
    fun notificationsFailed() = capture("settings_notifications_failed", only = Appearance.PhoneLight) {
        Settings(NotificationState(NotificationStatus.Failed("Notifications could not be turned on. Not found")))
    }

    @Test
    fun shortcuts() {
        assumeTrue(appearance == Appearance.PhoneLight)
        captureScreen("settings_shortcuts") { KeyboardShortcutsDialog(onDismiss = {}) }
    }

    @Composable
    private fun Settings(notifications: NotificationState, unreachable: Boolean = false, skills: Boolean = false, usage: Boolean = false) {
        val backStack = remember { NavBackStack<Destination>(Destination.AgentList, Destination.Settings) }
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
            settingsScreen = {
                SettingsScreen(
                    server = "https://fleet.example.com/api",
                    unreachable = unreachable,
                    notifications = notifications,
                    signingOut = false,
                    actions = SettingsActions({}, {}, {}, {}, {}, {}, {}),
                    skills = skills,
                    usage = usage,
                )
            },
        )
    }

    private fun capture(screen: String, only: Appearance? = null, content: @Composable () -> Unit) {
        assumeTrue(only == null || appearance == only)
        captureRoboImage("src/test/screenshots/${screen}_${appearance.fileSuffix}.png") { Themed(content) }
    }

    /** Captures every window, so that dialogs show. */
    @OptIn(ExperimentalRoborazziApi::class)
    private fun captureScreen(screen: String, content: @Composable () -> Unit) {
        val application = RuntimeEnvironment.getApplication()
        shadowOf(application.packageManager).addActivityIfNotPresent(ComponentName(application, ComponentActivity::class.java))
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { it.setContent { Themed(content) } }
            compose.waitForIdle()
            captureScreenRoboImage("src/test/screenshots/${screen}_${appearance.fileSuffix}.png")
        }
    }

    @Composable
    private fun Themed(content: @Composable () -> Unit) {
        CompositionLocalProvider(LocalClock provides SampleAgents.clock) {
            val scheme = appearance.colorScheme
            val surface = @Composable { Surface(content = content) }
            FleetTheme(scheme, surface)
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
