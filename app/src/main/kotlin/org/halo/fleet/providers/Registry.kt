package org.halo.fleet.providers

import androidx.compose.runtime.Immutable
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.text.Collator

/**
 * A provider as `GET /providers` lists it. One whose record Fleet could not
 * read has no [plugin], [config] or [capabilities]. [config] is also left
 * out when the plugin has no schema.
 */
@Immutable
@Serializable
data class ProviderRecord(
    val name: String,
    val plugin: String? = null,
    val status: String? = null,
    val error: String? = null,
    val config: JsonObject? = null,
    val capabilities: JsonObject? = null,
    val version: String? = null,
) {
    /** Whether Fleet could read the stored record. Otherwise it has no plugin or access. */
    val readable: Boolean get() = plugin != null

    val failed: Boolean get() = status == FAILED
}

/** A bundled or installed plugin as `GET /plugins` lists it. */
@Immutable
@Serializable
data class PluginRecord(
    val name: String,
    val source: String? = null,
    val status: String? = null,
    val error: String? = null,
    val url: String? = null,
    val sha256: String? = null,
    val imports: List<String>? = null,
    val schema: JsonObject? = null,
    val version: String? = null,
) {
    val installed: Boolean get() = source == INSTALLED
    val bundled: Boolean get() = source == BUNDLED
    val loaded: Boolean get() = status == LOADED
    val failed: Boolean get() = status == FAILED

    /** The title its config schema gives, which names the kind of provider it makes, or its name. */
    val title: String get() = schemaText("title") ?: name

    /** What its config schema says it is, if anything. */
    val description: String? get() = schemaText("description")

    private fun schemaText(key: String): String? =
        (schema?.get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content?.lineSequence()?.firstOrNull()?.trim()?.ifEmpty { null }
}

/**
 * A provider's sign-in connection, as `GET /connections` lists it. Fleet
 * asks for [requestedScopes] when a service wants more access than the
 * current sign-in granted.
 */
@Immutable
@Serializable
data class Connection(
    val id: String,
    val provider: String,
    val title: String = "",
    val connected: Boolean = false,
    val email: String? = null,
    @SerialName("requested_scopes") val requestedScopes: List<String>? = null,
    val methods: List<SignInMethod> = emptyList(),
    val description: String? = null,
    @SerialName("manage_url") val manageUrl: String? = null,
)

/**
 * A way to sign in to a connection: an API key, or OAuth. An OAuth method
 * names a protected [resource] when Fleet discovers its sign-in server, and
 * [available] is false when that resource publishes no sign-in.
 */
@Immutable
@Serializable
data class SignInMethod(
    val name: String,
    val title: String = "",
    val kind: String,
    val available: Boolean? = null,
    val resource: String? = null,
    @SerialName("redirect_uri") val redirectUri: String? = null,
) {
    val oauth: Boolean get() = kind == OAUTH
    val apiKey: Boolean get() = kind == API_KEY
}

/** Whether a method can be used to sign in now: an API key, or OAuth unless Fleet says it is unavailable. */
val SignInMethod.offered: Boolean get() = apiKey || (oauth && available != false)

/**
 * A plugin's providers, with the plugin's entries in [plugins]: a bundled
 * entry first when it shadows an installed one. Providers Fleet could not
 * read have no plugin, and their group has a null [name].
 */
@Immutable
data class PluginGroup(val name: String?, val plugins: List<PluginRecord>, val providers: List<ProviderRecord>) {
    /** The plugin in use, which a bundled one is when it shadows an installed one. */
    val plugin: PluginRecord? get() = plugins.firstOrNull()
}

/**
 * Providers grouped by the plugin they use. Groups with providers come
 * first, then unused plugins, each by name, then the providers Fleet could
 * not read.
 */
fun providerGroups(providers: List<ProviderRecord>, plugins: List<PluginRecord> = emptyList()): List<PluginGroup> {
    val plugged = LinkedHashMap<String?, MutableList<PluginRecord>>()
    val used = LinkedHashMap<String?, MutableList<ProviderRecord>>()
    for (plugin in plugins) plugged.getOrPut(plugin.name) { mutableListOf() } += plugin
    for (provider in providers) used.getOrPut(if (provider.readable) provider.plugin else null) { mutableListOf() } += provider
    val collator = Collator.getInstance()
    val groups = (plugged.keys + used.keys).map { name ->
        PluginGroup(
            name,
            plugged[name].orEmpty().sortedBy { if (it.bundled) 0 else 1 },
            used[name].orEmpty().sortedWith { a, b -> collator.compare(a.name, b.name) },
        )
    }
    val byName = Comparator<PluginGroup> { a, b -> collator.compare(a.name, b.name) }
    val named = groups.filter { it.name != null }
    return named.filter { it.providers.isNotEmpty() }.sortedWith(byName) +
        named.filter { it.providers.isEmpty() }.sortedWith(byName) +
        groups.filter { it.name == null }
}

/** Whether a readable provider uses the plugin [name]. */
fun pluginInUse(name: String, providers: List<ProviderRecord>): Boolean = providers.any { it.readable && it.plugin == name }

/** What a provider's state needs: a fix when it failed, or a sign-in. */
enum class Attention { Failed, SignIn }

/** A short line on a provider's state, and the attention it needs, if any. */
@Immutable
data class ProviderStatus(val text: String, val attention: Attention? = null)

fun providerStatus(provider: ProviderRecord, connections: List<Connection>): ProviderStatus {
    if (provider.failed) return ProviderStatus("Failed to load", Attention.Failed)
    val own = connections.filter { it.provider == provider.name }
    fun named(connection: Connection, text: String) = if (own.size > 1) "${connection.title}: $text" else text
    for (connection in own) {
        if (connection.connected && !connection.requestedScopes.isNullOrEmpty()) {
            return ProviderStatus(named(connection, "Asks for more access"), Attention.SignIn)
        }
        if (!connection.connected && signInChoices(connection).methods.isNotEmpty()) {
            return ProviderStatus(named(connection, "Not signed in"), Attention.SignIn)
        }
    }
    val connected = own.filter { it.connected }
    return when {
        connected.size > 1 -> ProviderStatus("${connected.size} connected")
        connected.size == 1 -> ProviderStatus(connected[0].email?.ifEmpty { null }?.let { "Signed in as $it" } ?: "Connected")
        own.isNotEmpty() -> ProviderStatus(named(own[0], "Not connected"))
        else -> ProviderStatus("")
    }
}

/**
 * Fleet's providers, their connections and its plugins, read together.
 * [plugins] is null when Fleet cannot manage plugins, or could not list
 * them, which [warning] then says.
 */
@Immutable
data class RegistryLists(
    val providers: List<ProviderRecord>,
    val connections: List<Connection>,
    val plugins: List<PluginRecord>?,
    val warning: String? = null,
) {
    /** Whether plugins and providers can be changed here. */
    val managed: Boolean get() = plugins != null

    /** Whether Fleet has no `GET /plugins`, rather than failing to answer it. */
    val unmanageable: Boolean get() = plugins == null && warning == null

    val groups: List<PluginGroup> by lazy { providerGroups(providers, plugins.orEmpty()) }

    /** The providers by name, as the provider list shows them. */
    val sorted: List<ProviderRecord> by lazy {
        val collator = Collator.getInstance()
        providers.sortedWith { a, b -> collator.compare(a.name, b.name) }
    }

    /** The plugins by name, each with its providers, as the plugin list shows them. */
    val pluginGroups: List<PluginGroup> by lazy {
        val collator = Collator.getInstance()
        groups.filter { it.name != null }.sortedWith { a, b -> collator.compare(a.name, b.name) }
    }

    /** The plugins new providers can be made from: those loaded, by title. */
    val available: List<PluginRecord> by lazy {
        val collator = Collator.getInstance()
        pluginGroups.mapNotNull { group -> group.plugin?.takeIf { it.loaded } }.sortedWith { a, b -> collator.compare(a.title, b.title) }
    }

    fun provider(name: String): ProviderRecord? = providers.find { it.name == name }

    fun group(name: String): PluginGroup? = groups.find { it.name == name }
}

private const val FAILED = "failed"
private const val LOADED = "loaded"
private const val INSTALLED = "installed"
private const val BUNDLED = "bundled"
private const val OAUTH = "oauth"
private const val API_KEY = "api_key"
