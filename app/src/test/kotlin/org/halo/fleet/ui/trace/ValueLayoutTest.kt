package org.halo.fleet.ui.trace

import kotlinx.serialization.json.JsonElement
import org.halo.fleet.sync.FleetJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** How arguments and structured output read as named values. */
class ValueLayoutTest {

    private fun json(text: String): JsonElement = FleetJson.parseToJsonElement(text)

    @Test
    fun `a value is long when it needs lines of its own`() {
        assertFalse(json("\"short\"").isBlock())
        assertTrue(json("\"${"x".repeat(81)}\"").isBlock())
        assertTrue(json("\"two\\nlines\"").isBlock())
        assertTrue(json("""{"a": 1}""").isBlock())
        assertFalse(json("{}").isBlock())
        assertFalse(json("[1, 2, 3]").isBlock())
        assertTrue(json((1..13).joinToString(",", "[", "]")).isBlock())
        assertTrue(json("""[{"a": 1}]""").isBlock())
        assertTrue(json("""["${"x".repeat(40)}", "${"y".repeat(40)}"]""").isBlock())
    }

    @Test
    fun `short values come first beside their names, and longer ones go below`() {
        val node = layoutValue(json("""{"prompt": "${"long ".repeat(20)}", "role": "helper", "count": 5, "id": "5", "pad": " x", "tags": ["a", "b"]}"""))
        node as ValueNode.Rows
        assertEquals(listOf("role", "count", "id", "pad", "tags", "prompt"), node.rows.map { it.name })
        assertEquals(ValueNode.Plain("helper"), node.rows[0].value)
        // Numbers and quoted text use the code face, so 5 and "5" look different.
        assertEquals(ValueNode.Literal("5"), node.rows[1].value)
        assertEquals(ValueNode.Plain("5"), node.rows[2].value)
        assertEquals(ValueNode.Literal("\" x\""), node.rows[3].value)
        assertEquals(ValueNode.Items(listOf(ValueNode.Plain("a"), ValueNode.Plain("b"))), node.rows[4].value)
        assertTrue(node.rows[5].block)
    }

    @Test
    fun `empty lists and objects are named`() {
        assertEquals(ValueNode.Empty(list = true), layoutValue(json("[]")))
        assertEquals(ValueNode.Empty(list = false), layoutValue(json("{}")))
    }

    @Test
    fun `long lists show their first 50 rows, then 500 more each time`() {
        val list = json((1..700).joinToString(",", "[", "]") { """{"n": $it}""" })
        val first = layoutValue(list) as ValueNode.Rows
        assertEquals(50, first.rows.size)
        assertEquals(650, first.left)

        val more = layoutValue(list, mapOf("" to 1)) as ValueNode.Rows
        assertEquals(550, more.rows.size)
        assertEquals(150, more.left)
        assertEquals(700, (layoutValue(list, mapOf("" to 2)) as ValueNode.Rows).rows.size)
    }

    @Test
    fun `values nested deeper than four levels show as JSON`() {
        val deep = layoutValue(json("""{"a": {"b": {"c": {"d": {"e": {"f": 1}}}}}}"""))
        var node: ValueNode = deep
        repeat(5) { node = (node as ValueNode.Rows).rows.single().value }
        assertTrue(node is ValueNode.Json)
        assertTrue("\"f\": 1" in (node as ValueNode.Json).text)
    }
}
