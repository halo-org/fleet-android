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

/** Something in Trace that can be given keyboard focus. */
sealed interface TraceTarget {
    /** A row's header, by row key. */
    data class Row(val key: String) : TraceTarget

    /** A running call's **Show call**. */
    data class Call(val id: String) : TraceTarget
}

/**
 * Keyboard focus in Trace: where to move it once that target is laid out,
 * such as a call that was just shown. Without a keyboard nothing shows
 * focus, so this changes nothing.
 */
@Stable
class TraceFocus {
    /** The running call that holds focus, which stays known when the call finishes. */
    var runningCall: String? = null
        internal set

    var target: TraceTarget? by mutableStateOf(null)
}

val LocalTraceFocus = staticCompositionLocalOf<TraceFocus?> { null }

/** Takes focus when [target] is what Trace wants focused. */
@Composable
internal fun Modifier.traceFocus(target: TraceTarget): Modifier {
    val focus = LocalTraceFocus.current ?: return this
    val requester = remember { FocusRequester() }
    if (focus.target == target) {
        LaunchedEffect(Unit) {
            runCatching { requester.requestFocus() }
            if (focus.target == target) focus.target = null
        }
    }
    return focusRequester(requester)
}
