package org.halo.fleet.ui.roles

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.halo.fleet.roles.SelectionKind
import org.halo.fleet.sync.FleetJson
import org.halo.fleet.sync.RoleSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a role's page lists, and in what order. */
class RolePageTest {

    @Test
    fun `sections follow the role, with tools always shown`() {
        val page = RolePage(json("""{"name": "plain", "model": {"name": "work:model"}, "system_prompt": ""}"""))

        assertEquals(listOf(SectionKind.Model, SectionKind.Tools), page.sections.map { it.kind })
        assertTrue(page.sections[1].rows.isEmpty())
        assertFalse(page.sections[0].rows.single().opens)
        assertEquals("plain", page.title)
        assertTrue(page.promptBlocks.isEmpty())
    }

    @Test
    fun `every part of a role has its row`() {
        val page = RolePage(SampleRole.reviewer)

        assertEquals(
            listOf(SectionKind.Model, SectionKind.Tools, SectionKind.Toolkits, SectionKind.Workspace, SectionKind.Parameters, SectionKind.Compaction),
            page.sections.map { it.kind },
        )
        val model = page.sections[0].rows.single() as SelectionRow
        assertEquals(1, model.settings)
        val read = page.sections[1].rows.first() as SelectionRow
        assertEquals("read", read.name)
        assertEquals(listOf("Tool" to "tools:read"), read.facts)
        assertEquals(ToolKey(SelectionKind.Tool, "tools:read"), read.lookUp)
        val workspace = page.sections[3].rows.single() as SelectionRow
        assertEquals(listOf("ID" to "42"), workspace.facts)
    }

    @Test
    fun `a tool or toolkit the role hides from the model is marked hidden`() {
        val page = RolePage(SampleRole.reviewer)

        val tools = page.sections[1].rows.map { it as SelectionRow }
        assertEquals(listOf("search"), tools.filter { it.hidden }.map { it.name })
        val toolkits = RolePage(json("""{"name": "r", "toolkits": {"linear": {"name": "linear:default", "hidden": true}}}""")).sections[2]
        assertTrue((toolkits.rows.single() as SelectionRow).hidden)
    }

    @Test
    fun `parameters say where they point, what they accept and their value`() {
        val parameters = RolePage(SampleRole.reviewerWithNotes).sections.first { it.kind == SectionKind.Parameters }.rows.map { it as ParameterRow }
        val effort = parameters.first { it.key == "parameter:effort" }
        assertEquals("Reasoning effort", effort.label)
        assertEquals("model.effort", effort.path)
        assertEquals("high", effort.brief)
        assertEquals("effort", effort.name)
        assertEquals("One of Low, High. Default High", effort.accepts)
        assertNull(effort.schema)

        val pattern = parameters.first { it.key == "parameter:branch" }
        assertEquals("tools.read.branch", pattern.path)
        assertNull(pattern.brief)
        assertNull(pattern.accepts)
        assertEquals(Json.parseToJsonElement("""{"type": "string", "pattern": "^[a-z]+$"}"""), pattern.schema)

        val notes = parameters.first { it.key == "parameter:notes" }
        assertEquals(48, notes.brief!!.length)
        assertTrue(notes.brief!!.endsWith("…"))
        assertEquals(true, notes.value != null)
    }

    @Test
    fun `roles are listed by title or name in language order`() {
        val roles = FleetJson.decodeFromString(
            kotlinx.serialization.builtins.ListSerializer(RoleSummary.serializer()),
            """[{"name": "zeta", "title": "Alpha"}, {"name": "beta"}, {"name": "alpha", "title": "Écrivain"}, {"name": "delta", "title": "Delta"}]""",
        )
        assertEquals(listOf("zeta", "beta", "delta", "alpha"), sortedRoles(roles).map { it.name })
    }

    private fun json(text: String) = Json.parseToJsonElement(text) as JsonObject
}
