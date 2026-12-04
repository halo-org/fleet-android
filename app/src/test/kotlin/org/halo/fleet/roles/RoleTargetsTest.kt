package org.halo.fleet.roles

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Ported from Fleet Web's `role-targets.test.mjs`. */
class RoleTargetsTest {

    private val role = json(
        """{
            "model": {"name": "work:model", "config": {"effort": "high"}},
            "tools": {"read": {"name": "tools:read", "config": {"limit": 100}}},
            "toolkits": {"linear": {"name": "linear:default", "config": {"team": "fleet"}}}
        }""",
    )

    @Test
    fun `parameter targets point into the tool or toolkit they name`() {
        val tool = json("""{"type": "tool", "tool": "read", "path": ["limit"]}""")
        val toolkit = json("""{"type": "toolkit", "toolkit": "linear", "path": ["team"]}""")

        assertEquals("tools.read.limit", targetPath(tool))
        assertEquals(JsonPrimitive(100), targetValue(role, tool))
        assertEquals("toolkits.linear.team", targetPath(toolkit))
        assertEquals(JsonPrimitive("fleet"), targetValue(role, toolkit))
    }

    @Test
    fun `targets without a configured value have none`() {
        val missing = json("""{"type": "toolkit", "toolkit": "github", "path": ["team"]}""")
        assertNull(targetValue(role, missing))
        assertNull(targetValue(JsonObject(mapOf("model" to role.getValue("model"))), missing))
    }

    private fun json(text: String) = Json.parseToJsonElement(text) as JsonObject
}
