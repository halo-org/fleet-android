package org.halo.fleet.roles

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.halo.fleet.form.truthy
import org.halo.fleet.sync.oneLine

/** The fields a role has outside its settings. */
private val fieldKeys = listOf("name", "version", "title", "description", "hidden", "system_prompt")

/**
 * A role's settings as Fleet accepts them, described so the editor can give
 * each a field. Fleet rejects fields it does not know, so each object takes
 * only what is named here. Fleet does not describe what a provider's item is
 * configured with, or a parameter's schema, so those stay JSON.
 */
val settingsSchema: JsonObject = Json.parseToJsonElement(
    """
    {
      "type": "object", "required": ["model"], "additionalProperties": false,
      "properties": {
        "model": {
          "title": "Model", "type": "object", "required": ["name"], "additionalProperties": false,
          "properties": {
            "name": {"type": "string", "title": "Name", "description": "A provider and its model, as provider:model."},
            "config": CONFIG
          }
        },
        "tools": {
          "type": "object", "title": "Tools", "description": "Each tool by the alias the model calls it by.",
          "additionalProperties": SELECTION_TOOL
        },
        "toolkits": {
          "type": "object", "title": "Toolkits", "description": "Each toolkit by its alias, which comes before its tools’ names.",
          "additionalProperties": SELECTION_TOOLKIT
        },
        "workspace": {
          "title": "Workspace", "description": "Where the role’s tools work.",
          "type": "object", "required": ["name"], "additionalProperties": false,
          "properties": {
            "name": {"type": "string", "title": "Name", "description": "A provider and its workspace, as provider:workspace."},
            "id": {"type": "string", "title": "ID", "pattern": "[0-9]{1,39}",
                   "description": "The number of an environment to share. Without one, each agent has its own."},
            "config": CONFIG
          }
        },
        "parameters": {
          "type": "object", "title": "Parameters", "description": "Values a new agent can be given, each by its name.",
          "additionalProperties": {
            "type": "object", "required": ["target"], "additionalProperties": false,
            "properties": {
              "title": {"type": "string", "title": "Title"},
              "description": {"type": "string", "title": "Description", "contentMediaType": "text/plain"},
              "target": {
                "title": "Target", "type": "object", "required": ["type", "path"], "additionalProperties": false,
                "properties": {
                  "type": {"title": "Sets", "oneOf": [
                    {"const": "model", "title": "The model’s configuration"},
                    {"const": "tool", "title": "A tool’s configuration"},
                    {"const": "toolkit", "title": "A toolkit’s configuration"},
                    {"const": "workspace", "title": "The workspace"}
                  ]},
                  "tool": {"type": "string", "title": "Tool", "description": "The tool’s alias, when it sets a tool."},
                  "toolkit": {"type": "string", "title": "Toolkit", "description": "The toolkit’s alias, when it sets a toolkit."},
                  "path": {"type": "array", "items": {"type": "string"}, "title": "Path",
                           "description": "The keys that lead to the value, one to a line."}
                }
              },
              "schema": {"title": "Schema", "description": "A JSON Schema for the value."}
            }
          }
        },
        "compaction": {
          "title": "Compaction", "type": "object", "required": [], "additionalProperties": false,
          "properties": {
            "threshold": {"type": "integer", "minimum": 0, "maximum": 4294967295, "title": "Threshold",
                          "description": "The tokens of context at which it is compacted."},
            "instructions": {"type": "string", "title": "Instructions", "contentMediaType": "text/plain"}
          }
        }
      }
    }
    """
        .replace("SELECTION_TOOLKIT", selection("Toolkit", "toolkit"))
        .replace("SELECTION_TOOL", selection("Tool", "tool"))
        .replace("CONFIG", CONFIG),
) as JsonObject

private const val CONFIG =
    """{"type": "object", "title": "Configuration", "description": "What the provider is given for it, as a JSON object."}"""

private fun selection(title: String, item: String) = """
    {
      "type": "object", "required": ["name"], "additionalProperties": false,
      "properties": {
        "name": {"type": "string", "title": "$title", "description": "A provider and its $item, as provider:$item."},
        "hidden": {"type": "boolean", "title": "Hidden", "description": "Not offered to the model. Other tools of the role can still call it."},
        "config": $CONFIG
      }
    }
"""

/** A problem with what the editor holds, said in a line. */
class RoleEditProblem(message: String) : Exception(message)

/**
 * Settings read from the editor's fields, made fit to send. A parameter's
 * target names a tool only when it sets a tool, and a toolkit only when it
 * sets a toolkit, whatever was typed in the other. A role must name its
 * model, and such a target its tool or toolkit.
 */
fun fieldSettings(settings: JsonObject): JsonObject {
    val model = settings["model"] as? JsonObject
    if ((model?.get("name") as? JsonPrimitive)?.content.isNullOrEmpty()) throw RoleEditProblem("Model: Name: Enter a value.")
    val parameters = settings["parameters"] as? JsonObject ?: return settings
    val fitted = parameters.mapValues { (name, value) ->
        val parameter = value as? JsonObject ?: return@mapValues value
        val target = parameter["target"] as? JsonObject ?: return@mapValues value
        val type = target.string("type")
        val aliased = type == "tool" || type == "toolkit"
        val alias = if (aliased) target[type!!] else null
        if (aliased && !alias.truthy) throw RoleEditProblem("Parameters $name: Target: Enter the $type it sets.")
        JsonObject(
            parameter + ("target" to buildJsonObject {
                target["type"]?.let { put("type", it) }
                if (aliased) put(type!!, alias!!)
                target["path"]?.let { put("path", it) }
            }),
        )
    }
    return JsonObject(settings + ("parameters" to JsonObject(fitted)))
}

/**
 * The editor's plain fields, and the [settings] as JSON text. The settings
 * keep their text either way they are edited, so drafts and saving see one
 * thing.
 */
@Serializable
data class RoleFields(
    val name: String = "",
    val title: String = "",
    val description: String = "",
    val hidden: Boolean = false,
    @SerialName("system_prompt") val systemPrompt: String = "",
    val settings: String = "",
)

/** The editor's fields for [role], as `GET /roles/{name}` gives it, or for a new role. */
fun roleFields(role: JsonObject? = null): RoleFields {
    val definition = role ?: JsonObject(mapOf("model" to JsonObject(mapOf("name" to JsonPrimitive("")))))
    return RoleFields(
        name = definition.string("name").orEmpty(),
        title = definition.string("title").orEmpty(),
        description = definition.string("description").orEmpty(),
        hidden = (definition["hidden"] as? JsonPrimitive)?.content == "true",
        systemPrompt = definition.string("system_prompt").orEmpty(),
        settings = settingsText(JsonObject(definition.filterKeys { it !in fieldKeys })),
    )
}

/** Settings as the editor writes them, two spaces to a level. */
fun settingsText(settings: JsonObject): String = prettyJson.encodeToString(JsonElement.serializer(), settings)

/** The definition to send for [fields]. The title is one line, and blank fields are left out. */
fun roleDefinition(fields: RoleFields): JsonObject {
    val settings = parseSettings(fields.settings)
    fieldKeys.find { it in settings }?.let { throw RoleEditProblem("Remove “$it” from settings.") }
    val title = oneLine(fields.title)
    val description = fields.description.trim()
    return buildJsonObject {
        if (title.isNotEmpty()) put("title", JsonPrimitive(title))
        if (description.isNotEmpty()) put("description", JsonPrimitive(description))
        if (fields.hidden) put("hidden", JsonPrimitive(true))
        settings.forEach { (key, value) -> put(key, value) }
        put("system_prompt", JsonPrimitive(fields.systemPrompt))
    }
}

/** Settings text as a JSON object, or the problem with it. */
fun parseSettings(text: String): JsonObject {
    val value = try {
        Json.parseToJsonElement(text)
    } catch (e: IllegalArgumentException) {
        throw RoleEditProblem("Settings are not valid JSON. ${jsonProblem(e)}")
    }
    return value as? JsonObject ?: throw RoleEditProblem("Settings must be a JSON object.")
}

/** The first line of a JSON parser's message, which says what it met and where. */
internal fun jsonProblem(e: Exception): String =
    e.message.orEmpty().lineSequence().first().substringBefore(" at path").trim().let { if (it.endsWith('.')) it else "$it." }

/** Whether two settings texts hold the same settings, in whatever order. */
fun sameSettings(a: String, b: String): Boolean {
    val left = runCatching { Json.parseToJsonElement(a) }.getOrNull()
    val right = runCatching { Json.parseToJsonElement(b) }.getOrNull()
    // Objects compare by their entries, whatever their order.
    return if (left == null || right == null) a == b else left == right
}

private val prettyJson = Json {
    prettyPrint = true
    prettyPrintIndent = "  "
}
