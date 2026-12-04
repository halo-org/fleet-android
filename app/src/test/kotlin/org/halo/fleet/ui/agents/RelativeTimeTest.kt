package org.halo.fleet.ui.agents

import org.halo.fleet.ui.agents.RelativeTime.Unit.Days
import org.halo.fleet.ui.agents.RelativeTime.Unit.Hours
import org.halo.fleet.ui.agents.RelativeTime.Unit.Minutes
import org.junit.Assert.assertEquals
import org.junit.Test

class RelativeTimeTest {

    private val now = 1_800_000_000_000L
    private fun ago(millis: Long) = relativeTime(now - millis, now)

    @Test
    fun `rounds past times to the minute and then down to hours and days`() {
        assertEquals(RelativeTime.Now, ago(29_999))
        assertEquals(RelativeTime.Ago(1, Minutes), ago(30_000))
        assertEquals(RelativeTime.Ago(59, Minutes), ago(59 * MINUTE))
        assertEquals(RelativeTime.Ago(1, Hours), ago(60 * MINUTE))
        assertEquals(RelativeTime.Ago(23, Hours), ago(1439 * MINUTE))
        assertEquals(RelativeTime.Ago(1, Days), ago(1440 * MINUTE))
        assertEquals(RelativeTime.Ago(2, Days), ago(2 * 1440 * MINUTE + 1439 * MINUTE))
    }

    @Test
    fun `rounds future times up`() {
        assertEquals(RelativeTime.Now, ago(-30_000))
        assertEquals(RelativeTime.In(1, Minutes), ago(-30_001))
        assertEquals(RelativeTime.In(59, Minutes), ago(-59 * MINUTE))
        assertEquals(RelativeTime.In(2, Hours), ago(-61 * MINUTE))
        assertEquals(RelativeTime.In(23, Hours), ago(-1380 * MINUTE))
        assertEquals(RelativeTime.In(1, Days), ago(-1440 * MINUTE))
        assertEquals(RelativeTime.In(2, Days), ago(-1441 * MINUTE - 30 * MINUTE))
    }

    @Test
    fun `waits only until the rounded minutes change`() {
        assertEquals(30_000, untilRelativeTimeChanges(now, now))
        assertEquals(1, untilRelativeTimeChanges(now - 29_999, now))
        assertEquals(60_000, untilRelativeTimeChanges(now - 30_000, now))
        for (elapsed in listOf(0L, 12_345L, 3_600_000L, -45_000L)) {
            val wait = untilRelativeTimeChanges(now - elapsed, now)
            assertEquals(ago(elapsed), ago(elapsed + wait - 1))
            val minutes = { e: Long -> Math.floorDiv(e + 30_000, MINUTE) }
            assertEquals(minutes(elapsed) + 1, minutes(elapsed + wait))
        }
    }

    private companion object {
        const val MINUTE = 60_000L
    }
}
