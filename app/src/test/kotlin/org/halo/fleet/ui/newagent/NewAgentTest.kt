package org.halo.fleet.ui.newagent

import android.os.Looper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.form.TextControl
import org.halo.fleet.sync.RoleList
import org.halo.fleet.sync.RoleSummary
import org.halo.fleet.sync.Roles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.io.IOException
import java.text.Collator
import java.util.Locale

/** Loading roles, choosing one and reading its parameters for `POST /agents`. */
@RunWith(RobolectricTestRunner::class)
class NewAgentTest {

    private val listed = """[
        {"name": "writer", "title": "Writer", "description": "Drafts prose.", "hidden": false,
         "parameters": {"tone": {"schema": {"type": "string"}, "required": true}}},
        {"name": "assistant", "title": "Assistant", "hidden": false, "parameters": {}},
        {"name": "internal", "title": "Internal", "hidden": true, "parameters": {}},
        {"name": "broken", "hidden": false, "error": "Unknown model", "parameters": {}}
    ]"""

    private var answer: () -> ApiResponse = { ApiResponse(Json.parseToJsonElement(listed), "1") }

    private fun roles() = Roles(read = { answer() }, decoding = Dispatchers.Unconfined)

    @Test
    fun `roles that are hidden or broken are not offered, but all give titles`() = runTest {
        val roles = roles()
        roles.load()
        val list = roles.list.value as RoleList.Loaded
        assertEquals(listOf("writer", "assistant"), list.offered.map { it.name })
        assertEquals("Internal", roles.titles.value["internal"])
        assertEquals("broken", roles.titles.value["broken"])
    }

    @Test
    fun `a failed read can be retried`() = runTest {
        answer = { throw IOException("offline") }
        val roles = roles()
        roles.load()
        assertEquals(RoleList.Failed, roles.list.value)
        answer = { ApiResponse(Json.parseToJsonElement(listed), "1") }
        roles.load()
        assertTrue(roles.list.value is RoleList.Loaded)
    }

    @Test
    fun `the chosen role comes first, then the remembered one, then the first offered`() {
        val offered = listOf(role("a"), role("b"), role("c"))
        assertEquals("b", selectedRole(offered, chosen = "b", remembered = "c")?.name)
        assertEquals("c", selectedRole(offered, chosen = null, remembered = "c")?.name)
        assertEquals("a", selectedRole(offered, chosen = "gone", remembered = "hidden")?.name)
        assertEquals(null, selectedRole(emptyList(), chosen = null, remembered = null))
    }

    @Test
    fun `the chooser sorts by title and matches every word`() {
        val roles = listOf(
            role("zeta", title = "Ärger"),
            role("helper", description = "Shares its parent's workspace."),
            role("assistant", title = "Assistant", description = "Follows the script."),
        )
        val sorted = chooserOrder(roles, Collator.getInstance(Locale.GERMAN))
        assertEquals(listOf("zeta", "assistant", "helper"), sorted.map { it.name })
        assertEquals(listOf("helper"), sorted.matching("  PARENT  work ").map { it.name })
        assertEquals(sorted, sorted.matching(""))
        assertEquals(emptyList<RoleSummary>(), sorted.matching("script parent"))
    }

    @Test
    fun `a name is shown beside a title that differs from it`() {
        assertTrue(role("code", title = "Coder").showsName)
        assertFalse(role("coder", title = "Coder").showsName)
        assertFalse(role("coder").showsName)
    }

    @Test
    fun `the page reads the role and parameters for a new agent, opening the options to show a problem`() = runTest {
        val roles = roles().also { it.load() }
        val context = RuntimeEnvironment.getApplication()
        val viewModel = NewAgentViewModel(roles, LastRole(context, "https://fleet.example.com/"))
        val page = awaitPage(viewModel, roles)
        assertEquals("writer", page.role.name)
        assertFalse(viewModel.optionsOpen)
        assertEquals(NewAgentInput.Invalid("tone: Enter a value."), viewModel.newAgent())
        // The options open, so the row with the problem shows it.
        assertTrue(viewModel.optionsOpen)
        viewModel.showOptions(false)
        (page.form.fields.single().control as TextControl).edit("dry")
        assertEquals(NewAgentInput.Ready("writer", JsonObject(mapOf("tone" to Json.parseToJsonElement("\"dry\"")))), viewModel.newAgent())

        // Each role keeps its own form.
        viewModel.choose("assistant")
        assertEquals(NewAgentInput.Ready("assistant", JsonObject(emptyMap())), viewModel.newAgent())
        viewModel.choose("writer")
        assertSame(page.form, (viewModel.page(roles.list.value) as NewAgentPage.Ready).form)

        // The role an agent was created with is where the next one starts.
        LastRole(context, "https://fleet.example.com/").save("assistant")
        val next = NewAgentViewModel(roles, LastRole(context, "https://fleet.example.com/"))
        assertEquals("assistant", awaitPage(next, roles).role.name)
        val elsewhere = NewAgentViewModel(roles, LastRole(context, "https://other.example.com/"))
        assertEquals("writer", awaitPage(elsewhere, roles).role.name)
    }

    @Test
    fun `there is no role to send until roles load`() {
        val viewModel = NewAgentViewModel(roles(), LastRole(RuntimeEnvironment.getApplication(), "https://fleet.example.com/"))
        assertEquals(NewAgentInput.NoRole, viewModel.newAgent())
    }

    /** The page once the remembered role has been read, off the main thread. */
    private fun awaitPage(viewModel: NewAgentViewModel, roles: Roles): NewAgentPage.Ready {
        repeat(200) {
            shadowOf(Looper.getMainLooper()).idle()
            (viewModel.page(roles.list.value) as? NewAgentPage.Ready)?.let { return it }
            Thread.sleep(5)
        }
        error("The page did not load")
    }

    private fun role(name: String, title: String? = null, description: String? = null) =
        RoleSummary(name, title, description)
}
