package org.halo.fleet.providers

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.halo.fleet.form.WorkspaceDraft
import org.halo.fleet.form.FocusRequest

/** A mount that needs a directory on the server, by its [guest] path. */
@Stable
class MountField(val guest: String, val readOnly: Boolean) {
    var text by mutableStateOf("")
        internal set

    /** Why it can't be saved yet, until it is edited. */
    var problem: String? by mutableStateOf(null)
        internal set

    val focus = FocusRequester()
}

/** A change to the choices: directories by guest path, and the chosen workspace providers when they changed. */
data class ChoicePatch(val mounts: Map<String, String> = emptyMap(), val workspaces: List<String>? = null, val workspace: JsonObject? = null)

/**
 * Fields for the parts of a grant only the user chooses: a directory for
 * each mount the [requirements] ask for, and the providers whose workspaces
 * may be used when they ask for workspaces. [onChange] hears each edit.
 */
@Stable
class ChoiceFields(requirements: JsonObject?, capabilities: JsonObject, names: List<String>, val list: WorkspaceList = { emptyList() }, private val onChange: (ChoicePatch) -> Unit) {
    val mounts: List<MountField> = (requirements?.get("filesystem") as? JsonArray).orEmpty()
        .filterIsInstance<JsonObject>()
        .map { MountField((it["guest_path"] as? JsonPrimitive)?.content.orEmpty(), (it["read_only"] as? JsonPrimitive)?.content == "true") }

    /** The providers to choose workspaces from, or null when none are asked for. */
    val workspaces: List<String>? = if (requirements?.get("workspaces") == JsonPrimitive(true)) {
        (names + bindings(capabilities).workspaces).distinct()
    } else {
        null
    }

    val workspaceDraft = WorkspaceDraft()

    val fixed = capabilities["workspace"] as? JsonObject
    val needsWorkspace = requirements?.get("workspace") == JsonPrimitive(true) || fixed != null
    var workspace by mutableStateOf<JsonObject?>(null)
        private set

    fun select(value: JsonObject) {
        workspace = value
        onChange(ChoicePatch(workspace = value))
    }

    fun checkWorkspace() {
        if (needsWorkspace && workspace == null) throw FormProblem("Choose a provider workspace.")
        if (fixed != null && fixed != workspace) throw FormProblem("The workspace is fixed until this provider is deleted.")
    }

    private val chosen = mutableStateListOf<String>()

    init {
        sync(capabilities)
    }

    fun isChosen(provider: String) = provider in chosen

    fun editMount(mount: MountField, text: String) {
        mount.text = text
        mount.problem = null
        onChange(ChoicePatch(mounts = mapOf(mount.guest to text.trim())))
    }

    fun choose(provider: String, on: Boolean) {
        if (on) chosen += provider else chosen -= provider
        onChange(ChoicePatch(workspaces = workspaces.orEmpty().filter { it in chosen }))
    }

    /** Shows the choices [capabilities] make. */
    fun sync(capabilities: JsonObject) {
        val choices = bindings(capabilities)
        workspace = choices.workspace
        for (mount in mounts) mount.text = choices.mounts[mount.guest].orEmpty()
        chosen.clear()
        chosen += workspaces.orEmpty().filter { it in choices.workspaces }
    }

    fun mount(guest: String): MountField? = mounts.find { it.guest == guest }
}

/**
 * The access a provider will be granted, from what Fleet said its config
 * needs. [requirements] is null when the plugin does not say, and the
 * review starts from the [current] grant. The JSON holds the exact
 * capabilities to grant, and stays in step with the choice fields both ways.
 */
@Stable
class AccessReview(val requirements: JsonObject?, val current: JsonObject?, private val editing: Boolean, names: List<String>, list: WorkspaceList = { emptyList() }) {
    private val initial: JsonObject = when {
        requirements != null -> grant(requirements, if (editing) bindings(current) else Choices())
        editing -> grant(current)
        else -> JsonObject(emptyMap())
    }

    var json by mutableStateOf(pretty(initial))
        private set

    /** Why the JSON cannot be read, while it cannot. */
    var problem: String? by mutableStateOf(null)
        private set

    /** The capabilities the JSON holds, or null while it cannot be read. */
    var capabilities: JsonObject? by mutableStateOf(initial)
        private set

    /** Whether the JSON is shown, for editing the capabilities directly. */
    var showJson by mutableStateOf(false)

    val jsonFocus = FocusRequester()

    /** Where focus should go: a directory that is missing, or the JSON. */
    var focusRequest: FocusRequest? by mutableStateOf(null)
        private set

    /** Whether the access was changed here. */
    var touched by mutableStateOf(false)
        private set

    val choices = ChoiceFields(requirements, initial, names, list) { patch ->
        touched = true
        read()?.let { json = pretty(applyChoices(it, patch.mounts, patch.workspaces, patch.workspace)) }
        read()
    }

    /** What the access adds to and removes from the [current] grant, when editing. */
    val changes: AccessChanges? get() = if (editing) capabilities?.let { accessChanges(current, it) } else null

    fun editJson(text: String) {
        touched = true
        json = text
        read()?.let(choices::sync)
    }

    private fun read(): JsonObject? = try {
        parseCapabilities(json).also {
            problem = null
            capabilities = it
        }
    } catch (e: FormProblem) {
        problem = e.message
        capabilities = null
        null
    }

    /**
     * The capabilities to grant. A mount without a directory is a problem,
     * which takes focus to its field or, without one, to the JSON.
     */
    fun toGrant(): JsonObject {
        val capabilities = parseCapabilities(json)
        choices.checkWorkspace()
        val missing = missingMounts(capabilities).firstOrNull() ?: return capabilities
        val field = choices.mount(missing)
        if (field == null) showJson = true
        focusRequest = FocusRequest(field?.focus ?: jsonFocus)
        val problem = "Choose a server directory for $missing."
        field?.problem = problem
        throw FormProblem(problem)
    }
}

private val prettyJson = Json {
    prettyPrint = true
    prettyPrintIndent = "  "
}

internal fun pretty(value: JsonObject): String = prettyJson.encodeToString(JsonObject.serializer(), value)
