package org.halo.fleet.form

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/** Ported from Fleet Web's `schema.test.mjs`. */
class SchemaTest {

    @Test
    fun `a plain type is used as it is`() {
        assertEquals(ValueType("string", nullable = false), valueType(schema("""{"type": "string"}""")))
    }

    @Test
    fun `an optional value keeps the control of its type`() {
        assertEquals(ValueType("integer", nullable = true), valueType(schema("""{"type": ["integer", "null"]}""")))
        assertEquals(ValueType("array", nullable = true), valueType(schema("""{"type": ["null", "array"]}""")))
    }

    @Test
    fun `several types or none have no single control`() {
        assertEquals(ValueType(null, nullable = false), valueType(schema("""{"type": ["string", "number"]}""")))
        assertEquals(ValueType(null, nullable = false), valueType(schema("{}")))
    }

    @Test
    fun `a schema is put in words`() {
        assertEquals("Text", summary("""{"type": "string"}"""))
        assertEquals("On or off", summary("""{"type": "boolean"}"""))
        assertEquals("Whole number, 1 to 20", summary("""{"type": "integer", "minimum": 1, "maximum": 20}"""))
        assertEquals(
            "Whole number, 0 or more, optional. Default 65536",
            summary("""{"type": ["integer", "null"], "minimum": 0, "default": 65536}"""),
        )
        assertEquals(
            "One of Low, High. Default High",
            summary("""{"oneOf": [{"const": "low", "title": "Low"}, {"const": "high", "title": "High"}], "default": "high"}"""),
        )
        assertEquals("Web address, up to 200 characters", summary("""{"type": "string", "format": "uri", "maxLength": 200}"""))
        assertEquals("List of text, optional", summary("""{"type": ["array", "null"], "items": {"type": "string"}}"""))
        assertEquals("Any of read, write", summary("""{"type": "array", "uniqueItems": true, "items": {"enum": ["read", "write"]}}"""))
        assertEquals("List, each one of read, write", summary("""{"type": "array", "items": {"enum": ["read", "write"]}}"""))
        assertEquals("JSON object", summary("""{"type": "object", "additionalProperties": true}"""))
        assertEquals("Any value", summary("{}"))
    }

    @Test
    fun `a schema that says more than a line can is left to be shown in full`() {
        for (text in listOf(
            """{"type": "string", "pattern": "^a"}""",
            """{"type": "integer", "multipleOf": 2}""",
            """{"type": "object", "additionalProperties": false}""",
            """{"type": ["string", "number"]}""",
            """{"type": "string", "format": "uuid"}""",
            """{"type": "string", "minimum": 1}""",
            """{"type": "array", "uniqueItems": true, "items": {"type": "string"}}""",
            """{"type": "array", "items": {"type": "string", "default": "ABC"}}""",
            """{"type": "array", "items": {"type": ["string", "null"]}}""",
            """{"type": "array", "items": {"type": "object", "required": ["a"]}}""",
            """{"type": "object", "default": {"a": 1}}""",
            """{"oneOf": "abc"}""",
            """{"oneOf": [{"type": "string"}, {"type": "number"}]}""",
        )) {
            assertNull(text, summary(text))
        }
    }

    private val record = """{"type": "object", "properties": {"name": {"type": "string"}}, "required": ["name"], "additionalProperties": false}"""

    @Test
    fun `a schema chooses the control its value is edited with`() {
        assertEquals(FieldKind.Choice, kind("""{"enum": ["a", "b"]}"""))
        assertEquals(FieldKind.Toggle, kind("""{"type": ["boolean", "null"]}"""))
        assertEquals(FieldKind.Text, kind("""{"type": ["integer", "null"]}"""))
        assertEquals(FieldKind.Lines, kind("""{"type": ["array", "null"], "items": {"type": "string"}}"""))
        assertEquals(FieldKind.Options, kind("""{"type": "array", "uniqueItems": true, "items": {"enum": ["read", "write"]}}"""))
        assertEquals(FieldKind.Entries, kind("""{"type": "array", "items": $record}"""))
        assertEquals(FieldKind.Group, kind(record))
        assertEquals(FieldKind.Map, kind("""{"type": "object", "additionalProperties": $record}"""))
    }

    @Test
    fun `values without a schema to lay them out keep the JSON field`() {
        assertEquals(FieldKind.Json, kind("{}"))
        assertEquals(FieldKind.Json, kind("""{"type": "object"}"""))
        assertEquals(FieldKind.Json, kind("""{"type": "object", "properties": {}}"""))
        assertEquals(FieldKind.Json, kind("""{"type": "array"}"""))
        assertEquals(FieldKind.Json, kind("""{"type": "array", "items": {"type": "array"}}"""))
        // Fields could not hold what an open object or one with no properties may hold.
        val open = """{"type": "object", "properties": {"name": {"type": "string"}}}"""
        val bare = """{"type": "object", "properties": {}, "additionalProperties": false}"""
        assertEquals(FieldKind.Json, kind(open))
        assertEquals(FieldKind.Json, kind("""{"type": "array", "items": $open}"""))
        assertEquals(FieldKind.Json, kind("""{"type": "array", "items": $bare}"""))
        assertEquals(FieldKind.Json, kind("""{"type": "object", "additionalProperties": $open}"""))
    }

    @Test
    fun `a saved value its control could not show faithfully keeps the JSON field`() {
        val names = """{"type": "array", "items": {"type": "string"}}"""
        assertEquals(FieldKind.Lines, kind(names, """["helper", "research*"]"""))
        assertEquals(FieldKind.Lines, kind(names, "null"))
        assertEquals(FieldKind.Json, kind(names, """["two\nlines"]"""))
        assertEquals(FieldKind.Json, kind(names, """["two\rlines"]"""))
        assertEquals(FieldKind.Json, kind(names, """[" padded"]"""))
        assertEquals(FieldKind.Json, kind(names, """[""]"""))
        assertEquals(FieldKind.Json, kind(names, "[5]"))
        assertEquals(FieldKind.Json, kind(names, "\"helper\""))
        assertEquals(FieldKind.Json, kind("""{"type": "array", "items": {"type": "integer"}}""", "[1, 2.5]"))
        assertEquals(FieldKind.Json, kind("""{"type": "array", "items": $record}""", """[{"name": "a"}, "b"]"""))
        assertEquals(FieldKind.Json, kind(record, """["a"]"""))
        val map = """{"type": "object", "additionalProperties": $record}"""
        assertEquals(FieldKind.Map, kind(map, """{"a": {"name": "x"}}"""))
        assertEquals(FieldKind.Json, kind(map, """{"a": 1}"""))
        assertEquals(FieldKind.Json, kind(map, """{" a ": {"name": "x"}}"""))
        assertEquals(FieldKind.Json, kind(map, """{"b\nc": {"name": "x"}}"""))
        val any = """{"type": "array", "uniqueItems": true, "items": {"enum": ["read", "write", "share"]}}"""
        assertEquals(FieldKind.Options, kind(any, """["read", "share"]"""))
        assertEquals(FieldKind.Json, kind(any, """["write", "read"]"""))
        assertEquals(FieldKind.Json, kind(any, """["legacy", "read"]"""))
        assertEquals(FieldKind.Json, kind(any, """["read", "read"]"""))
    }

    @Test
    fun `lines are read as items, skipping blank ones`() {
        assertEquals(listOf(JsonPrimitive("helper"), JsonPrimitive("research*")), parseLines(" helper \n\nresearch*\n", "string"))
        assertEquals(emptyList<JsonPrimitive>(), parseLines("", "string"))
        assertEquals(listOf(JsonPrimitive(1), JsonPrimitive(2.5)), parseLines("1\n2.5", "number"))
        assertProblem("Line 2 is not a whole number.") { parseLines("1\ntwo", "integer") }
        assertProblem("Line 1 is not a whole number.") { parseLines("2.5", "integer") }
        assertProblem("Line 3 is not a number.") { parseLines("1\n\noops", "number") }
    }

    @Test
    fun `whole numbers are written without a fraction`() {
        assertEquals("[1,2]", JsonArray(parseLines("1\n2.0", "integer")).toString())
        assertEquals("[1000,0.5,-3]", JsonArray(parseLines("1e3\n.5\n-3", "number")).toString())
    }

    private fun assertProblem(message: String, block: () -> Unit) {
        assertEquals(message, assertThrows(FieldProblem::class.java, block).message)
    }

    private fun summary(text: String) = schemaSummary(schema(text))

    private fun kind(text: String, value: String? = null) = fieldKind(schema(text), value?.let(::json))
}

internal fun json(text: String): JsonElement = Json.parseToJsonElement(text)

internal fun schema(text: String): JsonObject = json(text) as JsonObject
