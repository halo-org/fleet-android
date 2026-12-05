package org.halo.fleet.ui.roles

import androidx.compose.runtime.Immutable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.halo.fleet.form.preview
import org.halo.fleet.form.schemaSummary
import org.halo.fleet.roles.SelectionKind
import org.halo.fleet.roles.objectAt
import org.halo.fleet.roles.string
import org.halo.fleet.roles.targetPath
import org.halo.fleet.roles.targetValue
import org.halo.fleet.ui.conversation.MarkdownBlock
import org.halo.fleet.ui.conversation.parseMarkdown
import org.halo.fleet.ui.trace.briefValue
import org.halo.fleet.ui.trace.compactText
import org.halo.fleet.ui.trace.isBlock

/** A role as `GET /roles/{name}` gives it, laid out as its page shows it. Making one parses its prompt, so do it off the main thread. */
@Immutable
class RolePage(val role: JsonObject) {
    val name: String = role.string("name").orEmpty()
    val title: String = role.string("title")?.ifEmpty { null } ?: name
    val description: String? = role.string("description")?.ifEmpty { null }
    val hidden: Boolean = (role["hidden"] as? JsonPrimitive)?.content == "true"
    val systemPrompt: String = role.string("system_prompt").orEmpty()
    val promptBlocks: List<MarkdownBlock> = parseMarkdown(systemPrompt, literal = true)

    val promptPreview: String = preview(systemPrompt)
    val sections: List<RoleSection> = roleSections(role)
}

enum class SectionKind { Model, Tools, Toolkits, Workspace, Parameters, Compaction }

/** A section of a role's page. A section with no rows says it is empty. */
@Immutable
data class RoleSection(val kind: SectionKind, val rows: List<RoleRow>)

/** A row of a role's page. A row with details opens to show them. */
@Immutable
sealed interface RoleRow {
    /** Unique on the page, for keys and for which rows are open. */
    val key: String

    val opens: Boolean
}

/**
 * A model, tool, toolkit or workspace by the one [name] the role knows it
 * by. Opening it shows what its provider says of it, when it has a
 * [lookUp], then its other names as [facts] and its configuration. A tool
 * or toolkit the role hides from the model is [hidden].
 */
data class SelectionRow(
    override val key: String,
    val name: String,
    val facts: List<Pair<String, String>>,
    val config: JsonObject,
    val lookUp: ToolKey?,
    val hidden: Boolean = false,
) : RoleRow {
    val settings: Int get() = config.size
    override val opens: Boolean get() = lookUp != null || facts.isNotEmpty() || config.isNotEmpty()
}

/** Which tool or toolkit a row asks its provider about, by the name the role gives. */
data class ToolKey(val kind: SelectionKind, val name: String)

/**
 * A parameter by its [label], with where it points and the value set there,
 * in short when it is long. Opening it shows the rest.
 */
data class ParameterRow(
    override val key: String,
    val label: String,
    val path: String,
    /** The value in a line, or null when the role sets none. */
    val brief: String?,
    val description: String?,
    /** The parameter's name, when its label is a title. */
    val name: String?,
    /** What it accepts, in words, when the schema can be put in words. */
    val accepts: String?,
    /** The whole schema, when it cannot. */
    val schema: JsonElement?,
    /** The whole value, when it is too long for the line. */
    val value: JsonElement?,
) : RoleRow {
    override val opens: Boolean get() = description != null || name != null || accepts != null || schema != null || value != null
}

/** A plain setting, such as a compaction threshold, with its [value] beside it or its [text] below it. */
data class PlainRow(override val key: String, val label: String, val value: String? = null, val text: String? = null) : RoleRow {
    override val opens: Boolean get() = false
}

/** The sections a role's page shows, in order. Tools are always shown, the rest when the role has them. */
fun roleSections(role: JsonObject): List<RoleSection> = buildList {
    val model = role.objectAt("model")
    add(RoleSection(SectionKind.Model, listOf(SelectionRow("model", model?.string("name").orEmpty(), emptyList(), model.config(), null))))
    val tools = role.objectAt("tools").orEmpty()
    add(RoleSection(SectionKind.Tools, tools.map { (alias, value) -> selection("tool", SelectionKind.Tool, alias, value) }))
    val toolkits = role.objectAt("toolkits").orEmpty()
    if (toolkits.isNotEmpty()) {
        add(RoleSection(SectionKind.Toolkits, toolkits.map { (alias, value) -> selection("toolkit", SelectionKind.Toolkit, alias, value) }))
    }
    role.objectAt("workspace")?.let { workspace ->
        val id = workspace.string("id")?.ifEmpty { null }
        val facts = if (id != null) listOf("ID" to id) else emptyList()
        add(RoleSection(SectionKind.Workspace, listOf(SelectionRow("workspace", workspace.string("name").orEmpty(), facts, workspace.config(), null))))
    }
    val parameters = role.objectAt("parameters").orEmpty()
    if (parameters.isNotEmpty()) {
        add(RoleSection(SectionKind.Parameters, parameters.map { (name, value) -> parameter(role, name, value as? JsonObject ?: JsonObject(emptyMap())) }))
    }
    role.objectAt("compaction")?.let { compaction ->
        val rows = buildList {
            compaction["threshold"]?.let { add(PlainRow("compaction.threshold", "Threshold", value = briefValue(it))) }
            compaction["instructions"]?.let { add(PlainRow("compaction.instructions", "Instructions", text = briefText(it))) }
        }
        add(RoleSection(SectionKind.Compaction, rows))
    }
}

private fun selection(prefix: String, kind: SelectionKind, alias: String, value: JsonElement): SelectionRow {
    val selection = value as? JsonObject
    val name = selection?.string("name").orEmpty()
    val label = if (kind == SelectionKind.Tool) "Tool" else "Toolkit"
    val hidden = (selection?.get("hidden") as? JsonPrimitive)?.content == "true"
    return SelectionRow("$prefix:$alias", alias, listOf(label to name), selection.config(), ToolKey(kind, name), hidden)
}

private fun parameter(role: JsonObject, name: String, parameter: JsonObject): ParameterRow {
    val target = parameter.objectAt("target") ?: JsonObject(emptyMap())
    val value = targetValue(role, target)
    val block = value != null && value.isBlock()
    val title = parameter.string("title")?.ifEmpty { null }
    val schema = parameter["schema"]
    // A schema this cannot put in words is shown in full rather than in part.
    val accepts = (schema as? JsonObject)?.let(::schemaSummary)
    return ParameterRow(
        key = "parameter:$name",
        label = title ?: name,
        path = targetPath(target),
        brief = value?.let { if (block) compactText(briefValue(it), BRIEF_LENGTH) else briefValue(it) },
        description = parameter.string("description")?.ifEmpty { null },
        name = name.takeIf { title != null },
        accepts = accepts,
        schema = schema.takeIf { it != null && accepts == null },
        value = value.takeIf { block },
    )
}

private fun JsonObject?.config(): JsonObject = this?.get("config") as? JsonObject ?: JsonObject(emptyMap())

private fun briefText(value: JsonElement): String = (value as? JsonPrimitive)?.takeIf { it.isString }?.content ?: value.toString()

private const val BRIEF_LENGTH = 48
