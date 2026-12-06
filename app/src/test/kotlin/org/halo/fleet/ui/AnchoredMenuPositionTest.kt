package org.halo.fleet.ui

import androidx.compose.material3.DropdownMenuPopupPositionProvider
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A menu keeps the side and edges it opened with as its size changes. */
class AnchoredMenuPositionTest {

    private val window = IntSize(1000, 2000)

    /** Opens menus below their anchor, end-aligned, or above it when there is no room below, as Material does. */
    private val opening = object : DropdownMenuPopupPositionProvider {
        override val transformOrigin = TransformOrigin.Center

        override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
            val below = anchorBounds.bottom + popupContentSize.height <= windowSize.height
            return IntOffset(
                anchorBounds.right - popupContentSize.width,
                if (below) anchorBounds.bottom else anchorBounds.top - popupContentSize.height,
            )
        }
    }

    private fun AnchoredMenuPosition.place(anchor: IntRect, size: IntSize) =
        IntRect(calculatePosition(anchor, window, LayoutDirection.Ltr, size), size)

    @Test
    fun `a menu below its button keeps its top end corner`() {
        val position = AnchoredMenuPosition(opening)
        val button = IntRect(900, 100, 1000, 200)

        val main = position.place(button, IntSize(500, 800))
        val snooze = position.place(button, IntSize(600, 500))

        assertFalse(position.opensAbove)
        assertEquals(main.topRight, snooze.topRight)
    }

    @Test
    fun `a menu that opened above keeps its bottom edge when it shrinks, and stays on screen when it grows`() {
        val position = AnchoredMenuPosition(opening)
        val press = IntRect(300, 1500, 300, 1500)

        val main = position.place(press, IntSize(500, 900))
        val snooze = position.place(press, IntSize(500, 400))
        val tall = position.place(press, IntSize(500, 1800))

        assertTrue(position.opensAbove)
        assertEquals(main.bottomRight, snooze.bottomRight)
        assertEquals(0, tall.top)
    }

    @Test
    fun `a menu chooses its side afresh each time it opens`() {
        val position = AnchoredMenuPosition(opening)
        val press = IntRect(300, 1500, 300, 1500)
        position.place(press, IntSize(500, 900))

        position.forget()
        val small = position.place(press, IntSize(500, 400))

        assertFalse(position.opensAbove)
        assertEquals(1500, small.top)
    }
}
