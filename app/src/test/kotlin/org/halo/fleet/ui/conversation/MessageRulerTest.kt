package org.halo.fleet.ui.conversation

import org.junit.Assert.assertEquals
import org.junit.Test

class MessageRulerTest {
    @Test
    fun `small counts are centered at most 32 dp apart`() {
        val single = RulerTrack(1, 504f, 2f)
        assertEquals(0, single.steps)
        assertEquals(0f, single.offset(1))
        assertEquals(1, single.positionAt(-200f))

        val pair = RulerTrack(2, 504f, 2f)
        assertEquals(1, pair.steps)
        assertEquals(-32f, pair.offset(1))
        assertEquals(32f, pair.offset(2))
        assertEquals(1, pair.positionAt(-200f))
        assertEquals(2, pair.positionAt(200f))
    }

    @Test
    fun `at the density cutoff only the reference marks stop increasing`() {
        assertEquals(25, RulerTrack(26, 252f, 1f).steps)
        assertEquals(25, RulerTrack(27, 252f, 1f).steps)
        assertEquals(16, RulerTrack(100, 320f, 2f).steps)
        assertEquals(49, RulerTrack(100, 992f, 2f).steps)
        val large = RulerTrack(24_000, 252f, 1f)
        assertEquals(25, large.steps)
        for (position in listOf(1, 2, 800, 801, 23_999, 24_000)) {
            assertEquals(position, large.positionAt(large.offset(position)))
        }
    }
}
