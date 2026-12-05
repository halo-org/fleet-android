package org.halo.fleet.ui.roles

import android.os.Looper
import kotlinx.serialization.json.Json
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.roles.SelectionKind
import org.halo.fleet.roles.ToolLookup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** What opens over a role's page, and when its tools are looked up. */
@RunWith(RobolectricTestRunner::class)
class RolePageModelTest {

    private val reads = mutableListOf<String>()

    private val model = RolePageModel("reviewer") { path ->
        reads += path
        when (path) {
            "/roles/reviewer" -> ApiResponse(SampleRole.reviewer, "12")
            else -> ApiResponse(Json.parseToJsonElement("""{"tools": [{"name": "read", "description": "Reads a file."}]}"""), null)
        }
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /** Loads the page, which is laid out off the main thread. */
    private fun load() {
        model.load()
        repeat(200) {
            idle()
            if (model.state is PageLoad.Loaded) return
            Thread.sleep(5)
        }
        error("The page did not load")
    }

    @Test
    fun `pages and details open over one another and close in turn`() {
        load()
        model.open("section:Tools")
        model.open("tool:read")
        assertEquals(listOf("section:Tools", "tool:read"), model.open)
        model.close()
        assertEquals(listOf("section:Tools"), model.open)
        model.close()
        assertEquals(emptyList<String>(), model.open)
    }

    @Test
    fun `a tool is looked up when its details first open, each provider once`() {
        load()
        model.open("section:Tools")
        assertEquals(listOf("/roles/reviewer"), reads)

        model.open("tool:read")
        idle()
        val read = ToolKey(SelectionKind.Tool, "tools:read")
        assertTrue(model.lookups[read] is ToolLookup.Tool)
        model.close()
        model.open("tool:bash")
        idle()
        model.close()
        model.open("tool:read")
        idle()

        assertEquals(listOf("/roles/reviewer", "/providers/tools/tools"), reads)
        assertEquals(ToolLookup.Missing, model.lookups[ToolKey(SelectionKind.Tool, "tools:bash")])
    }
}
