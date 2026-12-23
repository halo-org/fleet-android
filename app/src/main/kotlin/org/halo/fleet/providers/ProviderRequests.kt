package org.halo.fleet.providers

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.api.failureMessage
import org.halo.fleet.roles.pathSegment
import org.halo.fleet.sync.FleetJson
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * One request to Fleet, sent once. [version] sends `If-Match` and [create]
 * sends `If-None-Match: *`, which guard these writes instead of an
 * idempotency key, as in Fleet Web.
 */
data class FleetRequest(
    val path: String,
    val method: String = "GET",
    val body: JsonElement? = null,
    val version: String? = null,
    val create: Boolean = false,
    val timeout: Duration = 15.seconds,
)

typealias Send = suspend (FleetRequest) -> ApiResponse

/** Reads the providers, their connections and the plugins together. */
suspend fun loadLists(send: Send): RegistryLists = coroutineScope {
    val providers = async { listProviders(send) }
    val connections = async { decode(ListSerializer(Connection.serializer()), send(FleetRequest("/connections"))) }
    val plugins = async { runCatching { listPlugins(send) } }
    val listed = plugins.await()
    RegistryLists(
        providers = providers.await(),
        connections = connections.await(),
        plugins = listed.getOrNull(),
        warning = listed.exceptionOrNull()?.let { "Could not load plugins. ${failureMessage(it)}" },
    )
}

suspend fun listProviders(send: Send): List<ProviderRecord> =
    decode(ListSerializer(ProviderRecord.serializer()), send(FleetRequest("/providers")))

/** Lists plugins, or returns null when Fleet cannot manage them. */
suspend fun listPlugins(send: Send): List<PluginRecord>? = try {
    decode(ListSerializer(PluginRecord.serializer()), send(FleetRequest("/plugins")))
} catch (e: ApiError) {
    if (e.status == 404) null else throw e
}

/** What `POST /provider-previews` says a config needs, or null when the plugin does not say. */
suspend fun previewProvider(send: Send, plugin: String, config: JsonObject, name: String?): JsonObject? {
    val body = buildJsonObject {
        put("plugin", JsonPrimitive(plugin))
        put("config", config)
        name?.let { put("name", JsonPrimitive(it)) }
    }
    val answer = send(FleetRequest("/provider-previews", "POST", body, timeout = PREVIEW_TIMEOUT)).data as? JsonObject
    return answer?.get("requirements") as? JsonObject
}

/** Creates the provider [name], or replaces it at [version] when one is given. */
suspend fun saveProvider(send: Send, name: String, plugin: String, config: JsonObject, capabilities: JsonObject, version: String?) {
    val body = buildJsonObject {
        put("plugin", JsonPrimitive(plugin))
        put("config", config)
        put("capabilities", capabilities)
    }
    send(FleetRequest(providerPath(name), "PUT", body, version = version, create = version == null, timeout = PREVIEW_TIMEOUT))
}

suspend fun deleteProvider(send: Send, name: String, version: String?) {
    send(FleetRequest(providerPath(name), "DELETE", version = version))
}

/** A component Fleet downloaded and described, with what each provider of the plugin [PluginPreview] was asked about needs. */
@Immutable
@Serializable
data class PluginPreview(
    val sha256: String,
    val imports: List<String> = emptyList(),
    val providers: List<UpgradeEntry>? = null,
)

/**
 * A stored provider's requirements under the plugin as it is ([current]) and
 * under the previewed component ([proposed]), or the [error] the component
 * gave for its config.
 */
@Immutable
@Serializable
data class UpgradeEntry(
    val name: String,
    val current: JsonObject? = null,
    val proposed: JsonObject? = null,
    val error: String? = null,
)

/** Asks Fleet to download and describe the component at [url], with the providers of the plugin [name] when given. */
suspend fun previewPlugin(send: Send, url: String, name: String?): PluginPreview {
    val body = buildJsonObject {
        put("url", JsonPrimitive(url))
        name?.let { put("name", JsonPrimitive(it)) }
    }
    return decode(PluginPreview.serializer(), send(FleetRequest("/plugin-previews", "POST", body, timeout = DOWNLOAD_TIMEOUT)))
}

suspend fun installPlugin(send: Send, name: String, url: String, sha256: String) {
    val body = buildJsonObject {
        put("url", JsonPrimitive(url))
        put("sha256", JsonPrimitive(sha256))
    }
    send(FleetRequest(pluginPath(name), "PUT", body, create = true, timeout = DOWNLOAD_TIMEOUT))
}

/** Upgrades the plugin at [version], replacing the access of the [providers] it names. */
suspend fun upgradePlugin(send: Send, name: String, url: String, sha256: String, providers: JsonObject, version: String?) {
    val body = buildJsonObject {
        put("url", JsonPrimitive(url))
        put("sha256", JsonPrimitive(sha256))
        if (providers.isNotEmpty()) put("providers", providers)
    }
    send(FleetRequest(pluginPath(name), "PUT", body, version = version, timeout = DOWNLOAD_TIMEOUT))
}

suspend fun removePlugin(send: Send, name: String, version: String?) {
    send(FleetRequest(pluginPath(name), "DELETE", version = version))
}

private fun providerPath(name: String) = "/providers/${pathSegment(name)}"

private fun pluginPath(name: String) = "/plugins/${pathSegment(name)}"

private fun <T> decode(serializer: kotlinx.serialization.KSerializer<T>, response: ApiResponse): T =
    FleetJson.decodeFromJsonElement(serializer, response.data ?: JsonObject(emptyMap()))

// Fleet asks a plugin for requirements and loads the provider, each with ten seconds.
private val PREVIEW_TIMEOUT = 1.minutes

// Fleet downloads and compiles a component.
private val DOWNLOAD_TIMEOUT = 3.minutes

/** A loaded backend's concrete default workspace, without opening it. */
@Serializable
data class WorkspaceOption(val name: String, val extensions: JsonObject)

typealias WorkspaceList = suspend () -> List<WorkspaceOption>

suspend fun listWorkspaces(send: Send): List<WorkspaceOption> = try {
    decode(ListSerializer(WorkspaceOption.serializer()), send(FleetRequest("/workspaces")))
} catch (e: ApiError) {
    if (e.status == 404) emptyList() else throw e
}
