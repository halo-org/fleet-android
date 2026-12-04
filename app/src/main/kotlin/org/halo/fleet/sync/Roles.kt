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
import org.halo.fleet.api.ApiResponse

/** A role as `GET /roles` lists it, reduced to what the app shows so far. */
@Serializable
data class RoleSummary(val name: String, val title: String? = null)

/**
 * The roles Fleet offers, read once per session. Until they load, or if they
 * cannot, roles are shown by name. Use it from the main thread.
 */
class Roles(
    private val read: suspend (path: String) -> ApiResponse,
    private val decoding: CoroutineDispatcher = Dispatchers.Default,
) {
    private val mutableTitles = MutableStateFlow<Map<String, String>>(emptyMap())
    private var loaded = false

    /** Role titles by name, hidden roles included. */
    val titles: StateFlow<Map<String, String>> = mutableTitles.asStateFlow()

    /** Reads the roles unless they have been read. A failure is left for the next call. */
    suspend fun load() {
        if (loaded) return
        val response = try {
            read("/roles")
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return
        }
        val roles = withContext(decoding) {
            runCatching { FleetJson.decodeFromJsonElement(ListSerializer(RoleSummary.serializer()), response.data!!) }
        }.getOrNull() ?: return
        mutableTitles.value = roles.associate { it.name to (it.title?.takeIf(String::isNotEmpty) ?: it.name) }
        loaded = true
    }
}

/** A role's title, or its name when the title is not known. */
fun Map<String, String>.roleTitle(name: String): String = this[name] ?: name
