package org.halo.fleet.roles

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.sync.FleetJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.IOException

/** Ported from Fleet Web's `role-tools.test.mjs`. */
class RoleToolsTest {

    private val list = FleetJson.decodeFromString(
        ProviderToolList.serializer(),
        """{
            "tools": [
                {"name": "create_issue", "title": "Create issue", "description": "Creates an issue."},
                {"name": "search", "description": "\n  Searches issues.\nReturns at most 50."},
                {"name": "sync"}
            ],
            "toolkits": [
                {"name": "default", "tools": {"create_issue": "create_issue", "find": "search", "sync": "sync"}},
                {"name": "empty", "tools": {}}
            ]
        }""",
    )
    private val load: suspend (String) -> ProviderToolList = { list }

    @Test
    fun `names split at the first colon into provider and item`() {
        assertEquals(ProviderItem("linear", "default"), splitName("linear:default"))
        assertEquals(ProviderItem("mcp", "server:tool"), splitName("mcp:server:tool"))
        for (name in listOf("read", ":read", "tools:")) assertNull(splitName(name))
    }

    @Test
    fun `toolkits list their tools by alias with a one-line summary`() = runTest {
        assertEquals(
            ToolLookup.Toolkit(
                listOf(
                    ToolkitTool("create_issue", "create_issue", "Create issue"),
                    ToolkitTool("find", "search", "Searches issues."),
                    ToolkitTool("sync", "sync", ""),
                ),
            ),
            lookUpTools(load, SelectionKind.Toolkit, "linear:default"),
        )
        assertEquals(ToolLookup.Toolkit(emptyList()), lookUpTools(load, SelectionKind.Toolkit, "linear:empty"))
    }

    @Test
    fun `tools are found by name`() = runTest {
        assertEquals(ToolLookup.Tool(list.tools[0]), lookUpTools(load, SelectionKind.Tool, "linear:create_issue"))
        assertEquals(ToolLookup.Missing, lookUpTools(load, SelectionKind.Tool, "linear:default"))
        assertEquals(ToolLookup.Missing, lookUpTools(load, SelectionKind.Toolkit, "linear:search"))
    }

    @Test
    fun `failures are told apart from servers without the route`() = runTest {
        val tools = ProviderTools(backgroundScope) { path ->
            when (path.split('/')[2]) {
                "missing" -> throw ApiError(404, "provider_not_found", "provider_not_found")
                "old" -> throw ApiError(404, "not_found", "not_found")
                "proxy" -> throw ApiError(404, null, "Request failed (404).")
                "flaky" -> throw ApiError(502, "provider_failed", "provider_failed")
                "offline" -> throw IOException("Failed to fetch")
                else -> error("Unexpected $path")
            }
        }
        suspend fun status(name: String) = lookUpTools(tools::load, SelectionKind.Toolkit, name)

        assertEquals(ToolLookup.Unknown("missing"), status("missing:default"))
        assertEquals(ToolLookup.Unsupported, status("old:default"))
        assertEquals(ToolLookup.Unsupported, status("proxy:default"))
        assertEquals(ToolLookup.Failed, status("flaky:default"))
        assertEquals(ToolLookup.Failed, status("offline:default"))
        assertEquals(ToolLookup.Unsupported, status("default"))
    }

    @Test
    fun `each provider is fetched once`() = runTest {
        val paths = mutableListOf<String>()
        val tools = ProviderTools(backgroundScope) { path ->
            paths += path
            ApiResponse(Json.parseToJsonElement("""{"tools": [], "toolkits": []}"""), null)
        }

        listOf("linear", "linear", "tools").map { async { tools.load(it) } }.awaitAll()
        tools.load("linear")

        assertEquals(listOf("/providers/linear/tools", "/providers/tools/tools"), paths)
    }
}
