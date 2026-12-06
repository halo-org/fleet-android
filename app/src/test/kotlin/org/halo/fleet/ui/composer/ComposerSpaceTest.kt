package org.halo.fleet.ui.composer

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.assertTouchWidthIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.halo.fleet.api.ImageFile
import org.halo.fleet.api.ImageUpload
import org.halo.fleet.ui.SampleConversation
import org.halo.fleet.ui.WithComposer
import org.halo.fleet.ui.conversation.QueuedMessage
import org.halo.fleet.ui.theme.FleetTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A long draft with an image and four queued messages, in the little room a
 * phone has above its keyboard: the field gives way, never the buttons.
 */
@RunWith(RobolectricTestRunner::class)
class ComposerSpaceTest {

    @get:Rule
    val compose = createComposeRule()

    private val field = SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText)

    private fun show(queuedCount: Int = 4, draftLines: Int = 12) {
        val photo = Attachment(
            "photo.png",
            size = 2048,
            source = null,
            upload = ImageUpload(ImageFile("photo.png", "image/png", 2048) { error("Not read here") }, "1"),
            status = AttachmentStatus.Ready("1"),
        )
        val text = (1..draftLines).joinToString("\n") { "Line $it of a long message" }
        val draft = Draft("7", TextFieldState(text), mutableStateListOf(photo))
        val queued = (1..queuedCount).map { QueuedMessage("$it", "Queued message $it", images = 0, others = 0) }
        compose.setContent {
            FleetTheme(lightColorScheme()) {
                WithComposer(
                    showComposer = true,
                    composer = {
                        ComposerBar(
                            draft = draft,
                            placeholder = "Send a message…",
                            action = ComposerAction.Send(enabled = true, chooseDelivery = true),
                            enabled = true,
                            sending = false,
                            role = "Assistant",
                            queued = queued,
                            messages = ShortMessages(),
                            images = SampleConversation.images,
                            onSend = { _, _ -> },
                            onInterrupt = {},
                            onAttach = {},
                            onRetry = {},
                            onRemove = {},
                        )
                    },
                ) {
                    Box(Modifier.fillMaxSize())
                }
            }
        }
    }

    @Test
    @Config(qualifiers = "w412dp-h500dp")
    fun `a long draft above the keyboard keeps the buttons and image whole and scrolls itself`() {
        show()
        for (button in listOf("Attach images", "Queue for the next turn")) {
            compose.onNodeWithContentDescription(button).assertHeightIsEqualTo(40.dp).assertTouchHeightIsEqualTo(48.dp).assertTouchWidthIsEqualTo(48.dp)
        }
        compose.onNodeWithContentDescription(SEND).assertHeightIsEqualTo(48.dp).assertWidthIsEqualTo(48.dp)
        compose.onNodeWithContentDescription("photo.png", useUnmergedTree = true).assertWidthIsEqualTo(72.dp).assertHeightIsEqualTo(72.dp)
        // Twelve lines of 24 dp do not fit, so the field scrolls them, and still shows more than two.
        val height = compose.onNode(field).assertHeightIsAtLeast(TWO_LINES).getBoundsInRoot().let { it.bottom - it.top }
        assertTrue("The field is $height high", height < 24.dp * 12)
        compose.onNodeWithContentDescription("Queued messages").assertTopIsAtLeast(0.dp)
    }

    @Test
    @Config(qualifiers = "w412dp-h300dp")
    fun `with very little room the queued messages give way to two lines of the draft`() {
        show()
        compose.onNodeWithContentDescription(SEND).assertHeightIsEqualTo(48.dp)
        compose.onNodeWithContentDescription("Attach images").assertHeightIsEqualTo(40.dp)
        compose.onNodeWithContentDescription("photo.png", useUnmergedTree = true).assertHeightIsEqualTo(72.dp)
        compose.onNode(field).assertHeightIsAtLeast(TWO_LINES)
        compose.onNodeWithContentDescription("Queued messages").assertTopIsAtLeast(0.dp)
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun `many queued messages show three and a half lines, the newest by the composer`() {
        show(queuedCount = 9, draftLines = 1)
        compose.waitForIdle()
        val line = compose.onNodeWithContentDescription("Queued: Queued message 9").getBoundsInRoot()
        val stack = compose.onNodeWithContentDescription("Queued messages").getBoundsInRoot()
        val lines = (stack.bottom - stack.top) / (line.bottom - line.top)
        assertTrue("The stack is $lines lines high", lines in 3.4f..3.7f)
        assertTrue("The newest ends at ${line.bottom}, the stack at ${stack.bottom}", line.bottom <= stack.bottom + 1.dp && line.top >= stack.top)
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteraction.assertTopIsAtLeast(top: Dp) {
        val bounds = getBoundsInRoot()
        assertTrue("The top is at ${bounds.top}", bounds.top >= top)
    }
}

private const val SEND = "Send now. Hold for steer or queue."

/** Two lines of body text and the field's padding. */
private val TWO_LINES = 24.dp * 2 + 32.dp
