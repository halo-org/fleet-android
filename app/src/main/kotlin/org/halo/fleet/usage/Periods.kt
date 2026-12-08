package org.halo.fleet.usage

import androidx.compose.runtime.Immutable
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

const val HOUR = 3_600_000L

/**
 * The periods Usage shows, each ending with the bar in progress. Day is the
 * last 24 UTC hours, which are local hours where the offset from UTC is
 * whole hours. Week and Month are local calendar days, which last 23 or 25
 * hours across a daylight saving change. Year is local calendar months,
 * totalled from days.
 */
enum class Period(val count: Int) {
    Day(24),
    Week(7),
    Month(30),
    Year(12),
}

/** A bar's time, from [start] until [end], in Unix milliseconds. */
@Immutable
data class Bucket(val start: Long, val end: Long)

/** The bars [period] shows at [now] in [zone], oldest first. */
fun periodBuckets(period: Period, now: Long, zone: ZoneId): List<Bucket> {
    val first = period.count - 1
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val at: (Int) -> Long = when (period) {
        Period.Day -> { index -> now - Math.floorMod(now, HOUR) + (index - first) * HOUR }
        Period.Year -> { index -> today.withDayOfMonth(1).plusMonths((index - first).toLong()).startIn(zone) }
        Period.Week, Period.Month -> { index -> today.plusDays((index - first).toLong()).startIn(zone) }
    }
    return List(period.count) { Bucket(at(it), at(it + 1)) }
}

/**
 * A `GET /usage` request for totals from [from] until [until] by model, role
 * and kind, each [interval] long. Days start at [utcOffset] minutes from UTC.
 */
@Immutable
data class UsageQuery(val from: Long, val until: Long, val interval: String, val utcOffset: Int? = null) {
    val path: String
        get() = "/usage?from=$from&until=$until&group_by=$GROUPS&interval=$interval" + (utcOffset?.let { "&utc_offset=$it" } ?: "")
}

private const val GROUPS = "model,role,kind"

/**
 * The requests for a period's bars. Fleet starts days at one offset from
 * UTC, so days are read in parts that each keep the offset local midnight
 * has, split at the first midnight after a daylight saving change. Each
 * part reads whole local days.
 */
fun usageQueries(period: Period, buckets: List<Bucket>, zone: ZoneId): List<UsageQuery> {
    val from = buckets.first().start
    val until = buckets.last().end
    if (period == Period.Day) return listOf(UsageQuery(from, until, "hour"))
    val queries = ArrayList<UsageQuery>()
    var day = Instant.ofEpochMilli(from).atZone(zone).toLocalDate()
    while (true) {
        val start = day.atStartOfDay(zone)
        val time = start.toInstant().toEpochMilli()
        if (time >= until) break
        val offset = start.offset.totalSeconds / 60
        val last = queries.lastOrNull()
        if (last?.utcOffset != offset) {
            if (last != null) queries[queries.lastIndex] = last.copy(until = time)
            queries += UsageQuery(time, until, "day", offset)
        }
        day = day.plusDays(1)
    }
    return queries
}

/** The bar whose time holds [time], or -1. */
fun bucketIndex(buckets: List<Bucket>, time: Long): Int {
    var low = 0
    var high = buckets.lastIndex
    while (low <= high) {
        val middle = (low + high) ushr 1
        when {
            time < buckets[middle].start -> high = middle - 1
            time >= buckets[middle].end -> low = middle + 1
            else -> return middle
        }
    }
    return -1
}

/** The first moment of this day in [zone], which is later than midnight where midnight is skipped. */
private fun LocalDate.startIn(zone: ZoneId): Long = atStartOfDay(zone).toInstant().toEpochMilli()
