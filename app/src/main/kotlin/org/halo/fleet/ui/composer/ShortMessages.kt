package org.halo.fleet.ui.composer

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** A brief message at the composer, with an optional action such as **Retry**. */
@Immutable
class ShortMessage(
    val text: String,
    val action: Action? = null,
    /** The agent it is about, so that it leaves when the agent is deleted. */
    val agent: String? = null,
    /** How long it shows: 6.5 s, or 12 s with an action, as in Fleet Web. */
    val duration: Duration = if (action == null) PLAIN else WITH_ACTION,
) {
    @Immutable
    class Action(val label: String, val run: () -> Unit)

    private companion object {
        val PLAIN = 6500.milliseconds
        val WITH_ACTION = 12.seconds
    }
}

/** One short message at a time. A new one replaces the one showing. */
@Stable
class ShortMessages {
    var current: ShortMessage? by mutableStateOf(null)
        private set

    fun show(message: ShortMessage) {
        current = message
    }

    fun show(text: String, action: ShortMessage.Action? = null, agent: String? = null) =
        show(ShortMessage(text, action, agent))

    /** Hides [message] if it is still the one showing. */
    fun dismiss(message: ShortMessage) {
        if (current === message) current = null
    }

    /** Removes messages about agents that were deleted. */
    fun forget(agents: Collection<String>) {
        if (current?.agent?.let { it in agents } == true) current = null
    }
}
