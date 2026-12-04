package org.halo.fleet.form

import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a form sends, and what it reports, as Fleet Web's parameter fields do. */
class FieldsTest {

    private fun form(definitions: String, saved: String = "{}") = FieldForm(
        (json(definitions) as JsonObject).map { (name, definition) -> FieldDefinition.fromJson(name, definition) },
        json(saved) as JsonObject,
    )

    private fun FieldForm.sent(): String = (read() as FormRead.Values).values.toString()

    private fun FieldForm.problem(): String = (read() as FormRead.Problem).message

    private fun FieldForm.field(name: String) = fields.single { it.name == name }

    private fun FieldForm.text(name: String) = field(name).control as TextControl

    @Test
    fun `fields left as they were are not sent`() {
        val form = form(
            """{
                "effort": {"schema": {"enum": ["low", "high"]}, "default": "high"},
                "verbose": {"schema": {"type": "boolean"}},
                "limit": {"schema": {"type": "integer"}},
                "tags": {"schema": {"type": "array", "items": {"type": "string"}}}
            }""",
        )
        assertEquals("{}", form.sent())
    }

    @Test
    fun `an emptied field sends an empty string, or null when the schema allows it`() {
        val form = form(
            """{
                "note": {"schema": {"type": "string"}},
                "label": {"schema": {"type": ["string", "null"]}},
                "size": {"schema": {"type": ["integer", "null"]}}
            }""",
        )
        for (name in listOf("note", "label", "size")) {
            form.text(name).edit("x")
            form.text(name).edit("")
        }
        assertEquals("""{"note":"","label":null,"size":null}""", form.sent())
    }

    @Test
    fun `an emptied number that cannot be null asks for a number`() {
        val form = form("""{"size": {"schema": {"type": "integer"}}}""")
        form.text("size").edit("")
        assertEquals("size: Enter a number.", form.problem())
        assertEquals("Enter a number.", form.field("size").problem)
    }

    @Test
    fun `numbers keep to their bounds and steps`() {
        val form = form("""{"depth": {"title": "Depth", "schema": {"type": "integer", "minimum": 1, "maximum": 5}}}""")
        val depth = form.text("depth")
        depth.edit("0")
        assertEquals("Depth: Enter 1 or more.", form.problem())
        depth.edit("6")
        assertEquals("Depth: Enter 5 or less.", form.problem())
        depth.edit("2.5")
        assertEquals("Depth: Enter a whole number.", form.problem())
        depth.edit("1e400")
        assertEquals("Depth: Enter 5 or less.", form.problem())
        depth.edit("two")
        assertEquals("Depth: Enter a number.", form.problem())
        depth.edit(" 3 ")
        assertEquals("""{"depth":3}""", form.sent())

        val ratio = form("""{"ratio": {"schema": {"type": "number", "multipleOf": 0.25}}}""")
        ratio.text("ratio").edit("0.3")
        assertEquals("ratio: Enter a multiple of 0.25.", ratio.problem())
        ratio.text("ratio").edit("0.75")
        assertEquals("""{"ratio":0.75}""", ratio.sent())
    }

    @Test
    fun `text keeps to its length, pattern and format`() {
        val form = form(
            """{
                "code": {"schema": {"type": "string", "minLength": 2, "maxLength": 3, "pattern": "[a-z]+"}},
                "mail": {"schema": {"type": "string", "format": "email"}},
                "day": {"schema": {"type": "string", "format": "date"}}
            }""",
        )
        form.text("code").edit("a")
        assertEquals("code: Enter at least 2 characters.", form.problem())
        form.text("code").edit("abcd")
        assertEquals("code: Enter at most 3 characters.", form.problem())
        form.text("code").edit("AB")
        assertEquals("code: Match the requested format.", form.problem())
        form.text("code").edit("ab")
        form.text("mail").edit("josh")
        assertEquals("mail: Enter an email address.", form.problem())
        form.text("mail").edit("josh@example.com")
        form.text("day").edit("4 December")
        assertEquals("day: Enter a date as YYYY-MM-DD.", form.problem())
        form.text("day").edit("2026-12-04")
        assertEquals("""{"code":"ab","mail":"josh@example.com","day":"2026-12-04"}""", form.sent())
    }

    @Test
    fun `a field's control fits its schema and its saved value`() {
        val form = form(
            """{
                "prompt": {"schema": {"type": "string", "contentMediaType": "text/markdown"}},
                "secret": {"schema": {"type": "string", "writeOnly": true}},
                "site": {"schema": {"type": "string", "format": "uri"}},
                "intro": {"schema": {"type": "string"}, "default": "Hello\nthere"}
            }""",
        )
        assertTrue(form.text("prompt").multiline)
        assertEquals(TextInput.Password, form.text("secret").input)
        assertEquals(TextInput.Uri, form.text("site").input)
        assertTrue(form.text("intro").multiline)
    }

    @Test
    fun `placeholders show the schema's default, else Not set unless required`() {
        val form = form(
            """{
                "model": {"schema": {"type": "string", "default": "large"}},
                "limit": {"schema": {"type": "integer", "default": 10}},
                "note": {"schema": {"type": "string"}},
                "name": {"schema": {"type": "string"}, "required": true}
            }""",
        )
        assertEquals("large", form.text("model").placeholder)
        assertEquals("10", form.text("limit").placeholder)
        assertEquals("Not set", form.text("note").placeholder)
        assertEquals("", form.text("name").placeholder)
    }

    @Test
    fun `choosing Default leaves a choice unset`() {
        val form = form(
            """{"effort": {"schema": {"oneOf": [{"const": "low", "title": "Low"}, {"const": "high", "title": "High"}]}, "default": "high"}}""",
        )
        val effort = form.field("effort").control as ChoiceControl
        assertEquals("Default: High", effort.defaultLabel)
        assertEquals(listOf("Low", "High"), effort.labels)
        effort.select(0)
        assertEquals("""{"effort":"low"}""", form.sent())
        assertTrue(form.field("effort").resettable)
        effort.select(-1)
        assertEquals("{}", form.sent())
        assertFalse(form.field("effort").resettable)
    }

    @Test
    fun `a saved choice that is no longer offered is kept as JSON`() {
        val form = form("""{"effort": {"schema": {"enum": ["low", "high"]}}}""", saved = """{"effort": "max"}""")
        val effort = form.field("effort").control as ChoiceControl
        assertEquals(listOf("low", "high", "\"max\""), effort.labels)
        assertEquals(2, effort.selected)
        assertEquals("""{"effort":"max"}""", form.sent())
    }

    @Test
    fun `a switch shows its default and sends what it shows once touched`() {
        val form = form(
            """{
                "on": {"schema": {"type": "boolean", "default": true}},
                "off": {"schema": {"type": "boolean"}}
            }""",
        )
        val on = form.field("on")
        assertTrue((on.control as ToggleControl).checked)
        assertEquals("Default", on.hint)
        assertEquals("Not set", form.field("off").hint)
        (form.field("off").control as ToggleControl).toggle(false)
        assertEquals("""{"off":false}""", form.sent())
        assertNull(form.field("off").hint)
    }

    @Test
    fun `options are sent in the order they are listed`() {
        val form = form("""{"access": {"schema": {"type": "array", "uniqueItems": true, "items": {"enum": ["read", "write", "share"]}}}}""")
        val access = form.field("access").control as OptionsControl
        access.check(2, true)
        access.check(0, true)
        assertEquals("""{"access":["read","share"]}""", form.sent())
    }

    @Test
    fun `lines are trimmed and an emptied list is sent empty`() {
        val form = form("""{"names": {"schema": {"type": "array", "items": {"type": "string"}}}}""")
        val names = form.field("names")
        (names.control as TextControl).edit(" helper \n\n research* ")
        assertEquals("""{"names":["helper","research*"]}""", form.sent())
        (names.control as TextControl).edit("")
        assertEquals("Empty list", names.hint)
        assertEquals("""{"names":[]}""", form.sent())
    }

    @Test
    fun `a required list may be emptied on purpose but not left missing`() {
        val form = form("""{"names": {"schema": {"type": "array", "items": {"type": "string"}}, "required": true}}""")
        val names = form.field("names")
        assertTrue(names.missing)
        assertEquals("names: Enter a value.", form.problem())
        (names.control as TextControl).edit("a")
        (names.control as TextControl).edit("")
        assertFalse(names.missing)
        assertEquals("""{"names":[]}""", form.sent())
    }

    @Test
    fun `required fields ask for a value and never offer Reset`() {
        val form = form("""{"name": {"title": "Name", "schema": {"type": "string"}, "required": true}}""")
        val name = form.field("name")
        assertTrue(name.missing)
        assertEquals("Name: Enter a value.", form.problem())
        assertEquals("Enter a value.", name.problem)
        assertSame(name.focus, form.focusRequest?.target)
        (name.control as TextControl).edit("Ada")
        assertNull(name.problem)
        assertFalse(name.resettable)
        assertEquals("""{"name":"Ada"}""", form.sent())
    }

    @Test
    fun `reset returns to the default and leaves the value out`() {
        val form = form("""{"limit": {"schema": {"type": "integer"}, "default": 5}}""")
        val limit = form.field("limit")
        assertEquals("5", (limit.control as TextControl).text)
        assertEquals("Role default", limit.hint)
        (limit.control as TextControl).edit("7")
        assertTrue(limit.resettable)
        limit.reset()
        assertEquals("5", (limit.control as TextControl).text)
        assertFalse(limit.resettable)
        assertEquals("{}", form.sent())
    }

    @Test
    fun `a saved value that was not edited is sent exactly as it was`() {
        val form = form(
            """{"limit": {"schema": {"type": "integer", "maximum": 3}}, "legacy": {}}""",
            saved = """{"limit": 10, "legacy": {"a": [1]}}""",
        )
        assertEquals(FieldKind.Json, form.field("legacy").kind)
        assertEquals("""{"limit":10,"legacy":{"a":[1]}}""", form.sent())
    }

    @Test
    fun `a default that needs another control than the saved value gets JSON`() {
        val form = form(
            """{"names": {"schema": {"type": "array", "items": {"type": "string"}}, "default": [" padded"]}}""",
            saved = """{"names": ["a"]}""",
        )
        assertEquals(FieldKind.Json, form.field("names").kind)
        assertEquals("[\n  \"a\"\n]", (form.field("names").control as TextControl).text)
        form.field("names").reset()
        assertEquals("[\n  \" padded\"\n]", (form.field("names").control as TextControl).text)
    }

    @Test
    fun `a number that is not finite asks for a number`() {
        val form = form("""{"size": {"schema": {"type": "number"}}}""")
        form.text("size").edit("1e400")
        assertEquals("size: Enter a number.", form.problem())
    }

    @Test
    fun `the JSON field checks what it is given`() {
        val form = form(
            """{
                "config": {"schema": {"type": "object"}},
                "list": {"schema": {"type": ["array", "null"]}},
                "any": {"schema": {}}
            }""",
        )
        assertEquals("JSON object", form.text("config").placeholder)
        assertEquals("JSON list", form.text("list").placeholder)
        assertEquals("JSON", form.text("any").placeholder)
        form.text("config").edit("{")
        assertEquals("config: Enter valid JSON.", form.problem())
        form.text("config").edit("[]")
        assertEquals("config: Enter a JSON object.", form.problem())
        form.text("config").edit("""{"a": 1}""")
        form.text("list").edit("{}")
        assertEquals("list: Enter a JSON array.", form.problem())
        form.text("list").edit("null")
        form.text("any").edit("word")
        assertEquals("any: Enter valid JSON.", form.problem())
        form.text("any").edit("true")
        assertEquals("""{"config":{"a":1},"list":null,"any":true}""", form.sent())
    }

    private val server = """{
        "type": "object",
        "title": "Server",
        "properties": {
            "port": {"type": "integer", "title": "Port"},
            "host": {"type": "string", "title": "Host"}
        },
        "required": ["host"],
        "additionalProperties": false
    }"""

    @Test
    fun `a group lists required properties first and keeps keys it does not name`() {
        val form = form("""{"server": {"schema": $server}}""", saved = """{"server": {"host": "a", "extra": 1}}""")
        val group = form.field("server").control as GroupControl
        assertEquals(listOf("host", "port", "extra"), group.fields.map { it.name })
        (group.fields[1].control as TextControl).edit("80")
        assertEquals("""{"server":{"host":"a","port":80,"extra":1}}""", form.sent())
    }

    @Test
    fun `a problem inside a group names the group and the field`() {
        val form = form("""{"server": {"schema": $server}}""")
        val group = form.field("server").control as GroupControl
        (group.fields[1].control as TextControl).edit("80")
        assertTrue(form.field("server").changed)
        assertEquals("Server: Host: Enter a value.", form.problem())
        assertEquals("Enter a value.", group.fields[0].problem)
        assertNull(form.field("server").problem)
    }

    @Test
    fun `entries are added, numbered and removed`() {
        val form = form("""{"servers": {"title": "Servers", "schema": {"type": "array", "items": $server}}}""")
        val field = form.field("servers")
        val servers = field.control as EntriesControl
        assertEquals("Not set", field.hint)
        servers.add()
        servers.add()
        assertEquals("Servers 2", servers.label(1))
        assertSame(servers.entries[1].fields[0].focus, form.focusRequest?.target)
        (servers.entries[0].fields[0].control as TextControl).edit("a")
        assertEquals("Servers 2: Host: Enter a value.", form.problem())
        servers.remove(servers.entries[1])
        assertSame(field.focus, form.focusRequest?.target)
        assertEquals("""{"servers":[{"host":"a"}]}""", form.sent())
        servers.remove(servers.entries[0])
        assertEquals("Empty list", field.hint)
        assertEquals("""{"servers":[]}""", form.sent())
    }

    @Test
    fun `removing an entry moves focus to the next one's remove button`() {
        val form = form("""{"servers": {"schema": {"type": "array", "items": $server}}}""", saved = """{"servers": [{"host": "a"}, {"host": "b"}]}""")
        val servers = form.field("servers").control as EntriesControl
        val second = servers.entries[1]
        servers.remove(servers.entries[0])
        assertSame(second.removeFocus, form.focusRequest?.target)
    }

    @Test
    fun `objects by name need names that differ`() {
        val form = form("""{"hosts": {"title": "Hosts", "schema": {"type": "object", "additionalProperties": $server}}}""")
        val hosts = form.field("hosts").control as EntriesControl
        assertTrue(hosts.named)
        hosts.add()
        assertSame(hosts.entries[0].nameFocus, form.focusRequest?.target)
        (hosts.entries[0].fields[0].control as TextControl).edit("a")
        assertEquals("Hosts: Enter a name.", form.problem())
        assertEquals("Enter a name.", hosts.entries[0].nameProblem)
        hosts.entries[0].rename(" web ")
        assertNull(hosts.entries[0].nameProblem)
        hosts.add()
        hosts.entries[1].rename("web")
        (hosts.entries[1].fields[0].control as TextControl).edit("b")
        assertEquals("Hosts: This name is used twice.", form.problem())
        hosts.entries[1].rename("db")
        assertEquals("""{"hosts":{"web":{"host":"a"},"db":{"host":"b"}}}""", form.sent())
        hosts.remove(hosts.entries[0])
        hosts.remove(hosts.entries[0])
        assertEquals("Empty", form.field("hosts").hint)
    }

    @Test
    fun `labels come from the definition, then the schema, then the name`() {
        assertEquals("Effort", FieldDefinition.fromJson("effort", json("""{"title": "Effort", "schema": {"title": "Schema"}}""")).title)
        assertEquals("Schema", FieldDefinition.fromJson("effort", json("""{"schema": {"title": "Schema", "description": "Said"}}""")).title)
        assertEquals("Said", FieldDefinition.fromJson("effort", json("""{"schema": {"description": "Said"}}""")).description)
        assertEquals("effort", FieldDefinition.fromJson("effort", json("{}")).title)
    }
}
