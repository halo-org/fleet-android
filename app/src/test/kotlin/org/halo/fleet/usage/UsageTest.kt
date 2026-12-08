package org.halo.fleet.usage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/** Fleet Web's usage cases (`test/usage.test.mjs`), in New York, where daylight saving time starts on March 8, 2026 and ends on November 1. */
class UsageTest {
    private val newYork = ZoneId.of("America/New_York")

    private fun local(year: Int, month: Int, day: Int, hour: Int = 0, minute: Int = 0, zone: ZoneId = newYork) =
        LocalDateTime.of(year, month, day, hour, minute).atZone(zone).toInstant().toEpochMilli()

    private fun iso(time: Long) = Instant.ofEpochMilli(time).toString()

    private fun total(start: Long, model: UsageModel? = UsageModel("openai", "gpt-5"), kind: String = "model_response", input: Long = 100, output: Long = 10, cacheRead: Long = 0, requests: Long = 1) =
        UsageTotal(start, model, "coder", kind, input, output, cacheRead, 0, requests)

    @Test
    fun `a day is the last 24 hours, ending with the hour in progress`() {
        val now = Instant.parse("2026-12-08T14:25:00Z").toEpochMilli()
        val buckets = periodBuckets(Period.Day, now, newYork)
        assertEquals(24, buckets.size)
        assertEquals("2026-12-07T15:00:00Z", iso(buckets.first().start))
        assertEquals("2026-12-08T15:00:00Z", iso(buckets.last().end))
        assertEquals(true, buckets.all { it.end - it.start == HOUR })
        assertEquals(listOf(UsageQuery(buckets.first().start, buckets.last().end, "hour")), usageQueries(Period.Day, buckets, newYork))
        assertEquals(
            "/usage?from=${buckets.first().start}&until=${buckets.last().end}&group_by=model,role,kind&interval=hour",
            usageQueries(Period.Day, buckets, newYork).single().path,
        )
    }

    @Test
    fun `a week and a month are local days ending today, read at the local offset`() {
        val now = local(2026, 12, 8, 9, 30)
        val week = periodBuckets(Period.Week, now, newYork)
        assertEquals(7, week.size)
        assertEquals(local(2026, 12, 2), week.first().start)
        assertEquals(local(2026, 12, 9), week.last().end)
        val query = usageQueries(Period.Week, week, newYork).single()
        assertEquals(UsageQuery(local(2026, 12, 2), local(2026, 12, 9), "day", -300), query)
        assertEquals("/usage?from=${query.from}&until=${query.until}&group_by=model,role,kind&interval=day&utc_offset=-300", query.path)
        val month = periodBuckets(Period.Month, now, newYork)
        assertEquals(30, month.size)
        assertEquals(local(2026, 11, 9), month.first().start)
    }

    @Test
    fun `days across a daylight saving change are read in parts at each offset`() {
        val week = periodBuckets(Period.Week, local(2026, 3, 10, 12), newYork)
        // March 8 has 23 hours.
        assertEquals(23 * HOUR, week[4].end - week[4].start)
        assertEquals(
            listOf(
                Triple("2026-03-04T05:00:00Z", "2026-03-09T04:00:00Z", -300),
                Triple("2026-03-09T04:00:00Z", "2026-03-11T04:00:00Z", -240),
            ),
            usageQueries(Period.Week, week, newYork).map { Triple(iso(it.from), iso(it.until), it.utcOffset) },
        )
        // November 1 has 25 hours. Fleet returns its last hour as a day of its own, which starts at 23:00 local time and so falls in November 1.
        val autumn = periodBuckets(Period.Week, local(2026, 11, 3, 12), newYork)
        assertEquals(25 * HOUR, autumn[4].end - autumn[4].start)
        val rows = placeTotals(autumn, listOf(total(local(2026, 11, 1)), total(local(2026, 11, 1) + 24 * HOUR), total(local(2026, 11, 2))))
        assertEquals(listOf(4, 4, 5), rows.map { it.bucket })
    }

    @Test
    fun `a day whose midnight is skipped keeps its usage`() {
        // In Santiago, September 6, 2026 starts at 01:00, when the offset changes from -4 to -3 hours.
        val santiago = ZoneId.of("America/Santiago")
        for (now in listOf(local(2026, 9, 9, 12, zone = santiago), local(2026, 9, 12, 12, zone = santiago))) {
            val week = periodBuckets(Period.Week, now, santiago)
            val day = week.indexOfFirst { Instant.ofEpochMilli(it.start).atZone(santiago).dayOfMonth == 6 }
            assertEquals("2026-09-06T04:00:00Z", iso(week[day].start))
            val query = usageQueries(Period.Week, week, santiago).first { it.utcOffset == -180 }
            assertEquals(week[day].start, query.from)
            // Fleet starts the day at midnight at the new offset, an hour before the day began.
            val rows = placeTotals(week, listOf(total(Instant.parse("2026-09-06T03:00:00Z").toEpochMilli())), query.from)
            assertEquals(listOf(day), rows.map { it.bucket })
        }
    }

    @Test
    fun `a year is local calendar months, with days totalled into their month`() {
        val buckets = periodBuckets(Period.Year, local(2026, 12, 8, 9), newYork)
        assertEquals(12, buckets.size)
        assertEquals(local(2026, 1, 1), buckets.first().start)
        assertEquals(local(2027, 1, 1), buckets.last().end)
        // Two changes of offset make three parts.
        assertEquals(listOf(-300, -240, -300), usageQueries(Period.Year, buckets, newYork).map { it.utcOffset })
        val rows = placeTotals(
            buckets,
            listOf(total(local(2026, 1, 31)), total(local(2026, 2, 1)), total(local(2026, 12, 31)), total(local(2025, 12, 31))),
        )
        assertEquals(listOf(0, 1, 11), rows.map { it.bucket })
    }

    @Test
    fun `parts of a year meet where the offset changes and cover the whole year`() {
        val buckets = periodBuckets(Period.Year, local(2026, 12, 8, 9), newYork)
        val queries = usageQueries(Period.Year, buckets, newYork)
        assertEquals(buckets.first().start, queries.first().from)
        assertEquals(buckets.last().end, queries.last().until)
        queries.zipWithNext().forEach { (a, b) -> assertEquals(a.until, b.from) }
        assertEquals(listOf(local(2026, 3, 9), local(2026, 11, 2)), queries.drop(1).map { it.from })
    }

    @Test
    fun `bars without usage are kept as gaps`() {
        val buckets = periodBuckets(Period.Week, local(2026, 12, 8, 9), newYork)
        val rows = placeTotals(buckets, listOf(total(local(2026, 12, 4), requests = 3)))
        val bars = stackBuckets(rows, buckets.size, Dimension.Model, rankSeries(rows, Dimension.Model))
        assertEquals(
            listOf(0L to 0L, 0L to 0L, 110L to 3L, 0L to 0L, 0L to 0L, 0L to 0L, 0L to 0L),
            bars.map { it.tokens to it.sum.calls },
        )
    }

    private fun roles(count: Int) = List(count) { index ->
        UsageRow(bucket = index % 2, model = "", role = "role-$index", compaction = false, input = (index + 1) * 10L, output = 0, cacheRead = 0, calls = 1)
    }

    @Test
    fun `beyond six series, all but the largest five fold into Other`() {
        val six = rankSeries(roles(6), Dimension.Role)
        assertEquals(6, six.shown)
        assertEquals("role-5", six.ranked.first().key)
        val eight = rankSeries(roles(8), Dimension.Role)
        assertEquals(5, eight.shown)
        assertEquals((7 downTo 0).map { "role-$it" }, eight.ranked.map { it.key })
        // Other holds roles 0, 1 and 2, of 10, 20 and 30 tokens.
        assertEquals(
            listOf(listOf(0L, 70, 0, 50, 0, 10 + 30), listOf(80L, 0, 60, 0, 40, 20)),
            stackBuckets(roles(8), 2, Dimension.Role, eight).map { it.values },
        )
    }

    @Test
    fun `seven series fold two into Other, and ties rank by key`() {
        val seven = rankSeries(roles(7), Dimension.Role)
        assertEquals(5, seven.shown)
        assertEquals(true, seven.folds)
        val tied = rankSeries(listOf("b", "a").map { UsageRow(0, "", it, false, 5, 0, 0, 1) }, Dimension.Role)
        assertEquals(listOf("a", "b"), tied.ranked.map { it.key })
    }

    @Test
    fun `a model or role keeps its color while others come and go`() {
        val memory = HashMap<String, Int>()
        assertEquals(listOf(0, 1, 2), assignSlots(listOf("a", "b", "c"), memory, 6))
        // New keys take colors no key has had before reusing one.
        assertEquals(listOf(2, 3), assignSlots(listOf("c", "d"), memory, 6))
        assertEquals(listOf(4, 5, 0), assignSlots(listOf("e", "f", "g"), memory, 6))
        // g took a's color, so a takes another color while g is shown.
        assertEquals(listOf(0, 1), assignSlots(listOf("g", "a"), memory, 6))
        assertEquals(2, memory["c"])
    }

    @Test
    fun `an unknown model and a model ID two providers share are named apart`() {
        val rows = placeTotals(
            listOf(Bucket(0, HOUR)),
            listOf(
                total(0, model = null),
                total(0, model = UsageModel("openai", "gpt-5")),
                total(0, model = UsageModel("azure", "gpt-5")),
                total(0, model = UsageModel("openai", "o3")),
            ),
        )
        assertEquals(
            listOf(SeriesName(null), SeriesName("gpt-5", "openai"), SeriesName("gpt-5", "azure"), SeriesName("o3")),
            modelNames(rows).values.toList(),
        )
    }

    @Test
    fun `cache and compaction shares need input and tokens`() {
        val rows = placeTotals(
            listOf(Bucket(0, HOUR)),
            listOf(
                total(0, input = 800, output = 100, cacheRead = 600),
                total(0, kind = "compaction", input = 90, output = 10, cacheRead = 0),
            ),
        )
        val sum = sumRows(rows)
        assertEquals(UsageSum(tokens = 1000, input = 890, output = 110, cacheRead = 600, calls = 2, compaction = 100, compactions = 1), sum)
        assertEquals(600.0 / 890, sum.cacheShare!!, 0.0)
        assertEquals(0.1, sum.compactionShare!!, 0.0)
        assertNull(UsageSum().cacheShare)
        assertNull(UsageSum().compactionShare)
    }

    @Test
    fun `a scale rounds up to a number that halves cleanly`() {
        assertEquals(0L, scaleMax(0))
        assertEquals(1L, scaleMax(1))
        assertEquals(8L, scaleMax(7))
        assertEquals(10L, scaleMax(10))
        assertEquals(1_500_000L, scaleMax(1_234_567))
        assertEquals(15_000_000L, scaleMax(14_200_000))
        assertEquals(4_000_000L, scaleMax(4_000_000))
        assertEquals(6_000L, scaleMax(5_100))
        assertEquals(250L, scaleMax(201))
        assertEquals(1_000_000_000_000_000_000L, scaleMax(950_000_000_000_000_000L))
        assertEquals(Long.MAX_VALUE, scaleMax(Long.MAX_VALUE - 1))
    }
}
