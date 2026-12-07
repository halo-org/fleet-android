package org.halo.fleet.ui

import android.content.ComponentName
import android.provider.Settings
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.navigation3.runtime.NavBackStack
import androidx.test.core.app.ActivityScenario
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.halo.fleet.ui.actions.statusMenu
import org.halo.fleet.api.ConnectionState
import org.halo.fleet.api.Connectivity
import org.halo.fleet.api.SubscriptionStatus
import org.halo.fleet.notifications.NotificationState
import org.halo.fleet.notifications.NotificationStatus
import org.halo.fleet.sync.AgentList
import org.halo.fleet.sync.AgentListState
import org.halo.fleet.ui.agents.LocalClock
import org.halo.fleet.ui.agents.Section
import org.halo.fleet.ui.composer.ComposerAction
import org.halo.fleet.ui.composer.ComposerBar
import org.halo.fleet.ui.composer.DeliveryMenu
import org.halo.fleet.ui.composer.Draft
import org.halo.fleet.ui.composer.ShortMessages
import org.halo.fleet.ui.conversation.ChatState
import org.halo.fleet.ui.conversation.ConversationBody
import org.halo.fleet.ui.conversation.LoadState
import org.halo.fleet.ui.settings.SettingsActions
import org.halo.fleet.ui.settings.SettingsScreen
import org.halo.fleet.ui.signin.SignInScreen
import org.halo.fleet.ui.signin.SignInStatus
import org.halo.fleet.ui.theme.FleetTheme
import org.halo.fleet.ui.trace.TraceList
import org.halo.fleet.ui.trace.TraceState
import org.halo.fleet.ui.newagent.SampleNewAgent
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/**
 * Screens drawn edge to edge, under a status bar and a gesture bar painted
 * in translucent red. Nothing but backgrounds should show under the red.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InsetsScreenshotTest(private val device: Device) {

    enum class Device(val qualifiers: String) {
        Phone("w411dp-h891dp-xxhdpi"),
        Tablet("w1280dp-h800dp-xhdpi"),
    }

    @get:Rule
    val compose = createEmptyComposeRule()

    @Before
    fun configure() {
        RuntimeEnvironment.setQualifiers(device.qualifiers)
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
    }

    @Test
    fun signIn() = capture("sign_in") { SignInScreen(TextFieldState(), TextFieldState(), SignInStatus.Editing, onSignIn = {}) }

    @Test
    fun agentList() = capture("agent_list") { Agents(open = null) }

    @Test
    fun conversation() = capture("conversation") { Agents(open = Destination.Agent(SampleAgents.READY)) }

    @Test
    fun trace() = capture("trace") { Agents(open = Destination.Agent(SampleAgents.READY), trace = SampleTrace.top()) }

    @Test
    fun settings() = capture("settings") {
        SettingsScreen(
            server = "https://fleet.example.com/api",
            unreachable = false,
            notifications = NotificationState(NotificationStatus.On),
            signingOut = false,
            actions = SettingsActions({}, {}, {}, {}, {}, {}, {}),
        )
    }

    @Composable
    private fun Agents(open: Destination?, trace: TraceState? = null) {
        val chat = if (trace != null) ChatState(load = LoadState.Ready) else SampleConversation.markdown()
        val list = AgentListState(AgentList().apply { page(SampleAgents.all) }.snapshot, complete = true, status = SubscriptionStatus.Live)
        val backStack = remember { NavBackStack<Destination>(Destination.AgentList).apply { open?.let(::add) } }
        AgentNavigation(
            backStack = backStack,
            list = list,
            roleTitles = SampleAgents.roleTitles,
            connection = ConnectionState(Connectivity.Stage.Slow, Connectivity.Problem.Reconnecting),
            section = Section.Ready,
            onChooseSection = {},
            onLoadSettled = {},
            onRetryConnection = {},
            newAgent = { SampleNewAgent() },
            // On a tablet the list toggle sits inside the insets over the top bars.
            onToggleList = {},
            agentScreen = { agent, chrome ->
                AgentScreenContent(chat, trace ?: remember { TraceState() }, agent.id, list.agents, SampleAgents.roleTitles, chrome, onShowTrace = {}, menu = statusMenu(list.agents[agent.id], null)) {
                    WithComposer(showComposer = true, composer = { Composer() }) {
                        ConversationBody(
                            chat,
                            SampleConversation.images,
                            connectionDown = false,
                            onRetry = {},
                            onLoadOlder = {},
                            onLeave = {},
                            trace = trace?.let { shown ->
                                {
                                    TraceList(
                                        trace = shown,
                                        older = chat.older,
                                        latestRequests = { 0 },
                                        roleTitles = SampleAgents.roleTitles,
                                        onSelectRow = {},
                                        onOpenAgent = {},
                                        onShowCall = {},
                                        onRevealed = {},
                                        onRetryChildren = {},
                                        onLoadOlder = {},
                                        onLeave = {},
                                    )
                                }
                            },
                        )
                    }
                }
            },
        )
    }

    @Composable
    private fun Composer() = ComposerBar(
        draft = remember { Draft("7", TextFieldState(), mutableStateListOf()) },
        placeholder = "Send a message…",
        action = ComposerAction.Send(enabled = false, chooseDelivery = false),
        enabled = true,
        sending = false,
        role = "Assistant",
        queued = emptyList(),
        messages = remember { ShortMessages() },
        images = SampleConversation.images,
        onSend = { _, _ -> },
        onInterrupt = {},
        onAttach = {},
        onRetry = {},
        onRemove = {},
        menu = remember { DeliveryMenu() },
    )

    private fun capture(screen: String, content: @Composable () -> Unit) {
        val application = RuntimeEnvironment.getApplication()
        shadowOf(application.packageManager).addActivityIfNotPresent(ComponentName(application, ComponentActivity::class.java))
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    CompositionLocalProvider(LocalClock provides SampleAgents.clock) {
                        FleetTheme { Surface { content() } }
                        Bars()
                    }
                }
            }
            compose.waitForIdle()
            scenario.onActivity { activity -> ViewCompat.dispatchApplyWindowInsets(activity.findViewById<View>(android.R.id.content), systemBars(activity.resources.displayMetrics.density)) }
            compose.waitForIdle()
            ShadowLooper.idleMainLooper()
            captureScreenRoboImage("src/test/screenshots/insets_${screen}_${device.name.lowercase()}.png")
        }
    }

    private fun systemBars(density: Float): WindowInsetsCompat = WindowInsetsCompat.Builder()
        .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, (STATUS_BAR * density).toInt(), 0, 0))
        .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, (GESTURE_BAR * density).toInt()))
        .build()

    @Composable
    private fun Bars() = Box(Modifier.fillMaxSize()) {
        val red = Color.Red.copy(alpha = 0.35f)
        Box(Modifier.fillMaxWidth().height(STATUS_BAR.dp).background(red))
        Box(Modifier.fillMaxWidth().height(GESTURE_BAR.dp).align(Alignment.BottomCenter).background(red))
    }

    companion object {
        private const val STATUS_BAR = 24
        private const val GESTURE_BAR = 24

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun devices() = Device.entries.map { arrayOf(it) }
    }
}
