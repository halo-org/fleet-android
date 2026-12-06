package org.halo.fleet.ui.back

import androidx.activity.BackEventCompat
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Test

/** How a surface looks as a back gesture previews closing it, on a 1000 by 2000 pixel window. */
class BackPreviewLookTest {

    private val window = Size(1000f, 2000f)
    private val margin = 20f
    private val corner = 70f

    private fun look(preview: BackPreview) = preview.look(window, margin, corner)

    @Test
    fun `before the gesture moves the surface is untouched`() {
        assertEquals(BackLook(scale = 1f, translationX = 0f, translationY = 0f, cornerRadius = 0f, alpha = 1f), look(BackPreview(0f, BackEventCompat.EDGE_LEFT)))
        assertEquals(0f, BackPreview(0f, BackEventCompat.EDGE_LEFT).scrim)
    }

    @Test
    fun `at full progress the surface is at 90 percent, rounded, and a margin from the far edge`() {
        val look = look(BackPreview(1f, BackEventCompat.EDGE_LEFT))
        assertEquals(0.9f, look.scale, 0.001f)
        assertEquals(1000f / 20 - margin, look.translationX, 0.01f)
        assertEquals(corner, look.cornerRadius, 0.01f)
        // The right edge sits the margin in from the window's.
        assertEquals(1000f - margin, 500f + 500f * look.scale + look.translationX, 0.01f)
    }

    @Test
    fun `the surface moves away from the edge the gesture started at`() {
        assertEquals(1, Math.signum(look(BackPreview(0.5f, BackEventCompat.EDGE_LEFT)).translationX).toInt())
        assertEquals(-1, Math.signum(look(BackPreview(0.5f, BackEventCompat.EDGE_RIGHT)).translationX).toInt())
        assertEquals(0f, look(BackPreview(0.5f, BackEventCompat.EDGE_NONE)).translationX)
    }

    @Test
    fun `the gesture's start shows the most movement`() {
        val early = 1f - look(BackPreview(0.2f)).scale
        assertEquals(true, early > 0.1f * 0.2f * 2)
    }

    @Test
    fun `the surface follows the finger up and down, no further than the margin allows`() {
        val down = look(BackPreview(1f, dragY = 300f)).translationY
        val up = look(BackPreview(1f, dragY = -300f)).translationY
        assertEquals(-down, up, 0.01f)
        assertEquals(true, down > 0f)
        assertEquals(2000f / 20 - margin, look(BackPreview(1f, dragY = 5000f)).translationY, 0.01f)
    }

    @Test
    fun `the scrim lightens as the gesture goes on and a committed surface fades`() {
        assertEquals(true, BackPreview(0.8f).scrim < BackPreview(0.1f).scrim)
        assertEquals(0f, BackPreview(0.5f, exit = 1f).scrim)
        val leaving = look(BackPreview(1f, exit = 0.75f))
        assertEquals(0.25f, leaving.alpha, 0.001f)
    }
}
