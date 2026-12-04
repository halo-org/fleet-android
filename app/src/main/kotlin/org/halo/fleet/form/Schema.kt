package org.halo.fleet.form

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/**
 * The one type a schema allows besides null. Optional values are often
 * declared as `["integer", "null"]`, and get the control of their type rather
 * than a JSON field.
 */
data class ValueType(val type: String?, val nullable: Boolean)

fun valueType(schema: JsonObject): ValueType {
    val types = when (val type = schema["type"]) {
        null -> emptyList()
        is JsonArray -> type
        else -> listOf(type)
    }
    val present = types.filterNot { it.isText("null") }
    return ValueType(present.singleOrNull()?.text, types.any { it.isText("null") })
}

/** A value a schema limits its value to, with its title. */
data class Choice(val value: JsonElement, val title: String)

/** The values a schema limits its value to, or null when it lists none. */
fun choices(schema: JsonObject): List<Choice>? {
    (schema["enum"] as? JsonArray)?.let { values -> return values.map { Choice(it, it.display()) } }
    val options = schema["oneOf"] as? JsonArray
    if (options.isNullOrEmpty()) return null
    if (!options.all { it is JsonObject && "const" in it }) return null
    return options.map { option ->
        option as JsonObject
        val value = option.getValue("const")
        Choice(value, option["title"]?.takeIf { it.truthy }?.display() ?: value.display())
    }
}

/** The control a schema's value is edited with. */
enum class FieldKind {
    /** Picks one listed value. */
    Choice,

    /** Picks any of the listed values. */
    Options,

    /** A switch. */
    Toggle,

    /** A single field for text or a number. */
    Text,

    /** A list with an item to a line. */
    Lines,

    /** An object's named fields. */
    Group,

    /** A list of objects, each with its fields. */
    Entries,

    /** Objects by name, each with its fields. */
    Map,

    /** JSON text, for everything else. */
    Json,
}

private val lineTypes = setOf("string", "integer", "number")

/**
 * Fields can stand for an object only when every value it may hold has one:
 * it names at least one property and takes no others.
 */
private fun isRecord(schema: JsonElement?): Boolean =
    schema is JsonObject &&
        (schema["properties"] as? JsonObject)?.isNotEmpty() == true &&
        schema["additionalProperties"] == JsonPrimitive(false)

/** Text that reads back unchanged from a single-line field, or from one line of several. */
internal fun fitsLine(text: String): Boolean =
    text.isNotEmpty() && text == text.jsTrim() && '\n' !in text && '\r' !in text

/** Whether a list can be written one item to a line and read back as the same list. */
private fun fitsLines(values: List<JsonElement>, type: String): Boolean = values.all { value ->
    if (type == "string") value.isString && fitsLine((value as JsonPrimitive).content)
    else value.isNumber && (type == "number" || value.jsonNumber!!.let { it == Math.floor(it) && it.isFinite() })
}

/** Whether checking boxes in the order the choices are listed gives back the same list. */
private fun fitsOptions(values: List<JsonElement>, items: JsonObject): Boolean {
    val order = choices(items)!!.map { it.value }
    var previous = -1
    for (value in values) {
        val place = order.indexOf(value)
        if (place <= previous) return false
        previous = place
    }
    return true
}

/**
 * The control a schema's value is edited with. [value] is the saved value, if
 * any: one the control could not show faithfully gets the JSON field instead.
 */
fun fieldKind(schema: JsonObject, value: JsonElement? = null): FieldKind {
    if (choices(schema) != null) return FieldKind.Choice
    val type = valueType(schema).type
    if (type == "boolean") return FieldKind.Toggle
    if (type in lineTypes) return FieldKind.Text
    val saved = value.takeUnless { it is JsonNull }
    if (type == "array") {
        val items = schema["items"] as? JsonObject ?: JsonObject(emptyMap())
        if (saved != null && saved !is JsonArray) return FieldKind.Json
        val list = (saved as JsonArray?).orEmpty()
        if (schema["uniqueItems"].truthy && choices(items) != null) {
            return if (fitsOptions(list, items)) FieldKind.Options else FieldKind.Json
        }
        val item = valueType(items)
        if (item.type in lineTypes && !item.nullable && choices(items) == null) {
            return if (fitsLines(list, item.type!!)) FieldKind.Lines else FieldKind.Json
        }
        return if (isRecord(items) && list.all { it is JsonObject }) FieldKind.Entries else FieldKind.Json
    }
    if (type != "object" || (saved != null && saved !is JsonObject)) return FieldKind.Json
    if (isRecord(schema)) return FieldKind.Group
    val named = (saved as JsonObject?).orEmpty()
    return if (
        schema["properties"] !is JsonObject &&
        isRecord(schema["additionalProperties"]) &&
        named.all { (key, entry) -> fitsLine(key) && entry is JsonObject }
    ) {
        FieldKind.Map
    } else {
        FieldKind.Json
    }
}

/**
 * A value a field cannot read, with the message that says why. [reported]
 * once the field at fault shows it, and [placed] once the message says which
 * entry it is in.
 */
class FieldProblem(
    override val message: String,
    internal val reported: Boolean = false,
    internal val placed: Boolean = false,
) : Exception(message)

/** The items written in a `lines` field. Blank lines are skipped. */
fun parseLines(text: String, type: String?): List<JsonPrimitive> {
    val lines = text.split('\n').mapIndexedNotNull { index, line ->
        line.jsTrim().takeIf(String::isNotEmpty)?.let { it to index + 1 }
    }
    if (type == "string") return lines.map { (line) -> JsonPrimitive(line) }
    return lines.map { (line, number) ->
        val parsed = parseJsNumber(line)
        if (parsed == null || !parsed.isFinite() || (type == "integer" && parsed != Math.floor(parsed))) {
            throw FieldProblem("Line $number is not a ${if (type == "integer") "whole number" else "number"}.")
        }
        jsonNumber(parsed)
    }
}

private val naming = listOf("type", "title", "description", "default")

// The keywords each kind of value can be described with. Any other keyword has no words here.
private val keywords = mapOf(
    "choice" to listOf("enum", "oneOf"),
    "boolean" to emptyList(),
    "string" to listOf("minLength", "maxLength", "format", "contentMediaType", "writeOnly"),
    "integer" to listOf("minimum", "maximum"),
    "number" to listOf("minimum", "maximum"),
    "array" to listOf("items", "uniqueItems"),
    "object" to listOf("additionalProperties"),
    "any" to emptyList(),
)
private val formats = mapOf("email" to "Email address", "uri" to "Web address", "date" to "Date", "time" to "Time")

private fun range(low: JsonElement?, high: JsonElement?, unit: String = ""): String = when {
    low != null && high != null -> ", ${low.display()} to ${high.display()}$unit"
    low != null -> ", ${low.display()}$unit or more"
    high != null -> ", up to ${high.display()}$unit"
    else -> ""
}

/** The kind of value a schema describes, when the summary has words for all of its keywords. */
private fun kindOf(schema: JsonElement?): String? {
    if (schema !is JsonObject) return null
    val types = when (val type = schema["type"]) {
        null -> emptyList()
        is JsonArray -> type
        else -> listOf(type)
    }.filterNot { it.isText("null") }
    val listed = "enum" in schema || "oneOf" in schema
    if (types.size > 1 || (listed && choices(schema) == null)) return null
    val kind = if (listed) "choice" else if (types.isEmpty()) "any" else types[0].text ?: return null
    val known = keywords[kind] ?: return null
    return kind.takeIf { schema.keys.all { it in naming || it in known } }
}

private fun accepted(schema: JsonObject, kind: String): String? = when (kind) {
    "choice" -> "One of ${choices(schema)!!.joinToString(", ") { it.title }}"
    "boolean" -> "On or off"
    "string" -> {
        val format = schema["format"]?.text?.let(formats::get)
        val media = schema["contentMediaType"]
        val writeOnly = schema["writeOnly"]
        when {
            "format" in schema && format == null -> null
            media != null && !media.display().startsWith("text/") -> null
            writeOnly != null && writeOnly.isBoolean.not() -> null
            else -> (format ?: if (writeOnly.truthy) "Secret text" else "Text") +
                range(schema["minLength"], schema["maxLength"], " characters")
        }
    }
    "integer", "number" ->
        (if (kind == "integer") "Whole number" else "Number") + range(schema["minimum"], schema["maximum"])
    "object" -> "JSON object".takeIf {
        schema["additionalProperties"].let { it == null || it == JsonPrimitive(true) }
    }
    "array" -> acceptedList(schema)
    else -> "Any value"
}

/** A list is described through its items, which must be plain: no default and never null. */
private fun acceptedList(schema: JsonObject): String? {
    val unique = schema["uniqueItems"]
    if (unique != null && !unique.isBoolean) return null
    val isUnique = unique.truthy
    val items = schema["items"] ?: return if (isUnique) null else "List"
    val kind = kindOf(items) ?: return null
    items as JsonObject
    if ("default" in items || valueType(items).nullable) return null
    val described = accepted(items, kind) ?: return null
    val lowered = described.replaceFirstChar(Char::lowercaseChar)
    // Choosing from a set says each is taken once. Other lists have no words for that rule.
    if (kind == "choice") return if (isUnique) described.replace("One of", "Any of") else "List, each $lowered"
    return if (isUnique) null else "List of $lowered"
}

/**
 * What a schema accepts, in a line. Null when the schema says anything this
 * cannot put in words, so the caller can show the whole schema rather than
 * part of it.
 */
fun schemaSummary(schema: JsonObject): String? {
    val kind = kindOf(schema) ?: return null
    val summary = accepted(schema, kind) ?: return null
    var preset = ""
    val default = schema["default"]
    if (default != null) {
        if (default !is JsonPrimitive || default is JsonNull) return null
        val chosen = choices(schema)?.find { it.value == default }
        preset = ". Default ${chosen?.title ?: if (default.isString && default.content.isEmpty()) "\"\"" else default.display()}"
    }
    return "$summary${if (valueType(schema).nullable) ", optional" else ""}$preset"
}

// JSON values read as JavaScript reads them.

internal fun JsonElement?.isText(text: String) = this is JsonPrimitive && isString && content == text

internal val JsonElement.text: String? get() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

internal val JsonElement?.isString: Boolean get() = this is JsonPrimitive && isString

internal val JsonElement?.isBoolean: Boolean
    get() = this is JsonPrimitive && !isString && booleanOrNull != null

internal val JsonElement?.isNumber: Boolean
    get() = this is JsonPrimitive && this !is JsonNull && !isString && booleanOrNull == null

/** A number's value, or null for anything else. */
internal val JsonElement?.jsonNumber: Double?
    get() = if (isNumber) (this as JsonPrimitive).doubleOrNull else null

/** Whether JavaScript would take the value as true. */
internal val JsonElement?.truthy: Boolean
    get() = when (this) {
        null, JsonNull -> false
        is JsonPrimitive -> when {
            isString -> content.isNotEmpty()
            isBoolean -> content == "true"
            else -> doubleOrNull.let { it != null && it != 0.0 && !it.isNaN() }
        }
        else -> true
    }

/** A value as text: strings as they are, numbers as JavaScript writes them, anything else as JSON. */
internal fun JsonElement.display(): String = when {
    this is JsonPrimitive && isString -> content
    isNumber -> jsonNumber?.let { jsonNumber(it).content } ?: toString()
    else -> toString()
}

/** A number as JSON, whole numbers without a fraction as JavaScript writes them. */
internal fun jsonNumber(value: Double): JsonPrimitive =
    if (value == Math.floor(value) && Math.abs(value) < 1e15) JsonPrimitive(value.toLong()) else JsonPrimitive(value)

private val decimalNumber = Regex("[+-]?(\\d+\\.?\\d*|\\.\\d+)([eE][+-]?\\d+)?")
private val radixNumber = Regex("0([xXoObB])([0-9a-fA-F]+)")

/** A number as JavaScript's `Number` reads trimmed text, or null where it gives NaN. */
internal fun parseJsNumber(text: String): Double? {
    when (text) {
        "Infinity", "+Infinity" -> return Double.POSITIVE_INFINITY
        "-Infinity" -> return Double.NEGATIVE_INFINITY
    }
    if (decimalNumber.matches(text)) return text.toDouble()
    val radix = radixNumber.matchEntire(text) ?: return null
    val base = when (radix.groupValues[1].lowercase()) {
        "x" -> 16
        "o" -> 8
        else -> 2
    }
    return radix.groupValues[2].toBigIntegerOrNull(base)?.toDouble()
}

/** Trims whitespace as JavaScript's `trim` does. */
internal fun String.jsTrim(): String = trim { it.isWhitespace() || it == '\uFEFF' }
