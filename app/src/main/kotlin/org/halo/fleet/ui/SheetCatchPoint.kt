package org.halo.fleet.ui

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScrollModifierNode
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Velocity

/**
 * Stops a swipe down at the start of the content [state] scrolls, as the
 * platform's sheets do. A swipe that begins with the content scrolled only
 * scrolls it back to its start, and the sheet around it moves on a new
 * swipe that begins there. Place it outside the content's scrolling, as a
 * lazy list's modifier or before `verticalScroll`.
 */
fun Modifier.sheetCatchPoint(state: ScrollableState): Modifier = this then SheetCatchPointElement(state)

private data class SheetCatchPointElement(val state: ScrollableState) : ModifierNodeElement<SheetCatchPointNode>() {
    override fun create() = SheetCatchPointNode(state)

    override fun update(node: SheetCatchPointNode) {
        node.state = state
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "sheetCatchPoint"
        properties["state"] = state
    }
}

private class SheetCatchPointNode(var state: ScrollableState) : DelegatingNode(), PointerInputModifierNode, NestedScrollConnection {
    /** Whether the gesture under way began with the content scrolled. */
    private var caught = false

    init {
        delegate(nestedScrollModifierNode(this, null))
    }

    override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) {
        if (pass == PointerEventPass.Initial && pointerEvent.type == PointerEventType.Press && pointerEvent.changes.count { it.pressed } == 1) {
            caught = state.canScrollBackward
        }
    }

    override fun onCancelPointerInput() {}

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
        if (caught && available.y > 0) Offset(0f, available.y) else Offset.Zero

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
        if (caught && available.y > 0) Velocity(0f, available.y) else Velocity.Zero
}
