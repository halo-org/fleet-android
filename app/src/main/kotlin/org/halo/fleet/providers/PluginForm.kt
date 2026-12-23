package org.halo.fleet.providers

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.failureMessage
import org.halo.fleet.form.FocusRequest

/**
 * How a provider of a plugin fares under a previewed upgrade, and when the
 * upgrade would change its grant, the choice to update its access with it.
 * The new access keeps the directories and workspace providers it has.
 */
@Stable
class ProviderChange(val entry: UpgradeEntry, private val stored: ProviderRecord?, names: List<String>, list: WorkspaceList = { emptyList() }) {
    /** Whether its access can be updated with the upgrade. */
    val offersUpdate: Boolean = changesGrant(entry, stored)

    /** How what it needs changes, when Fleet knows what it needed before. */
    val needs: AccessChanges? = entry.proposed?.let { proposed -> entry.current?.let { accessChanges(it, proposed) } }

    /** What it needs, for a provider whose earlier needs are not known. */
    val needed: List<AccessLine> = entry.proposed?.takeIf { entry.current == null }?.let(::accessLines).orEmpty()

    var update by mutableStateOf(false)

    private var choices = bindings(stored?.capabilities)

    /** The access it would have. */
    var next: JsonObject by mutableStateOf(grant(entry.proposed, choices))
        private set

    val choiceFields: ChoiceFields? = if (offersUpdate) {
        ChoiceFields(entry.proposed, next, names, list) { patch ->
            choices = choices.copy(
                mounts = choices.mounts + patch.mounts,
                workspaces = patch.workspaces ?: choices.workspaces,
                workspace = patch.workspace ?: choices.workspace,
            )
            next = grant(entry.proposed, choices)
        }
    } else {
        null
    }

    /** How the access it would have differs from what it has. */
    val changes: AccessChanges get() = accessChanges(stored?.capabilities, next)

    /** The access to give it, unless a mount still needs a directory, which takes focus. */
    fun toGrant(): JsonObject {
        choiceFields?.checkWorkspace()
        val missing = missingMounts(next).firstOrNull() ?: return next
        val field = choiceFields?.mount(missing)
        val problem = "Choose a server directory for $missing in ${entry.name}."
        field?.problem = "Choose a server directory for $missing."
        throw MissingDirectory(problem, field?.focus)
    }

    class MissingDirectory(message: String, val focus: FocusRequester?) : Exception(message)
}

/** A component Fleet checked, and what upgrading to it means for each provider. */
@Stable
class PluginCheck(val url: String, val preview: PluginPreview, val providers: List<ProviderRecord>, val changes: List<ProviderChange>)

/** How a submit of a plugin form ended. */
sealed interface PluginSubmit {
    /** The check is shown, and the form waits before it can install. */
    data object Checked : PluginSubmit

    data class Saved(val name: String) : PluginSubmit

    /** The plugin or a chosen provider changed elsewhere, as [message] says. */
    data class Conflict(val message: String) : PluginSubmit
}

/**
 * The form that adds a plugin, or upgrades [plugin]: it checks the
 * component at an address, then installs it. Any edit invalidates the check.
 * Use it from the main thread.
 */
@Stable
class PluginForm(val plugin: PluginRecord?, message: String? = null) {
    val upgrading: Boolean = plugin != null

    var name by mutableStateOf("")
        private set

    var url by mutableStateOf(plugin?.url.orEmpty())
        private set

    val nameFocus = FocusRequester()
    val urlFocus = FocusRequester()

    var checked: PluginCheck? by mutableStateOf(null)
        private set

    /** Whether the check is open to review, which a new check opens. */
    var reviewing by mutableStateOf(false)

    private var edits = 0

    var busy by mutableStateOf(false)
        private set

    var armed by mutableStateOf(true)
        private set

    var error: String? by mutableStateOf(message)
        private set

    var focusRequest: FocusRequest? by mutableStateOf(null)
        private set

    var disabled by mutableStateOf(false)

    var changed by mutableStateOf(false)
        private set

    val canSubmit: Boolean get() = !busy && armed && !disabled

    fun rename(text: String) = edit { name = text }

    fun editUrl(text: String) = edit { url = text }

    private fun edit(change: () -> Unit) {
        change()
        changed = true
        edits++
        checked = null
    }

    fun arm() {
        armed = true
    }

    fun disable(message: String) {
        disabled = true
        error = message
    }

    /** Checks the component, or once checked, installs or upgrades it with [send]. */
    suspend fun submit(send: Send): PluginSubmit? {
        if (!canSubmit) return null
        error = null
        try {
            if (!upgrading && !validName(name.trim())) {
                focusRequest = FocusRequest(nameFocus)
                throw FormProblem("Enter a plugin name of letters, digits, - and _.")
            }
            busy = true
            val check = checked
            return if (check == null) check(send) else save(send, check)
        } catch (e: CancellationException) {
            throw e
        } catch (e: FormProblem) {
            error = e.message
        } catch (e: ProviderChange.MissingDirectory) {
            e.focus?.let { focusRequest = FocusRequest(it) }
            error = e.message
        } catch (e: Exception) {
            error = failureMessage(e)
        } finally {
            busy = false
        }
        return null
    }

    private suspend fun check(send: Send): PluginSubmit? {
        val address = url.trim()
        if (!ADDRESS.matches(address)) {
            focusRequest = FocusRequest(urlFocus)
            throw FormProblem("Enter an HTTP or HTTPS URL, or an oci:// reference.")
        }
        val edits = edits
        // Listed first, so a provider changed after its listed version fails the upgrade.
        val providers = if (upgrading) listProviders(send) else emptyList()
        val preview = previewPlugin(send, address, plugin?.name)
        if (edits != this.edits) return null
        val names = providers.map { it.name }
        val changes = preview.providers.orEmpty().map { entry ->
            ProviderChange(entry, providers.find { it.name == entry.name }, names) { listWorkspaces(send) }
        }
        checked = PluginCheck(address, preview, providers, changes)
        reviewing = true
        armed = false
        return PluginSubmit.Checked
    }

    private suspend fun save(send: Send, check: PluginCheck): PluginSubmit? {
        val target = plugin?.name ?: name.trim()
        val chosen = check.changes.filter { it.update }.associate { it.entry.name to it.toGrant() }
        try {
            if (plugin != null) {
                upgradePlugin(send, target, check.url, check.preview.sha256, replacements(check.providers, chosen), plugin.version)
            } else {
                installPlugin(send, target, check.url, check.preview.sha256)
            }
        } catch (e: ApiError) {
            if (e.status == 412 && upgrading) return PluginSubmit.Conflict("${e.message}\nNothing was changed.")
            if (e.status == 412) throw FormProblem("A plugin named $target already exists. Nothing was changed.")
            if (e.status < 500) throw FormProblem("${e.message}\nNothing was changed.")
            throw writeProblem(e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw writeProblem(e)
        }
        return PluginSubmit.Saved(target)
    }

    private companion object {
        val ADDRESS = Regex("^(https?|oci)://\\S+$", RegexOption.IGNORE_CASE)
    }
}
