package org.halo.fleet.ui.conversation

import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import kotlinx.coroutines.Dispatchers
import org.halo.fleet.ui.theme.FleetTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** How the chat list places, keeps and recomposes its items. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h700dp")
class ChatListTest {

    @get:Rule
    val compose = createComposeRule()

    private val images = BlobImages(fetch = { error("No images here") }, decoding = Dispatchers.Unconfined)

    private fun messages(range: IntRange): List<ChatItem> = range.map { ChatItem.UserMessage("event:$it", "Message $it", emptyList()) }

    private val showing = mutableStateOf(true)

    private fun show(chat: ChatState, counts: MutableMap<String, Int>? = null, positions: MutableList<ReadingPosition>? = null) {
        compose.setContent {
            if (showing.value) FleetTheme(lightColorScheme()) {
                ChatList(
                    chat = chat,
                    images = images,
                    onLoadOlder = {},
                    onLeave = { positions?.add(it) },
                    itemContent = { item, rise, onOpenImage ->
                        counts?.merge(item.key, 1, Int::plus)
                        ChatItemView(item, images, onOpenImage)
                    },
                )
            }
        }
        compose.waitForIdle()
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
        val counts = mutableMapOf<String, Int>()
        val chat = ChatState(load = LoadState.Ready, history = messages(1..5))
        show(chat, counts)
        chat.preview = ChatItem.AgentReply(ChatItem.PREVIEW, parseMarkdown("Token 0"), copyText = null)
        compose.waitForIdle()
        val settled = counts.toMap()

        for (token in 1..20) {
            chat.preview = ChatItem.AgentReply(ChatItem.PREVIEW, parseMarkdown("Token $token"), copyText = null)
            compose.waitForIdle()
        }

        compose.onNodeWithText("Token 20").assertIsDisplayed()
        assertEquals(settled, counts)
        assertEquals(1, counts["event:5"])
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
