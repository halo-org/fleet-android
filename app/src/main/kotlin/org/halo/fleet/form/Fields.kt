package org.halo.fleet.form

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import java.math.BigDecimal
import java.net.URI
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeParseException

internal val EmptyObject = JsonObject(emptyMap())

/**
 * What a field edits, such as a role parameter, a provider setting or a
 * property of an object. [default] is the value the field stands for when it
 * is left out: Kotlin null when there is none, and [JsonNull] for null.
 */
@Immutable
class FieldDefinition(
    val name: String,
    val schema: JsonObject = EmptyObject,
    title: String? = null,
    description: String? = null,
    val default: JsonElement? = null,
    val required: Boolean = false,
) {
    val title: String = title?.ifEmpty { null } ?: schema["title"]?.takeIf { it.truthy }?.display() ?: name
    val description: String? = description?.ifEmpty { null } ?: schema["description"]?.takeIf { it.truthy }?.display()

    companion object {
        /**
         * A definition as Fleet lists one, an object with a `schema` and
         * optionally a `title`, `description`, `default` and `required`.
         */
        fun fromJson(name: String, definition: JsonElement): FieldDefinition {
            val fields = definition as? JsonObject ?: EmptyObject
            return FieldDefinition(
                name = name,
                schema = fields["schema"] as? JsonObject ?: EmptyObject,
                title = fields["title"]?.takeIf { it.truthy }?.display(),
                description = fields["description"]?.takeIf { it.truthy }?.display(),
                default = fields["default"],
                required = fields["required"].truthy,
            )
        }
    }
}

/** The outcome of reading a form. */
sealed interface FormRead {
    /** The values to send. Fields left as they were are not among them. */
    data class Values(val values: JsonObject) : FormRead

    /** The first field with a problem, which shows it and takes focus, said in a line. */
    data class Problem(val message: String) : FormRead
}

/** A request to move focus to [target]. Each request is new, even to the same target. */
class FocusRequest(val target: FocusRequester)

/**
 * Fields with the controls their schemas call for, starting from the
 * [saved] values. A field left as it was is not sent, so only values that
 * were given are. Use it from the main thread.
 */
@Stable
class FieldForm(definitions: List<FieldDefinition>, saved: JsonObject = EmptyObject) {

    /** Where focus should go: a field with a problem, or a new entry. */
    var focusRequest: FocusRequest? by mutableStateOf(null)
        private set

    val fields: List<Field> = definitions.map { Field(it, saved, this, parent = null) }

    /** How many edits the fields have had, for following them. */
    var edits by mutableIntStateOf(0)
        private set

    /** Whether a read is quiet, leaving problems unshown and focus where it is. */
    internal var quiet = false
        private set

    /**
     * The values to send, or the first problem. A field with a problem shows
     * it and takes focus, unless the read is [quiet]. The fields around it
     * only add their names.
     */
    fun read(quiet: Boolean = false): FormRead {
        this.quiet = quiet
        return try {
            FormRead.Values(readFields(fields))
        } catch (problem: FieldProblem) {
            FormRead.Problem(problem.message)
        } finally {
            this.quiet = false
        }
    }

    internal fun edited() {
        edits++
    }

    internal fun focus(target: FocusRequester) {
        focusRequest = FocusRequest(target)
    }

    /** Marks [request] as carried out, so that a screen shown later does not repeat it. */
    fun focused(request: FocusRequest) {
        if (focusRequest === request) focusRequest = null
    }
}

private fun readFields(fields: List<Field>): JsonObject = buildJsonObject {
    for (field in fields) field.read()?.let { put(field.name, it) }
}

/**
 * One field of a form, with the control its schema calls for. It reads as
 * Kotlin null while left as it was, so that it is not sent.
 */
@Stable
class Field internal constructor(
    val definition: FieldDefinition,
    private val saved: JsonObject,
    internal val form: FieldForm,
    private val parent: Field?,
) {
    val name: String get() = definition.name
    val title: String get() = definition.title
    val description: String? get() = definition.description
    val required: Boolean get() = definition.required

    /** Whether the field holds a value to send: one it was saved with, or one given since. */
    var changed by mutableStateOf(name in saved)
        private set
    private var edited by mutableStateOf(false)

    /** The problem the field showed when it was last read, until it is edited. */
    var problem by mutableStateOf<String?>(null)
        private set

    /** The control that takes focus when the field has a problem. */
    val focus = FocusRequester()

    val kind: FieldKind
    val control: FieldControl

    init {
        val value = if (changed) saved[name] else definition.default
        // Reset shows the default, so the control has to suit that as well as the saved value.
        val suited = fieldKind(definition.schema, value)
        kind = if (definition.default != null && fieldKind(definition.schema, definition.default) != suited) {
            FieldKind.Json
        } else {
            suited
        }
        control = when (kind) {
            FieldKind.Choice -> ChoiceControl(this, value)
            FieldKind.Toggle -> ToggleControl(this)
            FieldKind.Options -> OptionsControl(this)
            FieldKind.Group -> GroupControl(this)
            FieldKind.Entries, FieldKind.Map -> EntriesControl(this, form, named = kind == FieldKind.Map)
            FieldKind.Text, FieldKind.Lines, FieldKind.Json -> TextControl(this, value)
        }
        control.set(value, changed)
    }

    private val listed get() = kind == FieldKind.Lines || kind == FieldKind.Entries || kind == FieldKind.Map

    // A value that was saved and not edited is sent as it was, whatever it holds.
    private val kept get() = !edited && name in saved

    /**
     * Whether the field must be filled and is not. A required list may be
     * emptied on purpose, but not left as it was found. A switch always shows
     * an answer, so the one it shows is what is sent.
     */
    val missing: Boolean
        get() = required && !kept && kind != FieldKind.Group && kind != FieldKind.Toggle &&
            control.blank && !(listed && changed)

    /** Whether nothing has been put in the field, so a saved secret is to be kept. */
    val empty: Boolean get() = if (kind == FieldKind.Group) !edited else control.blank

    /** Reset leaves a value out, which a required one cannot be. */
    val resettable: Boolean get() = changed && !required

    /** What an empty field stands for: nothing given, or a list or object given with nothing in it. */
    val hint: String?
        get() {
            if (missing) return null
            val sent: JsonElement? = when {
                !changed -> null
                kept -> saved[name]
                listed && control.blank -> if (kind == FieldKind.Map) EmptyObject else JsonArray(emptyList())
                else -> return null
            }
            if (sent == null || sent == JsonNull) {
                return when {
                    kind == FieldKind.Choice -> null
                    definition.default != null && !changed -> "Role default"
                    // A switch shows its default, so it says that is what it is showing.
                    kind == FieldKind.Toggle && "default" in definition.schema && !changed -> "Default"
                    kind == FieldKind.Toggle || listed -> "Not set"
                    else -> null
                }
            }
            if (!listed) return null
            return when (sent) {
                is JsonArray -> if (sent.isEmpty()) "Empty list" else null
                is JsonObject -> if (sent.isEmpty()) "Empty" else null
                else -> null
            }
        }

    /**
     * Whether the field can be read, showing its problem and asking for
     * focus when it cannot, as sending would.
     */
    fun check(): Boolean = try {
        read()
        true
    } catch (_: FieldProblem) {
        false
    }

    /**
     * Remembers what the field holds, and returns what puts it back, for an
     * editor that is cancelled. Only fields of one value can be remembered:
     * not groups or entries.
     */
    fun snapshot(): () -> Unit {
        val changed = changed
        val edited = edited
        val problem = problem
        val restoreControl = control.snapshot()
        return {
            restoreControl()
            this.changed = changed
            this.edited = edited
            this.problem = problem
            if (parent != null) parent.input() else form.edited()
        }
    }

    /** Returns the field to its default and leaves the value out. */
    fun reset() {
        changed = false
        problem = null
        control.set(definition.default, explicit = false)
        // A field inside a group changes its group, as typing in it would.
        if (parent != null) parent.input() else form.edited()
    }

    /** The control under the field's first control, for moving focus into a new entry. */
    internal val firstFocus: FocusRequester?
        get() = when (val control = control) {
            is GroupControl -> control.fields.firstNotNullOfOrNull { it.firstFocus }
            is EntriesControl -> control.entries.firstOrNull()?.let { if (control.named) it.nameFocus else it.removeFocus }
            else -> focus
        }

    internal fun input(changed: Boolean = true) {
        edited = true
        this.changed = changed
        problem = null
        if (parent != null) parent.input() else form.edited()
    }

    /** The value to send, or Kotlin null to leave it out. */
    internal fun read(): JsonElement? {
        // A required group is read as it stands, so the fields it requires are asked for.
        if (!changed && !required) return null
        if (kept) return saved[name]
        try {
            if (missing) throw FieldProblem("Enter a value.")
            control.invalid()?.let { throw FieldProblem(it) }
            return control.read()
        } catch (failure: FieldProblem) {
            // The field at fault reports once. Those around it only add their names.
            if (!failure.reported && !form.quiet) {
                problem = failure.message
                form.focus(focus)
            }
            throw FieldProblem(if (failure.placed) failure.message else "$title: ${failure.message}", reported = true)
        }
    }
}

/** How a field is edited. Each kind of [FieldKind] has its own. */
@Stable
sealed class FieldControl {
    internal abstract fun set(value: JsonElement?, explicit: Boolean)

    /** Whether the control holds nothing. */
    internal abstract val blank: Boolean

    /** A problem with the control's constraints, such as a number out of range. */
    internal open fun invalid(): String? = null

    internal abstract fun read(): JsonElement?

    /** What puts the control back as it is now. */
    internal open fun snapshot(): () -> Unit = throw UnsupportedOperationException("Only controls of one value are remembered.")
}

/** One of the listed values, or the default. */
@Stable
class ChoiceControl internal constructor(private val field: Field, value: JsonElement?) : FieldControl() {
    private val options: List<Choice> = buildList {
        addAll(choices(field.definition.schema)!!)
        // A saved value that is no longer offered stays, shown as JSON.
        if (field.changed && value != null && none { it.value == value }) add(Choice(value, value.toString()))
    }

    /** The first option, which leaves the value unset. */
    val defaultLabel: String = field.definition.default.let { default ->
        if (default == null) "Default"
        else "Default: ${options.find { it.value == default }?.title?.ifEmpty { null } ?: default.toString()}"
    }

    val labels: List<String> = options.map { it.title }

    /** The chosen option's index in [labels], or -1 for the default. */
    var selected by mutableIntStateOf(-1)
        private set

    fun select(index: Int) {
        selected = index
        field.input(changed = index != -1)
    }

    override fun set(value: JsonElement?, explicit: Boolean) {
        val index = options.indexOfFirst { it.value == value }
        selected = if (explicit && index != -1) index else -1
    }

    override val blank get() = selected == -1

    override fun read() = options.getOrNull(selected)?.value

    override fun snapshot(): () -> Unit {
        val selected = selected
        return { this.selected = selected }
    }
}

/** A switch. Left unset it shows the default, which is off when the schema gives none. */
@Stable
class ToggleControl internal constructor(private val field: Field) : FieldControl() {
    var checked by mutableStateOf(false)
        private set

    fun toggle(on: Boolean) {
        checked = on
        field.input()
    }

    override fun set(value: JsonElement?, explicit: Boolean) {
        checked = (value ?: field.definition.schema["default"]) == JsonPrimitive(true)
    }

    override val blank get() = !field.changed

    override fun read() = JsonPrimitive(checked)

    override fun snapshot(): () -> Unit {
        val checked = checked
        return { this.checked = checked }
    }
}

/** Any of the listed values, in the order they are listed. */
@Stable
class OptionsControl internal constructor(private val field: Field) : FieldControl() {
    private val options = choices(field.definition.schema["items"] as JsonObject)!!
    private val checked = mutableStateListOf(*Array(options.size) { false })

    val labels: List<String> = options.map { it.title }

    fun isChecked(index: Int) = checked[index]

    fun check(index: Int, on: Boolean) {
        checked[index] = on
        field.input()
    }

    override fun set(value: JsonElement?, explicit: Boolean) {
        options.forEachIndexed { index, option -> checked[index] = value is JsonArray && option.value in value }
    }

    override val blank get() = !field.changed

    override fun read() = JsonArray(options.filterIndexed { index, _ -> checked[index] }.map { it.value })

    override fun snapshot(): () -> Unit {
        val checked = checked.toList()
        return { checked.forEachIndexed { index, on -> this.checked[index] = on } }
    }
}

/** What a text control is for, which sets its keyboard, picker and checks. */
enum class TextInput { Text, Password, Email, Uri, Date, Time, Integer, Number, Lines, Json }

/** A field of text: a string or number, a list with an item to a line, or JSON. */
@Stable
class TextControl internal constructor(private val field: Field, value: JsonElement?) : FieldControl() {
    private val schema = field.definition.schema
    private val type = valueType(schema)

    val input: TextInput
    val multiline: Boolean
    val placeholder: String

    var text by mutableStateOf("")
        private set

    init {
        when (field.kind) {
            FieldKind.Lines -> {
                input = TextInput.Lines
                multiline = true
                placeholder = "One to a line"
            }
            FieldKind.Json -> {
                input = TextInput.Json
                multiline = true
                placeholder = when (type.type) {
                    "array" -> "JSON list"
                    "object" -> "JSON object"
                    else -> "JSON"
                }
            }
            else -> {
                // Text saved with line breaks keeps them only in a field that has lines.
                val lines = listOf(value, field.definition.default).any { text ->
                    text != null && text != JsonNull && text.display().let { '\n' in it || '\r' in it }
                }
                multiline = type.type == "string" &&
                    (schema["contentMediaType"]?.display()?.startsWith("text/") == true || lines)
                input = when {
                    type.type == "integer" -> TextInput.Integer
                    type.type == "number" -> TextInput.Number
                    multiline -> TextInput.Text
                    schema["writeOnly"].truthy -> TextInput.Password
                    else -> when (schema["format"]?.text) {
                        "email" -> TextInput.Email
                        "uri" -> TextInput.Uri
                        "date" -> TextInput.Date
                        "time" -> TextInput.Time
                        else -> TextInput.Text
                    }
                }
                // A schema's own default is what an empty field gets.
                val default = schema["default"]
                placeholder = when {
                    default.isString || default.isNumber -> default!!.display()
                    field.required -> ""
                    else -> "Not set"
                }
            }
        }
    }

    fun edit(text: String) {
        this.text = text
        field.input()
    }

    override fun set(value: JsonElement?, explicit: Boolean) {
        text = when {
            value == null -> ""
            input == TextInput.Json -> prettyJson.encodeToString(JsonElement.serializer(), value)
            input == TextInput.Lines -> (value as? JsonArray)?.joinToString("\n") { it.display() }.orEmpty()
            value == JsonNull -> ""
            else -> value.display()
        }
    }

    override val blank get() = text.jsTrim().isEmpty()

    override fun snapshot(): () -> Unit {
        val text = text
        return { this.text = text }
    }

    private val isNumber get() = input == TextInput.Integer || input == TextInput.Number

    override fun invalid(): String? {
        if (input == TextInput.Lines || input == TextInput.Json || text.isEmpty()) return null
        return if (isNumber) invalidNumber(text.jsTrim()) else invalidText()
    }

    private fun invalidNumber(text: String): String? {
        if (text.isEmpty()) return null
        if (!htmlNumber.matches(text)) return "Enter a number."
        val number = BigDecimal(text)
        val minimum = schema["minimum"].decimal
        val maximum = schema["maximum"].decimal
        if (minimum != null && number < minimum) return "Enter ${minimum.display()} or more."
        if (maximum != null && number > maximum) return "Enter ${maximum.display()} or less."
        val step = schema["multipleOf"].decimal?.takeIf { it.signum() > 0 }
            ?: BigDecimal.ONE.takeIf { input == TextInput.Integer }
            ?: return null
        val base = minimum ?: BigDecimal.ZERO
        if ((number - base).remainder(step).signum() == 0) return null
        return when {
            base.remainder(step).signum() != 0 -> "Enter ${base.display()} plus a multiple of ${step.display()}."
            step.compareTo(BigDecimal.ONE) == 0 -> "Enter a whole number."
            else -> "Enter a multiple of ${step.display()}."
        }
    }

    private fun invalidText(): String? {
        when (input) {
            TextInput.Email -> if (!email.matches(text)) return "Enter an email address."
            TextInput.Uri -> if (!isAbsoluteUri(text)) return "Enter a web address."
            TextInput.Date -> if (!parses { LocalDate.parse(text) }) return "Enter a date as YYYY-MM-DD."
            TextInput.Time -> if (!parses { LocalTime.parse(text) }) return "Enter a time as HH:MM."
            else -> Unit
        }
        val maximum = schema["maxLength"].jsonNumber
        val minimum = schema["minLength"].jsonNumber
        if (maximum != null && text.length > maximum) return "Enter at most ${jsonNumber(maximum)} characters."
        if (minimum != null && text.length < minimum) return "Enter at least ${jsonNumber(minimum)} characters."
        val pattern = schema["pattern"]?.text
        if (!multiline && pattern != null) {
            val regex = runCatching { Regex("^(?:$pattern)$") }.getOrNull()
            if (regex != null && !regex.matches(text)) return "Match the requested format."
        }
        return null
    }

    override fun read(): JsonElement = when (input) {
        TextInput.Lines -> JsonArray(parseLines(text, valueType(schema["items"] as? JsonObject ?: EmptyObject).type))
        TextInput.Json -> readJson()
        TextInput.Integer, TextInput.Number -> {
            val number = text.jsTrim()
            if (type.nullable && number.isEmpty()) JsonNull
            else number.takeIf(htmlNumber::matches)?.toDouble()?.takeIf { it.isFinite() }?.let(::jsonNumber)
                ?: throw FieldProblem("Enter a number.")
        }
        else -> if (type.nullable && text.isEmpty()) JsonNull else JsonPrimitive(text)
    }

    private fun readJson(): JsonElement {
        val value = try {
            Json.parseToJsonElement(text).also(::checkLiterals)
        } catch (_: IllegalArgumentException) {
            throw FieldProblem("Enter valid JSON.")
        }
        if (type.nullable && value == JsonNull) return value
        if (type.type == "object" && value !is JsonObject) throw FieldProblem("Enter a JSON object.")
        if (type.type == "array" && value !is JsonArray) throw FieldProblem("Enter a JSON array.")
        return value
    }

    private companion object {
        val prettyJson = Json {
            prettyPrint = true
            prettyPrintIndent = "  "
        }

        // A valid floating-point number, as a browser's number field takes it.
        val htmlNumber = Regex("-?(\\d+(\\.\\d+)?|\\.\\d+)([eE][+-]?\\d+)?")

        // A valid email address, as a browser's email field takes it.
        val email = Regex(
            "[a-zA-Z0-9.!#$%&'*+/=?^_`{|}~-]+@[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?" +
                "(?:\\.[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?)*",
        )

        // A bare word reads as a literal. JSON has only true, false, null and numbers.
        fun checkLiterals(value: JsonElement) {
            when (value) {
                is JsonObject -> value.values.forEach(::checkLiterals)
                is JsonArray -> value.forEach(::checkLiterals)
                is JsonPrimitive -> require(value.isString || value.content in literals || jsonNumberText.matches(value.content))
            }
        }

        val literals = setOf("true", "false", "null")
        val jsonNumberText = Regex("-?(0|[1-9]\\d*)(\\.\\d+)?([eE][+-]?\\d+)?")

        fun isAbsoluteUri(text: String) = runCatching { URI(text).isAbsolute }.getOrDefault(false)

        inline fun parses(parse: () -> Unit) = try {
            parse()
            true
        } catch (_: DateTimeParseException) {
            false
        }

        val JsonElement?.decimal: BigDecimal?
            get() = if (isNumber) (this as JsonPrimitive).content.toBigDecimalOrNull() else null

        fun BigDecimal.display(): String = stripTrailingZeros().toPlainString()
    }
}

/** An object's named fields. */
@Stable
class GroupControl internal constructor(private val field: Field) : FieldControl() {
    var fields: List<Field> by mutableStateOf(emptyList())
        private set

    override fun set(value: JsonElement?, explicit: Boolean) {
        fields = groupFields(field.definition.schema, value as? JsonObject ?: EmptyObject, field)
    }

    override val blank get() = false

    override fun read() = readFields(fields)
}

/**
 * Objects with fields, in a list or by name when [named]. Adding or removing
 * one counts as an edit of the field.
 */
@Stable
class EntriesControl internal constructor(
    private val field: Field,
    private val form: FieldForm,
    val named: Boolean,
) : FieldControl() {
    private val itemSchema = field.definition.schema[if (named) "additionalProperties" else "items"] as JsonObject
    private var created = 0L

    val entries = mutableStateListOf<Entry>()

    /** The field's title and the entry's place, such as “Servers 2”. */
    fun label(index: Int) = "${field.title} ${index + 1}"

    fun add() {
        val entry = entry("", EmptyObject)
        entries += entry
        (if (named) entry.nameFocus else entry.fields.firstNotNullOfOrNull { it.firstFocus })?.let(form::focus)
        field.input()
    }

    fun remove(entry: Entry) {
        val index = entries.indexOf(entry)
        entries.removeAt(index)
        // Focus stays in the list: on the next entry's remove button, or on Add after the last.
        form.focus(entries.getOrNull(index)?.removeFocus ?: field.focus)
        field.input()
    }

    private fun entry(name: String, value: JsonObject) =
        Entry(++created, name, groupFields(itemSchema, value, field), onRename = field::input)

    override fun set(value: JsonElement?, explicit: Boolean) {
        entries.clear()
        when (value) {
            is JsonObject -> value.forEach { (name, item) -> entries += entry(name, item as? JsonObject ?: EmptyObject) }
            is JsonArray -> value.forEach { item -> entries += entry("", item as? JsonObject ?: EmptyObject) }
            else -> Unit
        }
    }

    override val blank get() = entries.isEmpty()

    /** The entries, in a list or by name. Names must be given and differ. */
    override fun read(): JsonElement {
        entries.forEach { it.nameProblem = null }
        val names = HashSet<String>()
        val pairs = entries.mapIndexed { index, entry ->
            val name = entry.name.jsTrim()
            if (named && (name.isEmpty() || name in names)) {
                val message = if (name.isEmpty()) "Enter a name." else "This name is used twice."
                if (!form.quiet) {
                    entry.nameProblem = message
                    form.focus(entry.nameFocus)
                }
                throw FieldProblem(message, reported = true)
            }
            names += name
            try {
                name to readFields(entry.fields)
            } catch (failure: FieldProblem) {
                // The field at fault has reported it. The entry says which one it is in.
                val place = if (named) name else "${index + 1}"
                throw FieldProblem("${field.title} $place: ${failure.message}", reported = true, placed = true)
            }
        }
        return if (named) JsonObject(pairs.toMap()) else JsonArray(pairs.map { it.second })
    }
}

/** One object of an [EntriesControl], with its name when the entries are named. */
@Stable
class Entry internal constructor(
    /** Stays the same while the entry exists, for keys. */
    val id: Long,
    name: String,
    val fields: List<Field>,
    private val onRename: () -> Unit,
) {
    var name by mutableStateOf(name)
        private set

    var nameProblem by mutableStateOf<String?>(null)
        internal set

    val nameFocus = FocusRequester()
    val removeFocus = FocusRequester()

    fun rename(name: String) {
        this.name = name
        nameProblem = null
        onRename()
    }
}

/**
 * Fields for an object's named properties, what must be filled first. Saved
 * values the schema does not name keep a field, so saving does not drop them.
 */
private fun groupFields(schema: JsonObject, value: JsonObject, parent: Field): List<Field> {
    val properties = schema["properties"] as JsonObject
    val required = (schema["required"] as? JsonArray)?.mapNotNull { it.text }.orEmpty()
    val definitions = properties.map { (key, property) ->
        FieldDefinition(key, property as? JsonObject ?: EmptyObject, required = key in required)
    }.sortedByDescending { it.required } + value.keys.filter { it !in properties }.map(::FieldDefinition)
    return definitions.map { Field(it, value, parent.form, parent) }
}
