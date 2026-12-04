package org.halo.fleet.ui.trace

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/*
 * JSON values in a few words, as Fleet Web's values.js words them. The words
 * (“empty list”, “3 items”) are part of the summary format, as in Fleet Web.
 */

/** Text on one line, cut short with an ellipsis. */
fun compactText(text: String?, limit: Int = SUMMARY_LIMIT): String {
    val compact = text.orEmpty().replace(WHITESPACE, " ").trim()
    return if (compact.length > limit) compact.take(limit - 1) + "…" else compact
}

fun JsonElement.isScalar(): Boolean = this is JsonPrimitive

/**
 * Whether a value needs lines of its own rather than a place beside its name.
 * Short text and a few short items fit on the line.
 */
fun JsonElement.isBlock(): Boolean = when (this) {
    is JsonPrimitive -> isString && (content.length > LONG_TEXT || '\n' in content)
    is JsonObject -> isNotEmpty()
    is JsonArray -> size > FEW_ITEMS || !all { it.isScalar() } || any { it.isBlock() } ||
        joinToString(", ") { if (it is JsonNull) "" else (it as JsonPrimitive).content }.length > LONG_TEXT
}

/** A value in a few words, for a line with room for no more. */
fun briefValue(value: JsonElement): String = when (value) {
    is JsonPrimitive -> value.content
    is JsonArray -> when {
        value.isEmpty() -> "empty list"
        value.isBlock() -> count(value.size, "item")
        else -> value.joinToString(", ") { (it as JsonPrimitive).content }
    }
    is JsonObject -> if (value.isEmpty()) "empty" else count(value.size, "field")
}

/** An object as `name value` pairs on one line. Other values are described as they are. */
fun briefEntries(value: JsonElement): String {
    if (value !is JsonObject) return briefValue(value)
    // A line shows a handful of pairs at most, so the rest are not worth describing.
    return value.entries.take(FEW_ITEMS).joinToString(" · ") { (key, entry) -> "$key ${briefValue(entry)}" }
}

private fun count(number: Int, noun: String) = "$number $noun${if (number == 1) "" else "s"}"

/** Whitespace as JavaScript's `\s` matches it, Unicode spaces included. */
private val WHITESPACE = Regex("[\\s\\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000\\ufeff]+")

const val SUMMARY_LIMIT = 240
const val LONG_TEXT = 80
const val FEW_ITEMS = 12
