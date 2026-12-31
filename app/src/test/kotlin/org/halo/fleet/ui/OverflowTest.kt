package org.halo.fleet.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import org.halo.fleet.skills.SkillSummary
import org.halo.fleet.ui.actions.AgentDeletion
import org.halo.fleet.ui.actions.DeleteDialog
import org.halo.fleet.ui.composer.ComposerAction
import org.halo.fleet.ui.composer.ComposerBar
import org.halo.fleet.ui.composer.Draft
import org.halo.fleet.ui.composer.ShortMessage
import org.halo.fleet.ui.composer.ShortMessages
import org.halo.fleet.ui.conversation.ChatItem
import org.halo.fleet.ui.conversation.ChatState
import org.halo.fleet.ui.conversation.ConversationBody
import org.halo.fleet.ui.conversation.LoadState
import org.halo.fleet.ui.conversation.LocalMessageNavigation
import org.halo.fleet.ui.conversation.MessageIndex
import org.halo.fleet.ui.conversation.MessageNavigation
import org.halo.fleet.ui.conversation.ReadingPosition
import org.halo.fleet.ui.newagent.SampleNewAgent
import org.halo.fleet.ui.newagent.SampleRoles
import org.halo.fleet.ui.queue.queued
import org.halo.fleet.ui.roles.PageLoad
import org.halo.fleet.ui.skills.SkillListActions
import org.halo.fleet.ui.skills.SkillListScreen
import org.halo.fleet.ui.theme.FleetTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w320dp-h500dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OverflowTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `a skill named import shares the list with the import button`() {
        compose.setContent {
            SkillListScreen(PageLoad.Loaded(listOf(SkillSummary("import", "1"))), null, null, null, SkillListActions({}, {}, {}, {}, {}))
        }
        compose.onNodeWithText("import").assertIsDisplayed()
        compose.onNodeWithText("Import from zip").assertIsDisplayed()
    }

    @Test
    fun `a long role gives way to Options`() {
        compose.setContent {
            SampleNewAgent(remember { SampleRoles.page(SampleRoles.reviewer.copy(title = "Engineering peer review specialist for Android")) })
        }
        compose.onNodeWithContentDescription("Options").assertWidthIsAtLeast(40.dp).performClick()
    }

    @Test
    fun `a long title cannot hide the delete warning or actions`() {
        RuntimeEnvironment.setFontScale(2f)
        compose.setContent {
            DeleteDialog("Title ".repeat(16), true, remember { AgentDeletion("1") }, {}, {})
        }
        compose.onNodeWithText("permanently deleted", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Delete agent").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Cancel").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `the dock and Retry are reachable above a queued multiline draft`() {
        checkFeedback(340, "Could not confirm the move.", "Retry")
    }

    @Test
    fun `a large warning leaves Restore and navigation touchable`() {
        RuntimeEnvironment.setFontScale(2f)
        checkFeedback(260, "An earlier send is still unconfirmed. Retry it before sending a different message.", "Restore")
    }

    private fun checkFeedback(height: Int, warning: String, action: String) {
        val chat = ChatState(
            load = LoadState.Ready,
            history = (1..40).map { ChatItem.UserMessage("event:$it", "Message $it", emptyList()) },
            restore = ReadingPosition(end = false, key = "event:15"),
        )
        val navigation = MessageNavigation(MessageIndex("7", { error("Local only") }, Dispatchers.Unconfined)) {}
        val messages = ShortMessages()
        val draft = Draft("7", TextFieldState("Draft\n".repeat(5)), emptyList())
        val queue = (1..5).map { queued("$it", "Queued message $it") }
        compose.setContent {
            FleetTheme(lightColorScheme()) {
                CompositionLocalProvider(LocalMessageNavigation provides navigation) {
                    Box(Modifier.height(height.dp)) {
                        WithComposer(true, composer = {
                            ComposerBar(draft, "Message", ComposerAction.Send(true, false), true, false, "Assistant", queue,
                                messages, SampleConversation.images, { _, _ -> }, {}, {}, {}, {})
                        }) { ConversationBody(chat, SampleConversation.images, false, {}, {}, {}) }
                    }
                }
            }
        }
        val latest = compose.onNodeWithContentDescription("Scroll to latest")
        latest.assertHeightIsAtLeast(40.dp)
        var retried = false
        messages.show(warning, ShortMessage.Action(action) { retried = true })
        val retry = compose.onNodeWithText(action)
        latest.assertHeightIsAtLeast(40.dp)
        assertTrue(latest.getBoundsInRoot().bottom <= retry.getBoundsInRoot().top)
        retry.assertIsDisplayed().performTouchInput { click() }
        compose.waitForIdle()
        assertTrue(retried)
        latest.performTouchInput { click() }
        compose.onNodeWithText("Message 40").assertIsDisplayed()
    }
}
