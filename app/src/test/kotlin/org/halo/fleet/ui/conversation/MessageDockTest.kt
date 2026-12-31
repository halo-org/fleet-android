package org.halo.fleet.ui.conversation

import android.os.Looper
import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.dp
import java.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.sync.FleetJson
import org.halo.fleet.ui.DraftComposer
import org.halo.fleet.ui.WithComposer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h800dp")
class MessageDockTest {
    @get:Rule val compose = createComposeRule()
    private val images = BlobImages(fetch = { error("No images") }, decoding = Dispatchers.Unconfined)
    private val chat = ChatState(
        load = LoadState.Ready,
        history = (100..180).map { ChatItem.UserMessage("event:$it", "Question $it", emptyList()) },
        restore = ReadingPosition(false, key = "event:150", offset = 13),
    )
    private val calls = mutableListOf<String>()
    private val index = MessageIndex("7", { path ->
        calls += path
        val response = when (path) {
            "/agents/7/message-index?limit=1&around=180&author=all" ->
                """{"total":181,"messages":[{"position":181,"cursor":"180","preview":"Question 180"}]}"""
            "/agents/7/message-index?limit=61&around=150&author=all" ->
                """{"total":181,"messages":[{"position":151,"cursor":"150","preview":"Question 150"}]}"""
            "/agents/7/message-index?search=Old&author=all" -> """{"positions":[8]}"""
            "/agents/7/message-index?limit=61&offset=0&highlight=Old&author=all" ->
                """{"total":181,"messages":[{"position":8,"cursor":"7","preview":"Old question"}]}"""
            "/agents/7/events?direction=forward&limit=100&from=6" ->
                """[{"cursor":"7","payload":{"type":"input","content":[{"type":"text","text":"Old question"}]}}]"""
            "/agents/7/events?direction=backward&limit=100&from=7" -> "[]"
            else -> error(path)
        }
        ApiResponse(FleetJson.parseToJsonElement(response), "500")
    }, Dispatchers.Unconfined)
    private val navigation = MessageNavigation(index) {}

    private lateinit var back: OnBackPressedDispatcher
    private var left = false
    private val ticks = mutableListOf<HapticFeedbackType>()
    private val feedback = object : HapticFeedback {
        override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
            ticks += hapticFeedbackType
        }
    }

    private fun show(nav: MessageNavigation = navigation) {
        compose.setContent {
            back = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            BackHandler { left = true }
            CompositionLocalProvider(LocalMessageNavigation provides nav, LocalHapticFeedback provides feedback) {
                ConversationBody(chat, images, false, {}, {}, { chat.restore = it })
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun `a reply-only range refreshes its marker after a new committed reply`() {
        chat.older = OlderHistory.Available
        chat.loadedFrom = "400"
        chat.history = listOf(ChatItem.UserMessage("event:50", "Isolated", emptyList())) +
            (400..480).map { ChatItem.AgentReply("event:$it", parseMarkdown("Reply"), "Reply") }
        chat.restore = ReadingPosition(false, key = "event:450")
        val service = MessageIndex("7", { path ->
            calls += path
            val end = path.substringAfter("around=").substringBefore('&')
            val json = """{"total":$end,"messages":[{"position":$end,"cursor":"$end","author":"agent","preview":"Reply"}]}"""
            ApiResponse(FleetJson.parseToJsonElement(json), "500")
        }, Dispatchers.Unconfined)
        show(MessageNavigation(service) {})
        compose.onNodeWithContentDescription("Browse messages").assertIsDisplayed()
        compose.runOnIdle { chat.history += ChatItem.AgentReply("event:481", parseMarkdown("Next"), "Next") }
        compose.waitForIdle()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithContentDescription("Browse messages").assertIsDisplayed()
        assertEquals(listOf("480", "481").map { "/agents/7/message-index?limit=1&around=$it&author=all" }, calls)
    }

    @Test
    fun `filter preserves the query and jump reveals the exact run inside a fold`() {
        chat.restore = ReadingPosition(false, key = "event:100")
        fun reply(key: String, text: String) = ChatItem.AgentReply(key, parseMarkdown(text), text)
        chat.history = listOf(
            ChatItem.UserMessage("event:0", "invoice", emptyList()),
            ChatItem.Fold("fold:2", listOf(reply("event:1", "Checking"), reply("event:1:1", "Found the invoice"))),
            reply("event:2", "Finished"),
        ) + chat.history
        show()
        compose.onNodeWithContentDescription("Browse messages").performClick()
        compose.runOnIdle { assertEquals(85, navigation.panel!!.total) }
        compose.onNodeWithContentDescription("Filter by author: All").performClick()
        compose.onNodeWithText("Agent").performClick()
        compose.runOnIdle { assertEquals(3, navigation.panel!!.total) }
        compose.onNodeWithContentDescription("Next match").assertDoesNotExist()
        compose.onNodeWithContentDescription("Search conversation").performTextInput("invoice")
        compose.waitUntil(5000) { navigation.panel?.hits == listOf(2) }
        compose.onNodeWithContentDescription("Filter by author: Agent").performClick()
        compose.onNodeWithText("All messages").performClick()
        compose.waitUntil(5000) { navigation.panel?.hits == listOf(1, 3) }
        compose.runOnIdle { assertEquals("event:1:1", navigation.panel!!.preview?.key) }
        compose.onNodeWithText("Jump").performClick()
        compose.runOnIdle {
            assertEquals(setOf("fold:2"), chat.folds)
            assertEquals("event:1:1", chat.position!!.invoke().key)
            assertTrue(calls.isEmpty())
        }
        compose.onNodeWithContentDescription("Browse messages").performClick()
        compose.runOnIdle {
            assertEquals(85, navigation.panel!!.total)
            assertEquals(3, navigation.panel!!.position)
        }
    }

    @Test
    @Config(qualifiers = "w400dp-h230dp")
    fun `a long nonmatch with an inline author shows the original preview`() {
        show()
        compose.onNodeWithContentDescription("Search conversation").performClick()
        compose.onNodeWithContentDescription("Search conversation").performTextInput("fee".repeat(15))
        compose.onNodeWithText("You  Question 150").assertIsDisplayed()
        compose.waitUntil(5000) { navigation.panel?.searching == false }
        compose.onNodeWithText("No matches").assertIsDisplayed()
    }

    @Test
    fun `load earlier extends the active page rather than the live tail on a user-only server`() {
        val service = MessageIndex("7", { path ->
            calls += path
            if ("message-index" in path) throw ApiError(400, null, "Unknown field")
            val range = when (path.substringAfter("direction=")) {
                "forward&limit=100&from=99" -> 100..199
                "backward&limit=100&from=100" -> 99 downTo 0
                else -> error(path)
            }
            val events = range.joinToString(prefix = "[", postfix = "]") {
                """{"cursor":"$it","payload":{"type":"input","content":[{"type":"text","text":"Old $it"}]}}"""
            }
            ApiResponse(FleetJson.parseToJsonElement(events), "500")
        }, Dispatchers.Unconfined)
        chat.loadedFrom = "500"
        chat.history = listOf(ChatItem.UserMessage("event:500", "Live", emptyList()))
        chat.earlier = runBlocking { service.jump("100") }
        show(MessageNavigation(service) {})
        compose.onNodeWithContentDescription("Browse messages").performClick()
        compose.onNodeWithText("Load earlier").performClick()
        compose.runOnIdle {
            assertEquals("event:0", chat.timeline.first().key)
            assertEquals("event:150", chat.position!!.invoke().key)
            assertEquals(1, calls.count { "direction=backward" in it })
        }
    }

    @Test
    fun `partial history makes no index request at the latest message`() {
        chat.restore = null
        chat.older = OlderHistory.Available
        show()
        compose.mainClock.advanceTimeBy(500)
        assertTrue(calls.isEmpty())
    }

    @Test
    fun `a partial chat uses one global marker while scrolling and prepending`() {
        chat.older = OlderHistory.Available
        show()
        compose.onNodeWithText("151 / 181").assertDoesNotExist()
        val ruler = compose.onNodeWithContentDescription("Browse messages")
        fun checkPosition(expected: Int) {
            ruler.performClick()
            compose.runOnIdle {
                val panel = navigation.panel!!
                assertEquals(expected, panel.position)
                assertEquals(181, panel.total)
                assertEquals("Question ${expected - 1}", panel.preview?.preview)
            }
            compose.onNodeWithContentDescription("Close").performClick()
        }
        checkPosition(151)
        compose.onNode(hasScrollAction()).performScrollToIndex(35)
        checkPosition(136)
        compose.runOnIdle {
            chat.history = (80..99).map { ChatItem.UserMessage("event:$it", "Older $it", emptyList()) } + chat.history
        }
        checkPosition(136)
        assertEquals(listOf("/agents/7/message-index?limit=1&around=180&author=all"), calls)
        assertTrue(ticks.isEmpty())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `the grip stays put on every frame as an older page arrives`() {
        chat.older = OlderHistory.Available
        chat.restore = ReadingPosition(false, key = "event:102")
        show()
        val ruler = compose.onNodeWithContentDescription("Browse messages")
        val handle = ruler.captureToImage().asAndroidBitmap()
        compose.mainClock.autoAdvance = false
        chat.older = OlderHistory.Loading
        compose.mainClock.advanceTimeBy(300)
        chat.history = (50..99).map { ChatItem.UserMessage("event:$it", "Older $it", emptyList()) } + chat.history
        chat.older = OlderHistory.Available
        repeat(4) { frame ->
            compose.mainClock.advanceTimeByFrame()
            assertTrue("Frame $frame", handle.sameAs(ruler.captureToImage().asAndroidBitmap()))
        }
        assertEquals("event:102", chat.position!!.invoke().key)
    }

    @Test
    fun `opening before the last page renders keeps the global scale`() {
        chat.loadedFrom = "100"
        chat.older = OlderHistory.Loading
        show()
        compose.runOnIdle {
            chat.lastPageFrom = "0"
            chat.older = OlderHistory.None
        }
        val grip = compose.onNodeWithContentDescription("Browse messages")
        grip.performClick()
        compose.runOnIdle { assertEquals(151, navigation.panel!!.position) }
        compose.onNodeWithContentDescription("Close").performClick()
        compose.runOnIdle {
            chat.loadedFrom = "0"
            chat.history = (0..99).map { ChatItem.UserMessage("event:$it", "Older $it", emptyList()) } + chat.history
        }
        grip.performClick()
        compose.runOnIdle {
            assertEquals(151, navigation.panel!!.position)
            assertEquals(181, navigation.panel!!.total)
            assertEquals(1, calls.size)
        }
    }

    @Test
    fun `adjacent ticks share a pending page and reopening keeps it until history resets`() {
        val reply = CompletableDeferred<Unit>()
        val service = MessageIndex("7", { path ->
            calls += path
            val rows = if ("limit=1&" in path) 181..181 else {
                reply.await()
                1..61
            }
            val messages = rows.joinToString { """{"position":$it,"cursor":"${it - 1}","preview":"Item $it"}""" }
            ApiResponse(FleetJson.parseToJsonElement("""{"total":181,"messages":[$messages]}"""), "500")
        }, Dispatchers.Unconfined)
        chat.older = OlderHistory.Available
        val nav = MessageNavigation(service) {}
        show(nav)
        val ruler = compose.onNodeWithContentDescription("Browse messages")
        ruler.performClick()
        compose.runOnIdle { nav.panel!!.select(30) }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(150)
        assertEquals(2, calls.size)
        compose.runOnIdle { nav.panel!!.select(31) }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(150)
        assertEquals(2, calls.size)
        reply.complete(Unit)
        compose.onNodeWithText("Item 31").assertIsDisplayed()
        compose.onNodeWithContentDescription("Close").performClick()
        ruler.performClick()
        compose.runOnIdle {
            nav.panel!!.select(14)
            assertEquals("Item 14", nav.panel!!.preview?.preview)
            assertEquals(2, calls.size)
            nav.reset()
        }
        compose.waitForIdle()
        ruler.performClick()
        compose.runOnIdle {
            nav.panel!!.select(14)
            assertEquals(null, nav.panel!!.preview)
        }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("Item 14").assertIsDisplayed()
        assertEquals(4, calls.size)
    }

    @Test
    fun `an open callback from before a reset cannot restore an old selection`() {
        chat.older = OlderHistory.Available
        show()
        val open = compose.onNodeWithContentDescription("Browse messages").fetchSemanticsNode()
            .config[SemanticsActions.OnClick].action!!
        compose.runOnIdle {
            navigation.reset()
            assertEquals(false, open())
            assertEquals(null, navigation.panel)
        }
    }

    @Test
    fun `with no index the panel identifies the limited range`() {
        chat.older = OlderHistory.Available
        val old = MessageNavigation(MessageIndex("7", { calls += it; throw ApiError(404, null, "Not found") })) {}
        show(old)
        compose.onNodeWithText("51 / 81").assertDoesNotExist()
        compose.onNodeWithContentDescription("Browse messages").performClick()
        compose.onNodeWithText("Loaded messages only").assertIsDisplayed()
        assertEquals(1, calls.size)
    }

    @Test
    fun `haptics come from selection changes not from opening or cancelling`() {
        show()
        compose.onNodeWithContentDescription("Browse messages").performClick()
        assertTrue(ticks.isEmpty())
        compose.onNodeWithContentDescription("Next message").performClick()
        assertEquals(listOf(HapticFeedbackType.SegmentTick), ticks)
        compose.onNodeWithContentDescription("Browse messages").performTouchInput { swipeLeft() }
        assertTrue(HapticFeedbackType.SegmentFrequentTick in ticks)
        val count = ticks.size
        compose.onNodeWithContentDescription("Close").performClick()
        assertEquals(count, ticks.size)
    }

    @Test
    fun `every slow adjacent selection ticks but rapid changes coalesce`() {
        show()
        val ruler = compose.onNodeWithContentDescription("Browse messages")
        ruler.performClick()
        ruler.performTouchInput {
            val step = Offset(width / 80f, 0f)
            down(center + step * 10f)
            repeat(5) { moveBy(step, 100) }
            moveBy(Offset.Zero, 100)
            up()
        }
        compose.runOnIdle {
            assertEquals(56, navigation.panel!!.position)
            assertEquals(List(5) { HapticFeedbackType.SegmentTick }, ticks)
            ticks.clear()
        }
        ruler.performTouchInput {
            val step = Offset(width / 80f, 0f)
            down(center + step * 15f)
            repeat(12) { moveBy(step, 8) }
            up()
        }
        compose.runOnIdle {
            assertEquals(68, navigation.panel!!.position)
            assertEquals(4, ticks.size)
        }
    }

    @Test
    fun `one message keeps search and jump but cannot step or scrub away`() {
        chat.history = chat.history.mapIndexed { i, item ->
            if (i == 0) item else ChatItem.Marker(item.key, MarkerKind.Compacted)
        }
        show()
        val ruler = compose.onNodeWithContentDescription("Browse messages")
        ruler.performClick()
        compose.onNodeWithContentDescription("Previous message").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Next message").assertIsNotEnabled()
        ruler.performTouchInput { swipeLeft() }
        compose.runOnIdle {
            assertEquals(1, navigation.panel!!.position)
            assertTrue(ticks.isEmpty())
        }
        compose.onNodeWithContentDescription("Search conversation").performTextInput("Question")
        compose.waitUntil(timeoutMillis = 5000) { navigation.panel?.hits == listOf(1) }
        compose.onNodeWithText("1 of 1").assertIsDisplayed()
        compose.onNodeWithText("Jump").performClick()
        compose.runOnIdle { assertEquals("event:100", chat.position!!.invoke().key) }
    }

    @Test
    fun `the grip and expanded ruler select the same compact ticks`() {
        RuntimeEnvironment.setQualifiers("+420dpi")
        chat.history = chat.history.mapIndexed { i, item ->
            if (i % 20 == 0) item else ChatItem.Marker(item.key, MarkerKind.Compacted)
        }
        show()
        val ruler = compose.onNodeWithContentDescription("Browse messages")
        ruler.performTouchInput {
            down(center)
            moveBy(Offset(32.dp.toPx(), 0f))
            up()
        }
        compose.runOnIdle { assertEquals(4, navigation.panel!!.position) }
        for (position in listOf(2, 1, 3, 5, 4)) {
            ruler.performTouchInput { click(center + Offset((position - 3) * 32.dp.toPx(), 0f)) }
            compose.runOnIdle { assertEquals(position, navigation.panel!!.position) }
        }
        compose.runOnIdle { assertEquals("event:150", chat.position!!.invoke().key) }
    }

    @Test
    fun `holding the grip and dragging follows the same track as starting expanded`() {
        RuntimeEnvironment.setQualifiers("+380dpi")
        show()
        val ruler = compose.onNodeWithContentDescription("Browse messages")
        ruler.performTouchInput { down(center) }
        compose.runOnIdle { assertEquals(51, navigation.panel!!.position) }
        val track = ruler.fetchSemanticsNode().boundsInRoot
        fun drag() {
            for (i in listOf(2, 3, 6, 7)) {
                compose.onRoot().performTouchInput { moveTo(Offset(track.left + track.width * i / 8, track.center.y)) }
                compose.runOnIdle { assertEquals(1 + i * 10, navigation.panel!!.position) }
            }
            compose.onRoot().performTouchInput { up() }
        }
        drag()
        ruler.performTouchInput { down(center) }
        drag()
    }

    @Test
    fun `a jump folds commentary before the next page loads and reveals the answer without scrolling`() {
        val next = CompletableDeferred<Unit>()
        val service = MessageIndex("7", { path ->
            fun reply(cursor: Int, text: String) =
                """{"cursor":"$cursor","payload":{"type":"model_response","output":[{"type":"text","text":"$text"}]}}"""
            val events = when (path.substringAfter("direction=")) {
                "forward&limit=100" -> (0..99).joinToString(prefix = "[", postfix = "]") {
                    if (it == 0) """{"cursor":"0","payload":{"type":"input","content":[{"type":"text","text":"Question"}]}}"""
                    else reply(it, "Update $it")
                }
                "forward&limit=100&from=99" -> {
                    next.await()
                    """[${reply(100, "Answer")},{"cursor":"101","payload":{"type":"turn_end","reason":"completed"}}]"""
                }
                else -> error(path)
            }
            ApiResponse(FleetJson.parseToJsonElement(events), "500")
        }, Dispatchers.Unconfined)
        chat.loadedFrom = "102"
        chat.history = chat.history.drop(2)
        chat.earlier = runBlocking { service.jump("0") }
        chat.restore = ReadingPosition(false, key = "event:0")
        show(MessageNavigation(service) {})
        compose.onNodeWithText("99 earlier messages").assertIsDisplayed()
        compose.onNodeWithText("Update 1").assertDoesNotExist()
        next.complete(Unit)
        compose.onNodeWithText("Answer").assertIsDisplayed()
        compose.onNodeWithText("99 earlier messages").performClick()
        compose.onNodeWithText("Update 1").assertIsDisplayed()
    }

    @Test
    fun `scrolling loads only the adjacent pages and meets the live tail without duplicates`() {
        val service = MessageIndex("7", { path ->
            val cursors = when (path.substringAfter("direction=")) {
                "forward&limit=100&from=6" -> 7..106
                "backward&limit=100&from=7" -> 6 downTo 0
                "forward&limit=100&from=106" -> 107..206
                "forward&limit=100&from=206" -> 207..306
                else -> error(path)
            }
            val events = cursors.joinToString(prefix = "[", postfix = "]") {
                """{"cursor":"$it","payload":{"type":"input","content":[{"type":"text","text":"Old $it"}]}}"""
            }
            ApiResponse(FleetJson.parseToJsonElement(events), "500")
        }, Dispatchers.Unconfined)
        chat.loadedFrom = "300"
        chat.history = (300..380).map { ChatItem.UserMessage("event:$it", "Live $it", emptyList()) }
        chat.earlier = runBlocking { service.jump("7") }
        chat.restore = ReadingPosition(false, key = "event:7")
        show(MessageNavigation(service) {})
        compose.runOnIdle {
            assertEquals("event:7", chat.position!!.invoke().key)
            assertEquals("event:0", chat.timeline.first().key)
            assertEquals("event:106", chat.timeline.last().key)
            assertTrue(chat.hasGap)
        }
        val list = compose.onNode(hasScrollAction())
        list.performScrollToIndex(106)
        compose.runOnIdle { assertEquals("event:206", chat.timeline.last().key) }
        list.performScrollToIndex(206)
        compose.runOnIdle {
            assertTrue(!chat.hasGap)
            assertEquals((0..380).map { "event:$it" }, chat.timeline.map { it.key })
            assertEquals(chat.history.first(), chat.timeline[300])
        }
    }

    @Test
    fun `search is available from the shortcut without scrolling first`() {
        chat.restore = null
        show()
        compose.runOnIdle { navigation.shortcut++ }
        compose.onNodeWithContentDescription("Search conversation").performTextInput("Question 123")
        compose.runOnIdle { assertEquals("Question 123", navigation.panel!!.query) }
        compose.onNodeWithContentDescription("Clear search").performClick()
        compose.onNodeWithContentDescription("Close").performClick()
        compose.onNodeWithContentDescription("Browse messages").assertDoesNotExist()
    }

    @Test
    fun `a jump is an ordinary scroll position even after prepending history`() {
        show()
        compose.onNodeWithContentDescription("Search conversation").performClick()
        compose.onNodeWithContentDescription("Search conversation").performTextInput("Question 123")
        compose.waitForIdle()
        compose.waitUntil(timeoutMillis = 5000) { navigation.panel?.preview?.cursor == "123" }
        compose.onNodeWithText("Jump").performClick()
        compose.runOnIdle {
            assertEquals("event:123", chat.position!!.invoke().key)
            chat.history = listOf(ChatItem.UserMessage("event:2", "Earlier", emptyList())) + chat.history
        }
        compose.onNodeWithContentDescription("Back to reading").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals("event:123", chat.position!!.invoke().key)
            back.onBackPressed()
        }
        compose.runOnIdle { assertTrue(left) }
        assertTrue(calls.isEmpty())
    }

    @Test
    fun `dragging the grip previews without relocating the reader`() {
        show()
        compose.onNodeWithContentDescription("Browse messages").performTouchInput {
            down(center)
            moveBy(Offset(-100.dp.toPx(), 0f))
            up()
        }
        compose.runOnIdle {
            assertTrue(navigation.panel!!.position < 30)
            assertEquals("event:150", chat.position!!.invoke().key)
        }
        compose.onNodeWithContentDescription("Close").performClick()
        compose.runOnIdle { assertEquals(null, navigation.panel) }
    }

    @Test
    fun `a distant result scrolls in the same list and leaves the live tail intact`() {
        chat.older = OlderHistory.Available
        chat.loadedFrom = "100"
        show()
        compose.onNodeWithContentDescription("Search conversation").performClick()
        compose.onNodeWithContentDescription("Search conversation").performTextInput("Old")
        compose.waitForIdle()
        compose.waitUntil(timeoutMillis = 5000) { navigation.panel?.preview?.cursor == "7" }
        compose.onNodeWithText("Jump").performClick()
        compose.onNodeWithText("Old question").assertIsDisplayed()
        compose.onNodeWithText("Back to chat").assertDoesNotExist()
        compose.onNodeWithContentDescription("Back to reading").assertDoesNotExist()
        compose.onNodeWithContentDescription("Scroll to latest").performClick()
        compose.runOnIdle {
            assertTrue(chat.position!!.invoke().end)
            assertEquals("event:100", chat.history.first().key)
        }
        assertEquals(4, calls.count { "?limit=1&" !in it })
    }

    @Test
    fun `the ruler and jump stay above a real composer when space is tight`() {
        compose.setContent {
            CompositionLocalProvider(LocalMessageNavigation provides navigation) {
                Box(Modifier.height(300.dp)) {
                    WithComposer(true, { DraftComposer() }) {
                        ConversationBody(chat, images, false, {}, {}, {})
                    }
                }
            }
        }
        val draft = compose.onNodeWithText("Let’s start with the API.")
        draft.performTouchInput { click() }
        compose.onNodeWithContentDescription("Search conversation").performClick()
        compose.onNodeWithContentDescription("Search conversation").assertIsDisplayed()
        draft.assertIsDisplayed()
        compose.onNodeWithContentDescription("Browse messages").performTouchInput { swipeLeft() }
        val target = compose.runOnIdle { navigation.panel!!.position }
        assertTrue(target < 30)
        compose.onNodeWithText("Jump").performTouchInput { click() }
        compose.onNodeWithContentDescription("Scroll to latest").assertIsDisplayed()
        compose.onNodeWithText("Let’s start with the API.").assertIsDisplayed()
    }

    @Test
    fun `a visible reference tick just outside the selection can be tapped`() {
        chat.history = chat.history.take(30)
        chat.restore = ReadingPosition(false, key = "event:111")
        show()
        val ruler = compose.onNodeWithContentDescription("Browse messages")
        ruler.performClick()
        compose.runOnIdle { assertEquals(12, navigation.panel!!.position) }
        // A reference tick at 100 dp is just over 8 dp from the selection.
        ruler.performTouchInput { click(Offset(100.dp.toPx(), center.y)) }
        compose.runOnIdle { assertEquals(13, navigation.panel!!.position) }
    }

    @Test
    fun `cancelling before the index arrives discards the deferred drag`() = cancelEarlyDrag(beforeReply = true)

    @Test
    fun `cancelling just after the index arrives restores the resolved reading position`() = cancelEarlyDrag(beforeReply = false)

    @Test
    fun `cancelling before fallback keeps the loaded reading position`() = cancelEarlyDrag(beforeReply = true, unsupported = true)

    private fun cancelEarlyDrag(beforeReply: Boolean, unsupported: Boolean = false) {
        val reply = CompletableDeferred<Unit>()
        val delayed = MessageNavigation(MessageIndex("7", {
            reply.await()
            if (unsupported) throw ApiError(404, null, "Not found")
            val rows = (1..5).joinToString { """{"position":$it,"cursor":"${70 + it * 20}","preview":"Item $it"}""" }
            ApiResponse(FleetJson.parseToJsonElement("""{"total":5,"messages":[$rows]}"""), "700")
        }, Dispatchers.Unconfined)) {}
        chat.history = chat.history.mapIndexed { i, item ->
            if (i in listOf(30, 50, 70)) item else ChatItem.Marker(item.key, MarkerKind.Compacted)
        }
        chat.older = OlderHistory.Available
        show(delayed)
        val ruler = compose.onNodeWithContentDescription("Browse messages")
        ruler.performClick()
        ruler.performTouchInput {
            down(center)
            moveBy(Offset(-80.dp.toPx(), 0f))
        }
        compose.runOnIdle { assertTrue(delayed.panel!!.opening) }
        if (beforeReply) ruler.performTouchInput { cancel() }
        reply.complete(Unit)
        compose.waitUntil(timeoutMillis = 5000) { delayed.panel?.opening == false }
        if (!beforeReply) {
            compose.runOnIdle { assertEquals(1, delayed.panel!!.position) }
            ruler.performTouchInput { cancel() }
        }
        compose.runOnIdle {
            val panel = delayed.panel!!
            assertEquals(if (unsupported) 2 else 4, panel.position)
            assertEquals("150", panel.preview?.cursor)
        }
    }

    @Test
    fun `an index arriving during a drag keeps the selected fraction`() {
        // 152 dp is an odd number of pixels on a 420 dpi phone.
        RuntimeEnvironment.setQualifiers("+420dpi")
        val reply = CompletableDeferred<ApiResponse>()
        val delayed = MessageNavigation(MessageIndex("7", { reply.await() }, Dispatchers.Unconfined)) {}
        chat.older = OlderHistory.Available
        compose.setContent { ChatList(chat, images, {}, {}, navigation = delayed) }
        val ruler = compose.onNodeWithContentDescription("Browse messages")
        val grip = ruler.fetchSemanticsNode().boundsInRoot
        val target = grip.center - Offset(grip.width * .25f, 0f)
        ruler.performTouchInput {
            down(center)
            moveTo(center - Offset(center.x * .5f, 0f))
        }
        compose.runOnIdle { assertTrue(delayed.panel!!.opening) }
        reply.complete(ApiResponse(FleetJson.parseToJsonElement(
            """{"total":24000,"messages":[{"position":23970,"cursor":"150","preview":"Reading"}]}"""
        ), "700"))
        compose.waitForIdle()
        val full = ruler.fetchSemanticsNode().boundsInRoot
        val expected = 1 + ((target.x - full.left) / full.width * 23999).toInt()
        compose.runOnIdle { assertTrue(delayed.panel!!.position in expected - 1..expected + 1) }
        compose.onRoot().performTouchInput { up() }
        compose.runOnIdle { assertTrue(delayed.panel!!.position in expected - 1..expected + 1) }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `the grip leaves with the chat when back takes it off the top of the stack`() {
        chat.navigation = navigation
        chat.older = OlderHistory.Available
        val onTop = mutableStateOf(true)
        compose.setContent {
            CompositionLocalProvider(LocalMessageNavigation provides navigation.takeIf { onTop.value }) {
                ConversationBody(chat, images, false, {}, {}, {})
            }
        }
        val ruler = compose.onNodeWithContentDescription("Browse messages")
        val before = ruler.captureToImage().asAndroidBitmap()
        compose.mainClock.autoAdvance = false
        onTop.value = false
        repeat(5) {
            compose.mainClock.advanceTimeByFrame()
            assertTrue(before.sameAs(ruler.captureToImage().asAndroidBitmap()))
            compose.onNodeWithContentDescription("Scroll to latest").assertIsDisplayed()
        }
    }

    @Test
    fun `the pill and latest arrow appear together only away from the end`() {
        chat.restore = null
        show()
        val ruler = compose.onNodeWithContentDescription("Browse messages")
        val latest = compose.onNodeWithContentDescription("Scroll to latest")
        ruler.assertDoesNotExist()
        latest.assertDoesNotExist()
        compose.onRoot().performTouchInput { swipeDown() }
        ruler.assertIsDisplayed()
        latest.performClick()
        ruler.assertDoesNotExist()
        latest.assertDoesNotExist()
    }

    @Test
    fun `message arrows step through nonmatches and match arrows skip them`() {
        show()
        compose.onNodeWithContentDescription("Search conversation").performClick()
        compose.onNodeWithContentDescription("Next match").assertDoesNotExist()
        compose.onNodeWithContentDescription("Search conversation").performTextInput("0")
        compose.waitForIdle()
        compose.waitUntil(timeoutMillis = 5000) { navigation.panel?.hits?.isNotEmpty() == true }
        compose.onNodeWithContentDescription("Next message").performClick()
        compose.runOnIdle { assertEquals("151", navigation.panel!!.preview?.cursor) }
        compose.onNodeWithContentDescription("Next match").performClick()
        compose.runOnIdle { assertEquals("160", navigation.panel!!.preview?.cursor) }
        compose.onNodeWithContentDescription("Previous message").performClick()
        compose.runOnIdle { assertEquals("159", navigation.panel!!.preview?.cursor) }
        compose.onNodeWithContentDescription("Previous match").performClick()
        compose.runOnIdle {
            assertEquals("150", navigation.panel!!.preview?.cursor)
            assertEquals("event:150", chat.position!!.invoke().key)
        }
    }

    @Test
    fun `cancelling predictive back keeps the seeker and committing closes it without leaving chat`() {
        show()
        compose.onNodeWithContentDescription("Browse messages").performClick()
        val selection = compose.runOnIdle { navigation.panel!! }
        fun dragBack() {
            compose.runOnIdle { back.dispatchOnBackStarted(BackEventCompat(0f, 400f, 0f, BackEventCompat.EDGE_LEFT)) }
            compose.runOnIdle { back.dispatchOnBackProgressed(BackEventCompat(220f, 400f, .65f, BackEventCompat.EDGE_LEFT)) }
        }
        dragBack()
        compose.runOnIdle { back.dispatchOnBackCancelled() }
        compose.runOnIdle { assertTrue(selection === navigation.panel) }
        dragBack()
        compose.runOnIdle { back.onBackPressed() }
        compose.runOnIdle {
            assertEquals(null, navigation.panel)
            assertTrue(!left)
            assertEquals("event:150", chat.position!!.invoke().key)
        }
    }
}
