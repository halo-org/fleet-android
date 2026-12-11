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
import org.halo.fleet.ui.conversation.ChatItem
import org.halo.fleet.ui.conversation.ChatList
import org.halo.fleet.ui.conversation.ChatState
import org.halo.fleet.ui.conversation.ConversationBody
import org.halo.fleet.ui.conversation.LoadState
import org.halo.fleet.ui.conversation.parseMarkdown
import org.halo.fleet.ui.conversation.streamingMarkdown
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
 * Partway through five transitions on a phone: an agent coming forward over
 * the list along the shared axis, the list's rows crossfading in place from
 * Ready to Working, a turn's earlier messages fading out as their fold
 * closes, before its line fades in, a message that arrived live rising
 * into place, and the words and code a streaming reply gained fading in.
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

    @Test
    fun formingFold() {
        val early = reply("event:2", "Let me look through the code first.")
        val note = "Found the renderer."
        val final = (1..4).joinToString("\n\n") { "Paragraph $it of the answer explains how the pieces fit together." }
        val chat = ChatState(
            load = LoadState.Ready,
            history = listOf(question, early),
            preview = listOf(reply(ChatItem.PREVIEW, note), ChatItem.AgentReply("preview:1", parseMarkdown(final), copyText = null)),
        )
        chat.previewAfter = "2"
        capture("transition_fold_forms_phone_light", millis = 144, content = { ChatList(chat, SampleConversation.images, onLoadOlder = {}, onLeave = {}) }) {
            chat.showHistory(listOf(question, ChatItem.Fold("fold:3", listOf(early, reply("event:3", note))), reply("event:3:1", final)))
            chat.preview = emptyList()
        }
    }

    @Test
    fun risingMessage() {
        val answer = reply("event:2", "A message that arrived live, partway through rising into place.")
        val chat = ChatState(load = LoadState.Ready, history = listOf(question))
        compose.setContent { FleetTheme(fleetColorScheme(dark = false)) { ChatList(chat, SampleConversation.images, onLoadOlder = {}, onLeave = {}) } }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.runOnIdle {
            chat.showHistory(listOf(question, answer))
            chat.rising = setOf(answer.key)
        }
        repeat(4) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
        }
        compose.onRoot().captureRoboImage("src/test/screenshots/transition_message_rises_phone_light.png")
    }

    @Test
    fun fadingInStreamedText() {
        val start = "A reply in progress, with its newest words"
        val chat = ChatState(load = LoadState.Ready, history = listOf(question), preview = listOf(streaming(start)))
        chat.previewAfter = "1"
        compose.setContent { FleetTheme(fleetColorScheme(dark = false)) { ChatList(chat, SampleConversation.images, onLoadOlder = {}, onLeave = {}) } }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        val code = "$start fading in as they arrive.\n\n```kotlin\nval folds = chat."
        compose.runOnIdle { chat.preview = listOf(streaming(code)) }
        repeat(5) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
        }
        compose.runOnIdle { chat.preview = listOf(streaming("${code}folds\n```\n\n| State | Count |\n| --")) }
        repeat(7) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
        }
        compose.onRoot().captureRoboImage("src/test/screenshots/transition_text_fades_in_phone_light.png")
    }

    private val question = ChatItem.UserMessage("event:1", "How do folds work?", emptyList())

    private fun reply(key: String, text: String) = ChatItem.AgentReply(key, parseMarkdown(text), copyText = text)

    private fun streaming(text: String) = ChatItem.AgentReply(ChatItem.PREVIEW, parseMarkdown(streamingMarkdown(text)), copyText = null)

    /**
     * Shows [content], the list by default, makes [change] and captures the
     * screen [millis] after the frame that starts its transition.
     */
    private fun capture(screen: String, millis: Long, content: @Composable () -> Unit = { Navigation() }, change: () -> Unit) {
        compose.setContent {
            CompositionLocalProvider(LocalClock provides SampleAgents.clock) {
                FleetTheme(fleetColorScheme(dark = false)) { content() }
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
