package org.halo.fleet.ui.composer

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import org.halo.fleet.ui.SampleConversation
import org.halo.fleet.ui.SubagentRole
import org.halo.fleet.ui.theme.FleetTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The composer's role chip, and a subagent's role in its place, open the role's page. */
@RunWith(RobolectricTestRunner::class)
class RoleLinkTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `the role chip opens the role`() {
        var opened = 0
        val draft = Draft("7", TextFieldState(), mutableStateListOf())
        val messages = ShortMessages()
        compose.setContent {
            FleetTheme(lightColorScheme()) {
                ComposerBar(
                    draft = draft,
                    placeholder = "Message",
                    action = ComposerAction.Send(enabled = false, chooseDelivery = false),
                    enabled = true,
                    sending = false,
                    role = "Code reviewer",
                    queued = emptyList(),
                    messages = messages,
                    images = SampleConversation.images,
                    onSend = { _, _ -> },
                    onInterrupt = {},
                    onAttach = {},
                    onRetry = {},
                    onRemove = {},
                    onOpenRole = { opened++ },
                )
            }
        }

        val chip = compose.onNodeWithContentDescription("Role: Code reviewer")
        assertEquals("Open role", chip.fetchSemanticsNode().config[SemanticsActions.OnClick].label)
        chip.performClick()

        assertEquals(1, opened)
    }

    @Test
    fun `a subagent's role opens the role`() {
        var opened = 0
        compose.setContent {
            FleetTheme(lightColorScheme()) { SubagentRole("Code reviewer") { opened++ } }
        }

        val chip = compose.onNodeWithContentDescription("Role: Code reviewer")
        assertEquals("Open role", chip.fetchSemanticsNode().config[SemanticsActions.OnClick].label)
        chip.performClick()

        assertEquals(1, opened)
    }
}
