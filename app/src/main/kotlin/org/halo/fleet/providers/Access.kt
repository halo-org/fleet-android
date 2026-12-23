package org.halo.fleet.providers

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.halo.fleet.roles.jsonProblem

/** A plain phrase for one grant, and whether it gives high-risk access. */
data class AccessLine(val text: String, val risk: Boolean = false)

private val flags = mapOf(
    "blobs" to "Read and create attachments",
    "workers" to "Keep private workers between calls",
    "credentials" to "Read saved sign-ins for this provider",
    "agents" to "Create agents, message them and read their history",
    "tool_calls" to "Read and cancel the agent’s other tool calls",
)

private val TRUE = JsonPrimitive(true)
private val READ = JsonPrimitive("read")

/** Plain phrases for a provider's capabilities or a plugin's requirements, one per grant. */
fun accessLines(capabilities: JsonObject?): List<AccessLine> =
    capabilities.orEmpty().flatMap { (key, value) -> if (value.isNothing()) emptyList() else access(key, value) }

private fun access(key: String, value: JsonElement): List<AccessLine> {
    if (key == "workspace" && (value == TRUE || value is JsonObject)) {
        val target = (value as? JsonObject)?.get("name")?.let(::words) ?: "a provider workspace"
        return listOf(AccessLine("Run commands and access files and credentials in $target", risk = true))
    }
    if (key in flags && value == TRUE) return listOf(AccessLine(flags.getValue(key)))
    if (value is JsonArray) {
        if (key == "http" && value.all { it.isString }) return value.map { AccessLine("Send requests to ${it.string}") }
        if (key == "websockets" && value.all { it.isString }) return value.map { AccessLine("Open WebSockets to ${it.string}") }
        if (key == "filesystem" && value.all { it is JsonObject }) return value.map { mount(it as JsonObject) }
        if (key == "process" && value.all { it is JsonObject }) return value.map { command(it as JsonObject) }
        if (key == "workspaces" && value.all { it.isString }) return value.map { AccessLine("Use workspaces from ${it.string}") }
    }
    return listOf(
        when {
            key == "process" && value == TRUE -> AccessLine("Run any program on the server", risk = true)
            key == "workspaces" && value == TRUE -> AccessLine("Use workspaces")
            key == "roles" && value == TRUE -> AccessLine("Read and write roles", risk = true)
            key == "roles" && value == READ -> AccessLine("Read roles")
            // Agents follow the skills they load, so writing one changes what those agents do.
            key == "skills" && value == TRUE -> AccessLine("Read and write skills", risk = true)
            key == "skills" && value == READ -> AccessLine("Read skills")
            key == "registry" && value == TRUE -> AccessLine("Manage plugins and providers, with full control of Fleet", risk = true)
            key == "registry" && value == READ -> AccessLine("View plugins and providers")
            else -> AccessLine("$key: $value")
        },
    )
}

/** One part of an access summary, and whether it gives high-risk access. */
data class AccessPart(val text: String, val risk: Boolean = false)

/**
 * A provider's access in a few words, a part to each kind of grant, such
 * as “Runs programs · 2 directories”. The parts keep the order of the
 * grants, and high-risk ones are marked, as their lines are.
 */
fun accessSummary(capabilities: JsonObject?): List<AccessPart> =
    capabilities.orEmpty().mapNotNull { (key, value) -> if (value.isNothing()) null else summaryPart(key, value) }.distinct()

private fun summaryPart(key: String, value: JsonElement): AccessPart {
    val count = (value as? JsonArray)?.size
    return when {
        key == "process" && value == TRUE -> AccessPart("Runs any program", risk = true)
        key == "process" -> AccessPart(if (count == 1) "Runs a program" else "Runs programs")
        key == "http" && count != null -> AccessPart(if (count == 1) "1 web address" else "$count web addresses")
        key == "websockets" && count != null -> AccessPart(if (count == 1) "1 WebSocket address" else "$count WebSocket addresses")
        key == "filesystem" && count != null -> AccessPart(if (count == 1) "1 directory" else "$count directories")
        key == "workspace" -> AccessPart("Provider workspace", risk = true)
        key == "workspaces" -> AccessPart("Workspaces")
        key == "roles" && value == READ -> AccessPart("Reads roles")
        key == "roles" && value == TRUE -> AccessPart("Writes roles", risk = true)
        key == "skills" && value == READ -> AccessPart("Reads skills")
        key == "skills" && value == TRUE -> AccessPart("Writes skills", risk = true)
        key == "registry" && value == READ -> AccessPart("Views plugins")
        key == "registry" && value == TRUE -> AccessPart("Manages Fleet", risk = true)
        key == "blobs" && value == TRUE -> AccessPart("Attachments")
        key == "workers" && value == TRUE -> AccessPart("Workers")
        key == "credentials" && value == TRUE -> AccessPart("Sign-ins")
        key == "agents" && value == TRUE -> AccessPart("Agents")
        key == "tool_calls" && value == TRUE -> AccessPart("Other tool calls")
        else -> AccessPart(key)
    }
}

private fun mount(entry: JsonObject): AccessLine {
    val host = entry["host_path"]?.takeIf { it.truthy }?.let(::words) ?: "a directory"
    val readOnly = if (entry["read_only"].truthy) " read-only" else ""
    return AccessLine("Mount $host$readOnly at ${entry["guest_path"]?.let(::words) ?: "undefined"}")
}

private fun command(entry: JsonObject): AccessLine {
    val args = entry["args"] ?: JsonArray(emptyList())
    val env = entry["env"] ?: JsonArray(emptyList())
    val words = listOfNotNull(entry["program"] ?: JsonNull) + ((args as? JsonArray) ?: emptyList())
    if (args !is JsonArray || env !is JsonArray || !words.all { it.isString }) return AccessLine("process: $entry")
    val details = listOfNotNull(
        entry["cwd"]?.takeIf { it.truthy }?.let { "in ${quote(words(it))}" },
        env.takeIf { it.isNotEmpty() }?.let { list -> "setting ${list.joinToString(", ") { words(it) }}" },
        "with Fleet’s environment".takeIf { entry["inherit_env"].truthy },
    )
    val line = words.joinToString(" ") { quote(it.string!!) }
    return AccessLine("Run: $line${if (details.isEmpty()) "" else " (${details.joinToString(", ")})"}")
}

private val plainWord = Regex("^[\\w@%+=:./-]+$")

/** A word as a shell would need it: as it is when plain, and otherwise quoted as JSON. */
private fun quote(word: String) = if (plainWord.matches(word)) word else JsonPrimitive(word).toString()

/** The lines that differ between two grants, by their wording. */
data class AccessChanges(val added: List<AccessLine>, val removed: List<AccessLine>) {
    val none: Boolean get() = added.isEmpty() && removed.isEmpty()
}

fun accessChanges(before: JsonObject?, after: JsonObject?): AccessChanges {
    val from = accessLines(before)
    val to = accessLines(after)
    val (added, removed) = listChanges(from.map { it.text }, to.map { it.text })
    return AccessChanges(to.filter { it.text in added }, from.filter { it.text in removed })
}

/** What [after] has that [before] lacks, and what it no longer has. */
fun <T> listChanges(before: List<T>, after: List<T>): Pair<List<T>, List<T>> =
    after.filter { it !in before } to before.filter { it !in after }

/**
 * The parts of a grant only the user chooses: host directories by guest path,
 * and the providers whose workspaces may be used.
 */
data class Choices(val mounts: Map<String, String> = emptyMap(), val workspaces: List<String> = emptyList(), val workspace: JsonObject? = null)

fun bindings(capabilities: JsonObject?): Choices {
    val mounts = (capabilities?.get("filesystem") as? JsonArray).orEmpty()
        .filter { it is JsonObject && it["host_path"].truthy }
        .associate { entry -> words((entry as JsonObject)["guest_path"] ?: JsonNull) to words(entry.getValue("host_path")) }
    val workspaces = (capabilities?.get("workspaces") as? JsonArray).orEmpty().map(::words)
    return Choices(mounts, workspaces, capabilities?.get("workspace") as? JsonObject)
}

/** Capabilities filling in a plugin's requirements with the user's choices, without empty grants. */
fun grant(requirements: JsonObject? = null, choices: Choices = Choices()): JsonObject {
    val required = requirements.orEmpty()
    val capabilities = applyChoices(required, choices.mounts).toMutableMap()
    if (required["workspace"].isBoolean) capabilities.remove("workspace")
    choices.workspace?.let { capabilities["workspace"] = it }
    val workspaces = required["workspaces"]
    if (workspaces.isBoolean) {
        capabilities["workspaces"] = if (workspaces == TRUE) JsonArray(choices.workspaces.map(::JsonPrimitive)) else JsonArray(emptyList())
    }
    return JsonObject(capabilities.filterValues { !it.isNothing() })
}

/** Sets chosen host directories by guest path and, when given, the workspace providers. */
fun applyChoices(capabilities: JsonObject, mounts: Map<String, String> = emptyMap(), workspaces: List<String>? = null, workspace: JsonObject? = null): JsonObject {
    val result = capabilities.toMutableMap()
    val filesystem = capabilities["filesystem"]
    if (filesystem is JsonArray) {
        result["filesystem"] = JsonArray(
            filesystem.map { entry ->
                val guest = (entry as? JsonObject)?.get("guest_path")?.let(::words)
                if (entry !is JsonObject || guest == null || guest !in mounts) return@map entry
                val host = mounts.getValue(guest)
                buildJsonObject {
                    if (host.isNotEmpty()) put("host_path", JsonPrimitive(host))
                    entry.forEach { (key, value) -> if (key != "host_path") put(key, value) }
                }
            },
        )
    }
    if (workspace != null) result["workspace"] = workspace
    if (workspaces != null) result["workspaces"] = JsonArray(workspaces.map(::JsonPrimitive))
    return JsonObject(result)
}

/** Guest paths of mounts that have no host directory yet. */
fun missingMounts(capabilities: JsonObject): List<String> =
    (capabilities["filesystem"] as? JsonArray).orEmpty()
        .filter { it is JsonObject && !it["host_path"].truthy }
        .map { words((it as JsonObject)["guest_path"] ?: JsonNull) }

/** Whether two grants allow the same access, ignoring empty grants and key order. */
fun sameGrant(a: JsonObject?, b: JsonObject?): Boolean = canonical(grant(a)) == canonical(grant(b))

private fun canonical(value: JsonElement): String = when (value) {
    is JsonArray -> value.joinToString(",", "[", "]", transform = ::canonical)
    is JsonObject -> value.keys.sorted().joinToString(",", "{", "}") { "${JsonPrimitive(it)}:${canonical(value.getValue(it))}" }
    is JsonPrimitive -> value.toString()
}

/**
 * Whether a plugin upgrade's requirements would change what a stored provider
 * is granted, so its access can be updated with the upgrade.
 */
fun changesGrant(entry: UpgradeEntry, stored: ProviderRecord?): Boolean {
    val proposed = entry.proposed
    if (stored == null || !stored.readable || entry.error != null || proposed == null) return false
    val choices = bindings(stored.capabilities)
    val unchosen = (proposed["workspaces"] == TRUE && choices.workspaces.isEmpty()) ||
        (proposed["workspace"] == TRUE && choices.workspace == null)
    return unchosen || !sameGrant(stored.capabilities, grant(proposed, choices))
}

/**
 * The `providers` of a plugin upgrade: new access for each chosen provider, at
 * the version it was listed with. Fleet keeps their config.
 */
fun replacements(providers: List<ProviderRecord>, chosen: Map<String, JsonObject>): JsonObject = buildJsonObject {
    for (provider in providers) {
        val capabilities = chosen[provider.name] ?: continue
        put(
            provider.name,
            buildJsonObject {
                provider.version?.let { put("version", JsonPrimitive(it)) }
                put("capabilities", capabilities)
            },
        )
    }
}

/** A problem with what was entered, said as the form shows it. */
class FormProblem(message: String) : Exception(message)

/** Parses the access JSON field. Empty text is no access. */
fun parseCapabilities(text: String): JsonObject {
    val value = try {
        Json.parseToJsonElement(text.ifEmpty { "{}" })
    } catch (e: IllegalArgumentException) {
        throw FormProblem("Access is not valid JSON. ${jsonProblem(e)}")
    }
    return value as? JsonObject ?: throw FormProblem("Access must be a JSON object.")
}

/** Names of plugins and providers: ASCII letters, digits, - and _. */
fun validName(name: String): Boolean = NAME.matches(name)

private val NAME = Regex("^[A-Za-z0-9_-]+$")

// JSON values read as JavaScript reads them.

private fun JsonElement.isNothing() = this == JsonPrimitive(false) || this is JsonNull || (this is JsonArray && isEmpty())

private val JsonElement?.isString: Boolean get() = this is JsonPrimitive && this !is JsonNull && isString

private val JsonElement?.isBoolean: Boolean get() = this is JsonPrimitive && !isString && (content == "true" || content == "false")

private val JsonElement.string: String? get() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private val JsonElement?.truthy: Boolean
    get() = when (this) {
        null, JsonNull -> false
        is JsonPrimitive -> when {
            isString -> content.isNotEmpty()
            content == "true" -> true
            content == "false" -> false
            else -> content.toDoubleOrNull().let { it != null && it != 0.0 && !it.isNaN() }
        }
        else -> true
    }

/** A value as JavaScript's `String` writes it in a sentence: text as it is, anything else as JSON. */
private fun words(value: JsonElement): String = value.string ?: value.toString()

private fun JsonObject?.orEmpty(): JsonObject = this ?: JsonObject(emptyMap())
