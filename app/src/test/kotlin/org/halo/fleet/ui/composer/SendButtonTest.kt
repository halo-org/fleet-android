package org.halo.fleet.ui.composer

import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import org.halo.fleet.ui.theme.FleetTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What the send button says and offers to assistive technology. */
@RunWith(RobolectricTestRunner::class)
class SendButtonTest {

    @get:Rule
    val compose = createComposeRule()

    private val sent = mutableListOf<Delivery?>()
    private var interrupts = 0

    private val action = mutableStateOf<ComposerAction>(ComposerAction.Send(enabled = false, chooseDelivery = false))

    private fun show(action: ComposerAction) {
        val first = this.action.value == ComposerAction.Send(enabled = false, chooseDelivery = false)
        this.action.value = action
        if (first) {
            compose.setContent {
                FleetTheme(lightColorScheme()) {
                    SendButton(this.action.value, DeliveryMenu(), onSend = { sent += it }, onInterrupt = { interrupts++ })
                }
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun `while the agent works, send offers steer and queue as actions`() {
        show(ComposerAction.Send(enabled = true, chooseDelivery = true))
        val button = compose.onNodeWithContentDescription("Send now. Hold for steer or queue.")
        val actions = button.fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(listOf("Steer", "Queue"), actions.map { it.label })
        actions[1].action()
        button.performClick()
        assertEquals(listOf(Delivery.Queue, null), sent)
        // Long-press opens the menu rather than sending.
        button.performSemanticsAction(SemanticsActions.OnLongClick)
        assertEquals(2, sent.size)
    }

    @Test
    fun `an idle agent's send is a plain send`() {
        show(ComposerAction.Send(enabled = true, chooseDelivery = false))
        val button = compose.onNodeWithContentDescription("Send message")
        assertEquals(false, button.fetchSemanticsNode().config.contains(SemanticsActions.CustomActions))
        assertEquals(false, button.fetchSemanticsNode().config.contains(SemanticsActions.OnLongClick))
    }

    @Test
    fun `an empty draft interrupts, and says so while the interrupt is pending`() {
        show(ComposerAction.Interrupt(pending = false, enabled = true))
        compose.onNodeWithContentDescription("Interrupt agent").performClick()
        assertEquals(1, interrupts)
        assertEquals(emptyList<Delivery?>(), sent)

        show(ComposerAction.Interrupt(pending = true, enabled = false))
        compose.onNodeWithContentDescription("Interrupting…").assertIsNotEnabled()
    }
}
