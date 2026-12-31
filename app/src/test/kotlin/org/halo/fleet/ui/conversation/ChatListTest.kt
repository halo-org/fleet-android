package org.halo.fleet.ui.conversation

import android.provider.Settings
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import kotlinx.coroutines.Dispatchers
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.SilenceMediaSource
import org.halo.fleet.sync.ContentBlock
import org.halo.fleet.ui.WithComposer
import org.halo.fleet.ui.theme.FleetTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** How the chat list places, keeps and recomposes its items. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h700dp")
class ChatListTest {

    @get:Rule
    val compose = createComposeRule()

    private val images = BlobImages(fetch = { error("No images here") }, decoding = Dispatchers.Unconfined)

    private fun messages(range: IntRange): List<ChatItem> = range.map { ChatItem.UserMessage("event:$it", "Message $it", emptyList()) }

    private val showing = mutableStateOf(true)

    @androidx.annotation.OptIn(UnstableApi::class)
    @Test
    fun `audio belongs to the chat rather than its visible row`() {
        val file = ContentBlock.Attachment("8", "audio/mp4", "Voice.m4a")
        val media = BlobImages(fetch = { error("Not an image") }, mediaSource = { SilenceMediaSource.Factory().setDurationUs(60_000_000).createMediaSource() })
        val note = ChatItem.UserMessage("event:41", "", emptyList(), listOf(file))
        val chat = ChatState(load = LoadState.Ready, history = messages(1..40) + note)
        compose.setContent {
            if (showing.value) ChatList(chat, media, {}, {})
        }
        // A visible playing timeline requests a frame continuously, so drive these frames ourselves.
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("Play Voice.m4a").performClick()
        compose.mainClock.advanceTimeBy(500)
        val playback = compose.runOnIdle { checkNotNull(media.playback) }
        compose.onNodeWithContentDescription("Seek").assertExists()
        compose.onNodeWithText("1×").assertExists()
        compose.onNodeWithContentDescription("Playback speed").performClick()
        compose.mainClock.advanceTimeBy(100)
        compose.runOnIdle { assertEquals(1.25f, playback.player.playbackParameters.speed) }
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText("1.25×").assertExists()
        compose.onNode(hasScrollAction()).performTouchInput { swipeDown() }
        compose.mainClock.advanceTimeBy(1_000)
        compose.mainClock.autoAdvance = true
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Message 1"))
        compose.onNodeWithText("Voice.m4a").assertDoesNotExist()
        compose.runOnIdle {
            assertTrue(media.playback === playback)
            showing.value = false
        }
        compose.runOnIdle { assertTrue(media.playback == null) }
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    @Test
    fun `tool audio survives folding but stops when its message leaves chat`() {
        val file = ContentBlock.Attachment("8", "audio/mp4", "Voice.m4a")
        val media = BlobImages(fetch = { error("Not an image") }, mediaSource = { SilenceMediaSource.Factory().setDurationUs(60_000_000).createMediaSource() })
        val note = ChatItem.ToolImages("event:2", emptyList(), listOf(file))
        val chat = ChatState(load = LoadState.Ready, history = listOf(note))
        compose.setContent { ChatList(chat, media, {}, {}) }
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("Play Voice.m4a").performClick()
        compose.mainClock.advanceTimeBy(500)
        val playback = compose.runOnIdle { checkNotNull(media.playback) }
        chat.history = listOf(ChatItem.Fold("fold:3", listOf(note)))
        compose.mainClock.autoAdvance = true
        compose.onNodeWithText("Voice.m4a").assertDoesNotExist()
        compose.runOnIdle { assertTrue(media.playback === playback) }

        chat.history = emptyList()
        compose.runOnIdle { assertTrue(media.playback == null) }
    }

    @Test
    fun `a page without visible items loads earlier history before positioning`() {
        val chat = ChatState(load = LoadState.Ready, older = OlderHistory.Available)
        var loads = 0
        compose.setContent { ChatList(chat, images, onLoadOlder = { loads++ }, onLeave = {}) }
        compose.runOnIdle { assertEquals(1, loads) }
    }

    /** A list scrolled as far down as it goes. */
    private fun hasScrollToEnd() = SemanticsMatcher("is at its end") { node ->
        val range = node.config[SemanticsProperties.VerticalScrollAxisRange]
        range.value() >= range.maxValue() - 2f
    }

    /** How many times each item has composed. */
    private val counts = mutableMapOf<String, Int>()

    // Observe after each layout, before waiting for idle can hide a dip. Reading the position in
    // onPlaced would itself make Compose place the bubble again whenever its parent moves.
    private val steeringTops = mutableListOf<Float>()

    // Made once, outside composition, so that it is the same lambda however often the chat recomposes.
    private val countingItem: @Composable LazyItemScope.(ChatItem, BlobImages, Boolean, Modifier, (OpenedGallery) -> Unit) -> Unit =
        { item, images, _, modifier, onOpenImage ->
            counts.merge(item.key, 1, Int::plus)
            val tracked = if (item.key == steer.key) modifier.onGloballyPositioned { steeringTops += it.positionInRoot().y } else modifier
            ChatItemView(item, images, onOpenImage, tracked)
        }

    private fun show(chat: ChatState, positions: MutableList<ReadingPosition>? = null) {
        compose.setContent {
            if (showing.value) FleetTheme(lightColorScheme()) {
                ChatList(
                    chat = chat,
                    images = images,
                    onLoadOlder = {},
                    onLeave = { positions?.add(it) },
                    itemContent = countingItem,
                )
            }
        }
        compose.waitForIdle()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `a blob link loads on tap and never opens an external URI`() {
        val fetched = mutableListOf<String>()
        val files = BlobImages(fetch = { fetched += it; "Hello".encodeToByteArray() }, decoding = Dispatchers.Unconfined)
        val source = "[Report](fleet://blob/123)"
        val item = ChatItem.AgentReply("event:1", parseMarkdown(source), source)
        val chat = ChatState(load = LoadState.Ready, history = listOf(item))
        compose.setContent {
            FleetTheme(lightColorScheme()) { ChatList(chat, files, onLoadOlder = {}, onLeave = {}) }
        }
        compose.onNodeWithText("Report").assertIsDisplayed()
        assertTrue(fetched.isEmpty())
        compose.onNodeWithText("Report").performTouchInput { click(Offset(12f, centerY)) }
        compose.waitForIdle()
        assertEquals(listOf("123"), fetched)
        compose.onNodeWithText("Save file").assertIsDisplayed()
    }

    @Test
    fun `a conversation opens at its end`() {
        show(ChatState(load = LoadState.Ready, history = messages(1..60)))

        compose.onNodeWithText("Message 60").assertIsDisplayed()
        compose.onNodeWithText("Message 1").assertIsNotDisplayed()
    }

    @Test
    fun `earlier history arriving above keeps the reader's place`() {
        val chat = ChatState(
            load = LoadState.Ready,
            history = messages(101..160),
            restore = ReadingPosition(end = false, key = "event:120", offset = 10),
        )
        show(chat)
        val before = compose.onNodeWithText("Message 120").getUnclippedBoundsInRoot()

        chat.history = messages(1..160)
        compose.waitForIdle()

        assertEquals(before, compose.onNodeWithText("Message 120").getUnclippedBoundsInRoot())
        compose.onNodeWithText("Message 100").assertIsNotDisplayed()
    }

    @Test
    fun `earlier history arriving while the reader is at the very top keeps them there too`() {
        val chat = ChatState(
            load = LoadState.Ready,
            history = messages(101..160),
            restore = ReadingPosition(end = false, key = "event:101", offset = 0),
        )
        show(chat)
        val before = compose.onNodeWithText("Message 101").getUnclippedBoundsInRoot()

        chat.history = messages(1..160)
        compose.waitForIdle()

        assertEquals(before, compose.onNodeWithText("Message 101").getUnclippedBoundsInRoot())
    }

    @Test
    fun `streamed text recomposes the preview and nothing else`() {
        val chat = ChatState(load = LoadState.Ready, history = messages(1..5))
        show(chat)
        chat.preview = listOf(ChatItem.AgentReply(ChatItem.PREVIEW, parseMarkdown("Token 0"), copyText = null))
        compose.waitForIdle()
        val settled = counts.toMap()

        for (token in 1..20) {
            chat.preview = listOf(ChatItem.AgentReply(ChatItem.PREVIEW, parseMarkdown("Token $token"), copyText = null))
            compose.waitForIdle()
        }

        compose.onNodeWithText("Token 20").assertIsDisplayed()
        assertEquals(settled, counts)
        assertEquals(1, counts["event:5"])
    }

    @Test
    fun `a new message composes itself and leaves the others alone`() {
        val chat = ChatState(load = LoadState.Ready, history = messages(1..5))
        show(chat)
        val settled = counts.toMap()

        // Each update gives a new list, with the items that did not change kept.
        chat.history = chat.history + messages(6..6)
        compose.waitForIdle()

        compose.onNodeWithText("Message 6").assertIsDisplayed()
        assertEquals(1, counts["event:6"])
        assertEquals(settled, counts - "event:6")
    }

    @Test
    fun `scrolling up stops following, and coming back to the end resumes it`() {
        val chat = ChatState(load = LoadState.Ready, history = messages(1..60))
        show(chat)

        compose.onNode(hasScrollAction()).performTouchInput { swipeDown() }
        chat.history = messages(1..61)
        compose.waitForIdle()
        compose.onNodeWithText("Message 61").assertIsNotDisplayed()

        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Message 61"))
        compose.onNode(hasScrollAction()).performTouchInput { swipeUp() }
        chat.history = messages(1..62)
        compose.waitForIdle()
        compose.onNodeWithText("Message 62").assertIsDisplayed()
    }

    @Test
    fun `an item that grows while following, as an image loads, keeps the end in view`() {
        val chat = ChatState(load = LoadState.Ready, history = messages(1..30))
        val grown = mutableStateOf(0.dp)
        compose.setContent {
            FleetTheme(lightColorScheme()) {
                ChatList(chat, images, onLoadOlder = {}, onLeave = {}, itemContent = { item, images, _, _, onOpenImage ->
                    Column {
                        ChatItemView(item, images, onOpenImage)
                        if (item.key == "event:30") Spacer(Modifier.height(grown.value))
                    }
                })
            }
        }
        compose.waitForIdle()

        grown.value = 300.dp
        compose.waitForIdle()

        compose.onNode(hasScrollAction()).assert(hasScrollToEnd())
    }

    @Test
    fun `the latest button and sending both glide to the end and follow again`() {
        val chat = ChatState(load = LoadState.Ready, history = messages(1..60))
        show(chat)
        compose.onNode(hasScrollAction()).performTouchInput { swipeDown() }
        compose.waitForIdle()

        compose.onNodeWithContentDescription("Scroll to latest").performClick()
        compose.waitForIdle()
        chat.history = messages(1..61)
        compose.waitForIdle()
        compose.onNodeWithText("Message 61").assertIsDisplayed()

        compose.onNode(hasScrollAction()).performTouchInput { swipeDown() }
        compose.waitForIdle()
        chat.showLatest()
        compose.waitForIdle()
        chat.history = messages(1..62)
        compose.waitForIdle()
        compose.onNodeWithText("Message 62").assertIsDisplayed()
    }

    @Test
    fun `the end stays in view above the composer floating over it, as it grows`() {
        val chat = ChatState(load = LoadState.Ready, history = messages(1..30))
        val queued = mutableIntStateOf(0)
        compose.setContent {
            FleetTheme(lightColorScheme()) {
                WithComposer(
                    showComposer = true,
                    composer = {
                        Column(Modifier.testTag("floating")) {
                            repeat(queued.intValue) { Spacer(Modifier.fillMaxWidth().height(40.dp)) }
                            Spacer(Modifier.fillMaxWidth().height(96.dp))
                        }
                    },
                ) {
                    ChatList(chat, images, onLoadOlder = {}, onLeave = {}, itemContent = countingItem)
                }
            }
        }
        compose.waitForIdle()

        fun assertLastAbove() {
            val last = compose.onNodeWithText("Message 30").getUnclippedBoundsInRoot()
            val floating = compose.onNodeWithTag("floating").getUnclippedBoundsInRoot()
            assertTrue("$last ends under $floating", last.bottom <= floating.top)
            assertTrue("$last is not in view", last.top >= 0.dp)
            compose.onNode(hasScrollAction()).assert(hasScrollToEnd())
        }
        assertLastAbove()
        // The list goes on behind the composer.
        assertTrue(compose.onNode(hasScrollAction()).getUnclippedBoundsInRoot().bottom > compose.onNodeWithTag("floating").getUnclippedBoundsInRoot().top)

        queued.intValue = 2
        compose.waitForIdle()
        assertLastAbove()

        queued.intValue = 0
        compose.waitForIdle()
        assertLastAbove()
    }

    private fun reply(key: String, text: String) = ChatItem.AgentReply(key, parseMarkdown(text), copyText = text)

    private val steps = (31..35).map { reply("event:$it", "Step $it") }

    @Test
    fun `a fold opens and closes in place`() {
        val chat = ChatState(load = LoadState.Ready, history = messages(1..1) + ChatItem.Fold("fold:36", steps) + reply("event:36", "Done."))
        show(chat)
        compose.onNodeWithText("Step 31").assertDoesNotExist()

        compose.onNodeWithText("5 earlier messages").performClick()
        compose.onNodeWithText("Step 31").assertIsDisplayed()

        compose.onNodeWithText("5 earlier messages").performClick()
        compose.onNodeWithText("Step 31").assertDoesNotExist()
    }

    private fun animate() =
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)

    @Test
    fun `the messages of a fold that moves cannot be reached`() {
        animate()
        val chat = ChatState(load = LoadState.Ready, history = messages(1..1) + ChatItem.Fold("fold:36", steps) + reply("event:36", "Done."))
        chat.toggleFold("fold:36")
        show(chat)

        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("5 earlier messages").performClick()
        compose.mainClock.advanceTimeBy(128)

        compose.onNodeWithText("Step 31").assertDoesNotExist()
        assertTrue("fold:36" !in chat.folds)
    }

    @Test
    fun `a fold turns back from where it got to`() {
        animate()
        val chat = ChatState(load = LoadState.Ready, history = messages(1..1) + ChatItem.Fold("fold:36", steps) + reply("event:36", "Done."))
        show(chat)
        val tops = mutableListOf<Float>()
        val done = { compose.onNodeWithText("Done.").getUnclippedBoundsInRoot().top.value }

        val tap = { compose.onNodeWithText("5 earlier messages").performSemanticsAction(SemanticsActions.OnClick) }
        compose.mainClock.autoAdvance = false
        tap()
        repeat(6) {
            compose.mainClock.advanceTimeByFrame()
            tops += done()
        }
        tap()
        repeat(6) {
            compose.mainClock.advanceTimeByFrame()
            tops += done()
        }

        // The reply keeps the fold's pace as it turns, then goes back up.
        assertTrue("$tops", kotlin.math.abs(tops[6] - tops[5]) <= kotlin.math.abs(tops[5] - tops[4]))
        assertTrue("$tops", tops.last() < tops[6])
    }

    @Test
    @Config(qualifiers = "w400dp-h1600dp")
    fun `a fold that opens on a tall screen hands its messages to the list where they are`() {
        animate()
        val steps = (101..130).map { reply("event:$it", "Step $it") }
        val chat = ChatState(load = LoadState.Ready, history = messages(1..1) + ChatItem.Fold("fold:131", steps) + reply("event:131", "Done."))
        show(chat)

        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("30 earlier messages").performClick()
        // The reply has gone below the view by the time the list shows the messages.
        var shown = false
        while (compose.onAllNodesWithText("Step 101").fetchSemanticsNodes().isEmpty()) {
            shown = compose.onAllNodesWithText("Done.").fetchSemanticsNodes().any { it.boundsInRoot.top < 1600 * it.layoutInfo.density.density }
            compose.mainClock.advanceTimeByFrame()
        }
        assertTrue(!shown)
    }

    private fun streaming(key: String, text: String) = ChatItem.AgentReply(key, parseMarkdown(text), copyText = null)

    @Test
    fun `replies in progress keep their places as the response arrives and folds`() {
        val lines = (1..40).joinToString("\n\n") { "Final line $it" }
        val chat = ChatState(load = LoadState.Ready, history = messages(1..1))
        show(chat)
        chat.previewAfter = "1"
        chat.preview = listOf(streaming(ChatItem.PREVIEW, "Searching first."), streaming("preview:1", lines))
        compose.waitForIdle()
        val before = compose.onNodeWithText("Final line 1").getUnclippedBoundsInRoot()

        chat.showHistory(messages(1..1) + ChatItem.Fold("fold:2", listOf(reply("event:2", "Searching first."))) + reply("event:2:1", lines))
        chat.preview = emptyList()
        compose.waitForIdle()

        assertEquals(before, compose.onNodeWithText("Final line 1").getUnclippedBoundsInRoot())
        compose.onNodeWithText("Searching first.").assertDoesNotExist()
    }

    @Test
    fun `an interrupted reply in progress leaves the view to the messages before it`() {
        val chat = ChatState(load = LoadState.Ready, history = listOf(reply("event:2", "An earlier answer")) + messages(3..3))
        show(chat)
        chat.previewAfter = "3"
        chat.preview = listOf(streaming(ChatItem.PREVIEW, (1..40).joinToString("\n\n") { "Line $it" }))
        compose.waitForIdle()

        chat.showHistory(chat.history + ChatItem.Marker("event:4", MarkerKind.Interrupted))
        chat.preview = emptyList()
        compose.waitForIdle()

        compose.onNodeWithText("Message 3").assertIsDisplayed()
    }

    @Test
    fun `earlier history leaves replies in progress where they are`() {
        val chat = ChatState(load = LoadState.Ready, history = messages(101..101))
        show(chat)
        chat.preview = listOf(streaming(ChatItem.PREVIEW, (1..40).joinToString("\n\n") { "Line $it" }))
        compose.waitForIdle()
        val before = compose.onNodeWithText("Line 1").getUnclippedBoundsInRoot()

        chat.history = listOf(reply("event:50", "An older answer")) + messages(101..101)
        compose.waitForIdle()

        assertEquals(before, compose.onNodeWithText("Line 1").getUnclippedBoundsInRoot())
    }

    @Test
    fun `a fold waits while the reader is on a reply in progress that it holds`() {
        val chat = ChatState(load = LoadState.Ready, preview = listOf(streaming(ChatItem.PREVIEW, "Searching first."), streaming("preview:1", "Found")))
        chat.previewAfter = "1"
        chat.reading = { it == ChatItem.PREVIEW }
        chat.showHistory(messages(1..1) + ChatItem.Fold("fold:2", listOf(reply("event:2", "Searching first."))) + reply("event:2:1", "Found it."))

        assertEquals(listOf("event:1", "event:2", "event:2:1"), chat.history.map { it.key })
    }

    @Test
    fun `a reply in progress is matched by its run, even before the next run shows`() {
        val chat = ChatState(load = LoadState.Ready, preview = listOf(streaming(ChatItem.PREVIEW, "Searching first.")))
        chat.previewAfter = "1"
        chat.reading = { it == ChatItem.PREVIEW }
        chat.showHistory(messages(1..1) + ChatItem.Fold("fold:2", listOf(reply("event:2", "Searching first."))) + reply("event:2:1", "Found it."))

        assertEquals(listOf("event:1", "event:2", "event:2:1"), chat.history.map { it.key })
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `text being selected stays open as the response arrives`() {
        val chat = ChatState(load = LoadState.Ready, history = messages(1..1))
        show(chat)
        chat.previewAfter = "1"
        val note = ChatItem.AgentReply(ChatItem.PREVIEW, parseMarkdown("A finished note."), copyText = "A finished note.")
        chat.preview = listOf(note, streaming("preview:1", "Found"))
        compose.waitForIdle()
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions)).performCustomAccessibilityActionWithLabel("Select text")
        compose.onNodeWithText("Select text").assertIsDisplayed()

        chat.showHistory(messages(1..1) + reply("event:2", "A finished note.") + reply("event:2:1", "Found it."))
        chat.preview = emptyList()
        compose.waitForIdle()

        compose.onNodeWithText("Select text").assertIsDisplayed()
    }

    @Test
    fun `a fold that forms keeps the final reply where it was read`() {
        val lines = (1..40).joinToString("\n\n") { "Final line $it" }
        val chat = ChatState(load = LoadState.Ready, history = messages(1..1) + steps)
        show(chat)
        chat.previewAfter = "35"
        chat.preview = listOf(streaming(ChatItem.PREVIEW, lines))
        compose.waitForIdle()
        val before = compose.onNodeWithText("Final line 1").getUnclippedBoundsInRoot()

        chat.showHistory(messages(1..1) + ChatItem.Fold("fold:36", steps) + reply("event:36", lines))
        chat.preview = emptyList()
        compose.waitForIdle()

        assertEquals(before, compose.onNodeWithText("Final line 1").getUnclippedBoundsInRoot())
        compose.onNodeWithText("Step 35").assertDoesNotExist()
    }

    @Test
    fun `a fold that closes by more than the view can scroll back moves what is above and below it together`() {
        val final = reply("event:36", (1..5).joinToString("\n\n") { "Final line $it" })
        val before = messages(1..1) + steps.take(3) + final
        assertMovesTogether(before, messages(1..1) + ChatItem.Fold("fold:36", steps.take(3)) + final)
    }

    @Test
    fun `folds that close together share the room the view has to scroll back`() {
        val final = reply("event:36", (1..2).joinToString("\n\n") { "Final line $it" })
        val before = messages(1..1) + steps.take(2) + messages(33..33) + steps.drop(3) + final
        val folded = messages(1..1) + ChatItem.Fold("fold:33", steps.take(2)) + messages(33..33) + ChatItem.Fold("fold:36", steps.drop(3)) + final
        assertMovesTogether(before, folded)
    }

    @Test
    fun `a reply that arrives with its fold while following rises into view, and nothing turns back`() {
        val steps = steps.take(3)
        val earlier = (2..5).map { reply("event:$it", "Earlier answer $it\n\nwith a second paragraph") }
        val chat = ChatState(load = LoadState.Ready, history = earlier + messages(1..1) + steps)
        show(chat)
        // A reply not yet composed lies below the view.
        val top = { text: String ->
            if (compose.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty()) Float.MAX_VALUE
            else compose.onNodeWithText(text).getUnclippedBoundsInRoot().top.value
        }
        var before = top("Message 1") to top("Final line 1")

        compose.mainClock.autoAdvance = false
        chat.showHistory(earlier + messages(1..1) + ChatItem.Fold("fold:36", steps) + reply("event:36", (1..6).joinToString("\n\n") { "Final line $it" }))
        var latest = false
        repeat(40) {
            compose.mainClock.advanceTimeByFrame()
            latest = latest || compose.onAllNodesWithContentDescription("Scroll to latest").fetchSemanticsNodes().isNotEmpty()
            val after = top("Message 1") to top("Final line 1")
            assertTrue("$before then $after", after.first <= before.first && after.second <= before.second)
            before = after
        }

        compose.onNodeWithText("Final line 1").assertIsDisplayed()
        assertFalse("the latest button showed", latest)
    }

    @Test
    fun `a chunk of text at the end glides into view rather than jumping`() {
        val chat = ChatState(load = LoadState.Ready, history = messages(1..12))
        show(chat)
        val top = { compose.onNodeWithText("Message 12").getUnclippedBoundsInRoot().top.value }
        val start = top()

        compose.mainClock.autoAdvance = false
        chat.previewAfter = "12"
        chat.preview = listOf(streaming(ChatItem.PREVIEW, "A first line of the chunk.\n\nAnd a second one."))
        val tops = (1..30).map {
            compose.mainClock.advanceTimeByFrame()
            top()
        }

        val moves = (listOf(start) + tops).zipWithNext { before, after -> before - after }
        assertTrue(moves.sum() > 0f)
        assertTrue("$moves", moves.max() < moves.sum() / 2)
    }

    @Test
    fun `a new line of streamed text glides into view`() {
        val chat = ChatState(load = LoadState.Ready, history = messages(1..12))
        chat.previewAfter = "12"
        chat.preview = listOf(streaming(ChatItem.PREVIEW, "A first line"))
        show(chat)
        val top = { compose.onNodeWithText("Message 12").getUnclippedBoundsInRoot().top.value }
        val start = top()

        compose.mainClock.autoAdvance = false
        chat.preview = listOf(streaming(ChatItem.PREVIEW, "A first line  \nand a second"))
        val tops = (1..30).map {
            compose.mainClock.advanceTimeByFrame()
            top()
        }

        val moves = (listOf(start) + tops).zipWithNext { before, after -> before - after }
        assertTrue(moves.sum() > 0f)
        assertTrue("$moves", moves.max() < moves.sum() / 2)
        compose.onNode(hasScrollAction()).assert(hasScrollToEnd())
    }

    private val steer = ChatItem.UserMessage("message:1", "Keep it short", emptyList())

    private fun steerWhileStreaming(history: IntRange, settle: Boolean = true): ChatState {
        animate()
        val chat = ChatState(load = LoadState.Ready, history = messages(history))
        chat.preview = listOf(streaming(ChatItem.PREVIEW, "A first line"))
        show(chat)
        compose.mainClock.autoAdvance = settle
        chat.showLatest()
        chat.pending = listOf(steer)
        if (settle) {
            compose.waitForIdle()
            val top = steeringTops.last()
            steeringTops.clear()
            steeringTops += top
        }
        compose.mainClock.autoAdvance = false
        return chat
    }

    private fun frames(count: Int) {
        repeat(count) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
        }
    }

    @Test
    fun `a steering message stays steady as the view follows the reply above it`() {
        val chat = steerWhileStreaming(1..12)
        val above = { compose.onNodeWithText("Message 12").getUnclippedBoundsInRoot().top }
        val start = above()

        chat.preview = listOf(streaming(ChatItem.PREVIEW, "A first line  \nand a second"))
        frames(6)
        // Another chunk arrives before the first has finished moving.
        chat.preview = listOf(streaming(ChatItem.PREVIEW, "A first line  \nand a second\n\nAnother paragraph."))
        frames(30)

        assertTrue(above() < start)
        assertEquals("$steeringTops", 1, steeringTops.distinct().size)
        compose.onNode(hasScrollAction()).assert(hasScrollToEnd())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `a steering message stays at the bottom as tokens wrap onto new lines`() {
        val chat = steerWhileStreaming(1..60)
        val above = { compose.onNodeWithText("Message 60").getUnclippedBoundsInRoot().top }
        val start = above()

        repeat(60) { index ->
            chat.preview = listOf(streaming(ChatItem.PREVIEW, "A first line" + " token".repeat(index + 1)))
            frames(1)
        }
        frames(24)

        assertTrue(above() < start)
        assertEquals("$steeringTops", 1, steeringTops.distinct().size)
        compose.onNode(hasScrollAction()).assert(hasScrollToEnd())
    }

    @Test
    fun `a steering message gliding into view never turns back as the reply grows`() {
        val chat = steerWhileStreaming(1..12, settle = false)
        frames(6)
        chat.preview = listOf(streaming(ChatItem.PREVIEW, "A first line  \nand a second\n\nAnother paragraph."))
        frames(24)

        assertTrue(steeringTops.first() > steeringTops.last())
        assertTrue("$steeringTops", steeringTops.zipWithNext().all { (before, after) -> after <= before })
        compose.onNode(hasScrollAction()).assert(hasScrollToEnd())
    }

    @Test
    fun `in a short chat a steering message moves down smoothly as the reply grows`() {
        val chat = steerWhileStreaming(1..1)
        chat.preview = listOf(streaming(ChatItem.PREVIEW, "A first line  \nand a second"))
        frames(30)

        val moves = steeringTops.zipWithNext { before, after -> after - before }
        assertTrue(moves.sum() > 0f)
        assertTrue("$moves", moves.min() >= 0f && moves.max() < moves.sum() / 2)
    }

    @Test
    fun `the composer growing as a new line glides in keeps the end in view at once`() {
        val chat = ChatState(load = LoadState.Ready, history = messages(1..30))
        chat.previewAfter = "30"
        chat.preview = listOf(streaming(ChatItem.PREVIEW, "A first line"))
        val queued = mutableIntStateOf(0)
        compose.setContent {
            FleetTheme(lightColorScheme()) {
                WithComposer(
                    showComposer = true,
                    composer = {
                        Column(Modifier.testTag("floating")) {
                            repeat(queued.intValue) { Spacer(Modifier.fillMaxWidth().height(40.dp)) }
                            Spacer(Modifier.fillMaxWidth().height(96.dp))
                        }
                    },
                ) {
                    ChatList(chat, images, onLoadOlder = {}, onLeave = {}, itemContent = countingItem)
                }
            }
        }
        compose.waitForIdle()

        compose.mainClock.autoAdvance = false
        chat.preview = listOf(streaming(ChatItem.PREVIEW, "A first line  \nand a second"))
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        queued.intValue = 2
        repeat(2) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
        }

        compose.onNode(hasScrollAction()).assert(hasScrollToEnd())
    }

    @Test
    fun `a reply that grows past the view as it glides in stops at its top`() {
        val chat = ChatState(load = LoadState.Ready, history = messages(1..12))
        show(chat)

        val frames = { count: Int ->
            repeat(count) {
                compose.mainClock.advanceTimeByFrame()
                compose.waitForIdle()
            }
        }
        compose.mainClock.autoAdvance = false
        compose.runOnIdle {
            chat.previewAfter = "12"
            chat.preview = listOf(streaming(ChatItem.PREVIEW, "Reply line 1\n\nReply line 2"))
        }
        frames(3)
        compose.runOnIdle { chat.preview = listOf(streaming(ChatItem.PREVIEW, (1..40).joinToString("\n\n") { "Reply line $it" })) }
        frames(60)

        val top = compose.onAllNodesWithText("Reply line 1").fetchSemanticsNodes().single().boundsInRoot.top
        assertTrue("$top", top >= 0f && top <= with(compose.density) { 24.dp.toPx() })
        compose.mainClock.autoAdvance = true
        compose.onNodeWithContentDescription("Scroll to latest").performClick()
        compose.onNode(hasScrollAction()).assert(hasScrollToEnd())
    }

    /** Shows [before] at its end, then [after], and checks that its first message and final reply move in step as folds close. */
    private fun assertMovesTogether(before: List<ChatItem>, after: List<ChatItem>) {
        val chat = ChatState(load = LoadState.Ready, history = before)
        show(chat)
        val top = { text: String -> compose.onNodeWithText(text).getUnclippedBoundsInRoot().top.value }
        val above = top("Message 1")
        val below = top("Final line 1")

        compose.mainClock.autoAdvance = false
        chat.showHistory(after)
        val moves = (1..40).map {
            compose.mainClock.advanceTimeByFrame()
            top("Message 1") - above to below - top("Final line 1")
        }

        val (down, up) = moves.last()
        assertTrue(down > 0f && up > 0f)
        for ((moved, rose) in moves) assertEquals(moved / down, rose / up, 0.05f)
    }

    @Test
    fun `opening a fold at the end shows its first message`() {
        val steps = (101..150).map { reply("event:$it", "Step $it") }
        val chat = ChatState(load = LoadState.Ready, history = messages(1..1) + ChatItem.Fold("fold:151", steps) + reply("event:151", "Done."))
        show(chat)

        compose.onNodeWithText("50 earlier messages").performClick()
        compose.waitForIdle()

        compose.onNodeWithText("Step 101").assertIsDisplayed()
    }

    @Test
    fun `a fold waits to form while the reader has one of its messages in view`() {
        val steps = (31..35).map { step -> reply("event:$step", (0..10).joinToString("\n\n") { "Step $step.$it" }) }
        val chat = ChatState(
            load = LoadState.Ready,
            history = messages(1..30) + steps,
            restore = ReadingPosition(end = false, key = "event:33", offset = 0),
        )
        show(chat)
        val before = compose.onNodeWithText("Step 33.0").getUnclippedBoundsInRoot().top

        chat.showHistory(messages(1..30) + ChatItem.Fold("fold:36", steps) + reply("event:36", "Done."))
        compose.waitForIdle()

        assertTrue(chat.history.none { it is ChatItem.Fold })
        assertEquals(before, compose.onNodeWithText("Step 33.0").getUnclippedBoundsInRoot().top)
    }

    @Test
    fun `the dock skips a message when only its trailing gap is visible`() {
        val offset = with(compose.density) { 60.dp.roundToPx() }
        val chat = ChatState(load = LoadState.Ready, history = messages(1..60),
            restore = ReadingPosition(end = false, key = "event:15", offset = offset))
        compose.setContent {
            ChatList(chat, images, {}, {}) { _, _, _, _, _ -> Spacer(Modifier.height(48.dp)) }
        }
        compose.waitForIdle()
        assertEquals("event:15", chat.position?.invoke()?.key)
        assertEquals("16", chat.position?.invoke()?.cursor)
    }

    @Test
    fun `a long page above a drag keeps its anchor during and after the gesture`() {
        val chat = ChatState(load = LoadState.Ready, history = messages(1..1) + messages(201..300), restore = ReadingPosition(end = false, key = "event:204"))
        show(chat)
        val list = compose.onNode(hasScrollAction())
        val row = compose.onNodeWithText("Message 204")
        list.performTouchInput { down(center); moveBy(Offset(0f, 100f)) }
        val before = row.getUnclippedBoundsInRoot()
        chat.history = messages(1..300)
        compose.waitForIdle()
        assertEquals(before, row.getUnclippedBoundsInRoot())
        list.performTouchInput { cancel() }
        compose.waitForIdle()
        assertEquals(before, row.getUnclippedBoundsInRoot())
    }

    @Test
    fun `a preview keeps its place through a large prepend and committing during a drag`() {
        val text = (1..50).joinToString("\n\n") { "Step $it" }
        val chat = ChatState(load = LoadState.Ready, history = messages(201..201),
            preview = listOf(streaming(ChatItem.PREVIEW, text)), restore = ReadingPosition(false, key = ChatItem.PREVIEW, offset = 90))
        chat.previewAfter = "201"
        show(chat)
        chat.history = messages(101..201)
        compose.waitForIdle()
        assertEquals(ChatItem.PREVIEW, chat.position?.invoke()?.key)
        val list = compose.onNode(hasScrollAction())
        list.performTouchInput { down(center); moveBy(Offset(0f, -100f)) }
        val top = compose.onNodeWithText("Step 9").getUnclippedBoundsInRoot().top
        compose.runOnIdle {
            chat.history = messages(1..201) + reply("event:202", text)
            chat.preview = emptyList()
        }
        compose.waitForIdle()
        assertEquals(top, compose.onNodeWithText("Step 9").getUnclippedBoundsInRoot().top)
        list.performTouchInput { cancel() }
        compose.waitForIdle()
        assertEquals("event:202", chat.position?.invoke()?.key)
        assertEquals(top, compose.onNodeWithText("Step 9").getUnclippedBoundsInRoot().top)
    }

    @Test
    fun `a page arriving during a jump does not strand the reader halfway down`() {
        val chat = ChatState(load = LoadState.Ready, history = messages(11..40), restore = ReadingPosition(end = false, key = "event:18"))
        show(chat)
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("Scroll to latest").performClick()
        compose.mainClock.advanceTimeBy(64)
        chat.history = messages(1..40)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNodeWithText("Message 40").assertIsDisplayed()
        compose.onNode(hasScrollAction()).assert(hasScrollToEnd())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h700dp-xxhdpi")
    fun `a reply with thousands of code lines can fold and reopen inline`() {
        val code = "```kt\n" + "println(42)\n".repeat(6000) + "```"
        val large = reply("event:1", code)
        val chat = ChatState(load = LoadState.Ready, history = listOf(large))
        show(chat)
        chat.showHistory(listOf(ChatItem.Fold("fold:2", listOf(large, reply("event:3", "Checking"))), reply("event:2", "Done")))
        compose.waitForIdle()
        compose.onNodeWithText("2 earlier messages").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("println(42)", substring = true).assertExists()
    }

    @Test
    fun `leaving remembers whether the reader was at the end`() {
        val positions = mutableListOf<ReadingPosition>()
        val chat = ChatState(load = LoadState.Ready, history = messages(1..60))
        show(chat, positions = positions)

        showing.value = false
        compose.waitForIdle()

        assertEquals(listOf(ReadingPosition(end = true)), positions)
    }
}
