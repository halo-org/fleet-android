package org.halo.fleet.usage

import androidx.compose.runtime.Immutable

/** The series colors a chart has, besides Other's gray. */
const val PALETTE_SIZE = 6

/** The slot of Other and of series folded into it, drawn in gray. */
const val OTHER_SLOT = -1

/** Usage narrowed to one model or role. */
@Immutable
data class UsageFilter(val dimension: Dimension, val key: String)

/**
 * A model or role with its [tokens] and palette [slot], or Other, which
 * holds the series a chart folds.
 */
@Immutable
data class Series(val key: String, val tokens: Long, val name: SeriesName, val slot: Int, val other: Boolean = false)

/**
 * What Usage shows of [data]: the period's [sum], or null without usage,
 * every series by tokens as [series], the chart's [stacked] series with
 * Other last, its [bars] and the top of its [scale]. Series are [by] one
 * dimension, and narrowed to [chosen] when [filter] is set.
 */
@Immutable
class UsageView(
    val data: UsageData,
    val by: Dimension,
    val filter: UsageFilter?,
    val chosen: Series?,
    val sum: UsageSum?,
    val series: List<Series>,
    val stacked: List<Series>,
    val bars: List<Bar>,
    val scale: Long,
) {
    val period: Period get() = data.period
    val buckets: List<Bucket> get() = data.buckets
    val recorded: Boolean get() = data.rows != null
}

/**
 * Presents [data] by [shownBy], or narrowed to [filter] and by the other
 * dimension. [memory] holds each dimension's palette slots, which a model
 * or role keeps while the app is open.
 */
fun presentUsage(data: UsageData, shownBy: Dimension, filter: UsageFilter?, memory: Map<Dimension, MutableMap<String, Int>>): UsageView {
    val all = data.rows.orEmpty()
    val models = modelNames(all)
    val name = { dimension: Dimension, key: String ->
        when (dimension) {
            Dimension.Model -> models[key] ?: modelName(key)
            Dimension.Role -> SeriesName(key.ifEmpty { null })
        }
    }
    val chosen = filter?.let {
        Series(it.key, 0, name(it.dimension, it.key), memory.getValue(it.dimension)[it.key] ?: OTHER_SLOT)
    }
    val rows = if (filter == null) all else all.filter { filter.dimension.key(it) == filter.key }
    val by = filter?.dimension?.other ?: shownBy
    if (rows.isEmpty()) {
        val bars = List(data.buckets.size) { Bar(emptyList(), UsageSum()) }
        return UsageView(data, by, filter, chosen, null, emptyList(), emptyList(), bars, 0)
    }
    val ranked = rankSeries(rows, by)
    val slots = assignSlots(ranked.ranked.take(ranked.shown).map { it.key }, memory.getValue(by), PALETTE_SIZE)
    val series = ranked.ranked.mapIndexed { index, (key, tokens) ->
        Series(key, tokens, name(by, key), slots.getOrElse(index) { OTHER_SLOT })
    }
    val stacked = series.take(ranked.shown) +
        if (ranked.folds) listOf(Series(OTHER_KEY, series.drop(ranked.shown).sumOf { it.tokens }, SeriesName(null), OTHER_SLOT, other = true)) else emptyList()
    val bars = stackBuckets(rows, data.buckets.size, by, ranked)
    return UsageView(data, by, filter, chosen, sumRows(rows), series, stacked, bars, scaleMax(bars.maxOf { it.tokens }))
}

private const val OTHER_KEY = "\u0000other"
