package org.halo.fleet.roles

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.halo.fleet.form.FieldDefinition
import org.halo.fleet.form.FieldForm
import org.halo.fleet.form.WorkspaceDraft
import org.halo.fleet.providers.WorkspaceList
import org.halo.fleet.form.FormRead

/**
 * A role's model, tools, toolkits, workspace, parameters and compaction,
 * edited with a field for each or as one JSON object. Each view is left
 * only once the other can show what it holds, so nothing typed is dropped.
 * The settings text in [RoleFields] stays the one thing drafts and saving
 * see: [keep] and [check] give it from whichever view is shown.
 */
@Stable
class RoleSettings(settings: String, val workspaces: WorkspaceList = { emptyList() }) {
    val workspaceDraft = WorkspaceDraft()

    /** The fields, while they are shown rather than the JSON. */
    var form: FieldForm? by mutableStateOf(null)
        private set

    /** The JSON field's text. */
    var json: String by mutableStateOf(settings)

    /** Why the view could not change, or why the fields cannot be read. */
    var problem: String? by mutableStateOf(null)
        private set

    init {
        try {
            form = settingsForm(parseObject(settings))
        } catch (e: RoleEditProblem) {
            // Settings the fields cannot hold open as JSON.
            problem = "The settings cannot be shown as fields. ${e.message}"
        }
    }

    /**
     * Shows the fields when [fields] is true, or else the JSON, and returns
     * the settings text, which leaving the fields brings up to date. When the
     * other view cannot show the settings, the problem is shown and the view
     * stays as it is.
     */
    fun show(fields: Boolean, settings: String): String {
        problem = null
        val form = form
        if ((form != null) == fields) return settings
        return try {
            if (form != null) {
                read(form, quiet = false).also {
                    json = it
                    this.form = null
                }
            } else {
                this.form = settingsForm(parseObject(json))
                json
            }
        } catch (e: RoleEditProblem) {
            problem = if (form != null) e.message else "The settings cannot be shown as fields. ${e.message}"
            settings
        }
    }

    /** The settings to keep in a draft. While a field is still being filled in, they keep their last complete state. */
    fun keep(settings: String): String {
        val form = form ?: return json
        return try {
            read(form, quiet = true)
        } catch (_: RoleEditProblem) {
            settings
        }
    }

    /** The settings to save. A field that cannot be read shows its problem and takes focus. */
    fun check(settings: String): String {
        problem = null
        return form?.let { read(it, quiet = false) } ?: settings
    }

    private fun read(form: FieldForm, quiet: Boolean): String = when (val read = form.read(quiet)) {
        is FormRead.Values -> settingsText(fieldSettings(read.values))
        is FormRead.Problem -> throw RoleEditProblem(read.message)
    }

    private fun parseObject(text: String): JsonObject {
        val value = try {
            Json.parseToJsonElement(text)
        } catch (e: IllegalArgumentException) {
            throw RoleEditProblem(jsonProblem(e))
        }
        return value as? JsonObject ?: throw RoleEditProblem("They must be a JSON object.")
    }
}

/**
 * Fields for [settings] as [settingsSchema] describes them, what must be
 * filled first. Settings the schema does not name keep a JSON field, so
 * saving does not drop them.
 */
fun settingsForm(settings: JsonObject): FieldForm {
    val properties = settingsSchema["properties"] as JsonObject
    val required = (settingsSchema["required"] as JsonArray).map { (it as JsonPrimitive).content }
    val definitions = properties.map { (key, schema) -> FieldDefinition(key, schema as JsonObject, required = key in required) }
        .sortedByDescending { it.required } + settings.keys.filter { it !in properties }.map(::FieldDefinition)
    return FieldForm(definitions, settings)
}
