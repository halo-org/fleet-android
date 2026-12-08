package org.halo.fleet.ui.usage

import org.halo.fleet.usage.Dimension
import org.halo.fleet.usage.Period
import org.halo.fleet.usage.UsageData
import org.halo.fleet.usage.UsageFilter
import org.halo.fleet.usage.UsageModel
import org.halo.fleet.usage.UsageRow
import org.halo.fleet.usage.UsageView
import org.halo.fleet.usage.modelKey
import org.halo.fleet.usage.periodBuckets
import org.halo.fleet.usage.presentUsage
import java.time.Instant
import java.time.ZoneId

/** Usage to show in screenshots, at a fixed time in New York. */
object SampleUsage {
    val zone: ZoneId = ZoneId.of("America/New_York")
    val now: Long = Instant.parse("2026-12-08T19:25:00Z").toEpochMilli()

    val models = listOf(
        UsageModel("openai", "gpt-5.2"),
        UsageModel("anthropic", "claude-fable-5"),
        UsageModel("openai", "gpt-5.2-mini"),
        UsageModel("google", "gemini-3-pro"),
        UsageModel("openai", "o5"),
        UsageModel("azure", "gpt-5.2"),
        UsageModel("mistral", "mistral-large-3-with-a-very-long-identifier-2026-11"),
    )
    val roles = listOf(
        "coder", "designer", "researcher", "reviewer", "fleet-full-stack-developer", "triage",
        "planner", "writer", "translator", "release-manager", "support", "analyst",
    )

    /** Deterministic numbers, as Fleet Web's screenshot tool makes them. */
    private class Numbers(seed: Long) {
        private var state = seed
        fun next(): Double {
            state = (state * 1664525 + 1013904223) % 4294967296
            return state / 4294967296.0
        }
    }

    /**
     * A period of usage by [modelCount] models (one of them unknown when
     * [unknown]) and [roleCount] roles, busy in the day and quiet at night.
     */
    fun data(
        period: Period,
        modelCount: Int = 4,
        roleCount: Int = 3,
        unknown: Boolean = false,
        empty: Boolean = false,
        cache: Double = 0.7,
    ): UsageData {
        val buckets = periodBuckets(period, now, zone)
        if (empty) return UsageData(period, zone, buckets, emptyList())
        val numbers = Numbers(7)
        val rows = ArrayList<UsageRow>()
        buckets.forEachIndexed { index, bucket ->
            val hour = Instant.ofEpochMilli(bucket.start).atZone(zone).hour
            val busy = when (period) {
                Period.Day -> if (hour in 8..22) 1.0 else 0.08
                else -> 0.4 + 0.6 * numbers.next()
            }
            val scale = when (period) {
                Period.Day -> 1.0
                Period.Week, Period.Month -> 14.0
                Period.Year -> 300.0
            }
            for (m in 0 until modelCount) for (r in 0 until roleCount) {
                if (numbers.next() > busy * 0.8 / (1 + m * 0.5 + r * 0.3)) continue
                val input = ((20_000 + numbers.next() * 400_000) / (1 + m) * scale).toLong()
                val model = if (unknown && m == modelCount - 1) "" else modelKey(models[m])
                rows += UsageRow(index, model, roles[r], false, input, (input * 0.03 * numbers.next() + 50).toLong(), (input * cache * (0.7 + 0.3 * numbers.next())).toLong(), 1 + (numbers.next() * 6).toLong())
                if (numbers.next() < 0.03) rows += UsageRow(index, model, roles[r], true, 180_000, 2_500, 0, 1)
            }
        }
        return UsageData(period, zone, buckets, rows)
    }

    /** [data] as Usage shows it, after showing it without [filter] so that the chosen series has its color. */
    fun view(data: UsageData, by: Dimension = Dimension.Model, filter: UsageFilter? = null): UsageView {
        val memory = mapOf(Dimension.Model to HashMap<String, Int>(), Dimension.Role to HashMap())
        if (filter != null) presentUsage(data, filter.dimension, null, memory)
        return presentUsage(data, by, filter, memory)
    }

    fun state(view: UsageView?, period: Period = view?.period ?: Period.Week, failure: String? = null, slow: Boolean = false, exact: Boolean = false, showAll: Boolean = false, refreshing: Boolean = false) =
        UsageState(view, failure, slow, period, exact, showAll, refreshing)

    val actions = UsageActions({}, {}, {}, {}, {}, {}, {}, {})
}
