package org.halo.fleet.ui.newagent

import android.os.Looper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.form.TextControl
import org.halo.fleet.sync.RoleList
import org.halo.fleet.sync.Roles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** Saving or deleting a role refreshes what the new-agent page offers. */
@RunWith(RobolectricTestRunner::class)
class RoleChangeTest {

    private var listed = """[
        {"name": "writer", "title": "Writer", "parameters": {"tone": {"schema": {"type": "string"}}}},
        {"name": "assistant", "title": "Assistant", "parameters": {}}
    ]"""
    private var reads = 0
    private val roles = Roles(read = {
        reads++
        ApiResponse(Json.parseToJsonElement(listed), null)
    }, decoding = Dispatchers.Unconfined)

    @Test
    fun `a changed role is read again and its form drawn anew`() {
        runBlocking { roles.load() }
        val viewModel = NewAgentViewModel(roles, LastRole(RuntimeEnvironment.getApplication(), "https://roles.example.com/"))
        val before = awaitPage(viewModel)
        (before.form.fields.single().control as TextControl).edit("dry")

        listed = """[{"name": "writer", "title": "Prose writer", "parameters": {"tone": {"schema": {"type": "string"}}}}]"""
        viewModel.roleChanged("writer")
        shadowOf(Looper.getMainLooper()).idle()

        val after = awaitPage(viewModel)
        assertEquals(2, reads)
        assertEquals("Prose writer", after.role.label)
        assertEquals(listOf("writer"), (roles.list.value as RoleList.Loaded).roles.map { it.name })
        assertNotSame(before.form, after.form)
        assertSame(after.form, awaitPage(viewModel).form)
    }

    private fun awaitPage(viewModel: NewAgentViewModel): NewAgentPage.Ready {
        repeat(200) {
            shadowOf(Looper.getMainLooper()).idle()
            (viewModel.page(roles.list.value) as? NewAgentPage.Ready)?.let { return it }
            Thread.sleep(5)
        }
        error("The page did not load")
    }
}
