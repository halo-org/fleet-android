package org.halo.fleet.ui.composer

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import org.junit.Assert.assertEquals
import org.junit.Test

/** Where the delivery menu opens: right above send, so a held finger slides onto it. */
class DeliveryMenuTest {

    private val send = IntRect(left = 900, top = 1500, right = 1020, bottom = 1620)
    private val menu = IntSize(500, 360)

    @Test
    fun `the menu sits just above send, on its end edge`() {
        assertEquals(IntOffset(520, 1500 - 10 - 360), AboveButton(gap = 10).calculatePosition(send, IntSize(1080, 2400), LayoutDirection.Ltr, menu))
        // Right to left, send is at the left and the menu's end is its left edge.
        val mirrored = IntRect(left = 60, top = 1500, right = 180, bottom = 1620)
        assertEquals(IntOffset(60, 1500 - 10 - 360), AboveButton(gap = 10).calculatePosition(mirrored, IntSize(1080, 2400), LayoutDirection.Rtl, menu))
    }

    @Test
    fun `a window cut short by the keyboard and status bar does not lift it`() {
        // The visible frame ends just below send, so a margin from its edge would push the menu up.
        assertEquals(IntOffset(520, 1500 - 10 - 360), AboveButton(gap = 10).calculatePosition(send, IntSize(1080, 1640), LayoutDirection.Ltr, menu))
    }

    @Test
    fun `it stays inside the window`() {
        val corner = IntRect(left = 20, top = 200, right = 140, bottom = 320)
        assertEquals(IntOffset(0, 0), AboveButton(gap = 10).calculatePosition(corner, IntSize(1080, 2400), LayoutDirection.Ltr, menu))
    }
}
