package org.halo.fleet.ui.usage

import android.icu.number.Notation
import android.icu.number.NumberFormatter
import android.icu.number.Precision
import android.icu.text.DateFormat
import android.icu.text.DateIntervalFormat
import android.icu.util.DateInterval
import android.icu.util.MeasureUnit
import android.icu.util.TimeZone
import androidx.compose.runtime.Immutable
import org.halo.fleet.usage.Bucket
import org.halo.fleet.usage.Period
import java.math.RoundingMode
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/**
 * Usage's numbers and times in [locale], with hours on a 24-hour clock
 * when [hour24]. Numbers round half away from zero, as Fleet Web's do.
 */
@Immutable
class UsageFormat(val locale: Locale, private val hour24: Boolean) {
    private val short = NumberFormatter.withLocale(locale).notation(Notation.compactShort()).roundingMode(RoundingMode.HALF_UP)
    private val long = NumberFormatter.withLocale(locale).notation(Notation.compactLong()).roundingMode(RoundingMode.HALF_UP)
    private val whole = NumberFormatter.withLocale(locale)
    private val percent = NumberFormatter.withLocale(locale).unit(MeasureUnit.PERCENT).roundingMode(RoundingMode.HALF_UP)

    /** A number of tokens in a few characters, such as 1.2M. */
    fun tokens(value: Long): String = short.format(value).toString()

    /** A scale's figure, which can be half a token. */
    fun tokens(value: Double): String = short.format(value).toString()

    /** A number of tokens in words, such as 1.2 million, for reading aloud. */
    fun spoken(value: Long): String = long.format(value).toString()

    fun exact(value: Long): String = whole.format(value).toString()

    /** Tokens as [exact] figures or short ones. */
    fun figure(value: Long, exact: Boolean): String = if (exact) exact(value) else tokens(value)

    /** A count of calls, written out until it grows long. */
    fun count(value: Long, exact: Boolean = false): String = if (exact || value < 10_000) exact(value) else tokens(value)

    /**
     * A share as a percentage, with a decimal below 10%. A share that would
     * round to 0% or 100% without being either is written as beyond the
     * nearest figure that isn't.
     */
    fun share(share: Double): String {
        fun format(value: Double, digits: Int) = percent.precision(Precision.maxFraction(digits)).format(value * 100).toString()
        return when {
            share > 0 && share < 0.001 -> "<" + format(0.001, 1)
            share < 1 && share >= 0.995 -> ">" + format(0.99, 0)
            else -> format(share, if (share > 0 && share < 0.1) 1 else 0)
        }
    }

    /** When a bar's usage happened, in [zone]: an hour's range, a day or a month. */
    fun bucketTime(period: Period, bucket: Bucket, zone: ZoneId): String = when (period) {
        Period.Day -> DateIntervalFormat.getInstance(if (hour24) "EEEHHmm" else "EEEhmm", locale).run {
            timeZone = TimeZone.getTimeZone(zone.id)
            format(DateInterval(bucket.start, bucket.end))
        }
        Period.Week, Period.Month -> date("EEEMMMd", bucket.start, zone)
        Period.Year -> date("MMMMy", bucket.start, zone)
    }

    /**
     * The labels a period's bars may have, empty where a label would crowd
     * its neighbors: hours every six, the last 30 days every seventh day
     * back from today, and every weekday and month.
     */
    fun axisLabels(period: Period, buckets: List<Bucket>, zone: ZoneId): List<String> {
        val last = buckets.lastIndex
        return buckets.mapIndexed { index, (start) ->
            when (period) {
                Period.Day -> {
                    val time = Instant.ofEpochMilli(start).atZone(zone)
                    when {
                        time.hour % 6 != 0 -> ""
                        hour24 -> date("HHmm", start, zone)
                        time.minute != 0 -> date("hmm", start, zone)
                        else -> date("h", start, zone)
                    }
                }
                Period.Week -> date("EEE", start, zone)
                Period.Month -> if ((last - index) % 7 != 0) "" else date("MMMd", start, zone)
                Period.Year -> date("MMM", start, zone)
            }
        }
    }

    private fun date(skeleton: String, time: Long, zone: ZoneId): String =
        DateFormat.getInstanceForSkeleton(skeleton, locale).run {
            timeZone = TimeZone.getTimeZone(zone.id)
            format(time)
        }
}
