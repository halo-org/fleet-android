package org.halo.fleet.providers

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** Fleet Web's providers.test.mjs cases on grouping, status, upgrades and overlapping refreshes. */
class RegistryTest {

    private fun json(text: String) = Json.parseToJsonElement(text) as JsonObject

    @Test
    fun `groups providers under their plugin, used plugins first and unreadable providers last`() {
        val plugins = listOf(
            PluginRecord("tasks", source = "installed"),
            PluginRecord("openai", source = "bundled"),
            PluginRecord("mcp", source = "installed", status = "failed", error = "Shadowed"),
            PluginRecord("mcp", source = "bundled"),
            PluginRecord("agents", source = "bundled"),
        )
        val providers = listOf(
            ProviderRecord("linear", plugin = "mcp"),
            ProviderRecord("old", status = "failed"),
            ProviderRecord("fastmail", plugin = "mcp"),
            ProviderRecord("openai", plugin = "openai"),
            ProviderRecord("lost", plugin = "removed"),
        )
        val groups = providerGroups(providers, plugins)
        assertEquals(
            listOf(
                "mcp" to listOf("fastmail", "linear"),
                "openai" to listOf("openai"),
                "removed" to listOf("lost"),
                "agents" to emptyList(),
                "tasks" to emptyList(),
                null to listOf("old"),
            ),
            groups.map { group -> group.name to group.providers.map { it.name } },
        )
        assertEquals(listOf("bundled", "installed"), groups[0].plugins.map { it.source })
        assertEquals(listOf("mcp", null), providerGroups(providers.take(2)).map { it.name })
    }

    private val key = SignInMethod("key", "Save key", "api_key")
    private val oauth = SignInMethod("oauth", "Sign in", "oauth")
    private val linear = ProviderRecord("linear", plugin = "mcp", status = "loaded")

    private fun status(vararg connections: Connection, provider: ProviderRecord = linear) = providerStatus(provider, connections.toList())

    private fun connection(
        connected: Boolean,
        vararg methods: SignInMethod,
        title: String = "",
        email: String? = null,
        scopes: List<String>? = null,
        provider: String = "linear",
    ) = Connection("$provider:$title", provider, title, connected, email, scopes, methods.toList())

    @Test
    fun `lists providers by name and offers the loaded plugins by the title their schema gives`() {
        val plugins = listOf(
            PluginRecord("mcp", source = "bundled", status = "loaded", schema = json("""{"title": "MCP server", "description": "Tools from a server.\nMore."}""")),
            PluginRecord("mcp", source = "installed", status = "failed"),
            PluginRecord("broken", source = "installed", status = "failed"),
            PluginRecord("agents", source = "bundled", status = "loaded"),
        )
        val providers = listOf(ProviderRecord("work", plugin = "mcp"), ProviderRecord("Alpha", plugin = "agents"), ProviderRecord("old", status = "failed"))
        val lists = RegistryLists(providers, emptyList(), plugins)
        assertEquals(listOf("Alpha", "old", "work"), lists.sorted.map { it.name })
        assertEquals(listOf("agents", "broken", "mcp"), lists.pluginGroups.map { it.name })
        assertEquals(listOf("agents", "MCP server"), lists.available.map { it.title })
        assertEquals("Tools from a server.", lists.available.last().description)
        assertEquals(null, lists.available.first().description)
    }

    @Test
    fun `says whether a provider failed, needs a sign-in or who it is signed in as`() {
        assertEquals(ProviderStatus("Failed to load", Attention.Failed), status(provider = linear.copy(status = "failed")))
        assertEquals(ProviderStatus(""), status())
        assertEquals(ProviderStatus("Not signed in", Attention.SignIn), status(connection(false, oauth)))
        assertEquals(ProviderStatus("Asks for more access", Attention.SignIn), status(connection(true, oauth, scopes = listOf("write"))))
        assertEquals(ProviderStatus("Signed in as a@example.com"), status(connection(true, oauth, email = "a@example.com")))
        assertEquals(ProviderStatus("Connected"), status(connection(true, key)))
        assertEquals(ProviderStatus("Not connected"), status(connection(false, oauth.copy(available = false))))
        assertEquals(
            ProviderStatus("Asks for more access", Attention.SignIn),
            status(connection(true, oauth.copy(available = false), scopes = listOf("write"))),
        )
        assertEquals(
            ProviderStatus("Calendar: Not signed in", Attention.SignIn),
            status(connection(true, key, title = "Mail"), connection(false, key, title = "Calendar")),
        )
        assertEquals(ProviderStatus("2 connected"), status(connection(true, key, title = "Mail"), connection(true, key, title = "Calendar")))
        assertEquals(ProviderStatus(""), status(connection(false, key, provider = "other")))
    }

    @Test
    fun `offers to update a provider whose access an upgrade changes, even if its config is hidden`() {
        val stored = ProviderRecord("work", version = "5", plugin = "custom", capabilities = json("""{"blobs": true, "workspaces": ["a"]}"""))
        val proposed = json("""{"blobs": true, "http": ["https://api.example.com"], "workspaces": true}""")
        assertTrue(changesGrant(UpgradeEntry("work", proposed = proposed), stored))
        assertTrue(changesGrant(UpgradeEntry("work", proposed = proposed), stored.copy(config = json("""{"api_key": "secret"}"""))))
        assertFalse(changesGrant(UpgradeEntry("work", proposed = json("""{"blobs": true, "workspaces": true}""")), stored))
        assertTrue(changesGrant(UpgradeEntry("work", proposed = json("""{"workspaces": true}""")), stored.copy(capabilities = JsonObject(emptyMap()))))
        assertFalse(changesGrant(UpgradeEntry("work", error = "Bad config", proposed = proposed), stored))
        assertFalse(changesGrant(UpgradeEntry("work"), stored))
        assertFalse(changesGrant(UpgradeEntry("work", proposed = proposed), null))
    }

    @Test
    fun `a provider Fleet cannot read uses no plugin and is left out of upgrades`() {
        val unreadable = ProviderRecord("old", version = "3", status = "failed", error = "Not valid")
        val failed = ProviderRecord("user", version = "4", plugin = "custom", status = "failed", error = "Bad")
        assertFalse(unreadable.readable)
        assertTrue(failed.readable)
        assertFalse(pluginInUse("custom", listOf(unreadable)))
        assertTrue(pluginInUse("custom", listOf(unreadable, failed)))
        assertFalse(changesGrant(UpgradeEntry("old", proposed = json("""{"blobs": true}""")), unreadable))
    }

    @Test
    fun `an upgrade replaces only the chosen providers, with their listed version and no config`() {
        val providers = listOf(
            ProviderRecord("work", version = "5", config = json("""{"api_key": "secret"}"""), capabilities = JsonObject(emptyMap())),
            ProviderRecord("home", version = "2", capabilities = JsonObject(emptyMap())),
            ProviderRecord("other", version = "9", config = JsonObject(emptyMap()), capabilities = JsonObject(emptyMap())),
        )
        val chosen = mapOf("work" to json("""{"blobs": true}"""), "home" to json("""{"http": ["https://api.example.com"]}"""))
        assertEquals(
            json(
                """{
                  "work": {"version": "5", "capabilities": {"blobs": true}},
                  "home": {"version": "2", "capabilities": {"http": ["https://api.example.com"]}}
                }""",
            ),
            replacements(providers, chosen),
        )
        assertEquals(JsonObject(emptyMap()), replacements(providers, emptyMap()))
    }

    @Test
    fun `decodes the lists Fleet gives, with a record it could not read`() {
        val provider = kotlinx.serialization.json.Json.decodeFromString(
            ProviderRecord.serializer(),
            """{"name": "old", "version": "3", "status": "failed", "error": "Not valid"}""",
        )
        assertFalse(provider.readable)
        assertEquals(null, provider.config)
    }

    @Test
    fun `ignores a list that arrives after a newer one`() = runTest {
        val pending = mutableListOf<CompletableDeferred<String>>()
        val shown = mutableListOf<String>()
        val latest = Latest(this, { CompletableDeferred<String>().also(pending::add).await() }, { shown += it })
        val older = async(start = CoroutineStart.UNDISPATCHED) { latest.run() }
        val newer = async(start = CoroutineStart.UNDISPATCHED) { latest.run() }
        yield()
        pending[1].complete("new")
        newer.await()
        pending[0].complete("old")
        older.await()
        yield()
        assertEquals(listOf("new"), shown)
    }

    @Test
    fun `a refresh overtaken by a newer one continues with the newest list`() = runTest {
        val pending = mutableListOf<CompletableDeferred<String>>()
        val shown = mutableListOf<String>()
        val latest = Latest(this, { CompletableDeferred<String>().also(pending::add).await() }, { shown += it })
        val runs = List(3) { async(start = CoroutineStart.UNDISPATCHED) { latest.run() } }
        yield()
        pending[1].completeExceptionally(IOException("Unavailable"))
        yield()
        assertEquals(emptyList<String>(), shown)
        pending[2].complete("new")
        assertEquals(listOf("new", "new", "new"), runs.map { it.await() })
        pending[0].complete("old")
        yield()
        assertEquals(listOf("new"), shown)

        val newest = async(start = CoroutineStart.UNDISPATCHED) { runCatching { latest.run() } }
        yield()
        pending[3].completeExceptionally(IOException("Unavailable"))
        assertEquals("Unavailable", newest.await().exceptionOrNull()?.message)
    }
}
