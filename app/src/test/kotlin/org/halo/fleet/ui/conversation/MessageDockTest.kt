package org.halo.fleet.ui.conversation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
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
import org.robolectric.annotation.Config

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
            "/agents/7/message-index?limit=61&around=150" ->
                """{"total":181,"messages":[{"position":151,"cursor":"150","preview":"Question 150"}]}"""
            "/agents/7/message-index?search=Old" -> """{"positions":[8]}"""
            "/agents/7/message-index?limit=61&offset=0&highlight=Old" ->
                """{"total":181,"messages":[{"position":8,"cursor":"7","preview":"Old question"}]}"""
            "/agents/7/events?direction=forward&limit=100&from=6" ->
                """[{"cursor":"7","payload":{"type":"input","content":[{"type":"text","text":"Old question"}]}}]"""
            else -> error(path)
        }
        ApiResponse(FleetJson.parseToJsonElement(response), "500")
    }, Dispatchers.Unconfined)
    private val navigation = MessageNavigation(index) {}

    private fun show() {
        compose.setContent {
            CompositionLocalProvider(LocalMessageNavigation provides navigation) {
                ConversationBody(chat, images, false, {}, {}, { chat.restore = it })
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun `search and return use stable keys even after prepending history`() {
        show()
        val original = compose.runOnIdle { chat.position!!.invoke() }
        compose.onNodeWithContentDescription("Search your messages").performClick()
        compose.onNodeWithContentDescription("Search your messages").performTextInput("Question 123")
        compose.waitForIdle()
        compose.waitUntil(timeoutMillis = 5000) { navigation.panel?.preview?.cursor == "123" }
        compose.onNodeWithText("Go to 24").performClick()
        compose.runOnIdle {
            assertEquals("event:123", chat.position!!.invoke().key)
            chat.history = listOf(ChatItem.UserMessage("event:2", "Earlier", emptyList())) + chat.history
        }
        compose.onNodeWithText("Back to reading").performClick()
        compose.runOnIdle { assertEquals(original, chat.position!!.invoke()) }
        assertTrue(calls.isEmpty())
    }

    @Test
    fun `dragging the small ruler previews without relocating the reader`() {
        show()
        compose.onNodeWithContentDescription("Browse your messages").performTouchInput { swipeLeft() }
        compose.runOnIdle {
            assertTrue(navigation.panel!!.position < 30)
            assertEquals("event:150", chat.position!!.invoke().key)
        }
        compose.onNodeWithContentDescription("Close").performClick()
        compose.runOnIdle { assertEquals(null, navigation.panel) }
    }

    @Test
    fun `a distant result is read separately and leaves the live tail intact`() {
        chat.older = OlderHistory.Available
        show()
        val original = compose.runOnIdle { chat.position!!.invoke() }
        compose.onNodeWithContentDescription("Search your messages").performClick()
        compose.onNodeWithContentDescription("Search your messages").performTextInput("Old")
        compose.waitForIdle()
        compose.waitUntil(timeoutMillis = 5000) { navigation.panel?.preview?.cursor == "7" }
        compose.onNodeWithText("Go to 8").performClick()
        compose.onNodeWithText("Old question").assertIsDisplayed()
        compose.onNodeWithText("Back to chat").performClick()
        compose.runOnIdle {
            assertEquals(original, chat.position!!.invoke())
            assertEquals("event:100", chat.history.first().key)
        }
        assertEquals(4, calls.size)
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
        compose.onNodeWithContentDescription("Search your messages").performClick()
        compose.onNodeWithContentDescription("Browse your messages").performTouchInput { swipeLeft() }
        val target = compose.runOnIdle { navigation.panel!!.position }
        assertTrue(target < 30)
        compose.onNodeWithText("Go to $target").performTouchInput { click() }
        compose.onNodeWithText("Back to reading").assertIsDisplayed()
        compose.onNodeWithText("Let’s start with the API.").assertIsDisplayed()
    }

    @Test
    fun `the index arriving under a stationary thumb does not reset the global position`() {
        val reply = CompletableDeferred<ApiResponse>()
        val delayed = MessageNavigation(MessageIndex("7", { reply.await() }, Dispatchers.Unconfined)) {}
        chat.older = OlderHistory.Available
        compose.setContent { ChatList(chat, images, {}, {}, navigation = delayed) }
        val ruler = compose.onNodeWithContentDescription("Browse your messages")
        ruler.performTouchInput {
            down(center)
            moveTo(center - Offset(0f, 60.dp.toPx()))
        }
        compose.runOnIdle { assertEquals(2, delayed.panel!!.level) }
        reply.complete(ApiResponse(FleetJson.parseToJsonElement(
            """{"total":24000,"messages":[{"position":23970,"cursor":"150","preview":"Reading"}]}"""
        ), "700"))
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(23970, delayed.panel!!.position) }
        compose.onRoot().performTouchInput { up() }
        compose.runOnIdle { assertEquals(23970, delayed.panel!!.position) }
    }

    @Test
    fun `a preview reading position survives a jump and a committed reply`() {
        val reply = ChatItem.AgentReply(ChatItem.PREVIEW, parseMarkdown((1..60).joinToString("\n\n") { "Line $it" }), null)
        chat.restore = ReadingPosition(false, key = ChatItem.PREVIEW, offset = 271)
        chat.previewAfter = "180"
        chat.preview = listOf(reply)
        show()
        compose.runOnIdle { assertEquals(271, chat.position!!.invoke().offset) }
        for (committed in listOf(false, true)) {
            compose.onNodeWithContentDescription("Browse your messages").performTouchInput { swipeLeft() }
            val target = compose.runOnIdle { navigation.panel!!.position }
            compose.onNodeWithText("Go to $target").performClick()
            compose.waitForIdle()
            if (committed) {
                chat.history = chat.history + reply.copy(key = "event:181", copyText = "Settled")
                chat.preview = emptyList()
                compose.waitForIdle()
            }
            compose.onNodeWithText("Back to reading").performClick()
            compose.runOnIdle {
                val position = chat.position!!.invoke()
                assertEquals(if (committed) "event:181" else ChatItem.PREVIEW, position.key)
                assertEquals(271, position.offset)
            }
        }
    }
}
