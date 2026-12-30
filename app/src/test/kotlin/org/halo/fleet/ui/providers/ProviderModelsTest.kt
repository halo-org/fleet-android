package org.halo.fleet.ui.providers

import android.os.Looper
import androidx.navigation3.runtime.NavBackStack
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.form.TextControl
import androidx.compose.ui.text.TextRange
import org.halo.fleet.providers.Connection
import org.halo.fleet.providers.FleetRequest
import org.halo.fleet.providers.SignInMethod
import org.halo.fleet.providers.ProviderRegistry
import org.halo.fleet.providers.RegistryLists
import org.halo.fleet.ui.Destination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.IOException
import java.time.Duration

/** What provider pages do after writes: where they go, and what they say when something changed elsewhere. */
@RunWith(RobolectricTestRunner::class)
class ProviderModelsTest {

    private var providers = """[{"name": "work", "plugin": "models", "status": "loaded", "config": {}, "capabilities": {"credentials": true}, "version": "7"}]"""
    private var plugins: String? = """[
        {"name": "models", "source": "bundled", "status": "loaded", "schema": {"type": "object", "properties": {}}},
        {"name": "custom", "source": "installed", "status": "loaded", "url": "oci://example/custom", "sha256": "old", "version": "3"}
    ]"""
    private var listFailure: Exception? = null
    private val writes = mutableListOf<FleetRequest>()
    private var write: (FleetRequest) -> JsonElement? = { null }

    private val registry = ProviderRegistry(CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)) { request ->
        when {
            request.method != "GET" -> {
                writes += request
                ApiResponse(write(request), null)
            }
            else -> {
                listFailure?.let { throw it }
                val body = when (request.path) {
                    "/providers" -> providers
                    "/connections" -> "[]"
                    else -> plugins ?: throw ApiError(404, "not_found", "Not found")
                }
                ApiResponse(Json.parseToJsonElement(body), null)
            }
        }
    }

    private fun idle(millis: Long = 0) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun lists(): RegistryLists {
        registry.refreshLater()
        idle()
        return registry.lists!!
    }

    private fun editForm(): ProviderFormModel {
        val model = ProviderFormModel(registry, "work", null)
        model.load.open()
        idle()
        model.draw(registry.lists!!)
        return model
    }

    /** Reviews the form and waits until it can save. */
    private fun ProviderFormModel.review() {
        write = { Json.parseToJsonElement("""{"requirements": {"credentials": true}}""") }
        submit()
        idle(600)
        write = { null }
    }

    @Test
    fun `an edit that conflicts shows the form again from the current version`() {
        val model = editForm()
        val first = model.form!!
        model.review()
        write = { throw ApiError(412, "precondition_failed", "Resource changed") }
        providers = providers.replace("\"7\"", "\"8\"")
        model.submit()
        idle()
        assertNotSame(first, model.form)
        assertEquals("8", model.form!!.provider!!.version)
        assertEquals("This provider changed elsewhere and was reloaded. Review it and save again.", model.form!!.error)
        assertNull(model.exit)
    }

    @Test
    fun `an edit of a provider deleted elsewhere leaves for the list`() {
        val model = editForm()
        model.review()
        write = { throw ApiError(412, "precondition_failed", "Resource changed") }
        providers = "[]"
        model.submit()
        idle()
        assertEquals(ProviderExit.Leave(Destination.Providers, "work was deleted elsewhere."), model.exit)
    }

    @Test
    fun `an edit of a provider Fleet can no longer read leaves for its page`() {
        val model = editForm()
        model.review()
        write = { throw ApiError(412, "precondition_failed", "Resource changed") }
        providers = """[{"name": "work", "status": "failed", "error": "Not valid", "version": "8"}]"""
        model.submit()
        idle()
        assertEquals(ProviderExit.Leave(Destination.Provider("work"), "work changed elsewhere and can’t be read."), model.exit)
    }

    @Test
    fun `a saved edit returns to the provider, and a new provider opens on its page`() {
        val edit = editForm()
        edit.review()
        edit.submit()
        idle()
        assertEquals(ProviderExit.Leave(Destination.Provider("work")), edit.exit)

        val adding = ProviderFormModel(registry, null, "models")
        adding.draw(registry.lists!!)
        adding.form!!.rename("home")
        adding.review()
        adding.submit()
        idle()
        assertEquals(ProviderExit.Open(Destination.Provider("home")), adding.exit)
        assertEquals(Destination.Plugin("models"), adding.opener)
    }

    @Test
    fun `form pages say why they can't be shown`() {
        fun provider(name: String?, plugin: String?) =
            ProviderFormModel(registry, name, plugin).apply { load.open(); idle(); draw(registry.lists!!) }.missing
        fun plugin(name: String?) = PluginFormModel(registry, name).apply { load.open(); idle(); draw(registry.lists!!) }.missing
        plugins = plugins!!.replace("\"status\": \"loaded\", \"url\"", "\"status\": \"failed\", \"url\"")
        assertEquals("custom isn’t loaded, so it can’t have new providers.", provider(null, "custom"))
        assertEquals("Only installed plugins can be upgraded.", plugin("models"))
        assertNull(plugin("custom"))
        providers = """[{"name": "work", "status": "failed", "error": "Not valid", "version": "8"}]"""
        assertEquals("This provider can’t be edited.", provider("work", null))
        plugins = null
        assertEquals("This Fleet can’t change plugins or providers.", plugin(null))
        assertEquals("This Fleet can’t change plugins or providers.", provider(null, null))
    }

    @Test
    fun `a form drawn before Fleet turned out not to manage plugins is disabled`() {
        lists()
        val model = PluginFormModel(registry, null)
        model.draw(registry.lists!!)
        plugins = null
        model.draw(lists())
        assertTrue(model.form!!.disabled)
        assertEquals("This Fleet can’t change plugins or providers.", model.form!!.error)
    }

    @Test
    fun `an upgrade that conflicts reloads the plugin, or leaves when it was removed`() {
        lists()
        val model = PluginFormModel(registry, "custom")
        model.draw(registry.lists!!)
        write = { Json.parseToJsonElement("""{"sha256": "new", "imports": []}""") }
        model.submit()
        idle(600)
        write = { throw ApiError(412, "precondition_failed", "Provider work changed") }
        model.submit()
        idle()
        assertEquals("Provider work changed\nNothing was changed.", model.form!!.error)
        assertNull(model.form!!.checked)

        write = { Json.parseToJsonElement("""{"sha256": "new", "imports": []}""") }
        model.submit()
        idle(600)
        write = { throw ApiError(412, "precondition_failed", "Resource changed") }
        plugins = """[{"name": "models", "source": "bundled", "status": "loaded"}]"""
        model.submit()
        idle()
        assertEquals(ProviderExit.Leave(Destination.Plugins, "custom was removed elsewhere."), model.exit)
    }

    @Test
    fun `a new plugin opens on its page`() {
        lists()
        val model = PluginFormModel(registry, null)
        model.draw(registry.lists!!)
        model.form!!.rename("extra")
        model.form!!.editUrl("oci://example/extra")
        write = { Json.parseToJsonElement("""{"sha256": "abc", "imports": []}""") }
        model.submit()
        idle(600)
        write = { null }
        model.submit()
        idle()
        assertEquals(ProviderExit.Open(Destination.Plugin("extra")), model.exit)
        assertEquals(Destination.Plugins, model.opener)
    }

    @Test
    fun `deleting a provider that changed elsewhere closes the confirmation and says so`() {
        val lists = lists()
        val page = RegistryPageModel(registry, provider = "work")
        registry.showing("work") { page.load.alert = it }
        page.confirmDelete(lists.provider("work")!!)
        write = { throw ApiError(412, "precondition_failed", "Resource changed") }
        page.remove()
        idle()
        assertNull(page.removal)
        assertEquals("work changed elsewhere. Check it before deleting it.", page.load.alert)
        assertEquals("7", writes.single().version)

        page.confirmDelete(lists.provider("work")!!)
        listFailure = IOException("down")
        page.remove()
        idle()
        assertEquals("work changed elsewhere. Check it before deleting it. Could not load the current version. Could not reach Fleet.", page.load.alert)
    }

    @Test
    fun `other delete failures stay in the confirmation, and a delete returns to the list`() {
        val lists = lists()
        val page = RegistryPageModel(registry, provider = "work")
        page.confirmDelete(lists.provider("work")!!)
        write = { throw ApiError(400, "invalid_request", "Provider work is in use") }
        page.remove()
        idle()
        assertEquals("Provider work is in use", page.removal!!.message)
        write = { null }
        page.remove()
        idle()
        assertNull(page.removal)
        assertEquals(ProviderExit.Leave(Destination.Providers), page.exit)
    }

    @Test
    fun `removing a plugin that changed elsewhere says so`() {
        val lists = lists()
        val page = RegistryPageModel(registry)
        page.confirmRemove(lists.plugins!!.first { it.name == "custom" })
        write = { throw ApiError(412, "precondition_failed", "Resource changed") }
        page.remove()
        idle()
        assertEquals("custom changed elsewhere. Check it before removing it.", page.load.alert)
        assertEquals(FleetRequest("/plugins/custom", "DELETE", version = "3"), writes.single())

        page.confirmRemove(lists.plugins!!.first { it.name == "custom" })
        write = { null }
        page.remove()
        idle()
        assertEquals(ProviderExit.Leave(Destination.Plugins), page.exit)
    }

    @Test
    fun `a provider's errors wait for its own page`() {
        registry.keepFailure("work", "Sign-in failed.")
        assertNull(registry.takeAlert("home"))
        assertEquals("Sign-in failed.", registry.takeAlert("work"))
        assertNull(registry.takeAlert("work"))
        registry.leaveNotice("work was deleted elsewhere.")
        assertEquals("work was deleted elsewhere.", registry.takeAlert())
    }

    @Test
    fun `a provider's errors show on its page while it is on screen`() {
        val page = RegistryPageModel(registry, provider = "work")
        val alert: (String?) -> Unit = { page.load.alert = it }
        registry.showing("work", alert)
        registry.showFailure("work", "Sign-in expired. Please try again.")
        registry.showFailure("home", "Denied.")
        assertEquals("Sign-in expired. Please try again.", page.load.alert)
        registry.hidden(alert)
        registry.showFailure("work", "Store unavailable")
        assertEquals("Sign-in expired. Please try again.", page.load.alert)
        assertEquals("Store unavailable", registry.takeAlert("work"))
        assertEquals("Denied.", registry.takeAlert("home"))
    }

    @Test
    fun `a later notice or sign-in failure wins over callback cleanup and failed refreshes`() {
        lists()
        val page = RegistryPageModel(registry, provider = "work")
        registry.showFailure("work", "Could not reach Fleet.", attempt = "a1")
        registry.leaveNotice("Review the newer version.")
        registry.showing("work") { page.load.alert = it }
        page.load.open()
        idle()
        registry.clearAttemptFailure("work", "a1")
        assertEquals("Review the newer version.", page.load.alert)

        registry.showFailure("work", "Sign-in expired.")
        listFailure = IOException()
        page.load.refresh()
        idle()
        registry.refreshFailed("work", "Could not reach Fleet.")
        assertEquals("Sign-in expired.", page.load.alert)
    }

    @Test
    fun `typed keys keep their text and caret when the lists refresh, by connection and method`() {
        val page = RegistryPageModel(registry, provider = "work")
        val key = SignInMethod("key", "API key", "api_key")
        val connection = Connection("work:account", "work", "Work", methods = listOf(key))
        val field = page.keyField(connection, key)
        field.edit {
            append("sk-12")
            selection = TextRange(2)
        }
        lists()
        val redrawn = page.keyField(connection.copy(title = "Renamed", connected = true), key)
        assertSame(field, redrawn)
        assertEquals("sk-12", redrawn.text.toString())
        assertEquals(TextRange(2), redrawn.selection)
        assertEquals("", page.keyField(connection.copy(id = "work:other"), key).text.toString())
        assertEquals("", page.keyField(connection, key.copy(name = "token")).text.toString())
    }

    @Test
    fun `a page says it is loading only after half a second`() {
        val answer = CompletableDeferred<Unit>()
        val waiting = ProviderRegistry(CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)) { request ->
            answer.await()
            ApiResponse(Json.parseToJsonElement(if (request.path == "/providers") providers else "[]"), null)
        }
        val load = ListsLoad(waiting, CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate))
        load.open()
        idle(499)
        assertFalse(load.slow)
        idle(1)
        assertTrue(load.slow)

        answer.complete(Unit)
        idle()
        assertFalse(load.slow)
        assertTrue(load.loaded)
    }

    @Test
    fun `a first load failure is the page's, and a later one an alert`() {
        listFailure = IOException("down")
        val page = RegistryPageModel(registry)
        page.load.open()
        idle(500)
        assertEquals("Could not reach Fleet.", page.load.failure)
        listFailure = null
        page.load.refresh()
        idle()
        assertNull(page.load.failure)
        assertNotNull(registry.lists)
        listFailure = IOException("down")
        page.load.refresh()
        idle()
        assertNull(page.load.failure)
        assertEquals("Could not reach Fleet.", page.load.alert)
    }

    @Test
    fun `each page has its own destination, and leaving pops back to where it came from`() {
        val stack = NavBackStack<Destination>(Destination.AgentList, Destination.Providers, Destination.Provider("work"), Destination.EditProvider("work"))
        stack.leave(Destination.Provider("work"))
        assertEquals(listOf(Destination.AgentList, Destination.Providers, Destination.Provider("work")), stack.toList())
        stack.add(Destination.Plugin("models"))
        stack.add(Destination.NewProvider("models"))
        stack.leave(Destination.Providers)
        assertEquals(
            listOf(Destination.AgentList, Destination.Providers, Destination.Provider("work"), Destination.Plugin("models"), Destination.Providers),
            stack.toList(),
        )
        assertEquals(
            setOf(
                Destination.Providers,
                Destination.Provider("a"),
                Destination.EditProvider("a"),
                Destination.NewProvider(),
                Destination.NewProvider("p"),
                Destination.Plugin("p"),
                Destination.Plugins,
                Destination.UpgradePlugin("p"),
                Destination.AddPlugin,
            ).size,
            9,
        )
    }

    @Test
    fun `a provider form chosen from what to add closes back to the choice, and a new provider replaces both`() {
        val stack = NavBackStack<Destination>(Destination.AgentList, Destination.Providers, Destination.NewProvider(), Destination.NewProvider("models"))
        stack.closeForm(Destination.Plugin("models"))
        assertEquals(listOf(Destination.AgentList, Destination.Providers, Destination.NewProvider()), stack.toList())
        stack.add(Destination.NewProvider("models"))
        stack.open(Destination.Provider("home"))
        assertEquals(listOf(Destination.AgentList, Destination.Providers, Destination.Provider("home")), stack.toList())

        val fromPlugin = NavBackStack<Destination>(Destination.Plugins, Destination.Plugin("models"), Destination.NewProvider("models"))
        fromPlugin.closeForm(Destination.Plugin("models"))
        assertEquals(listOf(Destination.Plugins, Destination.Plugin("models")), fromPlugin.toList())
        fromPlugin.add(Destination.NewProvider("models"))
        fromPlugin.open(Destination.Provider("home"))
        assertEquals(listOf(Destination.Plugins, Destination.Plugin("models"), Destination.Provider("home")), fromPlugin.toList())
    }

    @Test
    fun `typing in a form survives the lists refreshing`() {
        val model = editForm()
        val form = model.form!!
        model.form!!.config!!.form.fields.single().let { (it.control as TextControl).edit("{\"a\": 1}") }
        model.draw(lists())
        assertTrue(form === model.form)
        assertEquals("{\"a\": 1}", (form.config!!.form.fields.single().control as TextControl).text)
    }
}
