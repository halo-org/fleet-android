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
    private val travel = 60f

    private fun look(preview: BackPreview) = preview.look(window, margin, corner, travel)

    private fun reveal(preview: BackPreview) = preview.revealLook(window, margin, corner, travel)

    private val still = BackLook(scale = 1f, translationX = 0f, translationY = 0f, cornerRadius = 0f, alpha = 1f)

    @Test
    fun `before the gesture moves the surface is untouched`() {
        assertEquals(still, look(BackPreview(0f, BackEventCompat.EDGE_LEFT)))
        assertEquals(still, reveal(BackPreview(0f, BackEventCompat.EDGE_LEFT)))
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
        assertEquals(1f, look(BackPreview(1f, exit = 0.25f)).alpha, 0.5f)
        assertEquals(0f, look(BackPreview(1f, exit = 0.75f)).alpha, 0.001f)
    }

    @Test
    fun `the revealed surface sits set back toward the gesture's edge`() {
        val left = reveal(BackPreview(1f, BackEventCompat.EDGE_LEFT))
        assertEquals(0.95f, left.scale, 0.001f)
        assertEquals(-travel, left.translationX, 0.01f)
        assertEquals(corner, left.cornerRadius, 0.01f)
        assertEquals(travel, reveal(BackPreview(1f, BackEventCompat.EDGE_RIGHT)).translationX, 0.01f)
    }

    @Test
    fun `as back plays out, both surfaces carry on from where the gesture left them`() {
        for (progress in listOf(0.1f, 0.3f, 1f)) {
            val gesture = BackPreview(progress, BackEventCompat.EDGE_LEFT, dragY = 300f)
            val first = gesture.copy(exit = 0.002f)
            assertClose(look(gesture), look(first))
            assertClose(reveal(gesture), reveal(first))
            assertEquals(gesture.scrim, first.scrim, 0.01f)
        }
    }

    @Test
    fun `once back has played out the closing surface is gone and the revealed one is in place`() {
        val done = BackPreview(0.3f, BackEventCompat.EDGE_LEFT, dragY = 300f, exit = 1f)
        assertEquals(0f, look(done).alpha)
        assertEquals(still, reveal(done))
        assertEquals(0f, done.scrim)
    }

    @Test
    fun `back without a gesture starts from where nothing has moved, with the revealed surface set back`() {
        val start = BackPreview(0f, BackEventCompat.EDGE_LEFT, gesture = false)
        assertEquals(still, look(start))
        assertEquals(0.95f, reveal(start).scale, 0.001f)
        assertEquals(still, reveal(start.copy(exit = 1f)))
    }

    private fun assertClose(expected: BackLook, actual: BackLook) {
        assertEquals(expected.scale, actual.scale, 0.005f)
        assertEquals(expected.translationX, actual.translationX, 2f)
        assertEquals(expected.translationY, actual.translationY, 2f)
        assertEquals(expected.cornerRadius, actual.cornerRadius, 1f)
        assertEquals(expected.alpha, actual.alpha, 0.05f)
    }
}
