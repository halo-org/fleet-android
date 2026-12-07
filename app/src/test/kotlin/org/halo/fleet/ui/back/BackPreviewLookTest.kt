package org.halo.fleet.ui.back

import androidx.activity.BackEventCompat
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** How a surface looks as a back gesture previews closing it, on a 1000 by 2000 pixel window. */
class BackPreviewLookTest {

    private val window = Size(1000f, 2000f)
    private val margin = 20f
    private val corner = 70f
    private val offset = 240f

    private fun look(preview: BackPreview) = preview.look(window, margin, corner, offset)

    private fun reveal(preview: BackPreview) = preview.revealLook(window, margin, corner, offset)

    private val still = BackLook(scale = 1f, translationX = 0f, translationY = 0f, cornerRadius = 0f, alpha = 1f)

    @Test
    fun `before the gesture moves the closing surface is untouched and the revealed one waits to the left`() {
        assertEquals(still, look(BackPreview(0f, BackEventCompat.EDGE_LEFT)))
        assertEquals(still.copy(translationX = -offset), reveal(BackPreview(0f, BackEventCompat.EDGE_LEFT)))
        assertEquals(still.copy(translationX = -offset), reveal(BackPreview(0f, BackEventCompat.EDGE_RIGHT)))
    }

    @Test
    fun `at full progress from the left the surface is at 90 percent, rounded, and a margin from the right edge`() {
        val look = look(BackPreview(1f, BackEventCompat.EDGE_LEFT))
        assertEquals(0.9f, look.scale, 0.001f)
        assertEquals(1000f / 20 - margin, look.translationX, 0.01f)
        assertEquals(corner, look.cornerRadius, 0.01f)
        assertEquals(1000f - margin, 500f + 500f * look.scale + look.translationX, 0.01f)
    }

    @Test
    fun `partway from the left the surface moves its share of the way to its end`() {
        val half = BackPreview(0.3f, BackEventCompat.EDGE_LEFT)
        val share = (1f - look(half).scale) / 0.1f
        assertEquals((1000f / 20 - margin) * share, look(half).translationX, 0.01f)
    }

    @Test
    fun `back from a button, at no edge, moves the surface right as from the left`() {
        assertEquals(look(BackPreview(0.5f, BackEventCompat.EDGE_LEFT)), look(BackPreview(0.5f, BackEventCompat.EDGE_NONE)))
    }

    @Test
    fun `from the right the surface shrinks in place`() {
        val look = look(BackPreview(1f, BackEventCompat.EDGE_RIGHT))
        assertEquals(0.9f, look.scale, 0.001f)
        assertEquals(0f, look.translationX)
    }

    @Test
    fun `the surfaces answer the gesture most early on`() {
        val shrink = { progress: Float -> 1f - look(BackPreview(progress)).scale }
        assertTrue(shrink(0.3f) > 0.1f * 0.3f * 2)
    }

    @Test
    fun `both surfaces follow the finger up and down, no further than the margin allows`() {
        val down = look(BackPreview(1f, dragY = 300f)).translationY
        val up = look(BackPreview(1f, dragY = -300f)).translationY
        assertEquals(-down, up, 0.01f)
        assertTrue(down > 0f)
        assertEquals(down, reveal(BackPreview(1f, dragY = 300f)).translationY, 0.01f)
        assertEquals(2000f / 20 - margin, look(BackPreview(1f, dragY = 5000f)).translationY, 0.01f)
    }

    @Test
    fun `the revealed surface shrinks with the closing one, to the left of it`() {
        val left = reveal(BackPreview(1f, BackEventCompat.EDGE_LEFT))
        assertEquals(0.9f, left.scale, 0.001f)
        assertEquals(-offset, left.translationX, 0.01f)
        assertEquals(corner, left.cornerRadius, 0.01f)
        assertEquals(-offset, reveal(BackPreview(1f, BackEventCompat.EDGE_RIGHT)).translationX, 0.01f)
    }

    @Test
    fun `the scrim stays until back plays out, then fades`() {
        assertEquals(0.2f, BackPreview(0.1f).scrim(0.2f), 0.001f)
        assertEquals(0.2f, BackPreview(0.8f).scrim(0.2f), 0.001f)
        assertEquals(0.4f, BackPreview(0.8f, exit = 0.5f).scrim(0.8f), 0.001f)
        assertEquals(0f, BackPreview(0.5f, exit = 1f).scrim(0.2f))
    }

    @Test
    fun `a committed surface fades in the first 133 ms of back playing out, eased as the system's animator eases`() {
        assertEquals(0.88f, look(BackPreview(1f, exit = 0.1f)).alpha, 0.01f)
        assertTrue(look(BackPreview(1f, exit = 0.29f)).alpha > 0f)
        assertEquals(0f, look(BackPreview(1f, exit = 0.3f)).alpha)
    }

    @Test
    fun `as back plays out, both surfaces carry on from where the gesture left them`() {
        for (progress in listOf(0f, 0.1f, 0.3f, 1f)) {
            val gesture = BackPreview(progress, BackEventCompat.EDGE_LEFT, dragY = 300f)
            val first = gesture.copy(exit = 0.002f)
            assertClose(look(gesture), look(first))
            assertClose(reveal(gesture), reveal(first))
            assertEquals(gesture.scrim(0.2f), first.scrim(0.2f), 0.01f)
        }
    }

    @Test
    fun `once back has played out the closing surface has gone the offset further at full size, and the revealed one is in place`() {
        val gesture = BackPreview(0.3f, BackEventCompat.EDGE_LEFT, dragY = 300f)
        val left = 500f - 500f * look(gesture).scale + look(gesture).translationX
        val done = look(gesture.copy(exit = 1f))
        assertEquals(1f, done.scale)
        assertEquals(left + offset, done.translationX, 0.01f)
        assertEquals(0f, done.translationY)
        assertEquals(0f, done.alpha)
        assertEquals(still, reveal(gesture.copy(exit = 1f)))
    }

    @Test
    fun `back plays out with the emphasized easing over the animator's accelerate-decelerate time`() {
        assertEquals(0.4f, EmphasizedEasing.transform(1f / 6), 0.001f)
        assertEquals(0.95f, EmphasizedEasing.transform(0.5f), 0.01f)
        val left = { exit: Float -> reveal(BackPreview(0f, exit = exit)).translationX / -offset }
        assertEquals(0.05f, left(0.5f), 0.01f)
        assertEquals(1f, left(0.05f), 0.001f)
    }

    @Test
    fun `a release's bounce shrinks both surfaces about their middles`() {
        val bounced = BackPreview(0.5f, BackEventCompat.EDGE_LEFT, exit = 0.1f, bounce = 0.95f)
        assertEquals(look(bounced.copy(bounce = 1f)).scale * 0.95f, look(bounced).scale, 0.0001f)
        assertEquals(look(bounced.copy(bounce = 1f)).translationX, look(bounced).translationX, 0.0001f)
        assertEquals(reveal(bounced.copy(bounce = 1f)).scale * 0.95f, reveal(bounced).scale, 0.0001f)
    }

    @Test
    fun `a quick release early in the gesture bounces at least a little, and a faster one more`() {
        val early = BackPreview(0.02f, BackEventCompat.EDGE_LEFT)
        val later = BackPreview(0.5f, BackEventCompat.EDGE_LEFT)
        assertEquals(1.2f, releaseBounce(early, 0f), 0.001f)
        assertEquals(0.8f, releaseBounce(later, 4f), 0.001f)
        assertEquals(0.4f, releaseBounce(later.copy(edge = BackEventCompat.EDGE_NONE), 4f), 0.001f)
        assertEquals(0f, releaseBounce(later, -3f))
    }

    private fun assertClose(expected: BackLook, actual: BackLook) {
        assertEquals(expected.scale, actual.scale, 0.005f)
        assertEquals(expected.translationX, actual.translationX, 2f)
        assertEquals(expected.translationY, actual.translationY, 2f)
        assertEquals(expected.cornerRadius, actual.cornerRadius, 1f)
        assertEquals(expected.alpha, actual.alpha, 0.05f)
    }
}
