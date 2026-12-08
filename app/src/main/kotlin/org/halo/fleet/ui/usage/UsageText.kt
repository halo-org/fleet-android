package org.halo.fleet.ui.usage

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalResources
import org.halo.fleet.R
import org.halo.fleet.usage.Dimension
import org.halo.fleet.usage.Period
import org.halo.fleet.usage.Series
import org.halo.fleet.usage.SeriesName
import org.halo.fleet.usage.UsageView

/** Usage's wording in [resources], with figures written by [format]. */
@Immutable
class UsageText(private val resources: Resources, val format: UsageFormat) {

    fun tokens(count: Long, written: String): String = resources.getQuantityString(R.plurals.usage_tokens, count.quantity, written)

    fun tokenUnit(count: Long): String = resources.getQuantityString(R.plurals.usage_token_unit, count.quantity)

    fun calls(count: Long, exact: Boolean = false): String =
        resources.getQuantityString(R.plurals.usage_calls, count.quantity, format.count(count, exact))

    fun compactions(count: Long, exact: Boolean): String =
        resources.getQuantityString(R.plurals.usage_compactions, count.quantity, format.count(count, exact))

    fun periodTitle(period: Period): String = resources.getString(
        when (period) {
            Period.Day -> R.string.usage_day_title
            Period.Week -> R.string.usage_week_title
            Period.Month -> R.string.usage_month_title
            Period.Year -> R.string.usage_year_title
        },
    )

    /** A model's or role's name alone, or what stands for one that is unknown. */
    fun name(dimension: Dimension, name: SeriesName): String = name.name ?: resources.getString(
        if (dimension == Dimension.Model) R.string.usage_unknown_model else R.string.usage_unknown_role,
    )

    /** A series' name with the provider that tells it apart, or Other. */
    fun label(dimension: Dimension, series: Series): String = when {
        series.other -> resources.getString(R.string.usage_other)
        series.name.detail != null -> resources.getString(R.string.usage_named_detail, name(dimension, series.name), series.name.detail)
        else -> name(dimension, series.name)
    }

    /** When bar [index] of [view] was, marked as so far for the bar in progress. */
    fun barTime(view: UsageView, index: Int): String {
        val time = format.bucketTime(view.period, view.buckets[index], view.data.zone)
        return if (index == view.buckets.lastIndex) resources.getString(R.string.usage_so_far, time) else time
    }

    /** Tokens to read aloud: in words, such as 1.2 million, or [exact]. */
    fun spoken(value: Long, exact: Boolean): String = if (exact) format.exact(value) else format.spoken(value)

    /**
     * Bar [index] read aloud: its time, tokens and calls, each series'
     * tokens and the share read from cache, with [exact] figures when they
     * show.
     */
    fun barLabel(view: UsageView, index: Int, exact: Boolean = false): String {
        val time = barTime(view, index)
        val bar = view.bars[index]
        if (!bar.used) return resources.getString(R.string.usage_bar_none, time)
        val parts = buildList {
            add(time)
            add(tokens(bar.tokens, spoken(bar.tokens, exact)))
            add(calls(bar.sum.calls, exact))
            bar.values.forEachIndexed { slot, value ->
                if (value > 0) add(resources.getString(R.string.usage_series_value, label(view.by, view.stacked[slot]), spoken(value, exact)))
            }
            bar.sum.cacheShare?.let { add(resources.getString(R.string.usage_input_from_cache, format.share(it))) }
        }
        return parts.joinToString(", ")
    }

    /** What the chart shows, such as “Tokens by day”. */
    fun chartTitle(period: Period): String = resources.getString(
        when (period) {
            Period.Day -> R.string.usage_tokens_by_hour
            Period.Week, Period.Month -> R.string.usage_tokens_by_day
            Period.Year -> R.string.usage_tokens_by_month
        },
    )

    /** How many bars had usage, and which had the most. */
    fun chartSummary(view: UsageView): String {
        val used = view.bars.count { it.used }
        val count = view.bars.size
        val had = resources.getQuantityString(
            when (view.period) {
                Period.Day -> R.plurals.usage_hours_used
                Period.Week, Period.Month -> R.plurals.usage_days_used
                Period.Year -> R.plurals.usage_months_used
            },
            count,
            used,
            count,
        )
        val top = view.bars.indices.maxByOrNull { view.bars[it].tokens } ?: return had
        val most = view.bars[top].tokens
        if (most == 0L) return had
        val time = format.bucketTime(view.period, view.buckets[top], view.data.zone)
        return had + " " + resources.getString(R.string.usage_most, time, tokens(most, format.spoken(most)))
    }

    /** The cache trend read aloud: the lowest and highest share and when. */
    fun trendLabel(view: UsageView): String {
        val title = resources.getString(
            when (view.period) {
                Period.Day -> R.string.usage_cache_by_hour
                Period.Week, Period.Month -> R.string.usage_cache_by_day
                Period.Year -> R.string.usage_cache_by_month
            },
        )
        val known = view.bars.mapIndexedNotNull { index, bar -> bar.sum.cacheShare?.let { index to it } }
        if (known.size < 2) return title
        val low = known.minBy { it.second }
        val high = known.maxBy { it.second }
        fun at(point: Pair<Int, Double>) = resources.getString(
            R.string.usage_cache_at,
            format.share(point.second),
            format.bucketTime(view.period, view.buckets[point.first], view.data.zone),
        )
        return resources.getString(R.string.usage_cache_range, title, at(low), at(high))
    }

    fun string(id: Int, vararg args: Any): String = resources.getString(id, *args)
}

/** [UsageText] for this composition's resources. */
@Composable
fun rememberUsageText(format: UsageFormat): UsageText {
    val resources = LocalResources.current
    return remember(resources, format) { UsageText(resources, format) }
}

private val Long.quantity: Int get() = coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
