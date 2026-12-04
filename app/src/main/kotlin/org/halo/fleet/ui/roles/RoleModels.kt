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

    /** It could not load, or Fleet has [notFound] it, with Fleet's [detail] when that helps. */
    data class Failed(val notFound: Boolean, val detail: String?) : PageLoad<Nothing>

    data class Loaded<T>(val value: T) : PageLoad<T>
}

/**
 * Loads a page's content with [fetch], saying so only after [SLOW_MILLIS].
 * Loading again keeps what was loaded in view until the new content arrives,
 * and keeps it if that fails.
 */
internal class PageLoader<T>(
    private val scope: CoroutineScope,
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
                shown ?: failed(e)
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
    private val loader = PageLoader(viewModelScope) {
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
 * A role's page. Its tools and toolkits are looked up when their rows are
 * first opened, each provider once for as long as the page is in the back
 * stack.
 */
class RolePageModel(private val name: String, private val read: suspend (path: String) -> ApiResponse) : ViewModel() {
    private val loader = PageLoader(viewModelScope) {
        val role = read("/roles/${pathSegment(name)}").data as JsonObject
        withContext(Dispatchers.Default) { RolePage(role) }
    }
    private val tools = ProviderTools(viewModelScope, read)

    val state: PageLoad<RolePage> get() = loader.state

    /** The rows that are open, by key. */
    val open = mutableStateMapOf<String, Boolean>()

    /** What providers said of tools and toolkits by name, or null while they are asked. */
    val lookups = mutableStateMapOf<ToolKey, ToolLookup?>()

    fun load() = loader.load()

    fun toggle(row: RoleRow) {
        val opening = open[row.key] != true
        open[row.key] = opening
        val key = (row as? SelectionRow)?.lookUp ?: return
        if (!opening || key in lookups) return
        lookups[key] = null
        viewModelScope.launch { lookups[key] = lookUpTools(tools::load, key.kind, key.name) }
    }
}

/** A failed load. A missing role needs no more said. */
internal fun failed(e: Exception): PageLoad.Failed =
    if (e is ApiError && e.status == 404) PageLoad.Failed(notFound = true, detail = null) else PageLoad.Failed(notFound = false, failureMessage(e))
