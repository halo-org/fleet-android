package org.halo.fleet.ui.roles

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonObject
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.api.failureMessage
import org.halo.fleet.roles.ProviderTools
import org.halo.fleet.roles.ToolLookup
import org.halo.fleet.roles.lookUpTools
import org.halo.fleet.roles.pathSegment
import org.halo.fleet.sync.FleetJson
import org.halo.fleet.sync.RoleSummary
import java.text.Collator

/** A page's content as it loads. */
@Immutable
sealed interface PageLoad<out T> {
    /** Loading, and [slow] once that has taken long enough to say so. */
    data class Loading(val slow: Boolean = false) : PageLoad<Nothing>

    /** It could not load, with Fleet's [detail] when that helps, or what it shows is [missing] and loading again cannot help. */
    data class Failed(val missing: Boolean, val detail: String?) : PageLoad<Nothing>

    data class Loaded<T>(val value: T) : PageLoad<T>
}

/**
 * Loads a page's content with [fetch], saying so only after [SLOW_MILLIS],
 * and why it did not load as [failure] says. Loading again keeps what was
 * loaded in view until the new content arrives, and keeps it if that fails.
 */
internal class PageLoader<T>(
    private val scope: CoroutineScope,
    private val failure: (Exception) -> PageLoad.Failed = { PageLoad.Failed(missing = false, failureMessage(it)) },
    private val fetch: suspend () -> T,
) {
    var state: PageLoad<T> by mutableStateOf(PageLoad.Loading())
        private set

    private var job: Job? = null

    fun load() {
        job?.cancel()
        val shown = state as? PageLoad.Loaded
        if (shown == null) state = PageLoad.Loading()
        job = scope.launch {
            val slow = if (shown == null) launch {
                delay(SLOW_MILLIS)
                state = PageLoad.Loading(slow = true)
            } else null
            state = try {
                PageLoad.Loaded(fetch())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                shown ?: failure(e)
            } finally {
                slow?.cancel()
            }
        }
    }

    private companion object {
        const val SLOW_MILLIS = 500L
    }
}

/** Every role, hidden ones included, sorted by title as the list shows them. */
class RoleListModel(private val read: suspend (path: String) -> ApiResponse) : ViewModel() {
    private val loader = PageLoader(viewModelScope, { roleLoadError(null, it) }) {
        val roles = FleetJson.decodeFromJsonElement(ListSerializer(RoleSummary.serializer()), read("/roles").data!!)
        sortedRoles(roles)
    }

    val state: PageLoad<List<RoleSummary>> get() = loader.state

    fun load() = loader.load()
}

/** Roles by title, or by name when there is none, in the order of the device's language. */
fun sortedRoles(roles: List<RoleSummary>): List<RoleSummary> {
    val collator = Collator.getInstance()
    return roles.sortedWith { a, b -> collator.compare(a.label, b.label) }
}

/**
 * A role's page, and what is open over it. Its tools and toolkits are
 * looked up when their details are first opened, each provider once for as
 * long as the page is in the back stack.
 */
class RolePageModel(private val name: String, private val read: suspend (path: String) -> ApiResponse) : ViewModel() {
    private val loader = PageLoader(viewModelScope, { roleLoadError(name, it) }) {
        val role = read("/roles/${pathSegment(name)}").data as JsonObject
        withContext(Dispatchers.Default) { RolePage(role) }
    }
    private val tools = ProviderTools(viewModelScope, read)

    val state: PageLoad<RolePage> get() = loader.state

    /** What is open over the page, outermost first: a section's page, a row's details or the prompt, by key. */
    var open: List<String> by mutableStateOf(emptyList())
        private set

    /** What providers said of tools and toolkits by name, or null while they are asked. */
    val lookups = mutableStateMapOf<ToolKey, ToolLookup?>()

    fun load() = loader.load()

    /** Opens what [key] names over what is open, looking up a tool or toolkit the first time. */
    fun open(key: String) {
        open = open + key
        val page = (state as? PageLoad.Loaded)?.value ?: return
        val row = page.sections.firstNotNullOfOrNull { section -> section.rows.find { it.key == key } }
        val lookUp = (row as? SelectionRow)?.lookUp ?: return
        if (lookUp in lookups) return
        lookups[lookUp] = null
        viewModelScope.launch { lookups[lookUp] = lookUpTools(tools::load, lookUp.kind, lookUp.name) }
    }

    /** Closes what was opened last. */
    fun close() {
        open = open.dropLast(1)
    }
}

/**
 * Why the role [name], or the role list when it is null, did not load. A
 * role that does not exist cannot be loaded or edited, so it is missing
 * rather than retried, and needs no more said.
 */
fun roleLoadError(name: String?, e: Exception): PageLoad.Failed =
    if (name != null && e is ApiError && e.status == 404) {
        PageLoad.Failed(missing = true, detail = null)
    } else {
        PageLoad.Failed(missing = false, failureMessage(e))
    }
