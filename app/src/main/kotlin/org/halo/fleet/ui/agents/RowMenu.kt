package org.halo.fleet.ui.agents

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.unit.round
import org.halo.fleet.ui.onSecondaryClick
import org.halo.fleet.ui.opensContextMenu

/**
 * The menu a long-press opens on an agent's row. [available] says whether
 * it may open now. [content] shows the menu of an agent, open while
 * `expanded`, starting on its first item when `focusFirst`, and calls
 * `onClose` however it closes.
 */
@Immutable
class RowMenu(
    val available: () -> Boolean,
    val content: @Composable (agent: String, expanded: Boolean, focusFirst: Boolean, onClose: () -> Unit) -> Unit,
)

/** The row whose menu is open, or was last, and where it was pressed. */
@Stable
internal class RowMenuState {
    var agent: String? by mutableStateOf(null)
        private set
    var open: Boolean by mutableStateOf(false)
        private set
    var at: Offset? by mutableStateOf(null)
        private set
    var byKeyboard: Boolean by mutableStateOf(false)
        private set
    var refocus: Boolean by mutableStateOf(false)

    // Not observed: only opening the menu reads it.
    private var pressed: Pair<String, Offset>? = null

    fun press(agent: String, at: Offset) {
        pressed = agent to at
    }

    fun open(agent: String, byKeyboard: Boolean) {
        this.agent = agent
        at = pressed?.takeIf { it.first == agent }?.second
        pressed = null
        this.byKeyboard = byKeyboard
        open = true
    }

    /** Closes the menu of [agent], returning focus to its row. */
    fun close(agent: String) {
        if (this.agent != agent || !open) return
        open = false
        refocus = true
    }

    /** Forgets the menu of [agent], whose row has gone. */
    fun forget(agent: String) {
        if (this.agent != agent) return
        this.agent = null
        open = false
        refocus = false
    }
}

/**
 * An agent's [row] with the anchor of its long-press [menu]: where a finger
 * or a right click pressed the row, or the row's bottom end when a keyboard
 * or a screen reader opened it. The context-menu key and Shift+F10 open it
 * too. Closing the menu returns focus to the row.
 */
@Composable
internal fun RowWithMenu(
    agent: String,
    menu: RowMenu?,
    state: RowMenuState,
    modifier: Modifier,
    row: @Composable (onLongClick: (() -> Unit)?) -> Unit,
) {
    val inputMode = LocalInputModeManager.current
    val onLongClick = remember(agent, menu, state, inputMode) {
        menu?.let {
            {
                if (it.available()) state.open(agent, byKeyboard = inputMode.inputMode == InputMode.Keyboard)
            }
        }
    }
    val hosting = menu != null && state.agent == agent
    val rowFocus = remember { FocusRequester() }
    val pressing = if (menu == null) {
        Modifier.onSecondaryClick {}
    } else {
        Modifier
            .pointerInput(agent, state) {
                awaitEachGesture {
                    state.press(agent, awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial).position)
                }
            }
            .onSecondaryClick { if (menu.available()) state.open(agent, byKeyboard = false) }
            .onKeyEvent { event ->
                val opens = opensContextMenu(event)
                if (opens && menu.available()) state.open(agent, byKeyboard = true)
                opens
            }
    }
    Box(modifier.then(pressing).then(if (hosting) Modifier.focusRequester(rowFocus) else Modifier)) {
        row(onLongClick)
        if (menu != null && hosting) {
            val at = state.at
            val anchor = if (at != null) Modifier.align(AbsoluteAlignment.TopLeft).absoluteOffset { at.round() } else Modifier.align(Alignment.BottomEnd)
            Box(anchor) {
                menu.content(agent, state.open, state.byKeyboard) { state.close(agent) }
            }
            DisposableEffect(agent) { onDispose { state.forget(agent) } }
            if (state.refocus) {
                LaunchedEffect(Unit) {
                    withFrameNanos {}
                    runCatching { rowFocus.requestFocus() }
                    state.refocus = false
                }
            }
        }
    }
}
