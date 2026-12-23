package org.halo.fleet.ui.providers

import android.content.ComponentName
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import kotlinx.serialization.json.JsonArray
import org.junit.Rule
import org.robolectric.Shadows.shadowOf
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Surface
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import org.halo.fleet.providers.SignIns
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.navigation3.runtime.NavBackStack
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.api.ConnectionState
import org.halo.fleet.api.Connectivity
import org.halo.fleet.api.SubscriptionStatus
import org.halo.fleet.form.TextControl
import org.halo.fleet.form.ToggleControl
import org.halo.fleet.providers.Connection
import org.halo.fleet.providers.PluginForm
import org.halo.fleet.providers.PluginRecord
import org.halo.fleet.providers.ProviderForm
import org.halo.fleet.providers.ProviderRecord
import org.halo.fleet.providers.ProviderRegistry
import org.halo.fleet.providers.RegistryLists
import org.halo.fleet.providers.Send
import org.halo.fleet.providers.SignInMethod
import org.halo.fleet.sync.AgentList
import org.halo.fleet.sync.AgentListState
import org.halo.fleet.ui.AgentNavigation
import org.halo.fleet.ui.Destination
import org.halo.fleet.ui.SampleAgents
import org.halo.fleet.ui.ScreenshotTest.Appearance
import org.halo.fleet.ui.agents.LocalClock
import org.halo.fleet.ui.agents.Section
import org.halo.fleet.ui.theme.FleetTheme
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

/**
 * The provider list in every appearance, beside the agent list on tablets,
 * and the other provider and plugin screens on a light phone.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ProviderScreenshotTest(private val appearance: Appearance) {

    @get:Rule
    val compose = createEmptyComposeRule()

    @Before
    fun configure() {
        RuntimeEnvironment.setQualifiers(appearance.qualifiers)
        if (appearance.night) RuntimeEnvironment.setQualifiers("+night")
        RuntimeEnvironment.setFontScale(appearance.fontScale)
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
    }

    /** Providers that failed, need a sign-in, ask for more access or are signed in, under their plugins. */
    @Test
    fun providerList() = capture("provider_list") {
        val backStack = remember { NavBackStack<Destination>(Destination.AgentList, Destination.Providers) }
        AgentNavigation(
            backStack = backStack,
            list = AgentListState(AgentList().apply { page(SampleAgents.all) }.snapshot, complete = true, status = SubscriptionStatus.Live),
            roleTitles = SampleAgents.roleTitles,
            connection = ConnectionState(Connectivity.Stage.Live, null),
            section = Section.Ready,
            onChooseSection = {},
            onLoadSettled = {},
            onRetryConnection = {},
            agentScreen = { _, _ -> },
            providerScreen = {
                ProviderListScreen(Samples.lists, load(), from = null, onBack = {}, onOpen = {}, onRetry = {})
            },
        )
    }

    /** No providers yet, with **Add provider** and the Plugins row. */
    @Test
    fun providerListEmpty() = capture("provider_list_empty", only = Appearance.PhoneLight) {
        val lists = RegistryLists(emptyList(), emptyList(), plugins = listOf(Samples.custom))
        ProviderListScreen(lists, load(), from = null, onBack = {}, onOpen = {}, onRetry = {})
    }

    /** Plugins could not be listed, so the list is read-only and says why. */
    @Test
    fun providerListReadOnly() = capture("provider_list_read_only", only = Appearance.PhoneLight) {
        val lists = RegistryLists(Samples.providers.take(2), Samples.connections, plugins = null, warning = "Could not load plugins. Could not reach Fleet.")
        ProviderListScreen(lists, load(), from = null, onBack = {}, onOpen = {}, onRetry = {})
    }

    /** Bundled and installed plugins, one failed, with how many providers use each. */
    @Test
    fun pluginList() = capture("plugin_list", only = Appearance.PhoneLight) {
        PluginListScreen(Samples.lists, load(), from = null, onBack = {}, onOpen = {}, onRetry = {})
    }

    /** The first step of adding a provider: the loaded plugins, one described by its schema. */
    @Test
    fun addProviderPicker() = capture("provider_add_picker") {
        PluginPickerScreen(Samples.lists, load(), onBack = {}, onOpen = {}, onRetry = {})
    }

    /** What a provider's Access row opens: each grant, high-risk ones marked. */
    @Test
    fun providerAccess() = captureScreen("provider_access") {
        AccessPage(Samples.linear.capabilities, onBack = {})
    }

    @Test
    fun providerNotFound() = capture("provider_not_found", only = Appearance.PhoneLight) {
        ProviderPageScreen("gone", Samples.lists, load(loaded = true), null, {}, {}, {}, {}, {}, {})
    }

    @Test
    fun pluginNotFound() = capture("plugin_not_found", only = Appearance.PhoneLight) {
        PluginPageScreen("gone", Samples.lists, load(loaded = true), null, {}, {}, {}, {}, {}, {})
    }

    /** An installed plugin in use: **Upgrade**, and no **Remove plugin**. */
    @Test
    fun pluginPageInstalled() = capture("plugin_page_installed", only = Appearance.PhoneLight) {
        PluginPageScreen("custom", Samples.lists, load(), null, {}, {}, {}, {}, {}, {})
    }

    @Test
    fun providerDelete() = captureScreen("provider_delete") {
        val removal = remember { Removal("linear", "12", plugin = false).apply { message = "Provider linear is used by a running call." } }
        ProviderPageScreen("linear", Samples.lists, load(), removal, {}, {}, {}, {}, {}, {})
    }

    @Test
    fun pluginRemove() = captureScreen("plugin_remove") {
        val removal = remember { Removal("mcp", "2", plugin = true).apply { busy = true } }
        PluginPageScreen("mcp", Samples.lists, load(), removal, {}, {}, {}, {}, {}, {})
    }

    /** Signed in, then its plugin, configuration and access in a line each, high-risk access marked. */
    @Test
    fun providerPage() = capture("provider_page", only = Appearance.PhoneLight) {
        val signIns = signIns()
        ProviderPageScreen(
            "linear",
            Samples.lists,
            load(),
            null,
            {},
            {},
            {},
            {},
            {},
            {},
            connections = { connectionSection(listOf(Connections.linear), signIns, keyField) },
        )
    }

    @Test
    fun providerPageFailed() = capture("provider_page_failed", only = Appearance.PhoneLight) {
        ProviderPageScreen("old", Samples.lists, load(), null, {}, {}, {}, {}, {}, {})
    }

    @Test
    fun pluginPage() = capture("plugin_page", only = Appearance.PhoneLight) {
        PluginPageScreen("mcp", Samples.lists, load(), null, {}, {}, {}, {}, {}, {})
    }

    /** Several kinds of fields, a saved secret marked for removal and one to keep. */
    @Test
    fun providerFormConfig() = capture("provider_form_config", only = Appearance.PhoneLight) {
        val form = remember {
            ProviderForm(Samples.linear, Samples.plugins, Samples.providers.map { it.name }, null).apply {
                config!!.remove("client_secret", true)
                (config!!.form.fields.first { it.name == "timeout" }.control as TextControl).edit("")
                (config!!.form.fields.first { it.name == "verbose" }.control as ToggleControl).toggle(true)
            }
        }
        ProviderFormScreen("Edit linear", form, null, load(), {}, {}, {})
    }

    /** A saved secret's dialog, with **Remove saved value**. */
    @Test
    fun providerFormSecret() = captureScreen("provider_form_secret", before = { compose.onNodeWithText("API key").performClick() }) {
        val form = remember { ProviderForm(Samples.linear, Samples.plugins, Samples.providers.map { it.name }, null) }
        ProviderFormScreen("Edit linear", form, null, load(), {}, {}, {})
    }

    /** The access review of an edit, with high-risk access, a directory to choose and workspace providers. */
    @Test
    fun providerFormReview() = captureScreen("provider_form_review", tall = true) {
        val form = remember {
            ProviderForm(Samples.linear, Samples.plugins, Samples.providers.map { it.name }, null).apply {
                runBlocking { submit(answer(Samples.requirements)) }
                arm()
            }
        }
        ProviderFormScreen("Edit linear", form, null, load(), {}, {}, {})
    }

    @Test
    fun providerWorkspaceReview() = captureScreen("provider_workspace_review") {
        val form = remember {
            ProviderForm(Samples.linear, Samples.plugins, Samples.providers.map { it.name }, null).apply {
                runBlocking { submit(answer(Samples.json("""{"workspace":true,"workers":true}"""))) }
                reviewed!!.choices.select(Samples.json("""{"name":"compute:default","config":{"setup":"echo ready"}}"""))
                arm()
            }
        }
        ProviderFormScreen("Edit linear", form, null, load(), {}, {}, {})
    }

    /** A save stopped by a directory still to choose, which its row says. */
    @Test
    fun providerFormReviewMissing() = captureScreen("provider_form_review_missing") {
        val form = remember {
            ProviderForm(null, Samples.plugins, Samples.providers.map { it.name }, "mcp").apply {
                rename("cache")
                (config!!.form.fields.first { it.name == "url" }.control as TextControl).edit("https://mcp.example.com/mcp")
                runBlocking { submit(answer(Samples.json("""{"filesystem": [{"guest_path": "/state", "read_only": false}]}"""))) }
                arm()
                runBlocking { submit(answer(JsonObject(emptyMap()))) }
            }
        }
        ProviderFormScreen("Add mcp provider", form, null, load(), {}, {}, {})
    }

    /** The access as JSON, which the review's overflow menu opens, with why it can't be read. */
    @Test
    fun providerFormJson() = captureScreen("provider_form_json") {
        val form = remember {
            ProviderForm(Samples.linear, Samples.plugins, Samples.providers.map { it.name }, null).apply {
                runBlocking { submit(answer(Samples.requirements)) }
                arm()
                reviewed!!.editJson("{\"http\": [")
                reviewed!!.showJson = true
            }
        }
        ProviderFormScreen("Edit linear", form, null, load(), {}, {}, {})
    }

    @Test
    fun providerFormNew() = capture("provider_form_new", only = Appearance.PhoneLight) {
        val form = remember {
            ProviderForm(null, Samples.plugins, Samples.providers.map { it.name }, "mcp").apply {
                rename("work mail")
                runBlocking { submit(answer(JsonObject(emptyMap()))) }
            }
        }
        ProviderFormScreen("Add mcp provider", form, null, load(), {}, {}, {})
    }

    /** The address step of adding a plugin, before its check. */
    @Test
    fun pluginAdd() = capture("plugin_add", only = Appearance.PhoneLight) {
        val form = remember { PluginForm(null).apply { editUrl("oci://ghcr.io/halo-org/fleet-plugin-tasks@sha256:5b0c9a") } }
        PluginFormScreen("Add plugin", form, null, load(), {}, {}, {})
    }

    @Test
    fun pluginAddChecked() = captureScreen("plugin_add_checked") {
        val form = remember {
            PluginForm(null).apply {
                rename("tasks-2")
                editUrl("oci://ghcr.io/halo-org/fleet-plugin-tasks@sha256:5b0c9a")
                runBlocking { submit(answer(Samples.json("""{"sha256": "9f2c41d7e0b3a8f16c5d24e9b70a3f18d6c2e5b4a7f9031c8e6d2b5a4f7c1e09", "imports": ["fleet:providers/configuration@0.0.0", "fleet:providers/tool-calls@0.0.0"]}"""))) }
                arm()
            }
        }
        PluginFormScreen("Add plugin", form, null, load(), {}, {}, {})
    }

    /** An upgrade that changes what the code can use and what each provider needs. */
    @Test
    fun pluginUpgradeChecked() = captureScreen("plugin_upgrade_checked") {
        UpgradeChecked()
    }

    /** A provider's details under an upgrade, with its access to be updated and a directory to choose. */
    @Test
    fun pluginUpgradeProvider() = captureScreen("plugin_upgrade_provider", tall = true, before = { compose.onNodeWithText("work").performClick() }) {
        UpgradeChecked()
    }

    @Composable
    private fun UpgradeChecked() {
        val form = remember {
            PluginForm(Samples.custom).apply {
                runBlocking {
                    submit { request ->
                        ApiResponse(if (request.path == "/providers") Json.encodeToJsonElement(kotlinx.serialization.builtins.ListSerializer(ProviderRecord.serializer()), Samples.providers) else Samples.upgrade, null)
                    }
                }
                arm()
                checked!!.changes.first().update = true
            }
        }
        PluginFormScreen("Upgrade custom", form, null, load(), {}, {}, {})
    }

    @Test
    fun providerFormUnmanaged() = capture("provider_form_unmanaged", only = Appearance.PhoneLight) {
        ProviderFormScreen("Add mcp provider", null, "This Fleet can’t change plugins or providers.", load(), {}, {}, {})
    }

    /** A provider's page with a sign-in waiting in the browser, and the address it finished on pasted. */
    @Test
    fun connectionWaiting() = capture("connection_waiting") {
        val signIns = signIns(Connections.mail, Connections.oauth)
        val attempt = signIns.attempt(Connections.mail.id)!!
        remember { signIns.address(attempt).apply { setTextAndPlaceCursorAtEnd("http://127.0.0.1:43123/callback?code=8f2c&state=a1") } }
        ProviderPageScreen(
            "fastmail",
            Samples.lists,
            load(),
            null,
            {},
            {},
            {},
            {},
            {},
            {},
            connections = { connectionSection(listOf(Connections.mail), signIns, keyField) },
        )
    }

    /** Signed out, with OAuth methods side by side and an API key, and a connection that offers no sign-in. */
    @Test
    fun connectionsNotConnected() = capture("connections_not_connected", only = Appearance.PhoneLight) {
        Cards(listOf(Connections.mail, Connections.unavailable), signIns())
    }

    /** A resource's sign-in starting, before Fleet has found its sign-in server. */
    @Test
    fun connectionConnecting() = capture("connection_connecting", only = Appearance.PhoneLight) {
        Cards(listOf(Connections.mail), signIns(Connections.mail, Connections.resource, answer = false))
    }

    /** A resource's sign-in, which returns to Fleet itself and so has no paste form. */
    @Test
    fun connectionResourceWaiting() = capture("connection_resource_waiting", only = Appearance.PhoneLight) {
        Cards(listOf(Connections.mail), signIns(Connections.mail, Connections.resource))
    }

    /** Signed in with **Manage connection** and **Sign out**, and one whose service asked for more access. */
    @Test
    fun connectionsConnected() = capture("connections_connected", only = Appearance.PhoneLight) {
        Cards(listOf(Connections.linear, Connections.github), signIns())
    }

    @Composable
    private fun Cards(connections: List<Connection>, signIns: SignIns) {
        Box(Modifier.background(MaterialTheme.colorScheme.surfaceContainer)) {
            PageColumn(PaddingValues(top = 16.dp)) { connectionSection(connections, signIns, keyField) }
        }
    }

    private val keyField = { _: Connection, _: SignInMethod -> TextFieldState() }

    /**
     * Sign-ins against a Fleet that starts [method]'s attempt on [connection],
     * unless it does not [answer], and never finishes it.
     */
    @Composable
    private fun signIns(connection: Connection? = null, method: SignInMethod? = null, answer: Boolean = true): SignIns = remember {
        val registry = ProviderRegistry(CoroutineScope(Dispatchers.Main.immediate)) { request ->
            when {
                request.method == "POST" && answer -> ApiResponse(Samples.json(if (method?.resource != null) Connections.resourceStarted else Connections.started), null)
                request.method == "POST" || "/authorizations/" in request.path -> awaitCancellation()
                else -> ApiResponse(JsonArray(emptyList()), null)
            }
        }
        SignIns(registry, openPage = { true }).apply { if (connection != null && method != null) signIn(connection, method) }
    }

    private fun answer(value: JsonElement): Send = { ApiResponse(if (it.method == "POST" && it.path == "/provider-previews") JsonObject(mapOf("requirements" to value)) else value, null) }

    /** A page's load, [loaded] when the page's own load has finished. */
    @Composable
    private fun load(loaded: Boolean = false): ListsLoad {
        val scope = rememberCoroutineScope()
        return remember {
            val registry = ProviderRegistry(scope) { request ->
                ApiResponse(if (request.path == "/plugins") JsonArray(emptyList()) else JsonArray(emptyList()), null)
            }
            ListsLoad(registry, scope).apply { if (loaded) refresh() }
        }
    }

    /** Captures every window, so that dialogs and pages over the screen show, after doing [before]. */
    @OptIn(ExperimentalRoborazziApi::class)
    private fun captureScreen(screen: String, tall: Boolean = false, before: () -> Unit = {}, content: @Composable () -> Unit) {
        assumeTrue(appearance == Appearance.PhoneLight)
        if (tall) RuntimeEnvironment.setQualifiers("+h1400dp")
        val application = RuntimeEnvironment.getApplication()
        shadowOf(application.packageManager).addActivityIfNotPresent(ComponentName(application, ComponentActivity::class.java))
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { it.setContent { Themed(content) } }
            compose.waitForIdle()
            before()
            compose.waitForIdle()
            captureScreenRoboImage("src/test/screenshots/${screen}_${appearance.fileSuffix}.png")
        }
    }

    @Composable
    private fun Themed(content: @Composable () -> Unit) {
        CompositionLocalProvider(LocalClock provides SampleAgents.clock) {
            val scheme = appearance.colorScheme
            val surface = @Composable { Surface(content = content) }
            FleetTheme(scheme, surface)
        }
    }

    private fun capture(screen: String, only: Appearance? = null, tall: Boolean = false, content: @Composable () -> Unit) {
        assumeTrue(only == null || appearance == only)
        if (tall) RuntimeEnvironment.setQualifiers("+h2000dp")
        captureRoboImage("src/test/screenshots/${screen}_${appearance.fileSuffix}.png") { Themed(content) }
    }

    private val Appearance.fileSuffix: String
        get() = name.replace(Regex("(?<=.)([A-Z])"), "_$1").lowercase()

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun appearances() = Appearance.entries.map { arrayOf(it) }
    }
}

/** Connections in each state their cards show. */
private object Connections {
    val oauth = SignInMethod("oauth", "Sign in", "oauth", redirectUri = "http://127.0.0.1:0/callback")
    val resource = SignInMethod("resource", "Sign in with Fastmail", "oauth", resource = "https://api.fastmail.com/mcp", available = true)
    private val key = SignInMethod("key", "API token", "api_key")

    val mail = Connection(
        "fastmail:account",
        "fastmail",
        "Fastmail",
        methods = listOf(oauth, resource, key),
        description = "Mail, contacts and calendars.",
    )
    val unavailable = Connection(
        "fastmail:files",
        "fastmail",
        "Files",
        methods = listOf(resource.copy(name = "files", available = false)),
    )
    val linear = Connection(
        "linear:account",
        "linear",
        "Linear",
        connected = true,
        email = "josh@example.com",
        methods = listOf(oauth),
        description = "Issues and projects.",
        manageUrl = "https://linear.app/settings/account/security",
    )
    val github = Connection(
        "github:account",
        "github",
        "GitHub",
        connected = true,
        requestedScopes = listOf("repo"),
        methods = listOf(oauth, key),
    )

    const val started = """{"id": "a1", "url": "https://auth.example.com/authorize?state=a1", "redirect_uri": "http://127.0.0.1:43123/callback", "status": "pending"}"""
    const val resourceStarted =
        """{"id": "a2", "url": "https://auth.fastmail.com/authorize?state=a2", "issuer": "https://auth.fastmail.com", "redirect_uri": "https://fleet.example.com/oauth/callback", "status": "pending"}"""
}

/** Providers and plugins in each state the screens show. */
private object Samples {
    fun json(text: String) = Json.parseToJsonElement(text) as JsonObject

    private val mcpSchema = json(
        """{"type": "object", "required": ["url"], "properties": {
             "url": {"type": "string", "format": "uri", "title": "Server URL", "description": "The MCP server's address."},
             "client_secret": {"type": "string", "writeOnly": true, "title": "Client secret"},
             "api_key": {"type": "string", "writeOnly": true, "title": "API key"},
             "transport": {"enum": ["http", "sse"], "title": "Transport", "default": "http"},
             "timeout": {"type": ["integer", "null"], "minimum": 1, "default": 30, "title": "Timeout", "description": "Seconds to wait for each call."},
             "verbose": {"type": "boolean", "title": "Verbose logs"},
             "scopes": {"type": "array", "items": {"type": "string"}, "title": "Scopes"},
             "headers": {"type": "object", "title": "Headers", "additionalProperties": {"type": "object", "additionalProperties": false, "properties": {"value": {"type": "string"}}}}
           }}""",
    )

    val custom = PluginRecord(
        "custom",
        source = "installed",
        status = "loaded",
        url = "oci://ghcr.io/halo-org/custom:1.2",
        sha256 = "4e1f9a0c2b7d6e5f8a3c1b0d9e7f6a5c4b3d2e1f0a9b8c7d6e5f4a3b2c1d0e9f",
        imports = listOf("fleet:providers/configuration@0.0.0", "wasi:http/client@0.3.0"),
        version = "3",
    )

    val plugins = listOf(
        PluginRecord("mcp", source = "bundled", status = "loaded", schema = mcpSchema, imports = listOf("fleet:providers/configuration@0.0.0", "fleet:providers/credentials@0.0.0", "wasi:http/client@0.3.0")),
        PluginRecord("mcp", source = "installed", status = "failed", error = "Shadowed by the bundled plugin mcp", url = "https://plugins.example.com/mcp.wasm", sha256 = "a91c3e", version = "2"),
        PluginRecord("openai", source = "bundled", status = "loaded", schema = json("""{"type": "object", "properties": {}}""")),
        custom,
        PluginRecord("broken", source = "installed", status = "failed", error = "Could not download the component", url = "https://plugins.example.com/broken.wasm", version = "4"),
    )

    val linear = ProviderRecord(
        "linear",
        plugin = "mcp",
        status = "loaded",
        config = json(
            """{"url": "https://mcp.linear.app/mcp", "transport": "http", "timeout": 60, "scopes": ["read", "write"],
                "headers": {"X-Team": {"value": "core"}}}""",
        ),
        capabilities = json(
            """{"http": ["https://mcp.linear.app"], "credentials": true, "process": false, "roles": true,
                "filesystem": [{"host_path": "./linear", "guest_path": "/cache", "read_only": true}]}""",
        ),
        version = "12",
    )

    val providers = listOf(
        linear,
        ProviderRecord("fastmail", plugin = "mcp", status = "loaded", config = JsonObject(emptyMap()), capabilities = JsonObject(emptyMap()), version = "4"),
        ProviderRecord("github", plugin = "mcp", status = "loaded", config = JsonObject(emptyMap()), capabilities = JsonObject(emptyMap()), version = "5"),
        ProviderRecord("calendar", plugin = "mcp", status = "loaded", config = JsonObject(emptyMap()), capabilities = JsonObject(emptyMap()), version = "6"),
        ProviderRecord("openai", plugin = "openai", status = "loaded", config = JsonObject(emptyMap()), capabilities = json("""{"http": ["https://api.openai.com"], "credentials": true}"""), version = "7"),
        ProviderRecord("work", plugin = "custom", status = "failed", error = "The component rejected its config: base_url is required", capabilities = JsonObject(emptyMap()), version = "8"),
        ProviderRecord("old", status = "failed", error = "Unknown capability \"gpu\"", version = "9"),
    )

    private val oauth = SignInMethod("oauth", "Sign in", "oauth")
    private val key = SignInMethod("key", "API key", "api_key")

    val connections = listOf(
        Connection("linear:account", "linear", "Linear", connected = true, email = "josh@example.com", methods = listOf(oauth)),
        Connection("fastmail:account", "fastmail", "Fastmail", connected = false, methods = listOf(oauth, key)),
        Connection("github:account", "github", "GitHub", connected = true, requestedScopes = listOf("repo"), methods = listOf(oauth)),
        Connection("openai:key", "openai", "OpenAI", connected = true, methods = listOf(key)),
    )

    val lists = RegistryLists(providers, connections, plugins)

    val requirements = json(
        """{"http": ["https://mcp.linear.app", "https://api.linear.app"], "credentials": true, "process": true, "registry": true,
            "filesystem": [{"guest_path": "/cache", "read_only": true}, {"guest_path": "/state", "read_only": false}],
            "workspaces": true, "roles": false}""",
    )

    val upgrade = json(
        """{"sha256": "7c3e1a9b5d2f8e4c6a0b1d3f5e7a9c2b4d6f8a0c1e3b5d7f9a2c4e6b8d0f1a3c",
            "imports": ["fleet:providers/configuration@0.0.0", "fleet:providers/blobs@0.0.0"],
            "providers": [
              {"name": "work", "current": {"http": ["https://api.example.com"]}, "proposed": {"http": ["https://api.example.com"], "blobs": true, "process": true, "filesystem": [{"guest_path": "/data", "read_only": false}]}},
              {"name": "scratch", "error": "The config names an unknown model."}
            ]}""",
    )
}
