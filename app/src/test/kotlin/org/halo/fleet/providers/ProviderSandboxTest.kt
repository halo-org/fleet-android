package org.halo.fleet.providers

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.FleetApi
import org.halo.fleet.api.newId
import org.halo.fleet.session.ServerAddress
import org.halo.fleet.session.Session
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Lists, creates, edits over a conflict and deletes a provider on a running
 * Fleet sandbox. Set FLEET_SANDBOX_URL and FLEET_SANDBOX_TOKEN to run it.
 * The provider is named `test-…` and is deleted at the end.
 */
class ProviderSandboxTest {

    private val url: String? = System.getenv("FLEET_SANDBOX_URL")

    @Test
    fun `a provider is reviewed, created, edited over a conflict and deleted`() = runBlocking {
        assumeTrue("FLEET_SANDBOX_URL is not set", url != null)
        val server = (ServerAddress.parse(url!!) as ServerAddress.Parsed.Valid).address
        val session = Session(server, System.getenv("FLEET_SANDBOX_TOKEN").orEmpty())
        val api = FleetApi(lazyOf(OkHttpClient()))
        val send: Send = { request -> with(request) { api.request(session, path, method, body, null, version, create, timeout) } }
        val name = "test-android-${newId().takeLast(8)}"

        val lists = loadLists(send)
        assertTrue(lists.managed)
        assertTrue(lists.groups.any { it.name == "tasks" && it.plugin?.loaded == true })
        try {
            val form = ProviderForm(null, lists.plugins!!, lists.providers.map { it.name }, selected = "tasks")
            form.rename(name)
            assertEquals(ProviderSubmit.Reviewed, form.submit(send))
            assertEquals(listOf("Read and cancel the agent’s other tool calls"), accessLines(form.reviewed!!.capabilities).map { it.text })
            form.arm()
            assertEquals(form.error, ProviderSubmit.Saved(name), form.submit(send))

            // Its name is taken now. Fleet takes the same write again as a replay, so this one differs.
            val again = ProviderForm(null, lists.plugins!!, emptyList(), selected = "tasks")
            again.rename(name)
            again.submit(send)
            again.reviewed!!.editJson("{}")
            again.arm()
            again.submit(send)
            assertEquals("A provider named $name already exists.", again.error)

            val created = loadLists(send).provider(name)!!
            assertEquals("tasks", created.plugin)
            assertEquals(JsonPrimitive(true), created.capabilities!!["tool_calls"])

            // An edit that removes the grant, saved at a version that has moved on, conflicts.
            val stale = ProviderForm(created.copy(version = "1"), lists.plugins!!, emptyList(), null)
            stale.submit(send)
            stale.reviewed!!.editJson("{}")
            stale.arm()
            assertEquals(ProviderSubmit.Conflict, stale.submit(send))

            val edit = ProviderForm(created, lists.plugins!!, emptyList(), null)
            edit.submit(send)
            edit.reviewed!!.editJson("{}")
            assertEquals(listOf("Read and cancel the agent’s other tool calls"), edit.reviewed!!.changes!!.removed.map { it.text })
            edit.arm()
            assertEquals(edit.error, ProviderSubmit.Saved(name), edit.submit(send))
            val edited = loadLists(send).provider(name)!!
            assertTrue(accessLines(edited.capabilities).isEmpty())

            assertEquals(412, (runCatching { deleteProvider(send, name, created.version) }.exceptionOrNull() as ApiError).status)
            deleteProvider(send, name, edited.version)
            assertEquals(null, loadLists(send).provider(name))
        } finally {
            loadLists(send).provider(name)?.let { runCatching { deleteProvider(send, name, it.version) } }
        }
    }

    @Test
    fun `Fleet's reasons for refusing a plugin are shown, and nothing changes`() = runBlocking {
        assumeTrue("FLEET_SANDBOX_URL is not set", url != null)
        val server = (ServerAddress.parse(url!!) as ServerAddress.Parsed.Valid).address
        val session = Session(server, System.getenv("FLEET_SANDBOX_TOKEN").orEmpty())
        val api = FleetApi(lazyOf(OkHttpClient()))
        val send: Send = { request -> with(request) { api.request(session, path, method, body, null, version, create, timeout) } }
        val form = PluginForm(null)
        form.rename("test-android")
        form.editUrl("https://example.com/a.wasm")
        form.submit(send)
        assertTrue(form.error!!, form.error!!.startsWith("Could not preview plugin"))
        val removal = runCatching { removePlugin(send, "tasks", "1") }.exceptionOrNull() as ApiError
        assertTrue(removal.status == 412 || removal.status == 400)
        assertTrue(loadLists(send).plugins!!.any { it.name == "tasks" })
        // A provider preview reads requirements from the plugin.
        assertEquals(JsonPrimitive(true), previewProvider(send, "tools", JsonObject(emptyMap()), null)!!["workspaces"])
    }
}
