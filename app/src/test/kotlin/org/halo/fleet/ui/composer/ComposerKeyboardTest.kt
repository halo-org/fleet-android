package org.halo.fleet.ui.composer

import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.api.WriteOperation
import org.halo.fleet.ui.SampleConversation
import org.halo.fleet.ui.conversation.ChatState
import org.halo.fleet.ui.conversation.LoadState
import org.halo.fleet.ui.queue.MessageQueues
import org.halo.fleet.ui.theme.FleetTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ComposerKeyboardTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val folder = TemporaryFolder()

    private val dispatcher = StandardTestDispatcher()
    private val scope = CoroutineScope(dispatcher)
    private val writes = mutableListOf<WriteOperation>()
    private val chat = ChatState()
    private lateinit var view: View
    private val field get() = compose.onNode(hasSetTextAction())

    @After
    fun stop() = scope.cancel()

    private fun show() {
        val composer = Composer(
            scope,
            DraftStore(File(folder.root, "drafts.json"), scope, dispatcher),
            write = { operation ->
                writes += operation
                ApiResponse(null, null)
            },
            upload = { _, _ -> error("No images") },
            discardUpload = {},
            isDeleted = { false },
            removals = emptyFlow(),
        )
        val queues = MessageQueues(
            scope,
            write = { error("No queue changes") },
            read = { error("No queue reads") },
            messages = composer.messages,
            onRead = { _, _ -> },
            removals = emptyFlow(),
        )
        dispatcher.scheduler.runCurrent()
        compose.setContent {
            view = LocalView.current
            FleetTheme(lightColorScheme()) {
                AgentComposer(composer, "7", chat, known = true, role = null, SampleConversation.images, queues)
            }
        }
        field.performClick()
    }

    @Test
    fun `a separate Send keeps Enter for newlines and includes the last word still being composed`() {
        chat.load = LoadState.Ready
        show()
        compose.runOnIdle {
            val info = EditorInfo()
            val keyboard = checkNotNull(view.onCreateInputConnection(info))
            assertEquals(EditorInfo.IME_ACTION_SEND, info.imeOptions and EditorInfo.IME_MASK_ACTION)
            assertTrue(info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0)
            keyboard.commitText("Hello\n", 1)
            keyboard.setComposingText("world", 1)
            assertFalse(keyboard.performEditorAction(EditorInfo.IME_ACTION_DONE))
            assertTrue(keyboard.performEditorAction(EditorInfo.IME_ACTION_SEND))
        }
        dispatcher.scheduler.runCurrent()
        val message = writes.single().body!!.jsonObject
        assertEquals("steer", message["mode"]!!.jsonPrimitive.content)
        assertEquals("Hello\nworld", message["content"]!!.jsonArray.single().jsonObject["text"]!!.jsonPrimitive.content)
    }

    @Test
    fun `neither Ctrl Enter nor keyboard Send can send until the conversation loads`() {
        show()
        field.performTextInput("Hello")
        field.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Enter) } }
        field.performImeAction()
        dispatcher.scheduler.runCurrent()
        assertTrue(writes.isEmpty())

        chat.load = LoadState.Ready
        field.performImeAction()
        dispatcher.scheduler.runCurrent()
        assertEquals("/agents/7/messages", writes.single().path)
    }
}
