package org.halo.fleet.roles

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.api.WriteOperation
import org.halo.fleet.form.FieldKind
import org.halo.fleet.form.fieldKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** Ported from Fleet Web's `role-editor.test.mjs`. */
class RoleEditorTest {

    private val role = json(
        """{
            "name": "reviewer", "version": "7", "title": "Reviewer", "hidden": false,
            "model": {"name": "work:model", "config": {"effort": "high"}},
            "tools": {}, "parameters": {}, "system_prompt": "Review changes.\n"
        }""",
    )

    @Test
    fun `edits settings as JSON next to the plain fields`() {
        val fields = roleFields(role)
        assertEquals("Reviewer", fields.title)
        assertEquals("Review changes.\n", fields.systemPrompt)
        assertEquals(
            json("""{"model": {"name": "work:model", "config": {"effort": "high"}}, "tools": {}, "parameters": {}}"""),
            Json.parseToJsonElement(fields.settings),
        )

        assertEquals(
            json(
                """{
                    "description": "Reviews.", "hidden": true,
                    "model": {"name": "work:model", "config": {"effort": "high"}},
                    "tools": {}, "parameters": {}, "system_prompt": "Review changes.\n"
                }""",
            ),
            roleDefinition(fields.copy(title = " ", description = "Reviews.", hidden = true)),
        )
        assertEquals(JsonPrimitive("Code reviewer"), roleDefinition(fields.copy(title = " Code\treviewer ")).getValue("title"))
    }

    @Test
    fun `rejects settings that are not a JSON object or repeat a field`() {
        val fields = roleFields(role)
        for (settings in listOf("{", "[]", "null", """{"title": "Other"}""")) {
            assertThrows(RoleEditProblem::class.java) { roleDefinition(fields.copy(settings = settings)) }
        }
        assertEquals(
            "Remove “title” from settings.",
            assertThrows(RoleEditProblem::class.java) { roleDefinition(fields.copy(settings = """{"title": "Other"}""")) }.message,
        )
        assertEquals("Settings must be a JSON object.", assertThrows(RoleEditProblem::class.java) { roleDefinition(fields.copy(settings = "[]")) }.message)
        assertTrue(assertThrows(RoleEditProblem::class.java) { roleDefinition(fields.copy(settings = "{")) }.message!!.startsWith("Settings are not valid JSON. "))
    }

    @Test
    fun `keeps a conflicting draft until the current version is loaded`() = runTest {
        val writes = mutableListOf<WriteOperation>()
        val reads = mutableListOf<String>()
        val edit = RoleEdit(
            role,
            draft = null,
            write = {
                writes += it
                if (writes.size == 1) throw ApiError(412, "precondition_failed", "Precondition failed")
                ApiResponse(null, null)
            },
            read = {
                reads += it
                ApiResponse(JsonObject(role + ("version" to JsonPrimitive("8"))), null)
            },
        )
        edit.fields = edit.fields.copy(systemPrompt = "Be brief.\n")

        assertThrows(ApiError::class.java) { runBlockingIn { edit.save() } }
        assertTrue(edit.conflict)
        assertEquals(
            "Load the current role before saving again.",
            assertThrows(RoleEditProblem::class.java) { runBlockingIn { edit.save() } }.message,
        )
        edit.refresh()
        assertEquals("Be brief.\n", edit.fields.systemPrompt)
        assertEquals("reviewer", edit.save())

        val (stale, saved) = writes
        assertEquals("7", stale.version)
        assertEquals("/roles/reviewer", saved.path)
        assertEquals("PUT", saved.method)
        assertEquals("8", saved.version)
        assertFalse(saved.create)
        assertEquals(JsonPrimitive("Be brief.\n"), (saved.body as JsonObject)["system_prompt"])
        assertEquals(listOf("/roles/reviewer"), reads)
    }

    @Test
    fun `creates a role only if its name is free`() = runTest {
        val writes = mutableListOf<WriteOperation>()
        val edit = RoleEdit(null, null, write = { writes += it; ApiResponse(null, null) }, read = { error("No reads") })
        edit.fields = edit.fields.copy(name = "two words")
        val problem = assertThrows(RoleEditProblem::class.java) { runBlockingIn { edit.save() } }
        assertTrue(problem.message!!.contains("letters, digits"))
        assertEquals(0, writes.size)

        edit.fields = edit.fields.copy(name = "assistant", settings = """{"model": {"name": "work:model"}}""")
        assertEquals("assistant", edit.save())
        val created = writes.single()
        assertEquals("/roles/assistant", created.path)
        assertTrue(created.create)
        assertNull(created.version)
    }

    @Test
    fun `retries an uncertain delete with the same key and version`() = runTest {
        val writes = mutableListOf<WriteOperation>()
        val edit = RoleEdit(role, null, write = {
            writes += it
            if (writes.size == 1) throw IOException("Connection lost")
            ApiResponse(null, null)
        }, read = { error("No reads") })

        assertThrows(IOException::class.java) { runBlockingIn { edit.delete() } }
        assertNotNull(edit.deletion)
        edit.delete()

        assertNull(edit.deletion)
        assertEquals(2, writes.size)
        for (request in writes) {
            assertEquals("/roles/reviewer", request.path)
            assertEquals("DELETE", request.method)
            assertEquals("7", request.version)
            assertEquals(writes[0].key, request.key)
            assertNull(request.body)
        }
    }

    @Test
    fun `an uncertain save is retried exactly`() = runTest {
        val writes = mutableListOf<WriteOperation>()
        val edit = RoleEdit(role, null, write = {
            writes += it
            if (writes.size == 1) throw IOException("Connection lost")
            ApiResponse(null, null)
        }, read = { error("No reads") })
        edit.fields = edit.fields.copy(systemPrompt = "Be brief.\n")

        assertThrows(IOException::class.java) { runBlockingIn { edit.save() } }
        assertTrue(edit.locked)
        edit.save()

        assertEquals(writes[0], writes[1])
        assertNull(edit.operation)
    }

    @Test
    fun `a changed role needs another delete and keeps the save precondition`() = runTest {
        val writes = mutableListOf<WriteOperation>()
        val reads = mutableListOf<String>()
        val edit = RoleEdit(role, null, write = {
            writes += it
            if (writes.size == 1) throw ApiError(412, "precondition_failed", "Precondition failed")
            ApiResponse(null, null)
        }, read = {
            reads += it
            ApiResponse(JsonObject(role + ("version" to JsonPrimitive("8"))), null)
        })
        edit.fields = edit.fields.copy(systemPrompt = "Be brief.\n")

        val refused = assertThrows(ApiError::class.java) { runBlockingIn { edit.delete() } }
        assertEquals(412, refused.status)
        assertNull(edit.deletion)
        assertEquals("7", edit.version)
        assertFalse(edit.conflict)
        assertEquals("Be brief.\n", edit.fields.systemPrompt)
        edit.delete()

        val (stale, deleted) = writes
        assertEquals("7", stale.version)
        assertEquals(listOf("/roles/reviewer"), reads)
        assertEquals("DELETE", deleted.method)
        assertEquals("8", deleted.version)
        assertNotEquals(stale.key, deleted.key)
    }

    @Test
    fun `a role that is already gone counts as deleted`() = runTest {
        var reads = 0
        val edit = RoleEdit(role, null, write = { throw ApiError(412, "precondition_failed", "Precondition failed") }, read = {
            reads++
            throw ApiError(404, "role_not_found", "Role not found")
        })

        edit.delete()

        assertEquals(1, reads)
    }

    @Test
    fun `a failed check of the current role asks to try again`() = runTest {
        val edit = RoleEdit(role, null, write = { throw ApiError(412, "precondition_failed", "Precondition failed") }, read = {
            throw IOException("Connection lost")
        })

        val problem = assertThrows(RoleEditProblem::class.java) { runBlockingIn { edit.delete() } }

        assertEquals("Could not check the current role. Try again.", problem.message)
    }

    @Test
    fun `every setting Fleet stores has fields, apart from free configuration`() {
        val settings = json(
            """{
                "model": {"name": "work:model", "config": {"effort": "high"}},
                "tools": {"read": {"name": "tools:read", "config": {}}, "run": {"name": "tools:bash", "hidden": true}},
                "toolkits": {"linear": {"name": "mcp:default", "config": {}}},
                "workspace": {"name": "sprites:default", "id": "42", "config": {}},
                "parameters": {"effort": {"title": "Effort", "schema": {"type": "string"},
                    "target": {"type": "tool", "tool": "read", "path": ["limits", "effort"]}}},
                "compaction": {"threshold": 50000, "instructions": "Keep decisions."}
            }""",
        )
        val properties = settingsSchema.getValue("properties") as JsonObject
        val kinds = settings.mapValues { (key, value) -> fieldKind(properties.getValue(key) as JsonObject, value) }
        assertEquals(
            mapOf(
                "model" to FieldKind.Group,
                "tools" to FieldKind.Map,
                "toolkits" to FieldKind.Map,
                "workspace" to FieldKind.Group,
                "parameters" to FieldKind.Map,
                "compaction" to FieldKind.Group,
            ),
            kinds,
        )
        val parameter = ((properties.getValue("parameters") as JsonObject).getValue("additionalProperties") as JsonObject)
            .getValue("properties") as JsonObject
        val target = parameter.getValue("target") as JsonObject
        val effort = (settings.getValue("parameters") as JsonObject).getValue("effort") as JsonObject
        assertEquals(FieldKind.Group, fieldKind(target, effort.getValue("target")))
        val path = (target.getValue("properties") as JsonObject).getValue("path") as JsonObject
        assertEquals(FieldKind.Lines, fieldKind(path, JsonArray(listOf(JsonPrimitive("limits"), JsonPrimitive("effort")))))
        // A parameter's schema and a provider's configuration have no shape Fleet describes.
        assertEquals(FieldKind.Json, fieldKind(parameter.getValue("schema") as JsonObject, json("""{"type": "string"}""")))
        val model = (properties.getValue("model") as JsonObject).getValue("properties") as JsonObject
        assertEquals(FieldKind.Json, fieldKind(model.getValue("config") as JsonObject, JsonObject(emptyMap())))
    }

    @Test
    fun `settings from the fields are made fit to send`() {
        val model = json("""{"name": "work:model"}""")
        fun target(value: String): JsonElement {
            val settings = JsonObject(mapOf("model" to model, "parameters" to json("""{"p": {"target": $value}}""")))
            return ((fieldSettings(settings).getValue("parameters") as JsonObject).getValue("p") as JsonObject).getValue("target")
        }
        assertEquals(
            json("""{"type": "model", "path": ["effort"]}"""),
            target("""{"type": "model", "tool": "read", "toolkit": "linear", "path": ["effort"]}"""),
        )
        assertEquals(
            json("""{"type": "toolkit", "toolkit": "linear", "path": []}"""),
            target("""{"type": "toolkit", "tool": "read", "toolkit": "linear", "path": []}"""),
        )
        assertEquals(
            "Parameters p: Target: Enter the tool it sets.",
            assertThrows(RoleEditProblem::class.java) { target("""{"type": "tool", "path": ["limit"]}""") }.message,
        )
        assertEquals(
            "Model: Name: Enter a value.",
            assertThrows(RoleEditProblem::class.java) { fieldSettings(json("""{"model": {"name": ""}}""")) }.message,
        )
        val plain = json("""{"model": {"name": "work:model"}, "tools": {}}""")
        assertEquals(plain, fieldSettings(plain))
    }

    @Test
    fun `settings the fields only reordered are not a change`() {
        val edit = RoleEdit(role, null, write = { error("No writes") }, read = { error("No reads") })
        edit.fields = edit.fields.copy(
            settings = """{"parameters": {}, "tools": {}, "model": {"config": {"effort": "high"}, "name": "work:model"}}""",
        )
        assertFalse(edit.changed)
        edit.fields = edit.fields.copy(settings = """{"model": {"name": "work:other"}}""")
        assertTrue(edit.changed)
        edit.fields = edit.fields.copy(settings = "{")
        assertTrue(edit.changed)
    }

    private fun json(text: String) = Json.parseToJsonElement(text) as JsonObject

    /** Runs a suspending call for [assertThrows], which takes a plain function. */
    private fun runBlockingIn(block: suspend () -> Unit) = kotlinx.coroutines.runBlocking { block() }
}
