package org.halo.fleet.ui.trace

import androidx.compose.runtime.Immutable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * A JSON value as it reads, as Fleet Web's value-view.js lays it out: text
 * as text, lists as lists and objects as named rows. Strings are plain and
 * other scalars are literals in the code face, so `5` and `"5"` stay apart.
 */
@Immutable
sealed interface ValueNode {
    /** Text that needs lines of its own. */
    data class Block(val text: String) : ValueNode

    /** A value too deep or large to lay out, as JSON. */
    data class Json(val text: String) : ValueNode

    data class Plain(val text: String) : ValueNode

    data class Literal(val text: String) : ValueNode

    data class Empty(val list: Boolean) : ValueNode

    /** A few short scalars, set apart so the list is not taken for one piece of text. */
    data class Items(val values: List<ValueNode>) : ValueNode

    /**
     * The rows of a list or a record shown so far. [left] more wait behind
     * “Show more”, which reveals another batch at [path].
     */
    data class Rows(val path: String, val record: Boolean, val rows: List<ValueRow>, val left: Int) : ValueNode
}

/** A list item, or a record's entry with its [name]. A [block] value goes below its name. */
@Immutable
data class ValueRow(val name: String?, val block: Boolean, val value: ValueNode)

/**
 * Lays out [value], showing the first rows of each list and record, and
 * another batch for each time “Show more” was used at a path in [reveals].
 * Layout stops after a budget of rows or below a depth, and the rest shows
 * as JSON.
 */
fun layoutValue(value: JsonElement, reveals: Map<String, Int> = emptyMap()): ValueNode =
    ValueLayout(reveals).render(value, depth = 0, Budget(ROW_BUDGET), path = "")

private class Budget(var left: Int)

private class ValueLayout(private val reveals: Map<String, Int>) {

    fun render(value: JsonElement, depth: Int, budget: Budget, path: String): ValueNode {
        if (value is JsonPrimitive) return if (value.isBlock()) ValueNode.Block(value.content) else scalar(value)
        val empty = if (value is JsonArray) value.isEmpty() else (value as JsonObject).isEmpty()
        if (empty) return ValueNode.Empty(list = value is JsonArray)
        if (depth > DEPTH_LIMIT || budget.left <= 0) return ValueNode.Json(PrettyJson.encodeToString(JsonElement.serializer(), value))
        return when (value) {
            is JsonObject -> {
                // Short values lead, so the names can be read down before the longer ones.
                val entries = value.entries.map { (key, entry) -> Triple(key, entry, entry.isBlock()) }
                val ordered = entries.filter { !it.third } + entries.filter { it.third }
                rows(path, record = true, ordered, budget) { (key, entry, block), index, spend ->
                    ValueRow(key, block, render(entry, depth + 1, spend, "$path/$index"))
                }
            }
            is JsonArray ->
                if (value.isBlock()) {
                    rows(path, record = false, value, budget) { entry, index, spend ->
                        ValueRow(null, block = true, render(entry, depth + 1, spend, "$path/$index"))
                    }
                } else {
                    ValueNode.Items(value.map { scalar(it as JsonPrimitive) })
                }
            else -> error("Scalars are handled above")
        }
    }

    /** The first batch from the shared budget, then a batch with a budget of its own for each reveal. */
    private fun <T> rows(path: String, record: Boolean, entries: List<T>, budget: Budget, row: (T, Int, Budget) -> ValueRow): ValueNode {
        val shown = ArrayList<ValueRow>()
        fun reveal(limit: Int, spend: Budget) {
            val until = minOf(entries.size, shown.size + maxOf(1, minOf(limit, spend.left)))
            while (shown.size < until) {
                spend.left--
                val index = shown.size
                shown += row(entries[index], index, spend)
            }
        }
        reveal(FIRST_ROWS, budget)
        repeat(reveals[path] ?: 0) { if (shown.size < entries.size) reveal(MORE_ROWS, Budget(ROW_BUDGET)) }
        return ValueNode.Rows(path, record, shown, entries.size - shown.size)
    }

    private fun scalar(value: JsonPrimitive): ValueNode {
        // Text that is empty or edged with spaces is quoted, so it can be told from nothing.
        if (value.isString && value.content.isNotEmpty() && value.content == value.content.trim()) return ValueNode.Plain(value.content)
        return ValueNode.Literal(value.toString())
    }
}

const val EXCERPT_LENGTH = 12_000
private const val FIRST_ROWS = 50
private const val MORE_ROWS = 500
private const val DEPTH_LIMIT = 4
private const val ROW_BUDGET = 1000
