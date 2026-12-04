package org.halo.fleet.roles

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.api.WriteOperation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class RoleDraftsTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val role = Json.parseToJsonElement(
        """{"name": "reviewer", "version": "7", "model": {"name": "work:model"}, "system_prompt": "Review changes."}""",
    ) as JsonObject

    @Test
    fun `a draft survives a restart with the version it was editing`() = runTest {
        val file = folder.root.resolve("drafts-roles.json")
        val io = UnconfinedTestDispatcher(testScheduler)
        val edit = RoleEdit(role, null, write = { error("No writes") }, read = { error("No reads") })
        edit.fields = edit.fields.copy(systemPrompt = "Be brief.")
        RoleDrafts(file, backgroundScope, io).put(edit.key, edit.draft)
        advanceUntilIdle()

        // Fleet has moved on to version 8, but the restored draft still saves against 7.
        val current = JsonObject(role + ("version" to Json.parseToJsonElement("\"8\"")))
        val restored = RoleDrafts(file, backgroundScope, io)["reviewer"]
        val writes = mutableListOf<WriteOperation>()
        val reopened = RoleEdit(current, restored, write = {
            writes += it
            throw ApiError(412, "precondition_failed", "Precondition failed")
        }, read = { error("No reads") })

        assertEquals("Be brief.", reopened.fields.systemPrompt)
        assertTrue(reopened.changed)
        runCatching { reopened.save() }
        assertEquals("7", writes.single().version)
        assertTrue(reopened.conflict)
    }

    @Test
    fun `a removed draft is gone after a restart`() = runTest {
        val file = folder.root.resolve("drafts-roles.json")
        val io = UnconfinedTestDispatcher(testScheduler)
        val drafts = RoleDrafts(file, backgroundScope, io)
        val draft = RoleDraft(roleFields().copy(name = "assistant"), version = null)
        drafts.put("", draft)
        drafts.put("reviewer", RoleDraft(roleFields(role), "7"))
        drafts.remove("reviewer")
        advanceUntilIdle()

        val reread = RoleDrafts(file, backgroundScope, io)
        assertEquals(draft, reread[""])
        assertNull(reread["reviewer"])
    }

    @Test
    fun `an unreadable file holds no drafts`() = runTest {
        val file = folder.root.resolve("drafts-roles.json").apply { writeText("{not json") }

        assertNull(RoleDrafts(file, backgroundScope, UnconfinedTestDispatcher(testScheduler))[""])
    }

    @Test
    fun `an edit that returns to the role is no change to keep`() {
        val edit = RoleEdit(role, null, write = { ApiResponse(null, null) }, read = { error("No reads") })
        edit.fields = edit.fields.copy(title = "Reviewer")
        assertTrue(edit.changed)
        edit.fields = edit.fields.copy(title = "")
        assertFalse(edit.changed)
    }
}
