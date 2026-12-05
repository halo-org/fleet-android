package org.halo.fleet.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.focus.FocusRequester

/**
 * Where keyboard focus goes when the control that had it disappears and
 * nothing nearer makes sense: the screen's top app bar, which passes it to
 * its first control. A touch screen shows no focus, so this does nothing there.
 */
@Stable
class HeaderFocus(private val appFocused: () -> Boolean = { false }) {
    internal val requester = FocusRequester()

    /** Whether anything on the screen has keyboard focus. */
    var screenFocused: Boolean by mutableStateOf(false)
        internal set

    /** Whether the header itself has keyboard focus. */
    var focused: Boolean by mutableStateOf(false)
        internal set

    fun request() {
        runCatching { requester.requestFocus() }
    }

    /** Focuses the header unless something in the app, such as the list beside the screen, has focus. */
    fun requestIfNowhere() {
        if (!screenFocused && !appFocused()) request()
    }
}

/** The header focus of the screen around, if any. */
val LocalHeaderFocus = staticCompositionLocalOf<HeaderFocus?> { null }

/** Whether anything in the app's window has keyboard focus. */
val LocalAppFocused = staticCompositionLocalOf<() -> Boolean> { { false } }
