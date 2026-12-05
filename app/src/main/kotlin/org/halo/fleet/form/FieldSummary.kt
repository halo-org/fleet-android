package org.halo.fleet.form

import androidx.compose.ui.focus.FocusRequester
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The field's value in a line, as a settings row shows it: what was given,
 * else the default it stands for (“Default: High”), else “Required” or
 * “Not set”.
 */
val Field.summary: String
    get() = given ?: when {
        missing || wanting -> "Required"
        else -> unset
    }

/**
 * Whether something the field needs is blank, such as the required name of
 * a group that is given, even where it was saved that way.
 */
private val Field.wanting: Boolean
    get() = when (val control = control) {
        is GroupControl -> (changed || required) && control.fields.any { it.wanting }
        is ToggleControl -> false
        else -> required && control.blank
    }

/** The field's value in a line, or null when it holds none. Left as it was, a field shows its default, which is not given. */
private val Field.given: String?
    get() = if (!changed && control !is GroupControl) null else when (val control = control) {
        is ChoiceControl -> control.labels.getOrNull(control.selected)
        is ToggleControl -> if (changed) onOff(control.checked) else null
        is OptionsControl -> if (!changed) null else control.labels.filterIndexed { index, _ -> control.isChecked(index) }
            .ifEmpty { listOf("None") }.joinToString(", ")
        is TextControl -> if (control.blank) null else control.brief
        is GroupControl -> control.fields.mapNotNull { it.part }.ifEmpty { null }?.joinToString(" · ")
        is EntriesControl -> when {
            control.entries.isEmpty() -> if (changed) "None" else null
            control.named -> control.entries.joinToString(", ") { it.name.ifBlank { "…" } }
            else -> control.entries.mapIndexed { index, entry -> entry.parts.firstOrNull() ?: control.label(index) }
                .joinToString(", ")
        }
    }

/** What a field inside a group adds to the group's line: its value, or its title for a switch that is on. */
private val Field.part: String?
    get() = when (val control = control) {
        is ToggleControl -> title.takeIf { control.checked }
        else -> given
    }

/** What an unset field stands for. */
private val Field.unset: String
    get() {
        val control = control
        val default = definition.default
        return when {
            control is ChoiceControl -> control.defaultLabel
            control is ToggleControl -> onOff(control.checked).let { if ("default" in definition.schema || default != null) "Default: $it" else it }
            default != null && !changed -> "Default: ${brief(default)}"
            control is TextControl && changed -> if (control.input == TextInput.Lines) "Empty list" else "Empty"
            control is TextControl && control.input != TextInput.Json && control.placeholder.isNotEmpty() &&
                control.placeholder != NOT_SET && control.input != TextInput.Lines -> "Default: ${control.placeholder}"
            else -> NOT_SET
        }
    }

/** What one object of a list or map holds: its fields' values, each in a line. */
val Entry.parts: List<String>
    get() = fields.mapNotNull { it.part }

/** The problem the field or any field inside it shows, for its row to say. */
val Field.problemInside: String?
    get() = problem ?: when (val control = control) {
        is GroupControl -> control.fields.firstNotNullOfOrNull { it.problemInside }
        is EntriesControl -> control.entries.firstNotNullOfOrNull { it.problemInside }
        else -> null
    }

val Entry.problemInside: String?
    get() = nameProblem ?: fields.firstNotNullOfOrNull { it.problemInside }

/** Whether [target] focuses this field or something inside it. */
fun Field.owns(target: FocusRequester): Boolean = focus == target || when (val control = control) {
    is GroupControl -> control.fields.any { it.owns(target) }
    is EntriesControl -> control.entries.any { it.owns(target) }
    else -> false
}

fun Entry.owns(target: FocusRequester): Boolean =
    nameFocus == target || removeFocus == target || fields.any { it.owns(target) }

/** The start of long text, such as a prompt, for a preview of a few lines: its lines that are not blank. */
fun preview(text: String): String =
    text.take(PREVIEW_LENGTH).lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")

private const val PREVIEW_LENGTH = 1000

private val TextControl.brief: String
    get() = when (input) {
        TextInput.Password -> "••••••••"
        TextInput.Lines -> text.lineSequence().map { it.jsTrim() }.filter { it.isNotEmpty() }.joinToString(", ")
        TextInput.Json -> runCatching { brief(Json.parseToJsonElement(text)) }.getOrElse { firstLine(text) }
        else -> firstLine(text)
    }

/** A JSON value in a line: an object's entries as `key: value`, a list's items, or the value itself. */
fun brief(value: JsonElement): String = when (value) {
    is JsonObject -> if (value.isEmpty()) "Empty" else value.entries.joinToString(", ") { (key, item) -> "$key: ${part(item)}" }
    is JsonArray -> if (value.isEmpty()) "Empty list" else value.joinToString(", ", transform = ::part)
    JsonNull -> "null"
    is JsonPrimitive -> value.display()
}

private fun part(value: JsonElement): String = when (value) {
    is JsonObject -> if (value.isEmpty()) "{}" else "{…}"
    is JsonArray -> if (value.isEmpty()) "[]" else "[…]"
    else -> value.display()
}

private fun firstLine(text: String) = text.lineSequence().map { it.jsTrim() }.first { it.isNotEmpty() }

private fun onOff(on: Boolean) = if (on) "On" else "Off"

private const val NOT_SET = "Not set"
