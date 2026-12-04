package org.halo.fleet.sync

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.ZoneId
import java.util.Locale

/** Deadlines in the device's locale and time zone, as in Fleet Web's `stalled.test.mjs`. */
@RunWith(RobolectricTestRunner::class)
class DeadlineTimeTest {

    // Noon on 3 December 2026 in Los Angeles, eight hours behind UTC.
    private val now = 1796328000000L
    private val losAngeles = ZoneId.of("America/Los_Angeles")
    private val british = Locale.forLanguageTag("en-GB")

    @Test
    fun `a deadline shows as a local time, with its day when that isn't today`() {
        val today = 1796335500000L // 22:05 UTC
        val later = 1796520600000L // 6 December, 01:30 UTC
        assertEquals("14:05", deadlineTime(today, now, losAngeles, british, is24Hour = true))
        assertEquals("5 Dec, 17:30", deadlineTime(later, now, losAngeles, british, is24Hour = true))
        // Tonight in Los Angeles is already tomorrow in UTC.
        val tonight = 1796357400000L
        assertEquals("20:10", deadlineTime(tonight, now, losAngeles, british, is24Hour = true))
        assertEquals("4 Dec, 04:10", deadlineTime(tonight, now, ZoneId.of("UTC"), british, is24Hour = true))
    }

    @Test
    fun `follows the device's 12-hour setting`() {
        val today = 1796335500000L
        assertEquals("2:05 PM", deadlineTime(today, now, losAngeles, Locale.US, is24Hour = false))
    }
}
