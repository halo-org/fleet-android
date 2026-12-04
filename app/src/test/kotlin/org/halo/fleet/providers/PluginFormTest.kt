package org.halo.fleet.providers

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.ApiResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** Checking, installing and upgrading plugins, as Fleet Web's plugin form does. */
class PluginFormTest {

    private fun json(text: String) = Json.parseToJsonElement(text)

    private val sent = mutableListOf<FleetRequest>()
    private var answer: (FleetRequest) -> JsonElement? = { null }

    private val send: Send = { request ->
        sent += request
        ApiResponse(answer(request), null)
    }

    private val installed = PluginRecord(
        "custom",
        source = "installed",
        status = "loaded",
        url = "oci://ghcr.io/owner/custom:1",
        sha256 = "old",
        imports = listOf("fleet:providers/roles@0.0.0", "wasi:http/client@0.3.0"),
        version = "3",
    )

    private val providers = """[
        {"name": "work", "plugin": "custom", "version": "5", "capabilities": {"roles": "read", "filesystem": [{"host_path": "data", "guest_path": "/state"}]}},
        {"name": "home", "plugin": "custom", "version": "2", "capabilities": {"roles": "read"}},
        {"name": "other", "plugin": "tasks", "version": "9", "capabilities": {}}
    ]"""

    private val preview = """{
        "sha256": "new",
        "imports": ["fleet:providers/roles@0.0.0", "fleet:providers/blobs@0.0.0"],
        "providers": [
            {"name": "work", "current": {"roles": "read"}, "proposed": {"roles": "read", "blobs": true, "filesystem": [{"guest_path": "/state"}]}},
            {"name": "home", "current": {"roles": "read"}, "proposed": {"roles": "read", "filesystem": [{"guest_path": "/cache", "read_only": true}]}},
            {"name": "broken", "error": "Bad config"}
        ]
    }"""

    @Test
    fun `asks for a valid name and address before checking`() = runTest {
        val form = PluginForm(null)
        form.submit(send)
        assertEquals("Enter a plugin name of letters, digits, - and _.", form.error)
        form.rename("custom")
        form.editUrl("ftp://example.com/a.wasm")
        form.submit(send)
        assertEquals("Enter an HTTP or HTTPS URL, or an oci:// reference.", form.error)
        assertSame(form.urlFocus, form.focusRequest?.target)
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `checks the component, then installs it by its hash`() = runTest {
        val form = PluginForm(null)
        form.rename("custom")
        form.editUrl(" HTTPS://example.com/a.wasm ")
        answer = { json("""{"sha256": "abc", "imports": []}""") }
        assertEquals(PluginSubmit.Checked, form.submit(send))
        assertEquals(json("""{"url": "HTTPS://example.com/a.wasm"}"""), sent.single().body)
        assertEquals("/plugin-previews", sent.single().path)
        assertEquals("abc", form.checked!!.preview.sha256)
        assertFalse(form.canSubmit)
        form.arm()
        answer = { null }
        assertEquals(PluginSubmit.Saved("custom"), form.submit(send))
        assertEquals("/plugins/custom", sent[1].path)
        assertTrue(sent[1].create)
        assertEquals(json("""{"url": "HTTPS://example.com/a.wasm", "sha256": "abc"}"""), sent[1].body)
    }

    @Test
    fun `any edit invalidates the check`() = runTest {
        val form = PluginForm(null)
        form.rename("custom")
        form.editUrl("oci://example/custom")
        answer = { json("""{"sha256": "abc"}""") }
        form.submit(send)
        form.rename("custom-2")
        assertNull(form.checked)
    }

    @Test
    fun `install failures say that nothing was changed, or that it may have been`() = runTest {
        val form = PluginForm(null)
        form.rename("custom")
        form.editUrl("oci://example/custom")
        answer = { json("""{"sha256": "abc"}""") }
        form.submit(send)
        form.arm()
        answer = { throw ApiError(412, "precondition_failed", "Resource changed") }
        form.submit(send)
        assertEquals("A plugin named custom already exists. Nothing was changed.", form.error)
        answer = { throw ApiError(400, "invalid_request", "The component did not compile") }
        form.submit(send)
        assertEquals("The component did not compile\nNothing was changed.", form.error)
        answer = { throw ApiError(502, null, "Bad gateway") }
        form.submit(send)
        assertEquals("Bad gateway The change may still have been made. Check before trying again.", form.error)
        answer = { throw IOException("reset") }
        form.submit(send)
        assertEquals("Could not reach Fleet. The change may still have been made. Check before trying again.", form.error)
    }

    @Test
    fun `an upgrade lists providers before the preview and shows how each one's needs change`() = runTest {
        val form = PluginForm(installed)
        assertEquals("oci://ghcr.io/owner/custom:1", form.url)
        answer = { request -> json(if (request.path == "/providers") providers else preview) }
        form.submit(send)
        assertEquals(listOf("/providers", "/plugin-previews"), sent.map { it.path })
        assertEquals(json("""{"url": "oci://ghcr.io/owner/custom:1", "name": "custom"}"""), sent[1].body)
        val (work, home, broken) = form.checked!!.changes
        assertEquals(listOf("Read and create attachments", "Mount a directory at /state"), work.needs!!.added.map { it.text })
        assertTrue(work.offersUpdate)
        assertTrue(home.offersUpdate)
        assertFalse(broken.offersUpdate)
        // Choices start from the provider's own: work keeps its directory for /state.
        assertEquals("data", work.choiceFields!!.mounts.single().text)
    }

    @Test
    fun `an upgrade replaces only the chosen providers at their listed versions`() = runTest {
        val form = PluginForm(installed)
        answer = { request -> json(if (request.path == "/providers") providers else preview) }
        form.submit(send)
        form.arm()
        val (work, home) = form.checked!!.changes
        home.update = true
        // A chosen provider whose mount has no directory can't be upgraded yet.
        assertNull(form.submit(send))
        assertEquals("Choose a server directory for /cache in home.", form.error)
        assertSame(home.choiceFields!!.mounts.single().focus, form.focusRequest?.target)
        home.update = false
        work.update = true
        answer = { null }
        assertEquals(PluginSubmit.Saved("custom"), form.submit(send))
        val upgrade = sent.last()
        assertEquals("3", upgrade.version)
        assertFalse(upgrade.create)
        assertEquals(
            json(
                """{"url": "oci://ghcr.io/owner/custom:1", "sha256": "new", "providers": {
                    "work": {"version": "5", "capabilities": {"roles": "read", "blobs": true, "filesystem": [{"host_path": "data", "guest_path": "/state"}]}}
                }}""",
            ),
            upgrade.body,
        )
    }

    @Test
    fun `an upgrade without chosen providers sends none, and a conflict keeps Fleet's message`() = runTest {
        val form = PluginForm(installed)
        answer = { request -> json(if (request.path == "/providers") providers else preview) }
        form.submit(send)
        form.arm()
        answer = { throw ApiError(412, "precondition_failed", "Provider work changed") }
        assertEquals(PluginSubmit.Conflict("Provider work changed\nNothing was changed."), form.submit(send))
        assertEquals(json("""{"url": "oci://ghcr.io/owner/custom:1", "sha256": "new"}"""), sent.last().body)
    }

    @Test
    fun `a provider's access changes only as far as the upgrade asks`() {
        val stored = ProviderRecord("work", plugin = "custom", version = "5", capabilities = json("""{"workspaces": ["a"], "blobs": true}""") as JsonObject)
        val change = ProviderChange(
            UpgradeEntry("work", proposed = json("""{"blobs": true, "workspaces": true, "http": ["https://api.example.com"]}""") as JsonObject),
            stored,
            names = listOf("a", "b"),
        )
        assertTrue(change.offersUpdate)
        assertTrue(change.choiceFields!!.isChosen("a"))
        assertEquals(listOf("Send requests to https://api.example.com"), change.changes.added.map { it.text })
        change.choiceFields!!.choose("b", true)
        assertEquals(listOf("Use workspaces from b", "Send requests to https://api.example.com"), change.changes.added.map { it.text })
        assertEquals(json("""{"blobs": true, "workspaces": ["a", "b"], "http": ["https://api.example.com"]}"""), change.toGrant())
    }
}
