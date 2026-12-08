package org.halo.fleet.ui.usage

import org.halo.fleet.usage.Dimension
import org.halo.fleet.usage.Period
import org.halo.fleet.usage.UsageData
import org.halo.fleet.usage.presentUsage
import org.halo.fleet.usage.periodBuckets
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

/** Fleet Web's formatting cases, with ICU on Android in place of the browser's Intl. */
@RunWith(RobolectricTestRunner::class)
class UsageFormatTest {
    private val us = UsageFormat(Locale.US, hour24 = false)
    private val newYork = ZoneId.of("America/New_York")

    private fun local(year: Int, month: Int, day: Int, hour: Int = 0, minute: Int = 0) =
        LocalDateTime.of(year, month, day, hour, minute).atZone(newYork).toInstant().toEpochMilli()

    /** The text with ICU's narrow and no-break spaces as plain ones. */
    private fun String.plain() = map { if (it.isWhitespace()) ' ' else it }.joinToString("")

    @Test
    fun `numbers are short, with shares that never round to 0% or 100%`() {
        assertEquals("0", us.tokens(0))
        assertEquals("950", us.tokens(950))
        assertEquals("1.2K", us.tokens(1234))
        assertEquals("1.3K", us.tokens(1250))
        assertEquals("1.2M", us.tokens(1_234_567))
        assertEquals("48B", us.tokens(48_000_000_000))
        assertEquals("1.2 million", us.spoken(1_234_567))
        assertEquals("1,2 Mio.", UsageFormat(Locale.GERMANY, false).tokens(1_234_567).plain())
        assertEquals("1,234,567", us.exact(1_234_567))
        assertEquals("1,204", us.count(1204))
        assertEquals("48K", us.count(48_210))
        assertEquals("48,210", us.count(48_210, exact = true))
        assertEquals("0%", us.share(0.0))
        assertEquals("<0.1%", us.share(0.0004))
        assertEquals("5.4%", us.share(0.054))
        assertEquals("72%", us.share(0.72))
        assertEquals(">99%", us.share(0.997))
        assertEquals("100%", us.share(1.0))
    }

    @Test
    fun `times are in the device's locale and time zone`() {
        val day = periodBuckets(Period.Day, local(2026, 12, 8, 14, 25), newYork)
        assertEquals("Tue, 2:00 – 3:00 PM", us.bucketTime(Period.Day, day.last(), newYork).plain())
        assertEquals(listOf("6 PM", "12 AM", "6 AM", "12 PM"), us.axisLabels(Period.Day, day, newYork).filter { it.isNotEmpty() }.map { it.plain() })
        val clock = UsageFormat(Locale.UK, hour24 = true)
        assertEquals(listOf("18:00", "00:00", "06:00", "12:00"), clock.axisLabels(Period.Day, day, newYork).filter { it.isNotEmpty() })
        val month = periodBuckets(Period.Month, local(2026, 12, 8, 9), newYork)
        assertEquals("Tue, Dec 8", us.bucketTime(Period.Month, month.last(), newYork))
        assertEquals(listOf("Nov 10", "Nov 17", "Nov 24", "Dec 1", "Dec 8"), us.axisLabels(Period.Month, month, newYork).filter { it.isNotEmpty() })
        val week = periodBuckets(Period.Week, local(2026, 12, 8, 9), newYork)
        assertEquals(listOf("Wed", "Thu", "Fri", "Sat", "Sun", "Mon", "Tue"), us.axisLabels(Period.Week, week, newYork))
        val year = periodBuckets(Period.Year, local(2026, 12, 8, 9), newYork)
        assertEquals("January 2026", us.bucketTime(Period.Year, year.first(), newYork))
        assertEquals("Jan", us.axisLabels(Period.Year, year, newYork).first())
    }

    @Test
    fun `hours on a 24-hour clock follow the device's setting rather than the locale's`() {
        val day = periodBuckets(Period.Day, local(2026, 12, 8, 14, 25), newYork)
        assertEquals("Tue, 14:00 – 15:00", UsageFormat(Locale.US, hour24 = true).bucketTime(Period.Day, day.last(), newYork).plain())
    }

    @Test
    fun `the bar in progress is marked as so far`() {
        val text = UsageText(RuntimeEnvironment.getApplication().resources, us)
        fun view(period: Period) = presentUsage(
            UsageData(period, newYork, periodBuckets(period, local(2026, 12, 8, 9), newYork), emptyList()),
            Dimension.Model,
            null,
            mapOf(Dimension.Model to HashMap(), Dimension.Role to HashMap()),
        )
        val week = view(Period.Week)
        assertEquals("Tue, Dec 8, so far", text.barTime(week, 6))
        assertEquals("Mon, Dec 7", text.barTime(week, 5))
        assertEquals("Tue, Dec 8, so far, no usage", text.barLabel(week, 6))
        val year = view(Period.Year)
        assertEquals("December 2026, so far", text.barTime(year, 11))
        assertEquals("January 2026", text.barTime(year, 0))
    }
}
