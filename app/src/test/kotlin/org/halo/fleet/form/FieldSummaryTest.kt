package org.halo.fleet.form

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a field's settings row says of it, and what its editor can undo. */
class FieldSummaryTest {

    private fun form(definitions: String, saved: String = "{}") = FieldForm(
        (Json.parseToJsonElement(definitions) as JsonObject).map { (name, definition) -> FieldDefinition.fromJson(name, definition) },
        Json.parseToJsonElement(saved) as JsonObject,
    )

    private fun FieldForm.field(name: String) = fields.single { it.name == name }

    private fun FieldForm.text(name: String) = field(name).control as TextControl

    private val kinds = """{
        "effort": {"schema": {"oneOf": [{"const": "low", "title": "Low"}, {"const": "high", "title": "High"}]}, "default": "high"},
        "files": {"schema": {"type": "integer", "default": 50, "maximum": 500}},
        "tone": {"schema": {"type": "string"}, "required": true},
        "token": {"schema": {"type": "string", "writeOnly": true}},
        "paths": {"schema": {"type": "array", "items": {"type": "string"}}},
        "access": {"schema": {"type": "array", "uniqueItems": true, "items": {"enum": ["read", "write"]}}},
        "extra": {"schema": {"type": "object"}, "default": {"retries": 2}},
        "repo": {"schema": {"type": "object", "additionalProperties": false, "required": ["url"],
            "properties": {"url": {"type": "string"}, "private": {"type": "boolean"}}}},
        "labels": {"schema": {"type": "object", "additionalProperties": {"type": "object", "additionalProperties": false,
            "properties": {"color": {"type": "string"}}}}}
    }"""

    @Test
    fun `a field left as it was shows the default it stands for, or that it is required or not set`() {
        val form = form(kinds)
        assertEquals("Default: High", form.field("effort").summary)
        assertEquals("Default: 50", form.field("files").summary)
        assertEquals("Required", form.field("tone").summary)
        assertEquals("Not set", form.field("token").summary)
        assertEquals("Not set", form.field("paths").summary)
        assertEquals("Not set", form.field("access").summary)
        assertEquals("Default: retries: 2", form.field("extra").summary)
        assertEquals("Not set", form.field("repo").summary)
        assertEquals("Not set", form.field("labels").summary)
    }

    @Test
    fun `a given value shows in a line, with secrets hidden`() {
        val form = form(kinds)
        (form.field("effort").control as ChoiceControl).select(0)
        form.text("files").edit("20")
        form.text("tone").edit("dry\nand short")
        form.text("token").edit("secret")
        form.text("paths").edit("app/src\n\n fleet/ ")
        (form.field("access").control as OptionsControl).check(1, true)
        form.text("extra").edit("""{"retries": 3, "backoff": {"base": 2}}""")
        val repo = form.field("repo").control as GroupControl
        (repo.fields[0].control as TextControl).edit("https://example.com/fleet")
        (repo.fields[1].control as ToggleControl).toggle(true)
        val labels = form.field("labels").control as EntriesControl
        labels.add()
        labels.entries[0].rename("bug")

        assertEquals("Low", form.field("effort").summary)
        assertEquals("20", form.field("files").summary)
        assertEquals("dry", form.field("tone").summary)
        assertEquals("••••••••", form.field("token").summary)
        assertEquals("app/src, fleet/", form.field("paths").summary)
        assertEquals("write", form.field("access").summary)
        assertEquals("retries: 3, backoff: {…}", form.field("extra").summary)
        assertEquals("https://example.com/fleet · private", form.field("repo").summary)
        assertEquals("bug", form.field("labels").summary)
    }

    @Test
    fun `a group that needs a value says it is required`() {
        val form = form(kinds, """{"repo": {"url": ""}}""")
        assertEquals("Required", form.field("repo").summary)
    }

    @Test
    fun `emptied values say so rather than showing the default`() {
        val form = form(kinds)
        form.text("files").edit("")
        form.text("paths").edit("")
        (form.field("access").control as OptionsControl).check(0, false)
        assertEquals("Empty", form.field("files").summary)
        assertEquals("Empty list", form.field("paths").summary)
        assertEquals("None", form.field("access").summary)
    }

    @Test
    fun `an entry in a list goes by its values`() {
        val form = form(
            """{"reviewers": {"schema": {"type": "array", "items": {"type": "object", "additionalProperties": false,
                "properties": {"name": {"type": "string"}, "weight": {"type": "integer"}}}}}}""",
            """{"reviewers": [{"name": "Ada", "weight": 2}, {}]}""",
        )
        val reviewers = form.field("reviewers").control as EntriesControl
        assertEquals(listOf("Ada", "2"), reviewers.entries[0].parts)
        assertEquals(emptyList<String>(), reviewers.entries[1].parts)
        assertEquals("Ada, reviewers 2", form.field("reviewers").summary)
    }

    @Test
    fun `cancelling an editor puts back what the field held`() {
        val form = form(kinds, """{"files": 20, "tone": "dry"}""")
        val files = form.field("files")
        val restore = files.snapshot()
        form.text("files").edit("900")
        assertFalse(files.check())
        assertEquals("Enter 500 or less.", files.problem)

        restore()
        assertEquals("20", form.text("files").text)
        assertNull(files.problem)
        assertEquals("""{"files":20,"tone":"dry"}""", (form.read() as FormRead.Values).values.toString())

        val effort = form.field("effort")
        val putBack = effort.snapshot()
        (effort.control as ChoiceControl).select(0)
        putBack()
        assertEquals(-1, (effort.control as ChoiceControl).selected)
        assertFalse(effort.changed)
    }

    @Test
    fun `a problem inside a group or an entry reaches the row that opens it`() {
        val form = form(kinds)
        form.text("tone").edit("dry")
        val labels = form.field("labels").control as EntriesControl
        labels.add()
        (form.field("repo").control as GroupControl).fields[1].let { (it.control as ToggleControl).toggle(true) }

        // The first problem is in the group: its address is required.
        assertTrue(form.read() is FormRead.Problem)
        assertEquals("Enter a value.", form.field("repo").problemInside)
        val request = form.focusRequest!!
        assertTrue(form.field("repo").owns(request.target))
        assertFalse(form.field("labels").owns(request.target))

        ((form.field("repo").control as GroupControl).fields[0].control as TextControl).edit("https://example.com")
        assertTrue(form.read() is FormRead.Problem)
        assertEquals("Enter a name.", form.field("labels").problemInside)
        assertEquals("Enter a name.", labels.entries[0].problemInside)
    }

    @Test
    fun `a focus request is carried out once`() {
        val form = form(kinds)
        form.read()
        val request = form.focusRequest!!
        form.focused(FocusRequest(request.target))
        assertSame(request, form.focusRequest)
        form.focused(request)
        assertNull(form.focusRequest)
    }
}
