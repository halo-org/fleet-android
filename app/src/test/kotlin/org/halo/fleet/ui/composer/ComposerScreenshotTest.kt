package org.halo.fleet.ui.composer

import android.content.ComponentName
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule as createQueuedComposeRule
import androidx.navigation3.runtime.NavBackStack
import androidx.test.core.app.ActivityScenario
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.halo.fleet.ui.actions.statusMenu
import org.halo.fleet.api.ConnectionState
import org.halo.fleet.api.Connectivity
import org.halo.fleet.api.AttachmentFile
import org.halo.fleet.api.AttachmentUpload
import org.halo.fleet.api.SubscriptionStatus
import org.halo.fleet.sync.AgentList
import org.halo.fleet.sync.ContentBlock
import org.halo.fleet.sync.AgentListState
import org.halo.fleet.ui.AgentNavigation
import org.halo.fleet.ui.AgentScreenContent
import org.halo.fleet.ui.Destination
import org.halo.fleet.ui.SampleAgents
import org.halo.fleet.ui.SampleConversation
import org.halo.fleet.ui.SampleTrace
import org.halo.fleet.ui.ScreenshotTest.Appearance
import org.halo.fleet.ui.WithComposer
import org.halo.fleet.ui.agents.LocalClock
import org.halo.fleet.ui.agents.Section
import org.halo.fleet.ui.conversation.GalleryItem
import org.halo.fleet.ui.conversation.ChatItem
import org.halo.fleet.ui.conversation.ChatState
import org.halo.fleet.ui.conversation.LoadedMessages
import org.halo.fleet.ui.conversation.MessageIndex
import org.halo.fleet.ui.conversation.MessageNavigation
import org.halo.fleet.ui.conversation.MessageSelection
import org.halo.fleet.ui.conversation.MessageScope
import org.halo.fleet.ui.conversation.LoadState
import org.halo.fleet.ui.conversation.parseMarkdown
import org.halo.fleet.ui.conversation.ConversationBody
import org.halo.fleet.ui.queue.QueuedMessage
import org.halo.fleet.ui.queue.QueueEdit
import org.halo.fleet.ui.queue.QueueEditBar
import org.halo.fleet.ui.queue.QueueSheet
import org.halo.fleet.ui.queue.QueueView
import org.halo.fleet.ui.queue.queued
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import org.halo.fleet.ui.newagent.NewAgentContent
import org.halo.fleet.ui.newagent.SampleRoles
import org.halo.fleet.ui.theme.FleetTheme
import org.halo.fleet.ui.trace.TraceList
import org.halo.fleet.ui.trace.TraceState
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import kotlin.time.Duration

/**
 * The composer under a conversation in every appearance, and its other
 * states on a light phone.
 */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
internal class ComposerScreenshotTest(appearance: Appearance) : ComposerScreens(appearance) {

    @get:Rule
    override val compose = createEmptyComposeRule()

    private val steerOrQueue = ComposerAction.Send(enabled = true, chooseDelivery = true)

    /** A draft for a working agent, which can steer or queue, and two queued messages. */
    @Test
    fun composer() = capture("composer") {
        AgentWithComposer(quiet(), draft("Also run the flaky tests twice"), steerOrQueue, queued = queued, stashCount = 12)
    }

    /** A long reply that goes on behind the composer and two queued messages, fading as it goes. */
    @Test
    fun behind() {
        assumeTrue(appearance in setOf(Appearance.PhoneLight, Appearance.PhoneDark, Appearance.TabletLight))
        captureScreen("composer_behind") {
            AgentWithComposer(SampleConversation.reading(), draft(""), ComposerAction.Interrupt(pending = false, enabled = true), queued = queued)
        }
    }

    @Test
    fun media() {
        assumeTrue(appearance in setOf(Appearance.PhoneLight, Appearance.PhoneDark))
        capture("composer_media") {
            val audio = org.halo.fleet.sync.ContentBlock.Attachment("81", "audio/mp4", "Birdsong.m4a")
            val video = org.halo.fleet.sync.ContentBlock.Attachment("82", "video/mp4", "Garden.mp4")
            val chat = ChatState(load = LoadState.Ready, history = listOf(
                ChatItem.UserMessage("event:1", "What bird is this?", listOf(GalleryItem(video.blobId, video)), listOf(audio)),
            ))
            val files = listOf(audio, video).map {
                Attachment(checkNotNull(it.name), 200, null, null, AttachmentStatus.Ready(it.blobId), it.mediaType)
            }
            AgentWithComposer(chat, Draft("7", TextFieldState("Here’s another call"), files), steerOrQueue)
        }
    }

    @Test
    fun idle() = capture("composer_idle", only = Appearance.PhoneLight) {
        AgentWithComposer(quiet(), draft(""), ComposerAction.Send(enabled = false, chooseDelivery = false))
    }

    @Test
    fun withText() = capture("composer_text", only = Appearance.PhoneLight) {
        AgentWithComposer(
            quiet(),
            draft("Ship it, then write the release notes.\nKeep them short."),
            ComposerAction.Send(enabled = true, chooseDelivery = false),
        )
    }

    @Test
    fun interrupt() = capture("composer_interrupt", only = Appearance.PhoneLight) {
        AgentWithComposer(quiet(), draft(""), ComposerAction.Interrupt(pending = false, enabled = true))
    }

    @Test
    fun interrupting() = capture("composer_interrupting", only = Appearance.PhoneLight) {
        AgentWithComposer(quiet(), draft(""), ComposerAction.Interrupt(pending = true, enabled = false))
    }

    @Test
    fun queuedStack() = capture("composer_queued", only = Appearance.PhoneLight) {
        AgentWithComposer(
            quiet(),
            draft(""),
            ComposerAction.Interrupt(pending = false, enabled = true),
            queued = queued + queued("3", "", images = 2, others = 0) + queued("4", "The nightly build failed on lintDebug", call = "call_1"),
        )
    }

    /** Many queued messages scroll after three and a half lines, the newest by the composer. */
    @Test
    fun manyQueued() = capture("composer_queued_many", only = Appearance.PhoneLight) {
        AgentWithComposer(
            quiet(),
            draft(""),
            ComposerAction.Interrupt(pending = false, enabled = true),
            queued = (1..9).map { queued("$it", "Queued message $it", images = 0, others = 0) },
        )
    }

    /** Uploading, failed and ready images, which keep send disabled until all are ready. */
    @Test
    fun attachments() = capture("composer_attachments") {
        val images = remember {
            mutableStateListOf(
                attachment("screenshot.png", AttachmentStatus.Failed("Could not reach Fleet.")),
                attachment("IMG_2041.jpg", AttachmentStatus.Uploading(0.42f)),
                attachment("diagram.png", AttachmentStatus.Ready("1")),
            )
        }
        AgentWithComposer(
            quiet(),
            Draft("7", TextFieldState("What is wrong in these?"), images),
            ComposerAction.Send(enabled = false, chooseDelivery = false),
        )
    }

    /** A long draft with an image and four queued messages above a keyboard, where the field gives way and scrolls. */
    @Test
    fun longDraft() {
        assumeTrue(appearance == Appearance.PhoneLight)
        RuntimeEnvironment.setQualifiers("+h500dp")
        captureScreen("composer_long_draft") {
            val text = (1..12).joinToString("\n") { "Line $it of a long message about the release" }
            val images = remember { mutableStateListOf(attachment("diagram.png", AttachmentStatus.Ready("1"))) }
            AgentWithComposer(
                quiet(),
                Draft("7", TextFieldState(text), images),
                steerOrQueue,
                queued = queued + (3..4).map { queued("$it", "Queued message $it", images = 0, others = 0) },
            )
        }
    }

    @Test
    fun deliveryMenu() = capture("composer_delivery_menu", only = Appearance.PhoneLight) {
        val menu = remember { DeliveryMenu().apply { open() } }
        AgentWithComposer(quiet(), draft("Use the staging database instead"), steerOrQueue, menu = menu, stashCount = 12)
    }

    @Test
    fun idleMenu() = capture("composer_idle_menu", only = Appearance.PhoneLight) {
        val menu = remember { DeliveryMenu().apply { open() } }
        AgentWithComposer(quiet(), draft("Check this next"), ComposerAction.Send(true, false), menu = menu, stashCount = 0)
    }

    @Test
    fun stashSheet() = capture("stash_sheet") {
        val rows = listOf(
            queued("1", "Compare both layouts", images = 2),
            QueuedMessage("2", listOf(ContentBlock.Attachment("80", "audio/mp4", "Meeting.m4a"))),
            QueuedMessage("3", listOf(ContentBlock.Text("Check the transition"), ContentBlock.Attachment("81", "video/mp4", "Screen.mp4"))),
        )
        AgentWithComposer(quiet(), draft("Separate draft"), steerOrQueue, stashCount = rows.size)
        QueueSheet(
            rows, editable = true, expanded = "1", wide = wide, messages = remember { ShortMessages() },
            {}, {}, {}, { _, _ -> }, {}, images = SampleConversation.images, stashed = true, working = true, onTransfer = { _, _ -> },
        )
    }

    /** The composer stays below Trace, as in chat. */
    @Test
    fun trace() = capture("composer_trace") {
        AgentWithComposer(ChatState(load = LoadState.Ready), draft("Also run the flaky tests twice"), steerOrQueue, queued = queued, trace = SampleTrace.end())
    }

    /**
     * The queue open on a message, with its actions, its handles and a
     * background task's message, as a sheet on phones and a dialog on
     * tablets. The last message is being removed.
     */
    @Test
    fun queueSheet() = capture("queue_sheet") {
        AgentWithComposer(quiet(), draft(""), ComposerAction.Interrupt(pending = false, enabled = true), queued = sheetQueue, trace = SampleTrace.end())
        QueueSheet(
            sheetQueue, editable = true, expanded = "2", wide = wide, messages = remember { ShortMessages() },
            {}, {}, {}, { _, _ -> }, {}, images = SampleConversation.images, onTransfer = { _, _ -> },
        )
    }

    /** Hold a closed row by the handle, partway over its neighbour. */
    @Test
    fun queueDragging() {
        assumeTrue(appearance == Appearance.PhoneLight)
        val queue = listOf("First", "Second", "Third", "Fourth").map { queued(it, it) }
        captureScreen("queue_dragging", beforeCapture = {
            val row = compose.onNodeWithText("Second")
            val start = row.fetchSemanticsNode().boundsInRoot.top
            row.performTouchInput { down(centerRight + Offset(24.dp.toPx() + 4f, 0f)) }
            repeat(4) {
                row.performTouchInput { moveBy(Offset(0f, 12.dp.toPx())) }
                compose.mainClock.advanceTimeBy(50L)
            }
            ShadowLooper.idleMainLooper()
            compose.mainClock.advanceTimeBy(500L)
            check(row.fetchSemanticsNode().boundsInRoot.top > start)
        }) {
            AgentWithComposer(quiet(), draft(""), steerOrQueue, queued = queue)
            QueueSheet(queue, editable = true, expanded = "First", wide = false, messages = remember { ShortMessages() }, {}, {}, {}, { _, _ -> }, {}, images = SampleConversation.images)
        }
    }

    /** A subagent's queue, which opens but can't be changed. */
    @Test
    fun queueSheetSubagent() = capture("queue_sheet_subagent", only = Appearance.PhoneLight) {
        QueueSheet(sheetQueue.dropLast(1), editable = false, expanded = null, wide = false, messages = remember { ShortMessages() }, {}, {}, {}, { _, _ -> }, {}, images = SampleConversation.images)
    }

    /** Editing a queued message's text, which keeps its images. */
    @Test
    fun queueEdit() = capture("queue_edit") {
        AgentWithComposer(quiet(), draft(""), steerOrQueue, editing = sheetQueue[1])
    }

    @Test
    fun newAgent() = capture("composer_new_agent", only = Appearance.PhoneLight) {
        NewAgentContent(SampleRoles.page(SampleRoles.assistant), {}, {}) { chips ->
            ComposerBar(
                draft = draft("Find out why the nightly build got slower"),
                placeholder = "Describe your task…",
                action = ComposerAction.Send(enabled = true, chooseDelivery = false),
                enabled = true,
                sending = false,
                role = null,
                queued = emptyList(),
                messages = remember { ShortMessages() },
                images = SampleConversation.images,
                onSend = { _, _ -> },
                onInterrupt = {},
                onAttach = {},
                onRetry = {},
                onRemove = {},
                chips = chips,
            )
        }
    }

    @Test
    fun shortMessage() = capture("composer_short_message") {
        val messages = remember {
            // It stays for the capture, however long the test has run.
            ShortMessages().apply {
                show(ShortMessage("Could not reach Fleet. Your draft is kept.", ShortMessage.Action("Retry") {}, duration = Duration.INFINITE))
            }
        }
        AgentWithComposer(quiet(), draft("Hello"), ComposerAction.Send(enabled = true, chooseDelivery = false), messages = messages)
    }

    /**
     * A short exchange without images or a working indicator, since cached
     * images and running animations would draw differently from run to run.
     */
    private fun quiet() = ChatState(
        load = LoadState.Ready,
        history = listOf(
            ChatItem.UserMessage("event:1", "Can you check why the nightly build failed?", emptyList()),
            ChatItem.AgentReply(
                "event:2",
                parseMarkdown("The build failed in **`:app:lintDebug`**: two strings are unused.\n\nShall I remove them?"),
                copyText = "",
            ),
        ),
    )

    private val queued = listOf(
        queued("1", "Then update the changelog with everything that shipped this week", images = 0, others = 0),
        queued("2", "Compare these", images = 2, others = 1),
    )

    private val sheetQueue = listOf(
        queued("1", "Then update the changelog with everything that shipped this week"),
        queued("2", "Compare these two screenshots of the settings page.\n\nThe second one is from the tablet, where the list overlaps the header.", images = 2),
        queued("3", "The nightly build failed: :app:lintDebug found 2 unused strings.", call = "call_1"),
        queued("4", "Then tag the release").copy(removing = true),
    )

    private val wide: Boolean get() = appearance.qualifiers == RobolectricDeviceQualifiers.MediumTablet

    private fun attachment(name: String, status: AttachmentStatus) = Attachment(
        name,
        size = 2048,
        source = null,
        upload = AttachmentUpload(AttachmentFile(name, "image/png", 2048) { error("Not read here") }, "1"),
        status = status,
    )

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun appearances() = Appearance.entries.map { arrayOf(it) }
    }
}

/** Queue effects so scrolling the chat doesn't interrupt the ruler's first layout. */
@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
internal class MessageSearchScreenshotTest(appearance: Appearance) : ComposerScreens(appearance) {
    @get:Rule
    override val compose = createQueuedComposeRule()

    @Test
    fun messageGrip() {
        val chat = SampleConversation.reading()
        chat.navigation = MessageNavigation(MessageIndex("7", { error("Local only") })) {}
        captureScreen("message_grip", beforeCapture = {
            compose.onNodeWithContentDescription("Browse messages").assertExists()
        }) {
            AgentWithComposer(chat, draft("Let’s start with the API."), ComposerAction.Send(enabled = true, chooseDelivery = false))
        }
    }

    @Test
    fun shortRuler() {
        val chat = SampleConversation.reading()
        val single = appearance == Appearance.PhoneLight || appearance == Appearance.TabletDark
        if (single) chat.history = chat.history.take(2)
        val replies = LoadedMessages(chat.history).filtered(MessageScope.Agent)
        val selection = MessageSelection(replies, "2", false, null)
        chat.navigation = MessageNavigation(MessageIndex("7", { error("Local only") })) {}.apply { panel = selection }
        captureScreen(if (single) "message_single" else "message_pair") {
            AgentWithComposer(chat, draft("Let’s start with the API."), ComposerAction.Send(enabled = true, chooseDelivery = false))
        }
    }

    @Test
    fun messageSearch() {
        val chat = SampleConversation.reading()
        chat.history = chat.history + (3..120).map { number ->
            val text = when (number) {
                5, 29, 88 -> "Check the invoice totals."
                30 -> "How would you preserve new invoices and payments? Please give me a rollback checklist."
                else -> "Which team owns step $number?"
            }
            ChatItem.UserMessage("event:${number + 2}", text, emptyList())
        }
        val selection = MessageSelection(LoadedMessages(chat.history), "32", false, null)
        kotlinx.coroutines.runBlocking {
            selection.edit("invoice")
            selection.search()
            selection.loadPreview()
        }
        chat.navigation = MessageNavigation(MessageIndex("7", { error("Local only") })) {}.apply { panel = selection }
        captureScreen("message_search", beforeCapture = {
            compose.onNodeWithText("invoice").assertExists()
        }) {
            AgentWithComposer(chat, draft("Let’s start with the API."), ComposerAction.Send(enabled = true, chooseDelivery = false))
        }
    }

    @Test
    fun longMessagesAboveKeyboard() = keyboard(attachment = false)

    @Test
    fun narrowKeyboardWithAttachment() = keyboard(attachment = true)

    private fun keyboard(attachment: Boolean) {
        assumeTrue(appearance == Appearance.PhoneLight || appearance == Appearance.PhoneLargeFont)
        RuntimeEnvironment.setQualifiers(if (attachment) "+w320dp-h500dp" else "+h500dp")
        val history = (1..12345).map { number ->
            val text = if (number == 12345) "Can we preserve invoices created during the migration if we roll back? Include a checklist for testing the change."
                else "Check invoice $number."
            ChatItem.UserMessage("event:$number", text, emptyList())
        }
        val selection = MessageSelection(LoadedMessages(history), null, true, null)
        kotlinx.coroutines.runBlocking {
            selection.edit("invoice")
            selection.search()
        }
        val chat = ChatState(load = LoadState.Ready, history = history)
        chat.navigation = MessageNavigation(MessageIndex("7", { error("Local only") })) {}.apply { panel = selection }
        captureScreen(if (attachment) "message_search_attachment" else "message_search_keyboard") {
            val text = (1..10).joinToString("\n") { "Step $it of the rollback checklist" }
            val files = if (attachment) listOf(Attachment("Call.m4a", 200, null, null, AttachmentStatus.Ready("81"), "audio/mp4")) else emptyList()
            val draft = remember { Draft("7", TextFieldState(text), files) }
            AgentWithComposer(chat, draft, ComposerAction.Send(enabled = true, chooseDelivery = false))
        }
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun appearances() = Appearance.entries.map { arrayOf(it) }
    }
}

@OptIn(ExperimentalRoborazziApi::class)
internal abstract class ComposerScreens(protected val appearance: Appearance) {
    abstract val compose: ComposeTestRule

    @Before
    fun configure() {
        RuntimeEnvironment.setQualifiers(appearance.qualifiers)
        if (appearance.night) RuntimeEnvironment.setQualifiers("+night")
        RuntimeEnvironment.setFontScale(appearance.fontScale)
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
    }

    protected fun draft(text: String) = Draft("7", TextFieldState(text), mutableStateListOf())

    @Composable
    protected fun AgentWithComposer(
        chat: ChatState,
        draft: Draft,
        action: ComposerAction,
        queued: List<QueuedMessage> = emptyList(),
        menu: DeliveryMenu = remember { DeliveryMenu() },
        messages: ShortMessages = remember { ShortMessages() },
        trace: TraceState? = null,
        editing: QueuedMessage? = null,
        stashCount: Int? = null,
    ) {
        val list = AgentListState(AgentList().apply { page(SampleAgents.all) }.snapshot, complete = true, status = SubscriptionStatus.Live)
        val backStack = remember { NavBackStack<Destination>(Destination.AgentList, Destination.Agent(SampleAgents.READY)) }
        AgentNavigation(
            backStack = backStack,
            list = list,
            roleTitles = SampleAgents.roleTitles,
            connection = ConnectionState(Connectivity.Stage.Live, null),
            section = Section.Ready,
            onChooseSection = {},
            onLoadSettled = {},
            onRetryConnection = {},
            agentScreen = { agent, chrome ->
                AgentScreenContent(chat, trace ?: remember { TraceState() }, agent.id, list.agents, SampleAgents.roleTitles, chrome, onShowTrace = {}, menu = statusMenu(list.agents[agent.id], null)) {
                    WithComposer(
                        showComposer = true,
                        composer = {
                            if (editing != null) {
                                val scope = rememberCoroutineScope()
                                val edit = remember {
                                    QueueEdit("7", editing, Attachments(scope, { _, _ -> error("No uploads") }, {}, {}, {}))
                                }
                                QueueEditBar(edit, editing, messages, SampleConversation.images, onSave = {}, onCancel = {})
                            } else {
                                ComposerBar(
                                    draft = draft,
                                    placeholder = "Send a message…",
                                    action = action,
                                    enabled = true,
                                    sending = false,
                                    role = if (stashCount == null) "Assistant" else "Fleet Android developer",
                                    stashCount = stashCount,
                                    queued = QueueView(queued, trace != null).visible,
                                    messages = messages,
                                    images = SampleConversation.images,
                                    onSend = { _, _ -> },
                                    onInterrupt = {},
                                    onAttach = {},
                                    onRetry = {},
                                    onRemove = {},
                                    menu = menu,
                                )
                            }
                        },
                    ) {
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
                                        onSelectRow = {},
                                        onShowCall = {},
                                        onRevealed = {},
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

    protected fun capture(screen: String, only: Appearance? = null, content: @Composable () -> Unit) {
        assumeTrue(only == null || appearance == only)
        captureScreen(screen, content = content)
    }

    /**
     * Captures every window, so that menus show, after two seconds on the
     * test's own clock. Animations then stand at the same frame on every run,
     * whatever ran before in the same process.
     */
    protected fun captureScreen(screen: String, beforeCapture: () -> Unit = {}, content: @Composable () -> Unit) {
        val application = RuntimeEnvironment.getApplication()
        shadowOf(application.packageManager).addActivityIfNotPresent(ComponentName(application, ComponentActivity::class.java))
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { it.setContent { Themed(content) } }
            compose.mainClock.advanceTimeBy(SETTLE_MILLIS)
            ShadowLooper.idleMainLooper()
            compose.mainClock.advanceTimeBy(SETTLE_MILLIS)
            beforeCapture()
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
}

private const val SETTLE_MILLIS = 2_000L
