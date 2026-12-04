package org.halo.fleet.ui.composer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Ported from Fleet Web's `composer.test.mjs`, with the composer's keys. */
class ComposerActionTest {

    private fun action(
        text: String = "",
        hasAttachments: Boolean = false,
        canSend: Boolean = true,
        canInterrupt: Boolean = false,
        interruptPending: Boolean = false,
        sending: Boolean = false,
    ) = composerAction(text, hasAttachments, canSend, canInterrupt, interruptPending, sending)

    private val send = ComposerAction.Send(enabled = true, chooseDelivery = false)

    @Test
    fun `an empty composer interrupts only while work is interruptible`() {
        assertEquals(ComposerAction.Send(enabled = false, chooseDelivery = false), action())
        assertEquals(ComposerAction.Interrupt(pending = false, enabled = true), action(canInterrupt = true))
        assertEquals(ComposerAction.Interrupt(pending = false, enabled = true), action(canInterrupt = true, text = " \n "))
    }

    @Test
    fun `typing switches interrupt to send and clearing restores interrupt`() {
        assertEquals(ComposerAction.Interrupt(pending = false, enabled = true), action(canInterrupt = true))
        assertEquals(ComposerAction.Send(enabled = true, chooseDelivery = true), action(canInterrupt = true, text = "Steer the agent"))
        assertEquals(ComposerAction.Interrupt(pending = false, enabled = true), action(canInterrupt = true, text = ""))
        assertEquals(false, action(canInterrupt = false, text = "").enabled)
    }

    @Test
    fun `image drafts keep the send action, including while uploading`() {
        assertEquals(ComposerAction.Send(enabled = true, chooseDelivery = true), action(canInterrupt = true, hasAttachments = true))
        assertEquals(
            ComposerAction.Send(enabled = false, chooseDelivery = false),
            action(canInterrupt = true, hasAttachments = true, canSend = false),
        )
    }

    @Test
    fun `pending interrupts cannot be repeated but do not prevent sending content`() {
        assertEquals(ComposerAction.Interrupt(pending = true, enabled = false), action(canInterrupt = true, interruptPending = true))
        assertEquals(
            ComposerAction.Send(enabled = true, chooseDelivery = true),
            action(canInterrupt = true, interruptPending = true, text = "Next task"),
        )
    }

    @Test
    fun `sending disables both actions and unavailable sends stay disabled`() {
        assertEquals(false, action(canInterrupt = true, sending = true).enabled)
        assertEquals(false, action(text = "Task", sending = true).enabled)
        assertEquals(false, action(text = "Task", canSend = false).enabled)
        assertEquals(send, action(text = "Task"))
    }

    @Test
    fun `steer or queue is offered only for a sendable message while work runs`() {
        assertEquals(false, (action(text = "Task") as ComposerAction.Send).chooseDelivery)
        assertEquals(true, (action(text = "Task", canInterrupt = true) as ComposerAction.Send).chooseDelivery)
        assertEquals(false, (action(text = "Task", canInterrupt = true, sending = true) as ComposerAction.Send).chooseDelivery)
        assertEquals(false, (action(text = "Task", canInterrupt = true, canSend = false) as ComposerAction.Send).chooseDelivery)
    }

    private fun key(
        shift: Boolean = false,
        ctrl: Boolean = false,
        alt: Boolean = false,
        meta: Boolean = false,
        hardware: Boolean = true,
        composing: Boolean = false,
        enter: Boolean = true,
    ) = composerKey(enter, shift, ctrl, alt, meta, hardware, composing)

    @Test
    fun `a hardware keyboard sends on Enter and Ctrl+Enter and queues on Alt+Enter`() {
        assertEquals(ComposerKey.Send, key())
        assertEquals(ComposerKey.Send, key(ctrl = true))
        assertEquals(ComposerKey.Send, key(meta = true))
        assertEquals(ComposerKey.Queue, key(alt = true))
    }

    @Test
    fun `Shift+Enter, the on-screen keyboard's Enter and composing text start a new line`() {
        assertNull(key(shift = true))
        assertNull(key(shift = true, ctrl = true))
        assertNull(key(hardware = false))
        assertNull(key(composing = true))
        assertNull(key(enter = false, ctrl = true))
        // The on-screen keyboard can still send with Ctrl.
        assertEquals(ComposerKey.Send, key(hardware = false, ctrl = true))
    }
}
