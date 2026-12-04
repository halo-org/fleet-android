package org.halo.fleet.sync

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.halo.fleet.api.ApiResponse

/** A role as `GET /roles` lists it. */
@Serializable
data class RoleSummary(
    val name: String,
    val title: String? = null,
    val description: String? = null,
    val hidden: Boolean = false,
    /** Why the role cannot be used, when it cannot. */
    val error: JsonElement? = null,
    /** Parameter definitions by name, each with a `title`, `description`, `schema` and `default`. */
    val parameters: JsonObject = JsonObject(emptyMap()),
) {
    /** The title, or the name when there is none. */
    val label: String get() = title?.ifEmpty { null } ?: name
}

/** The role list as the app shows it. */
sealed interface RoleList {
    data object Loading : RoleList

    data object Failed : RoleList

    /** Every listed role, hidden ones included. */
    data class Loaded(val roles: List<RoleSummary>) : RoleList {
        /** The roles offered for new agents: not hidden and without an error. */
        val offered: List<RoleSummary> = roles.filter { !it.hidden && it.error == null }
    }
}

/**
 * The roles Fleet offers, read once per session. Until they load, or if they
 * cannot, roles are shown by name. Use it from the main thread.
 */
class Roles(
    private val read: suspend (path: String) -> ApiResponse,
    private val decoding: CoroutineDispatcher = Dispatchers.Default,
) {
    private val mutableList = MutableStateFlow<RoleList>(RoleList.Loading)
    private val mutableTitles = MutableStateFlow<Map<String, String>>(emptyMap())
    private var loading = false
    private var reads = 0

    val list: StateFlow<RoleList> = mutableList.asStateFlow()

    /** Role titles by name, hidden roles included. */
    val titles: StateFlow<Map<String, String>> = mutableTitles.asStateFlow()

    /** Reads the roles unless they have been read or are being read. A failure is left for the next call. */
    suspend fun load() {
        if (loading || mutableList.value is RoleList.Loaded) return
        loading = true
        mutableList.value = RoleList.Loading
        val read = ++reads
        try {
            val roles = readRoles()
            if (read == reads) show(roles)
        } finally {
            loading = false
            if (mutableList.value == RoleList.Loading) mutableList.value = RoleList.Failed
        }
    }

    /**
     * Reads the roles again after one was saved or deleted. The list shown
     * stays until the new one arrives, and stays if it cannot be read.
     */
    suspend fun refresh() {
        val read = ++reads
        val roles = readRoles()
        if (read == reads && (roles != null || mutableList.value !is RoleList.Loaded)) show(roles)
    }

    private fun show(roles: List<RoleSummary>?) {
        mutableList.value = roles?.let(RoleList::Loaded) ?: RoleList.Failed
        if (roles != null) mutableTitles.value = roles.associate { it.name to it.label }
    }

    private suspend fun readRoles(): List<RoleSummary>? {
        val response = try {
            read("/roles")
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }
        return withContext(decoding) {
            runCatching {
                FleetJson.decodeFromJsonElement(ListSerializer(RoleSummary.serializer()), response.data!!)
            }.getOrNull()
        }
    }
}

/** A role's title, or its name when the title is not known. */
fun Map<String, String>.roleTitle(name: String): String = this[name] ?: name
