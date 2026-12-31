package org.halo.fleet.ui.composer

import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import org.halo.fleet.ui.theme.FleetTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
    private val menu = DeliveryMenu()
    private lateinit var inputMode: InputModeManager

    private val action = mutableStateOf<ComposerAction>(ComposerAction.Send(enabled = false, chooseDelivery = false))

    private fun show(action: ComposerAction, canStash: Boolean = false) {
        val first = this.action.value == ComposerAction.Send(enabled = false, chooseDelivery = false)
        this.action.value = action
        if (first) {
            compose.setContent {
                FleetTheme(lightColorScheme()) {
                    inputMode = LocalInputModeManager.current
                    SendButton(this.action.value, menu, onSend = { sent += it }, onInterrupt = { interrupts++ }, canStash = canStash)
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
    fun `supported agents offer Stash alongside only the applicable delivery options`() {
        show(ComposerAction.Send(enabled = true, chooseDelivery = false), canStash = true)
        val button = compose.onNodeWithContentDescription("Send message. Hold for delivery options.")
        fun actions() = button.fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(listOf("Send", "Stash"), actions().map { it.label })
        actions().last().action()
        show(ComposerAction.Send(enabled = true, chooseDelivery = true), canStash = true)
        assertEquals(listOf("Steer", "Queue", "Stash"), actions().map { it.label })
        button.performClick()
        assertEquals(listOf(Delivery.Stash, null), sent)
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

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `a right click opens the delivery menu rather than sending`() {
        show(ComposerAction.Send(enabled = true, chooseDelivery = true))

        compose.onNodeWithContentDescription("Send now. Hold for steer or queue.").performMouseInput { rightClick(center) }

        assertTrue(menu.open)
        assertFalse(menu.byKeyboard)
        assertEquals(emptyList<Delivery?>(), sent)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `a right click neither sends nor interrupts when there is no menu`() {
        show(ComposerAction.Send(enabled = true, chooseDelivery = false))
        compose.onNodeWithContentDescription("Send message").performMouseInput { rightClick(center) }

        show(ComposerAction.Interrupt(pending = false, enabled = true))
        compose.onNodeWithContentDescription("Interrupt agent").performMouseInput { rightClick(center) }

        assertFalse(menu.open)
        assertEquals(emptyList<Delivery?>(), sent)
        assertEquals(0, interrupts)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `the context-menu key and Shift+F10 open the delivery menu from the keyboard`() {
        show(ComposerAction.Send(enabled = true, chooseDelivery = true))
        val button = compose.onNodeWithContentDescription("Send now. Hold for steer or queue.")

        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        button.requestFocus()
        button.performKeyInput { pressKey(Key.Menu) }
        assertTrue(menu.open && menu.byKeyboard)

        menu.close()
        button.requestFocus()
        button.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.F10) } }
        assertTrue(menu.open)
        assertEquals(emptyList<Delivery?>(), sent)
    }
}
