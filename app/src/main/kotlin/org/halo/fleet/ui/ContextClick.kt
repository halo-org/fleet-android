package org.halo.fleet.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.SuspendingPointerInputModifierNode
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.ModifierNodeElement

/**
 * Calls [onClick] where a secondary button, such as a mouse's right button,
 * presses the element, and keeps that press from the element's other
 * handlers, so a right click opens what a long-press does and never what a
 * tap does.
 */
fun Modifier.onSecondaryClick(onClick: (Offset) -> Unit): Modifier = this then SecondaryClickElement(onClick)

/** Whether [event] asks for a context menu: the context-menu key, or Shift+F10. */
fun opensContextMenu(event: KeyEvent): Boolean =
    event.type == KeyEventType.KeyDown && (event.key == Key.Menu || (event.key == Key.F10 && event.isShiftPressed))

private data class SecondaryClickElement(val onClick: (Offset) -> Unit) : ModifierNodeElement<SecondaryClickNode>() {
    override fun create() = SecondaryClickNode(onClick)

    override fun update(node: SecondaryClickNode) {
        node.onClick = onClick
    }
}

private class SecondaryClickNode(var onClick: (Offset) -> Unit) : DelegatingNode() {
    init {
        delegate(SuspendingPointerInputModifierNode { awaitSecondaryClicks { onClick(it) } })
    }
}

private suspend fun PointerInputScope.awaitSecondaryClicks(onClick: (Offset) -> Unit) {
    awaitPointerEventScope {
        while (true) {
            // The initial pass reaches this element before its children and later modifiers.
            val press = awaitPointerEvent(PointerEventPass.Initial)
            if (press.type != PointerEventType.Press || !press.buttons.isSecondaryPressed) continue
            press.changes.forEach { it.consume() }
            onClick(press.changes.first().position)
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                event.changes.forEach { it.consume() }
            } while (event.changes.any { it.pressed })
        }
    }
}
