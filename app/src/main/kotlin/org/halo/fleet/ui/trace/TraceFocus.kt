package org.halo.fleet.ui.trace

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Something in Trace that can be given keyboard focus. */
sealed interface TraceTarget {
    /** A row's header, by row key. */
    data class Row(val key: String) : TraceTarget

    /** A link to [agent], in the history or in the running list. */
    data class Link(val agent: String, val running: Boolean) : TraceTarget

    /** A running call's **Show call**. */
    data class Call(val id: String) : TraceTarget
}

/**
 * Keyboard focus in Trace: which agent link has it, for coming back to it,
 * and where to move it once that target is laid out, such as a call that
 * was just shown. Without a keyboard nothing shows focus, so this changes nothing.
 */
@Stable
class TraceFocus(private val scope: CoroutineScope) {
    /** The agent link with focus, kept for the reading position. */
    var link: TraceTarget.Link? = null
        private set

    /** The running call that holds focus, which stays known when the call finishes. */
    var runningCall: String? = null
        internal set

    var target: TraceTarget? by mutableStateOf(null)

    internal fun linkFocused(link: TraceTarget.Link, focused: Boolean) {
        if (focused) {
            this.link = link
        } else if (this.link == link) {
            // A link that goes with Trace, as when it opens its agent, keeps its place until Trace has said where it was.
            scope.launch {
                withFrameNanos {}
                if (this@TraceFocus.link == link) this@TraceFocus.link = null
            }
        }
    }
}

val LocalTraceFocus = staticCompositionLocalOf<TraceFocus?> { null }

/** Takes focus when [target] is what Trace wants focused, and reports focus to [onFocus]. */
@Composable
internal fun Modifier.traceFocus(target: TraceTarget, onFocus: (Boolean) -> Unit = {}): Modifier {
    val focus = LocalTraceFocus.current ?: return this
    val requester = remember { FocusRequester() }
    if (focus.target == target) {
        LaunchedEffect(Unit) {
            runCatching { requester.requestFocus() }
            if (focus.target == target) focus.target = null
        }
    }
    return focusRequester(requester).onFocusChanged { onFocus(it.isFocused) }
}
