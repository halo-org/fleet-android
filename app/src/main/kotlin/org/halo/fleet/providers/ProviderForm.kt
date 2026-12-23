package org.halo.fleet.providers

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.failureMessage
import org.halo.fleet.form.FieldDefinition
import org.halo.fleet.form.FieldForm
import org.halo.fleet.form.FieldProblem
import org.halo.fleet.form.FocusRequest

/** One config field as [configBody] reads it: [read] is asked only when its value is sent. */
class ConfigEntry(val name: String, val empty: Boolean, val removed: Boolean = false, val read: () -> JsonElement?)

/** The top-level properties a schema marks write-only: secrets Fleet does not list. */
fun writeOnly(schema: JsonObject?): List<String> =
    (schema?.get("properties") as? JsonObject).orEmpty().filter { (_, property) ->
        (property as? JsonObject)?.get("writeOnly") == JsonPrimitive(true)
    }.keys.toList()

/**
 * A provider config from its fields, leaving out unset fields and empty
 * secrets so Fleet keeps the saved secrets. A secret marked for removal is
 * sent as null, which removes it.
 */
fun configBody(schema: JsonObject?, fields: List<ConfigEntry>): JsonObject {
    val secrets = writeOnly(schema)
    return buildJsonObject {
        for (field in fields) {
            val value = when {
                field.name !in secrets -> field.read()
                field.removed -> JsonNull
                field.empty -> null
                else -> field.read()
            }
            value?.let { put(field.name, it) }
        }
    }
}

/**
 * A provider's config as fields following its plugin's [schema], or as one
 * JSON field when the schema names no properties or the [saved] config
 * cannot be shown. Saved secrets are not shown: their fields start empty
 * and keep the saved value unless something is entered or they are removed.
 */
@Stable
class ConfigForm(private val schema: JsonObject?, saved: JsonObject?, private val editing: Boolean) {
    private val properties = (schema?.get("properties") as? JsonObject).orEmpty()

    /** Whether the saved config could not be shown, so it has to be entered again. */
    val unreadable: Boolean = saved == null

    /** Whether the config is one JSON field. */
    val whole: Boolean = unreadable || properties.isEmpty()

    val form: FieldForm

    /** The secrets that can be removed, by field name: those of a provider being edited. */
    val removable: Set<String> = if (editing) writeOnly(schema).toSet() else emptySet()

    private val removed = mutableStateMapOf<String, Boolean>()

    /** Changes to which secrets are removed, which count as edits. */
    var removals by mutableIntStateOf(0)
        private set

    init {
        form = if (whole) {
            val description = (schema?.get("description") as? JsonPrimitive)?.takeIf { it.isString }?.content
            val definition = FieldDefinition(CONFIG, objectSchema, title = "Configuration", description = description)
            val initial = saved?.takeIf { it.isNotEmpty() }?.let { JsonObject(mapOf(CONFIG to it)) } ?: JsonObject(emptyMap())
            FieldForm(listOf(definition), initial)
        } else {
            val required = (schema?.get("required") as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.content }
            val definitions = properties.map { (key, value) ->
                val property = value as? JsonObject ?: JsonObject(emptyMap())
                val hint = if (editing && property["writeOnly"] == JsonPrimitive(true)) "Leave empty to keep the saved value." else null
                val own = (property["description"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.ifEmpty { null }
                FieldDefinition(
                    key,
                    property,
                    description = listOfNotNull(own, hint).joinToString(" ").ifEmpty { null },
                    required = key in required,
                )
            } + saved.orEmpty().keys.filter { it !in properties }.map(::FieldDefinition)
            FieldForm(definitions, saved.orEmpty())
        }
    }

    fun isRemoved(name: String) = removed[name] == true

    /** Marks a saved secret for removal, which leaves its field as it is and sends null. */
    fun remove(name: String, on: Boolean) {
        removed[name] = on
        removals++
    }

    /** The config to send. A field with a problem shows it and takes focus. */
    fun read(): JsonObject = try {
        if (whole) readWhole() else configBody(schema, entries())
    } catch (problem: FieldProblem) {
        throw FormProblem(problem.message)
    }

    private fun entries() = form.fields.map { field ->
        // A new provider has no saved secret to keep, so its secrets are read like the rest.
        ConfigEntry(field.name, empty = editing && field.empty, removed = isRemoved(field.name), read = field::read)
    }

    private fun readWhole(): JsonObject {
        val field = form.fields.single()
        val value = field.read()
        if (value == null && unreadable) {
            form.focus(field.focus)
            throw FormProblem("Enter the configuration as JSON, or {} for none.")
        }
        return value as? JsonObject ?: JsonObject(emptyMap())
    }

    private companion object {
        const val CONFIG = "config"
        val objectSchema = JsonObject(mapOf("type" to JsonPrimitive("object")))
    }
}

/** How a submit of a provider form ended. */
sealed interface ProviderSubmit {
    /** The review is shown, and the form waits before it can save. */
    data object Reviewed : ProviderSubmit

    data class Saved(val name: String) : ProviderSubmit

    /** The provider changed elsewhere since it was listed. */
    data object Conflict : ProviderSubmit
}

/**
 * The form that adds a provider or edits [provider]: its name when new, its
 * plugin among the loaded [plugins], its config, and once reviewed, the
 * access it will be granted. Any edit other than the name invalidates the
 * review. Use it from the main thread.
 */
@Stable
class ProviderForm(
    val provider: ProviderRecord?,
    plugins: List<PluginRecord>,
    private val providerNames: List<String>,
    selected: String?,
    message: String? = null,
) {
    val editing: Boolean = provider != null

    // A bundled plugin shadowing an installed one of the same name is the one in use.
    private val schemas = plugins.groupBy { it.name }.mapValues { (_, entries) -> (entries.firstOrNull { it.bundled } ?: entries.first()).schema }

    /** The plugins a new provider can use. */
    val available: List<String> = if (editing) emptyList() else plugins.filter { it.loaded }.map { it.name }.distinct()

    var name by mutableStateOf("")
        private set

    val nameFocus = FocusRequester()

    var plugin: String by mutableStateOf(provider?.plugin ?: selected?.takeIf { it in available } ?: available.firstOrNull().orEmpty())
        private set

    /** The config fields, or null when no plugin can be chosen. */
    var config: ConfigForm? by mutableStateOf(if (editing || available.isNotEmpty()) buildConfig() else null)
        private set

    private var edits by mutableIntStateOf(0)
    private var review: AccessReview? by mutableStateOf(null)
    private var reviewStamp: Any? = null
    private var reviewedConfig: JsonObject = JsonObject(emptyMap())

    /** The review, while nothing it was made from has changed. */
    val reviewed: AccessReview? get() = review?.takeIf { reviewStamp == stamp }

    /** Whether the review is open, which a new review opens. */
    var reviewing by mutableStateOf(false)

    var busy by mutableStateOf(false)
        private set

    /** False for a moment after the review appears, so a second tap meant for Review does not save. */
    var armed by mutableStateOf(true)
        private set

    var error: String? by mutableStateOf(message)
        private set

    /** Where focus should go: the name when it is not valid. */
    var focusRequest: FocusRequest? by mutableStateOf(null)
        private set

    /** Set when Fleet turns out not to manage providers, which leaves the form as it is. */
    var disabled by mutableStateOf(false)

    /** Whether anything was entered, so leaving would lose it. */
    val changed: Boolean get() = name.isNotEmpty() || edits > 0 || (config?.form?.edits ?: 0) > 0 || reviewed?.touched == true

    val canSubmit: Boolean get() = !busy && armed && !disabled && (editing || available.isNotEmpty())

    // What a review was made from. An edit anywhere but the name changes it.
    private val stamp: Any get() = listOf(edits, config, config?.form?.edits, config?.removals)

    fun rename(text: String) {
        name = text
    }

    fun choosePlugin(name: String) {
        if (name == plugin) return
        plugin = name
        config = buildConfig()
        edits++
    }

    private fun buildConfig() = ConfigForm(schemas[plugin], if (editing) provider!!.config else JsonObject(emptyMap()), editing)

    fun arm() {
        armed = true
    }

    /**
     * Reviews the access, or once reviewed, saves the provider with [send].
     * Returns null when it showed a problem or did nothing.
     */
    suspend fun submit(send: Send): ProviderSubmit? {
        if (!canSubmit) return null
        error = null
        try {
            if (!editing && !validName(name.trim())) {
                focusRequest = FocusRequest(nameFocus)
                throw FormProblem("Enter a provider name of letters, digits, - and _.")
            }
            busy = true
            val review = reviewed
            return if (review == null) check(send) else save(send, review)
        } catch (e: CancellationException) {
            throw e
        } catch (e: FormProblem) {
            error = e.message
        } catch (e: Exception) {
            error = failureMessage(e)
        } finally {
            busy = false
        }
        return null
    }

    private suspend fun check(send: Send): ProviderSubmit? {
        val config = config!!.read()
        val plugin = plugin
        val stamp = stamp
        val requirements = previewProvider(send, plugin, config, provider?.name)
        if (stamp != this.stamp) return null
        review = AccessReview(requirements, provider?.capabilities, editing, providerNames) { listWorkspaces(send) }
        reviewedConfig = config
        reviewStamp = stamp
        reviewing = true
        armed = false
        return ProviderSubmit.Reviewed
    }

    private suspend fun save(send: Send, review: AccessReview): ProviderSubmit? {
        val capabilities = review.toGrant()
        val target = provider?.name ?: name.trim()
        try {
            saveProvider(send, target, plugin, reviewedConfig, capabilities, provider?.version)
        } catch (e: ApiError) {
            if (e.status == 412 && editing) return ProviderSubmit.Conflict
            if (e.status == 412) throw FormProblem("A provider named $target already exists.")
            throw writeProblem(e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw writeProblem(e)
        }
        return ProviderSubmit.Saved(target)
    }

    /** Shows [message] when the form can no longer be sent. */
    fun disable(message: String) {
        disabled = true
        error = message
    }
}

/** A write's failure, which says when it may still have been made. */
internal fun writeProblem(e: Exception): FormProblem =
    if (e is ApiError && e.status < 500) {
        FormProblem(e.message.orEmpty())
    } else {
        FormProblem("${failureMessage(e)} The change may still have been made. Check before trying again.")
    }

private fun JsonObject?.orEmpty(): JsonObject = this ?: JsonObject(emptyMap())
