package org.halo.fleet.ui.providers

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.failureMessage
import org.halo.fleet.providers.Connection
import org.halo.fleet.providers.PluginForm
import org.halo.fleet.providers.PluginRecord
import org.halo.fleet.providers.PluginSubmit
import org.halo.fleet.providers.ProviderForm
import org.halo.fleet.providers.ProviderRecord
import org.halo.fleet.providers.ProviderRegistry
import org.halo.fleet.providers.ProviderSubmit
import org.halo.fleet.providers.RegistryLists
import org.halo.fleet.providers.SignInMethod
import org.halo.fleet.providers.deleteProvider
import org.halo.fleet.providers.removePlugin
import org.halo.fleet.ui.Destination

/** Where a provider page goes next, with a [notice] for the page it opens. */
sealed interface ProviderExit {
    /** Back to [destination] when it is the page below, and otherwise in place of this page. */
    data class Leave(val destination: Destination, val notice: String? = null) : ProviderExit

    /** To [destination] in place of this page, as a new provider opens on its own page. */
    data class Open(val destination: Destination) : ProviderExit
}

/**
 * The lists as one page loads them: “Loading…” once it is [slow], the
 * [failure] of a first load, and the [alert] the page shows above its
 * content. A failure after the lists have loaded becomes the alert, unless
 * the page is [quiet], as a form is once drawn.
 */
@Stable
class ListsLoad(
    private val registry: ProviderRegistry,
    private val scope: CoroutineScope,
    private val provider: String? = null,
    private val quiet: () -> Boolean = { false },
) {
    var alert: String? by mutableStateOf(null)

    var slow by mutableStateOf(false)
        private set

    var failure: String? by mutableStateOf(null)
        private set

    /** Whether this page's own load has finished, so what it lacks is missing rather than not loaded yet. */
    var loaded by mutableStateOf(false)
        private set

    private var job: Job? = null

    /** Shows the alert left for the page, and loads the lists again. */
    fun open() {
        registry.takeAlert(provider)?.let { alert = it }
        refresh()
    }

    /** Clears the alert as the page is left for another, so it is not shown on return. */
    fun leaving() {
        alert = null
    }

    fun refresh() {
        job?.cancel()
        failure = null
        job = scope.launch {
            val waiting = launch {
                delay(SLOW_MILLIS)
                slow = true
            }
            try {
                registry.refresh()
                loaded = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                when {
                    quiet() -> Unit
                    registry.lists != null -> if (alert == null) alert = failureMessage(e)
                    else -> failure = failureMessage(e)
                }
            } finally {
                waiting.cancel()
                slow = false
            }
        }
    }

    private companion object {
        const val SLOW_MILLIS = 500L
    }
}

/** A delete or removal awaiting confirmation, and how it went. */
@Stable
class Removal(val name: String, val version: String?, val plugin: Boolean, val workspace: Boolean = false) {
    var busy by mutableStateOf(false)
        internal set

    var message: String? by mutableStateOf(null)
        internal set
}

/**
 * A provider or plugin page: its load, and deleting the provider or removing
 * an installed plugin after confirmation. Writes run for the session, so
 * they finish even when the page is left.
 */
class RegistryPageModel(private val registry: ProviderRegistry, provider: String? = null) : ViewModel() {
    val load = ListsLoad(registry, viewModelScope, provider)

    var removal: Removal? by mutableStateOf(null)
        private set

    var exit: ProviderExit? by mutableStateOf(null)
        private set

    private val keyFields = HashMap<Pair<String, String>, TextFieldState>()

    /** The field an API key for [connection]'s [method] is typed into, kept while the lists refresh. */
    fun keyField(connection: Connection, method: SignInMethod): TextFieldState =
        keyFields.getOrPut(connection.id to method.name) { TextFieldState() }

    fun confirmDelete(provider: ProviderRecord) {
        removal = Removal(provider.name, provider.version, plugin = false, workspace = provider.capabilities?.get("workspace") != null)
    }

    fun confirmRemove(plugin: PluginRecord) {
        removal = Removal(plugin.name, plugin.version, plugin = true)
    }

    fun dismiss() {
        if (removal?.busy != true) removal = null
    }

    fun remove() {
        val removal = removal ?: return
        if (removal.busy) return
        removal.busy = true
        removal.message = null
        registry.launch {
            try {
                if (removal.plugin) removePlugin(registry.send, removal.name, removal.version)
                else deleteProvider(registry.send, removal.name, removal.version)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                removal.busy = false
                if (e !is ApiError || e.status != 412) {
                    removal.message = failureMessage(e)
                    return@launch
                }
                this@RegistryPageModel.removal = null
                val failed = try {
                    registry.refresh()
                    ""
                } catch (e: CancellationException) {
                    throw e
                } catch (failure: Exception) {
                    " Could not load the current version. ${failureMessage(failure)}"
                }
                val conflict = if (removal.plugin) "Check it before removing it." else "Check it before deleting it."
                val message = "${removal.name} changed elsewhere. $conflict$failed"
                if (removal.plugin) load.alert = message else registry.showFailure(removal.name, message)
                return@launch
            }
            this@RegistryPageModel.removal = null
            exit = ProviderExit.Leave(if (removal.plugin) Destination.Plugins else Destination.Providers)
        }
    }

    fun exited() {
        exit = null
    }
}

/**
 * The page that adds a provider, of [plugin] when one is given, or edits the
 * provider [name]. The form is drawn once from the first lists that have
 * what it needs, and later lists leave it as it is.
 */
class ProviderFormModel(private val registry: ProviderRegistry, private val name: String?, private val plugin: String?) : ViewModel() {
    var form: ProviderForm? by mutableStateOf(null)
        private set

    /** Why the page has no form. */
    var missing: String? by mutableStateOf(null)
        private set

    var exit: ProviderExit? by mutableStateOf(null)
        private set

    val load = ListsLoad(registry, viewModelScope, quiet = { form != null })

    private var cleared = false

    /** The page this form was opened from, which it returns to. */
    val opener: Destination = when {
        name != null -> Destination.Provider(name)
        plugin != null -> Destination.Plugin(plugin)
        else -> Destination.Providers
    }

    /** Draws the form from [lists], once they have what it needs or this page's load has finished. */
    fun draw(lists: RegistryLists) {
        val form = form
        if (form != null) {
            // A form drawn from earlier lists can't be sent once Fleet says it can't manage plugins.
            if (lists.unmanageable) form.disable(UNMANAGED)
            return
        }
        val provider = name?.let(lists::provider)
        if (name != null && provider == null && !load.loaded) return
        missing = when {
            !lists.managed -> UNMANAGED
            name != null && provider?.readable != true -> "This provider can’t be edited."
            plugin != null && lists.plugins!!.find { it.name == plugin }?.loaded != true ->
                "$plugin isn’t loaded, so it can’t have new providers."
            else -> null
        }
        if (missing == null) this.form = newForm(lists, provider, null)
    }

    private fun newForm(lists: RegistryLists, provider: ProviderRecord?, message: String?) =
        ProviderForm(provider, lists.plugins.orEmpty(), lists.providers.map { it.name }, plugin, message)

    fun submit() {
        val form = form ?: return
        registry.launch {
            when (val outcome = form.submit(registry.send)) {
                ProviderSubmit.Reviewed -> {
                    delay(ARM_MILLIS)
                    form.arm()
                }
                is ProviderSubmit.Saved -> when {
                    cleared || this@ProviderFormModel.form !== form -> registry.refreshLater()
                    form.editing -> exit = ProviderExit.Leave(opener)
                    else -> exit = ProviderExit.Open(Destination.Provider(outcome.name))
                }
                ProviderSubmit.Conflict -> reload(form, form.provider!!.name)
                null -> Unit
            }
        }
    }

    /** Reloads after a conflict, and acts only if [form] is still open once the lists are newest. */
    private suspend fun reload(form: ProviderForm, name: String) {
        val lists = try {
            registry.refresh()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (showing(form)) exit = ProviderExit.Leave(Destination.Provider(name), failureMessage(e))
            return
        }
        if (!showing(form)) return
        val provider = lists.provider(name)
        when {
            !lists.managed -> exit = ProviderExit.Leave(Destination.Provider(name))
            provider?.readable == true ->
                this.form = newForm(lists, provider, "This provider changed elsewhere and was reloaded. Review it and save again.")
            provider != null -> exit = ProviderExit.Leave(Destination.Provider(name), "$name changed elsewhere and can’t be read.")
            else -> exit = ProviderExit.Leave(Destination.Providers, "$name was deleted elsewhere.")
        }
    }

    private fun showing(form: ProviderForm) = !cleared && this.form === form

    fun exited() {
        exit = null
    }

    override fun onCleared() {
        cleared = true
    }
}

/**
 * The page that adds a plugin, or upgrades the installed plugin [name]. The
 * form is drawn once from the first lists, and later lists leave it as it is.
 */
class PluginFormModel(private val registry: ProviderRegistry, private val name: String?) : ViewModel() {
    var form: PluginForm? by mutableStateOf(null)
        private set

    var missing: String? by mutableStateOf(null)
        private set

    var exit: ProviderExit? by mutableStateOf(null)
        private set

    val load = ListsLoad(registry, viewModelScope, quiet = { form != null })

    private var cleared = false

    val opener: Destination = name?.let { Destination.Plugin(it) } ?: Destination.Plugins

    fun draw(lists: RegistryLists) {
        val form = form
        if (form != null) {
            if (lists.unmanageable) form.disable(UNMANAGED)
            return
        }
        val plugin = name?.let { lists.group(it)?.plugin }
        if (name != null && lists.plugins?.any { it.name == name } != true && !load.loaded) return
        missing = when {
            !lists.managed -> UNMANAGED
            name != null && plugin?.installed != true -> "Only installed plugins can be upgraded."
            else -> null
        }
        if (missing == null) this.form = PluginForm(plugin)
    }

    fun submit() {
        val form = form ?: return
        registry.launch {
            when (val outcome = form.submit(registry.send)) {
                PluginSubmit.Checked -> {
                    delay(ARM_MILLIS)
                    form.arm()
                }
                is PluginSubmit.Saved -> when {
                    !showing(form) -> registry.refreshLater()
                    form.upgrading -> exit = ProviderExit.Leave(opener)
                    else -> exit = ProviderExit.Open(Destination.Plugin(outcome.name))
                }
                is PluginSubmit.Conflict -> reload(form, form.plugin!!.name, outcome.message)
                null -> Unit
            }
        }
    }

    private suspend fun reload(form: PluginForm, name: String, message: String) {
        val lists = try {
            registry.refresh()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (showing(form)) exit = ProviderExit.Leave(Destination.Plugin(name), failureMessage(e))
            return
        }
        if (!showing(form)) return
        val plugin = lists.plugins?.find { it.name == name }
        when {
            plugin?.installed == true -> this.form = PluginForm(plugin, message)
            lists.managed -> exit = ProviderExit.Leave(Destination.Plugins, "$name was removed elsewhere.")
            else -> exit = ProviderExit.Leave(Destination.Plugin(name), message)
        }
    }

    private fun showing(form: PluginForm) = !cleared && this.form === form

    fun exited() {
        exit = null
    }

    override fun onCleared() {
        cleared = true
    }
}

internal const val UNMANAGED = "This Fleet can’t change plugins or providers."

// A review moves the submit button to a write, so a second tap meant for the first step must not reach it.
private const val ARM_MILLIS = 600L
