package org.halo.fleet.roles

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.FleetApi
import org.halo.fleet.api.newId
import org.halo.fleet.api.prepareWrite
import org.halo.fleet.form.EntriesControl
import org.halo.fleet.form.TextControl
import org.halo.fleet.session.ServerAddress
import org.halo.fleet.session.Session
import org.halo.fleet.ui.roles.RolePage
import org.halo.fleet.ui.roles.SectionKind
import org.halo.fleet.ui.roles.SelectionRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Creates, edits, conflicts over and deletes a role on a running Fleet
 * sandbox. Set FLEET_SANDBOX_URL and FLEET_SANDBOX_TOKEN to run it. The role
 * is named `test-…` and is deleted at the end.
 */
class RoleSandboxTest {

    private val url: String? = System.getenv("FLEET_SANDBOX_URL")

    @Test
    fun `a role is created, edited over a conflict and deleted`() = runBlocking {
        assumeTrue("FLEET_SANDBOX_URL is not set", url != null)
        val server = (ServerAddress.parse(url!!) as ServerAddress.Parsed.Valid).address
        val session = Session(server, System.getenv("FLEET_SANDBOX_TOKEN").orEmpty())
        val api = FleetApi(lazyOf(OkHttpClient()))
        val read: suspend (String) -> org.halo.fleet.api.ApiResponse = { api.request(session, it) }
        val write: suspend (org.halo.fleet.api.WriteOperation) -> org.halo.fleet.api.ApiResponse = { api.write(session, it) }
        val name = "test-android-${newId().takeLast(8)}"
        val path = "/roles/$name"
        try {
            // A new role from the editor's fields, with a tool added as an entry.
            val created = RoleEdit(null, null, write, read)
            val settings = RoleSettings(created.fields.settings)
            val model = (settings.form!!.fields.first { it.name == "model" }.control as org.halo.fleet.form.GroupControl)
            (model.fields.first { it.name == "name" }.control as TextControl).edit("sandbox:scripted")
            val tools = settings.form!!.fields.first { it.name == "tools" }.control as EntriesControl
            tools.add()
            tools.entries.single().rename("read")
            (tools.entries.single().fields.first { it.name == "name" }.control as TextControl).edit("tools:read")
            created.fields = created.fields.copy(
                name = name,
                title = "Test role",
                hidden = true,
                systemPrompt = "Follow the script.\n<rules>\nBe brief.\n</rules>\n",
                settings = settings.check(created.fields.settings),
            )
            assertEquals(name, created.save())

            // Its name is taken now.
            val again = RoleEdit(null, null, write, read)
            again.fields = created.fields
            assertEquals(412, runCatching { again.save() }.exceptionOrNull().let { (it as ApiError).status })

            val role = read(path).data as JsonObject
            val page = RolePage(role)
            assertTrue(page.hidden)
            assertEquals("Test role", page.title)
            val tool = page.sections.first { it.kind == SectionKind.Tools }.rows.single() as SelectionRow
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val providerTools = ProviderTools(scope, read)
            val lookup = lookUpTools(providerTools::load, SelectionKind.Tool, tool.lookUp!!.name)
            assertTrue(lookup is ToolLookup.Tool)
            assertEquals(ToolLookup.Unknown("nowhere"), lookUpTools(providerTools::load, SelectionKind.Toolkit, "nowhere:default"))
            scope.cancel()

            // Another client changes it while it is being edited.
            val edit = RoleEdit(role, null, write, read)
            edit.fields = edit.fields.copy(description = "Edited here.")
            val elsewhere = JsonObject(role.filterKeys { it != "name" && it != "version" } + ("description" to JsonPrimitive("Edited elsewhere.")))
            write(prepareWrite(path, elsewhere, method = "PUT", version = role.getValue("version").let { (it as JsonPrimitive).content }))
            assertEquals(412, runCatching { edit.save() }.exceptionOrNull().let { (it as ApiError).status })
            assertTrue(edit.conflict)
            edit.refresh()
            assertFalse(edit.conflict)
            assertEquals("Edited here.", edit.fields.description)
            edit.save()
            val saved = read(path).data as JsonObject
            assertEquals(JsonPrimitive("Edited here."), saved["description"])
            assertEquals(JsonPrimitive("Follow the script.\n<rules>\nBe brief.\n</rules>\n"), saved["system_prompt"])

            // Deleting the version first loaded needs a second confirmation.
            val deletion = RoleEdit(role, null, write, read)
            assertEquals(412, runCatching { deletion.delete() }.exceptionOrNull().let { (it as ApiError).status })
            assertEquals((saved.getValue("version") as JsonPrimitive).content, deletion.deleteVersion)
            deletion.delete()
            assertEquals(404, runCatching { read(path) }.exceptionOrNull().let { (it as ApiError).status })
        } finally {
            runCatching {
                val current = read(path).data as JsonObject
                write(prepareWrite(path, null, method = "DELETE", version = (current.getValue("version") as JsonPrimitive).content))
            }
        }
    }
}
