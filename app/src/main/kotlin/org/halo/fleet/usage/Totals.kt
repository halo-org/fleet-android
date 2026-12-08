package org.halo.fleet.usage

import androidx.compose.runtime.Immutable
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.Json

/** A model as Fleet names it in usage. */
@Serializable
data class UsageModel(@SerialName("provider_id") val provider: String, @SerialName("model_id") val id: String)

/** One of Fleet's usage totals. `input` includes cache reads and writes. */
@Serializable
data class UsageTotal(
    val start: Long? = null,
    val model: UsageModel? = null,
    val role: String? = null,
    val kind: String? = null,
    val input: Long = 0,
    val output: Long = 0,
    @SerialName("cache_read") val cacheRead: Long = 0,
    @SerialName("cache_write") val cacheWrite: Long = 0,
    val requests: Long = 0,
)

/**
 * A total in bar [bucket]. [model] is a key that is empty for an unknown
 * model, and [role] is empty for an unknown role. Tokens are input and
 * output together.
 */
@Immutable
data class UsageRow(
    val bucket: Int,
    val model: String,
    val role: String,
    val compaction: Boolean,
    val input: Long,
    val output: Long,
    val cacheRead: Long,
    val calls: Long,
) {
    val tokens: Long get() = input + output
}

/** What a chart's series are: models or roles. */
enum class Dimension {
    Model,
    Role;

    fun key(row: UsageRow): String = if (this == Model) row.model else row.role

    val other: Dimension get() = if (this == Model) Role else Model
}

/**
 * Fleet's totals as rows in the bar that holds their start. A day of 25
 * hours comes back as a day and an hour, which both fall in it. Where local
 * midnight is skipped, a day starts after its midnight at the new offset,
 * so a total that starts before [from], the start of its query, belongs to
 * the bar at [from].
 */
fun placeTotals(buckets: List<Bucket>, totals: List<UsageTotal>, from: Long = Long.MIN_VALUE): List<UsageRow> =
    totals.mapNotNull { total ->
        val bucket = bucketIndex(buckets, maxOf(total.start ?: from, from))
        if (bucket < 0) return@mapNotNull null
        UsageRow(
            bucket = bucket,
            model = modelKey(total.model),
            role = total.role.orEmpty(),
            compaction = total.kind == "compaction",
            input = total.input,
            output = total.output,
            cacheRead = total.cacheRead,
            calls = total.requests,
        )
    }

/** A key for [model] that sorts as Fleet Web's does, and is empty for an unknown model. */
fun modelKey(model: UsageModel?): String =
    if (model == null) "" else JsonArray(listOf(JsonPrimitive(model.provider), JsonPrimitive(model.id))).toString()

/** A series' name: null for an unknown model or role, with a provider as [detail] where it tells models apart. */
@Immutable
data class SeriesName(val name: String?, val detail: String? = null)

/**
 * Each model's name: its ID, and its provider as `detail` when another
 * provider has a model of the same ID.
 */
fun modelNames(rows: List<UsageRow>): Map<String, SeriesName> {
    val keys = rows.mapTo(LinkedHashSet()) { it.model }
    val models = keys.filter { it.isNotEmpty() }.associateWith(::parseModelKey)
    val providers = models.values.groupingBy { it.second }.eachCount()
    return keys.associateWith { key ->
        val (provider, id) = models[key] ?: return@associateWith SeriesName(null)
        SeriesName(id, provider.takeIf { providers.getValue(id) > 1 })
    }
}

/** A model named by its ID alone, as when no other provider has a model of that ID. */
fun modelName(key: String): SeriesName = if (key.isEmpty()) SeriesName(null) else SeriesName(parseModelKey(key).second)

private fun parseModelKey(key: String): Pair<String, String> {
    val parts = Json.parseToJsonElement(key).jsonArray
    return parts[0].jsonPrimitive.content to parts[1].jsonPrimitive.content
}

/** Figures added up. Compaction counts within the totals as well. */
@Immutable
data class UsageSum(
    val tokens: Long = 0,
    val input: Long = 0,
    val output: Long = 0,
    val cacheRead: Long = 0,
    val calls: Long = 0,
    val compaction: Long = 0,
    val compactions: Long = 0,
) {
    /** The share of input read from cache, or null without input. */
    val cacheShare: Double? get() = if (input > 0) cacheRead.toDouble() / input else null

    /** The share of tokens spent on compaction, or null without tokens. */
    val compactionShare: Double? get() = if (tokens > 0) compaction.toDouble() / tokens else null
}

fun sumRows(rows: Iterable<UsageRow>): UsageSum {
    var tokens = 0L
    var input = 0L
    var output = 0L
    var cacheRead = 0L
    var calls = 0L
    var compaction = 0L
    var compactions = 0L
    for (row in rows) {
        tokens += row.tokens
        input += row.input
        output += row.output
        cacheRead += row.cacheRead
        calls += row.calls
        if (!row.compaction) continue
        compaction += row.tokens
        compactions += row.calls
    }
    return UsageSum(tokens, input, output, cacheRead, calls, compaction, compactions)
}

/** A model's or role's tokens. */
@Immutable
data class SeriesTotal(val key: String, val tokens: Long)

/** Series by tokens, the largest first, and how many of them a chart shows on their own. */
@Immutable
data class Ranked(val ranked: List<SeriesTotal>, val shown: Int) {
    /** Whether the series after the shown ones are folded into Other. */
    val folds: Boolean get() = ranked.size > shown
}

/**
 * The models or roles in [rows] by their tokens, the largest first, ties
 * by key. The rest are folded into one more series, Other, unless only one
 * would be folded, which is then shown instead.
 */
fun rankSeries(rows: List<UsageRow>, dimension: Dimension, limit: Int = 5): Ranked {
    val tokens = LinkedHashMap<String, Long>()
    for (row in rows) tokens.merge(dimension.key(row), row.tokens, Long::plus)
    val ranked = tokens.map { (key, value) -> SeriesTotal(key, value) }
        .sortedWith(compareByDescending<SeriesTotal> { it.tokens }.thenBy { it.key })
    return Ranked(ranked, if (ranked.size > limit + 1) limit else ranked.size)
}

/** A bar's tokens by series, in rank order with Other last, and its figures. */
@Immutable
data class Bar(val values: List<Long>, val sum: UsageSum) {
    val tokens: Long get() = sum.tokens
    val used: Boolean get() = sum.calls > 0 || sum.tokens > 0
}

/**
 * Each bar's tokens by series. Bars without usage are kept, with no tokens
 * and no calls, so they show as gaps.
 */
fun stackBuckets(rows: List<UsageRow>, count: Int, dimension: Dimension, ranked: Ranked): List<Bar> {
    val slot = HashMap<String, Int>()
    ranked.ranked.forEachIndexed { index, series -> slot[series.key] = minOf(index, ranked.shown) }
    val size = ranked.shown + if (ranked.folds) 1 else 0
    val values = List(count) { LongArray(size) }
    val grouped = List(count) { ArrayList<UsageRow>() }
    for (row in rows) {
        values[row.bucket][slot.getValue(dimension.key(row))] += row.tokens
        grouped[row.bucket] += row
    }
    return List(count) { Bar(values[it].toList(), sumRows(grouped[it])) }
}

/**
 * Palette slots for the series a chart shows, given in rank order.
 * [memory] holds the slot each key had before, so a model or role keeps
 * its color while the app is open. A key ranked above another takes their
 * shared slot. New keys take free slots that no key has had, if any are
 * left.
 */
fun assignSlots(keys: List<String>, memory: MutableMap<String, Int>, size: Int): List<Int> {
    val slots = arrayOfNulls<Int>(keys.size)
    val taken = HashSet<Int>()
    keys.forEachIndexed { index, key ->
        val slot = memory[key]
        if (slot != null && slot !in taken) {
            slots[index] = slot
            taken += slot
        }
    }
    val used = memory.values.toHashSet()
    keys.forEachIndexed { index, key ->
        if (slots[index] != null) return@forEachIndexed
        val free = (0 until size).filter { it !in taken }
        val slot = free.firstOrNull { it !in used } ?: free.first()
        slots[index] = slot
        taken += slot
        used += slot
        memory[key] = slot
    }
    return slots.map { it!! }
}

private val steps = longArrayOf(10, 15, 20, 25, 30, 40, 50, 60, 80, 100)

/**
 * The top of a chart's scale: the next round number of tokens at or above
 * [value], which halves cleanly.
 */
fun scaleMax(value: Long): Long {
    if (value <= 0) return 0
    var power = 1L
    while (power <= value / 10) power *= 10
    // Steps are tenths of the power. A power of 1 has no half steps, and the largest powers would overflow beyond 10.
    for (step in steps) {
        val top = when {
            power == 1L -> (step + 9) / 10
            power / 10 > Long.MAX_VALUE / step -> break
            else -> power / 10 * step
        }
        if (top >= value) return top
    }
    return Long.MAX_VALUE
}
