package org.halo.fleet.providers

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.form.FieldKind
import org.halo.fleet.form.TextControl
import org.halo.fleet.form.ToggleControl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** The provider form's config, review and save, as Fleet Web's form does them. */
class ProviderFormTest {

    private fun json(text: String) = Json.parseToJsonElement(text) as JsonObject

    private val sent = mutableListOf<FleetRequest>()
    private var answer: (FleetRequest) -> JsonElement? = { null }

    private val send: Send = { request ->
        sent += request
        ApiResponse(answer(request), null)
    }

    private val schema = json(
        """{"type": "object", "required": ["base_url"], "properties": {
             "base_url": {"type": "string", "title": "Base URL", "format": "uri"},
             "api_key": {"type": "string", "writeOnly": true, "description": "The key."},
             "timeout": {"type": ["integer", "null"], "default": 30},
             "verbose": {"type": "boolean"}
           }}""",
    )
    private val models = PluginRecord("models", source = "bundled", status = "loaded", schema = schema)
    private val stored = ProviderRecord(
        "work",
        plugin = "models",
        status = "loaded",
        config = json("""{"base_url": "https://a.example.com", "timeout": 10, "legacy": [1, 2]}"""),
        capabilities = json("""{"http": ["https://a.example.com"], "credentials": true}"""),
        version = "7",
    )

    private fun ConfigForm.text(name: String) = form.fields.first { it.name == name }.control as TextControl

    @Test
    fun `leaves untouched and emptied secrets out of the config`() {
        val schema = json("""{"type": "object", "properties": {"api_key": {"type": "integer", "writeOnly": true}, "base_url": {"type": "string"}}}""")
        fun field(name: String, value: JsonElement?, empty: Boolean = value == JsonPrimitive("")) = ConfigEntry(name, empty) {
            if (name == "api_key" && value == JsonPrimitive("")) throw IllegalStateException("Enter a number.")
            value
        }
        assertEquals(json("""{"base_url": ""}"""), configBody(schema, listOf(field("api_key", null), field("base_url", JsonPrimitive("")))))
        assertEquals(
            json("""{"base_url": "https://a"}"""),
            configBody(schema, listOf(field("api_key", JsonPrimitive("")), field("base_url", JsonPrimitive("https://a")))),
        )
        assertEquals(
            json("""{"api_key": 42, "constructor": 1}"""),
            configBody(schema, listOf(field("api_key", JsonPrimitive(42)), field("constructor", JsonPrimitive(1)))),
        )
    }

    @Test
    fun `sends a secret marked for removal as null, and otherwise keeps or replaces it`() {
        val schema = json("""{"type": "object", "properties": {"api_key": {"type": "string", "writeOnly": true}, "base_url": {"type": "string"}}}""")
        val base = ConfigEntry("base_url", empty = false) { JsonPrimitive("https://a") }
        // Untouched fields read as null. A field marked for removal is never read.
        fun secret(value: String?, removed: Boolean) = ConfigEntry("api_key", empty = value == null, removed = removed) {
            check(!removed) { "Read a removed secret." }
            value?.let(::JsonPrimitive)
        }
        fun body(field: ConfigEntry) = configBody(schema, listOf(field, base))
        assertEquals(json("""{"base_url": "https://a"}"""), body(secret(null, false)))
        assertEquals(json("""{"api_key": "new", "base_url": "https://a"}"""), body(secret("new", false)))
        assertEquals(json("""{"api_key": null, "base_url": "https://a"}"""), body(secret("new", true)))
        assertEquals(json("""{"api_key": null, "base_url": "https://a"}"""), body(secret(null, true)))
        assertEquals(json("""{"base_url": "https://a"}"""), configBody(schema, listOf(ConfigEntry("base_url", false, removed = true) { JsonPrimitive("https://a") })))
    }

    @Test
    fun `an edited config keeps saved values as they were and secrets unless changed`() {
        val config = ConfigForm(schema, stored.config, editing = true)
        assertEquals(json("""{"base_url": "https://a.example.com", "timeout": 10, "legacy": [1, 2]}"""), config.read())
        assertEquals("api_key", config.removable.single())
        assertEquals("The key. Leave empty to keep the saved value.", config.form.fields.first { it.name == "api_key" }.description)
        // Saved keys the schema does not name keep a field of their own.
        assertEquals(FieldKind.Json, config.form.fields.first { it.name == "legacy" }.kind)

        config.text("api_key").edit("sk-new")
        assertEquals(JsonPrimitive("sk-new"), config.read()["api_key"])
        config.text("api_key").edit("")
        assertFalse("api_key" in config.read())
        config.remove("api_key", true)
        assertEquals(JsonNull, config.read()["api_key"])

        // Emptying a value that may be null saves null.
        config.text("timeout").edit("")
        assertEquals(JsonNull, config.read()["timeout"])
    }

    @Test
    fun `a new provider reads its secrets like any other field and asks for required ones`() {
        val config = ConfigForm(schema, JsonObject(emptyMap()), editing = false)
        assertTrue(config.removable.isEmpty())
        assertEquals("The key.", config.form.fields.first { it.name == "api_key" }.description)
        assertEquals("Base URL: Enter a value.", assertThrows(FormProblem::class.java) { config.read() }.message)
        config.text("base_url").edit("https://b.example.com")
        config.text("api_key").edit("sk-1")
        assertEquals(json("""{"base_url": "https://b.example.com", "api_key": "sk-1"}"""), config.read())
        // A switch left unset shows its default, off when the schema gives none, and is not sent.
        assertFalse((config.form.fields.first { it.name == "verbose" }.control as ToggleControl).checked)
        assertEquals("30", config.text("timeout").placeholder)
    }

    @Test
    fun `a plugin without properties takes the config as JSON`() {
        val config = ConfigForm(json("""{"type": "object", "properties": {}}"""), json("""{"a": 1}"""), editing = true)
        assertTrue(config.whole)
        assertEquals("Configuration", config.form.fields.single().title)
        assertEquals(json("""{"a": 1}"""), config.read())
        val empty = ConfigForm(null, JsonObject(emptyMap()), editing = false)
        assertEquals(JsonObject(emptyMap()), empty.read())
    }

    @Test
    fun `a config Fleet did not list must be entered again as JSON`() {
        val config = ConfigForm(schema, null, editing = true)
        assertTrue(config.unreadable)
        assertTrue(config.whole)
        assertEquals("Enter the configuration as JSON, or {} for none.", assertThrows(FormProblem::class.java) { config.read() }.message)
        config.text("config").edit("{}")
        assertEquals(JsonObject(emptyMap()), config.read())
    }

    private fun newForm(plugins: List<PluginRecord> = listOf(models), selected: String? = null) =
        ProviderForm(null, plugins, listOf("work", "home"), selected)

    @Test
    fun `a new provider is reviewed, then created with the access its config needs`() = runTest {
        val form = newForm()
        form.config!!.text("base_url").edit("https://b.example.com")
        assertNull(form.submit(send))
        assertEquals("Enter a provider name of letters, digits, - and _.", form.error)
        assertSame(form.nameFocus, form.focusRequest?.target)
        assertTrue(sent.isEmpty())

        form.rename("home-2")
        answer = { json("""{"requirements": {"http": ["https://b.example.com"], "credentials": true, "process": false, "workspaces": false}}""") }
        assertEquals(ProviderSubmit.Reviewed, form.submit(send))
        assertEquals(FleetRequest("/provider-previews", "POST", json("""{"plugin": "models", "config": {"base_url": "https://b.example.com"}}"""), timeout = sent[0].timeout), sent[0])
        val review = form.reviewed!!
        assertEquals(listOf("Send requests to https://b.example.com", "Read saved sign-ins for this provider"), accessLines(review.capabilities).map { it.text })
        assertFalse(form.armed)
        assertNull(form.submit(send))
        assertEquals(1, sent.size)

        form.arm()
        answer = { null }
        assertEquals(ProviderSubmit.Saved("home-2"), form.submit(send))
        assertEquals("/providers/home-2", sent[1].path)
        assertEquals("PUT", sent[1].method)
        assertTrue(sent[1].create)
        assertNull(sent[1].version)
        assertEquals(
            json("""{"plugin": "models", "config": {"base_url": "https://b.example.com"}, "capabilities": {"http": ["https://b.example.com"], "credentials": true}}"""),
            sent[1].body,
        )
    }

    @Test
    fun `any edit but the name invalidates the review`() = runTest {
        val form = newForm()
        form.rename("home")
        form.config!!.text("base_url").edit("https://b.example.com")
        answer = { json("""{"requirements": {}}""") }
        form.submit(send)
        form.rename("home-2")
        assertNotNull(form.reviewed)
        form.config!!.text("base_url").edit("https://c.example.com")
        assertNull(form.reviewed)
    }

    @Test
    fun `choosing another plugin rebuilds the config fields`() {
        val other = PluginRecord("tasks", status = "loaded", schema = json("""{"type": "object", "properties": {"limit": {"type": "integer"}}}"""))
        val failed = PluginRecord("broken", status = "failed")
        val form = newForm(listOf(models, failed, other), selected = "tasks")
        assertEquals(listOf("models", "tasks"), form.available)
        assertEquals("tasks", form.plugin)
        assertEquals(listOf("limit"), form.config!!.form.fields.map { it.name })
        form.choosePlugin("models")
        assertEquals(listOf("base_url", "api_key", "timeout", "verbose"), form.config!!.form.fields.map { it.name })
        assertTrue(form.changed)
    }

    @Test
    fun `the config follows the schema of the plugin in use`() {
        val shadowed = PluginRecord("models", source = "installed", status = "failed", error = "Shadowed")
        val form = newForm(listOf(shadowed, models))
        assertEquals(listOf("models"), form.available)
        assertEquals(listOf("base_url", "api_key", "timeout", "verbose"), form.config!!.form.fields.map { it.name })
    }

    @Test
    fun `with no loaded plugins a provider cannot be added`() {
        val form = newForm(listOf(PluginRecord("broken", status = "failed")))
        assertNull(form.config)
        assertFalse(form.canSubmit)
    }

    @Test
    fun `a taken name or a lost answer says so`() = runTest {
        val form = newForm()
        form.rename("work")
        form.config!!.text("base_url").edit("https://b.example.com")
        answer = { json("""{"requirements": {}}""") }
        form.submit(send)
        form.arm()
        answer = { throw ApiError(412, "precondition_failed", "Resource changed") }
        assertNull(form.submit(send))
        assertEquals("A provider named work already exists.", form.error)
        answer = { throw IOException("reset") }
        form.submit(send)
        assertEquals("Could not reach Fleet. The change may still have been made. Check before trying again.", form.error)
        answer = { throw ApiError(400, "invalid_request", "Plugin models rejected the config") }
        form.submit(send)
        assertEquals("Plugin models rejected the config", form.error)
    }

    @Test
    fun `an edit starts from the current grant, lists what changes and saves at its version`() = runTest {
        val form = ProviderForm(stored, listOf(models), listOf("work"), null)
        answer = { json("""{"requirements": {"http": ["https://b.example.com"], "credentials": true}}""") }
        form.submit(send)
        assertEquals("work", (sent[0].body as JsonObject)["name"]?.let { (it as JsonPrimitive).content })
        val review = form.reviewed!!
        assertEquals(listOf("Send requests to https://b.example.com"), review.changes!!.added.map { it.text })
        assertEquals(listOf("Send requests to https://a.example.com"), review.changes!!.removed.map { it.text })
        form.arm()
        answer = { throw ApiError(412, "precondition_failed", "Resource changed") }
        assertEquals(ProviderSubmit.Conflict, form.submit(send))
        assertEquals("7", sent[1].version)
        assertFalse(sent[1].create)
    }

    @Test
    fun `without requirements the review starts from the current grant, or nothing`() {
        val editing = AccessReview(null, stored.capabilities, editing = true, names = emptyList())
        assertEquals(stored.capabilities, editing.capabilities)
        assertTrue(editing.changes!!.none)
        val adding = AccessReview(null, null, editing = false, names = emptyList())
        assertEquals(JsonObject(emptyMap()), adding.capabilities)
        assertNull(adding.changes)
    }

    @Test
    fun `directories and workspace providers stay in step with the JSON`() {
        val requirements = json("""{"filesystem": [{"guest_path": "/state", "read_only": false}], "workspaces": true, "blobs": true}""")
        val review = AccessReview(requirements, null, editing = false, names = listOf("sandbox", "agents"))
        assertEquals(listOf("sandbox", "agents"), review.choices.workspaces)
        val mount = review.choices.mounts.single()
        review.choices.editMount(mount, " data ")
        review.choices.choose("agents", true)
        assertEquals(
            json("""{"filesystem": [{"host_path": "data", "guest_path": "/state", "read_only": false}], "blobs": true, "workspaces": ["agents"]}"""),
            review.capabilities,
        )
        review.editJson("""{"filesystem": [{"host_path": "other", "guest_path": "/state"}], "workspaces": ["sandbox"]}""")
        assertEquals("other", mount.text)
        assertTrue(review.choices.isChosen("sandbox"))
        assertFalse(review.choices.isChosen("agents"))
        review.editJson("[]")
        assertEquals("Access must be a JSON object.", review.problem)
        assertNull(review.capabilities)
    }

    @Test
    fun `a mount without a directory blocks saving and takes focus`() {
        val requirements = json("""{"filesystem": [{"guest_path": "/state"}]}""")
        val review = AccessReview(requirements, null, editing = false, names = emptyList())
        assertEquals("Choose a server directory for /state.", assertThrows(FormProblem::class.java) { review.toGrant() }.message)
        val mount = review.choices.mounts.single()
        assertSame(mount.focus, review.focusRequest?.target)
        // Its row says so until a directory is typed.
        assertEquals("Choose a server directory for /state.", mount.problem)
        review.choices.editMount(mount, "./state")
        assertNull(mount.problem)
        review.choices.editMount(mount, "")
        // A mount added in the JSON has no field of its own, so the JSON opens and takes focus.
        review.editJson("""{"filesystem": [{"host_path": "a", "guest_path": "/state"}, {"guest_path": "/extra"}]}""")
        assertThrows(FormProblem::class.java) { review.toGrant() }
        assertTrue(review.showJson)
        assertSame(review.jsonFocus, review.focusRequest?.target)
    }
}
