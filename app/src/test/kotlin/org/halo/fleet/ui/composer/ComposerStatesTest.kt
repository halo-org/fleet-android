package org.halo.fleet.ui.composer

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import org.halo.fleet.api.AttachmentFile
import org.halo.fleet.api.AttachmentUpload
import org.halo.fleet.ui.SampleConversation
import org.halo.fleet.ui.theme.FleetTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What the composer lets the reader do while an agent loads and while a message sends. */
@RunWith(RobolectricTestRunner::class)
class ComposerStatesTest {

    @get:Rule
    val compose = createComposeRule()

    private val field = SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText)
    private var known by mutableStateOf(false)
    private var sending by mutableStateOf(false)

    private fun show() {
        val photo = Attachment(
            "photo.png",
            size = 2048,
            source = null,
            upload = AttachmentUpload(AttachmentFile("photo.png", "image/png", 2048) { error("Not read here") }, "1"),
            status = AttachmentStatus.Failed("Could not reach Fleet."),
        )
        val draft = Draft("7", TextFieldState("Hello"), mutableStateListOf(photo))
        compose.setContent {
            FleetTheme(lightColorScheme()) {
                ComposerBar(
                    draft = draft,
                    placeholder = "Send a message…",
                    action = ComposerAction.Send(enabled = known && !sending, chooseDelivery = false),
                    enabled = known,
                    sending = sending,
                    role = null,
                    queued = emptyList(),
                    messages = ShortMessages(),
                    images = SampleConversation.images,
                    onSend = { _, _ -> },
                    onInterrupt = {},
                    onAttach = {},
                    onRetry = {},
                    onRemove = {},
                )
            }
        }
    }

    @Test
    fun `the composer stays in place but takes nothing until Fleet says the agent takes messages`() {
        show()
        compose.onNode(field).assertIsNotEnabled()
        compose.onNodeWithContentDescription("Attach media").assertIsNotEnabled()

        known = true
        compose.waitForIdle()
        compose.onNode(field).assertIsEnabled()
        compose.onNodeWithContentDescription("Attach media").assertIsEnabled()
    }

    @Test
    fun `attaching and the attachment tiles wait while a message sends`() {
        known = true
        show()
        compose.onNodeWithContentDescription("Remove photo.png").assertIsEnabled()

        sending = true
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Attach media").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Remove photo.png").assertIsNotEnabled()
        compose.onNode(field).assertIsEnabled()
    }
}
