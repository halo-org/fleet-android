package org.halo.fleet.ui.composer

import androidx.compose.runtime.Immutable

/** How a message is delivered while the agent works. */
enum class Delivery(val mode: String) {
    /** Joins the current turn. */
    Steer("steer"),

    /** Waits for the next turn. */
    Queue("queue"),

    /** Local fingerprint only. Stashing uses a separate endpoint, never a wire mode. */
    Stash("stash"),
}

/** What the composer's main button does, as Fleet Web's `composerAction` decides. */
@Immutable
sealed interface ComposerAction {
    val enabled: Boolean

    /** Stops the agent's turn. While an interrupt is [pending] it reads “Interrupting…”. */
    data class Interrupt(val pending: Boolean, override val enabled: Boolean) : ComposerAction

    /** Sends the draft. [chooseDelivery] offers steer or queue, which differ only while the agent works. */
    data class Send(override val enabled: Boolean, val chooseDelivery: Boolean) : ComposerAction
}

/**
 * The main button for a draft with [text] and maybe attachments. An empty
 * draft interrupts while there is interruptible work, so a pending
 * interrupt never stops content from being sent.
 */
fun composerAction(
    text: CharSequence,
    hasAttachments: Boolean,
    canSend: Boolean,
    canInterrupt: Boolean,
    interruptPending: Boolean,
    sending: Boolean,
): ComposerAction {
    val empty = text.isBlank() && !hasAttachments
    if (empty && canInterrupt) {
        return ComposerAction.Interrupt(pending = interruptPending, enabled = !sending && !interruptPending)
    }
    val enabled = !sending && canSend && !empty
    return ComposerAction.Send(enabled = enabled, chooseDelivery = canInterrupt && enabled)
}

/** What a key press in the composer does, besides typing. */
enum class ComposerKey { Send, Queue }

/**
 * The command for Enter with these modifiers, or null to let the field have
 * it. A hardware keyboard sends on Enter, Ctrl+Enter or Meta+Enter, and
 * queues on Alt+Enter. Shift+Enter, and Enter on the on-screen keyboard,
 * start a new line. Nothing is sent while an IME is composing.
 */
fun composerKey(
    enter: Boolean,
    shift: Boolean,
    ctrl: Boolean,
    alt: Boolean,
    meta: Boolean,
    hardware: Boolean,
    composing: Boolean,
): ComposerKey? = when {
    !enter || shift || composing -> null
    alt -> ComposerKey.Queue
    ctrl || meta || hardware -> ComposerKey.Send
    else -> null
}
