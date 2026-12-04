package org.halo.fleet.roles

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.halo.fleet.form.EntriesControl
import org.halo.fleet.form.GroupControl
import org.halo.fleet.form.TextControl
import org.halo.fleet.form.ToggleControl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

/** Editing a role's settings as fields or as JSON, and moving between the two. */
class RoleSettingsTest {

    private val settings = settingsText(
        json(
            """{
                "model": {"name": "work:model", "config": {"effort": "high"}},
                "tools": {"read": {"name": "tools:read", "config": {}}},
                "parameters": {"limit": {"title": "Limit", "schema": {"type": "integer"},
                    "target": {"type": "tool", "tool": "read", "path": ["limit"]}}}
            }""",
        ),
    )

    @Test
    fun `settings open as fields and leave them unchanged`() {
        val editor = RoleSettings(settings)
        assertNotNull(editor.form)

        val shown = editor.show(fields = false, settings)

        assertNull(editor.form)
        assertEquals(json(settings), json(shown))
        assertEquals(shown, editor.json)
    }

    @Test
    fun `edits in the fields reach the JSON`() {
        val editor = RoleSettings(settings)
        model(editor).fields.first { it.name == "name" }.control.let { (it as TextControl).edit("work:other") }

        val shown = editor.show(fields = false, settings)

        assertEquals("work:other", ((json(shown).getValue("model") as JsonObject).getValue("name") as kotlinx.serialization.json.JsonPrimitive).content)
    }

    @Test
    fun `fields stay while what they hold cannot be read`() {
        val editor = RoleSettings(settings)
        val name = model(editor).fields.first { it.name == "name" }
        (name.control as TextControl).edit("")
        val form = editor.form

        val kept = editor.show(fields = false, settings)

        assertSame(form, editor.form)
        assertEquals(settings, kept)
        assertEquals("Model: Name: Enter a value.", editor.problem)
        assertEquals("Enter a value.", name.problem)
    }

    @Test
    fun `a draft keeps the last complete settings while a field is filled in`() {
        val editor = RoleSettings(settings)
        val tools = editor.form!!.fields.first { it.name == "tools" }.control as EntriesControl
        tools.add()

        // The new tool has no name yet, so the draft keeps the settings as they were.
        assertEquals(settings, editor.keep(settings))
        val entry = tools.entries.last()
        assertNull(entry.nameProblem)
        entry.rename("write")
        (entry.fields.first { it.name == "name" }.control as TextControl).edit("tools:write")

        val tool = (json(editor.keep(settings)).getValue("tools") as JsonObject).getValue("write")
        assertEquals(json("""{"name": "tools:write"}"""), tool)
    }

    @Test
    fun `JSON that is not an object stays JSON and says why`() {
        val editor = RoleSettings(settings)
        editor.show(fields = false, settings)
        editor.json = "[]"

        editor.show(fields = true, editor.json)

        assertNull(editor.form)
        assertEquals("The settings cannot be shown as fields. They must be a JSON object.", editor.problem)
        editor.json = "{"
        editor.show(fields = true, editor.json)
        assertNull(editor.form)
        assertEquals(true, editor.problem?.startsWith("The settings cannot be shown as fields. "))
    }

    @Test
    fun `a draft that cannot be shown as fields opens as JSON`() {
        val editor = RoleSettings("{\"model\": ")

        assertNull(editor.form)
        assertEquals("{\"model\": ", editor.keep("ignored"))
        assertEquals(true, editor.problem?.startsWith("The settings cannot be shown as fields. "))
    }

    @Test
    fun `settings Fleet adds later keep a JSON field`() {
        val form = settingsForm(json("""{"model": {"name": "work:model"}, "extensions": {"audit": true}}"""))

        val extensions = form.fields.single { it.name == "extensions" }
        assertEquals(org.halo.fleet.form.FieldKind.Json, extensions.kind)
        assertEquals("model", form.fields.first().name)
    }

    @Test
    fun `a hidden tool is kept as a switch`() {
        val form = settingsForm(json("""{"model": {"name": "work:model"}, "tools": {"run": {"name": "tools:bash", "hidden": true}}}"""))
        val tools = form.fields.single { it.name == "tools" }.control as EntriesControl
        val hidden = tools.entries.single().fields.single { it.name == "hidden" }.control as ToggleControl

        assertEquals(true, hidden.checked)
    }

    @Test
    fun `saving reads the fields and reports what cannot be read`() {
        val editor = RoleSettings(settings)
        val parameters = editor.form!!.fields.first { it.name == "parameters" }.control as EntriesControl
        val target = parameters.entries.single().fields.first { it.name == "target" }.control as GroupControl
        (target.fields.first { it.name == "tool" }.control as TextControl).edit("")

        val problem = assertThrows(RoleEditProblem::class.java) { editor.check(settings) }

        assertEquals("Parameters limit: Target: Enter the tool it sets.", problem.message)
    }

    private fun model(editor: RoleSettings) = editor.form!!.fields.first { it.name == "model" }.control as GroupControl

    private fun json(text: String) = Json.parseToJsonElement(text) as JsonObject
}
