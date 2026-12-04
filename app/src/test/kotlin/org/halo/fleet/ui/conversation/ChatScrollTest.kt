package org.halo.fleet.ui.conversation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Following decisions, ported from Fleet Web's `scroll.test.mjs`. The web
 * measures from the top of the page and Android from the viewport, so each
 * case gives the same view: scrolled to 1000 of a page, 800 tall.
 */
class ChatScrollTest {

    private val viewport = 800f

    /** The step for a page [height] tall scrolled to [top], with the response at [response] on the page. */
    private fun step(height: Float, response: Float? = null, top: Float = 1000f) =
        followStep(remaining = height - viewport - top, responseTop = response?.minus(top), viewport = viewport)

    @Test
    fun `following scrolls to the end while the newest response fits`() {
        assertEquals(FollowStep(100f, follow = true, smooth = false), step(1900f, response = 1400f))
    }

    @Test
    fun `a streaming response stops at its top and releases following`() {
        assertEquals(FollowStep(30f, follow = false, smooth = false), step(1850f, response = 1030f))
    }

    @Test
    fun `a large response whose start is visible does not move the view`() {
        assertEquals(FollowStep(0f, follow = false, smooth = false), step(2600f, response = 1400f))
    }

    @Test
    fun `a large response that starts low glides to its start`() {
        assertEquals(FollowStep(700f, follow = false, smooth = true), step(3000f, response = 1700f))
    }

    @Test
    fun `a response already scrolled past keeps following to the end`() {
        assertEquals(FollowStep(200f, follow = true, smooth = false), step(2600f, response = 1500f, top = 1600f))
    }

    @Test
    fun `following never scrolls back up when content shrinks`() {
        assertEquals(FollowStep(0f, follow = true, smooth = false), step(1700f))
    }

    @Test
    fun `a large step to the end glides`() {
        assertEquals(FollowStep(1200f, follow = true, smooth = true), step(3000f))
    }

    @Test
    fun `a glide eases out and arrives when its time is up`() {
        val tops = listOf(0, 40, 80, 120, 160, 200, 240, 280, 320, 400).map { 2000f * glideProgress(it.toFloat()) }
        assertEquals(0f, tops.first())
        assertEquals(2000f, tops[tops.size - 2])
        assertEquals(2000f, tops.last())
        val steps = tops.zipWithNext { a, b -> b - a }.dropLast(1)
        assertTrue(steps.zipWithNext().all { (a, b) -> b <= a })
        assertTrue("the first frames cover ground, at ${tops[1]}", tops[1] > 2000 * 0.3f)
    }

    @Test
    fun `a glide reaches a target that keeps moving`() {
        var end = 1000f
        var top = 0f
        var before = 0f
        for (time in 0..320 step 16) {
            end += 40f
            val now = glideProgress(time.toFloat())
            top += glideStep(end - top, before, now)
            before = now
            assertTrue(top <= end + 0.01f)
        }
        assertEquals(end, top, 0.01f)
    }

    @Test
    fun `a glide toward a still target follows the eased curve`() {
        var top = 500f
        var before = 0f
        for (time in listOf(16, 48, 96, 160)) {
            val now = glideProgress(time.toFloat())
            top += glideStep(2000f - top, before, now)
            before = now
            assertEquals(500f + 1500f * now, top, 0.01f)
        }
    }

    @Test
    fun `a glide does not move before it starts`() {
        assertEquals(0f, glideProgress(-8f))
        assertEquals(0f, glideProgress(0f))
        assertEquals(0f, glideStep(1500f, 0f, glideProgress(0f)))
    }
}
