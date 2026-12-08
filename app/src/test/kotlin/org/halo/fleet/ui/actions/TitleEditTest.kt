package org.halo.fleet.ui.actions

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.api.WriteOperation
import org.halo.fleet.sync.AgentSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import org.halo.fleet.sync.RootSummary

/** Version-checked renames, ported from Fleet Web's `titles.test.mjs`. */
class TitleEditTest {

    private fun agent(title: String? = "Original", metadataVersion: String = "5") =
        RootSummary(id = "1234567", role = "assistant", title = title, metadataVersion = metadataVersion, version = "1000")

    private val writes = mutableListOf<WriteOperation>()
    private val answers = ArrayDeque<() -> ApiResponse>()

    private val write: suspend (WriteOperation) -> ApiResponse = { operation ->
        writes += operation
        (answers.removeFirstOrNull() ?: { ApiResponse(null, null) })()
    }

    private fun TitleEdit.type(text: String) = field.setTextAndPlaceCursorAtEnd(text)

    private val WriteOperation.title get() = (body as kotlinx.serialization.json.JsonObject)["title"]

    @Test
    fun `starts with the current title selected`() {
        val edit = TitleEdit(agent())

        assertEquals("Original", edit.field.text.toString())
        assertEquals(0, edit.field.selection.start)
        assertEquals(8, edit.field.selection.end)
    }

    @Test
    fun `saves titles with the metadata precondition and an idempotency key`() = runTest {
        val edit = TitleEdit(agent())
        edit.type("  Review 🚀  ")

        edit.save(write)

        val sent = writes.single()
        assertEquals("/agents/1234567/title", sent.path)
        assertEquals("PUT", sent.method)
        assertEquals("5", sent.version)
        assertNotNull(sent.key)
        assertEquals(buildJsonObject { put("title", "Review 🚀") }, sent.body)
        assertNull(edit.operation)
    }

    @Test
    fun `saves edited titles as one trimmed line`() = runTest {
        val edit = TitleEdit(agent())
        edit.type("\tWeekly\u0007 review\u2028notes ")
        edit.save(write)
        edit.type("${"🚀".repeat(100)} ")
        edit.save(write)

        assertEquals(listOf("Weekly review notes", "🚀".repeat(100)), writes.map { it.title.toString().trim('"') })

        edit.type("x".repeat(101))
        val refused = runCatching { edit.save(write) }.exceptionOrNull()
        assertEquals("Titles can have at most 100 characters.", refused?.message)
        assertEquals(2, writes.size)
        assertNull(edit.operation)
    }

    @Test
    fun `a blank title explicitly clears the server title`() = runTest {
        val edit = TitleEdit(agent())
        edit.type("   ")

        edit.save(write)

        assertEquals(JsonNull, writes.single().title)
    }

    @Test
    fun `a conflict preserves the draft and requires review before a new write`() = runTest {
        answers += { throw ApiError(412, null, "Changed") }
        val edit = TitleEdit(agent())
        edit.type("My draft")

        assertEquals(412, (runCatching { edit.save(write) }.exceptionOrNull() as ApiError).status)
        assertEquals("My draft", edit.field.text.toString())
        assertNull(edit.operation)
        assertTrue(edit.conflict)
        assertEquals("Load the current title before saving again.", runCatching { edit.save(write) }.exceptionOrNull()?.message)
        assertEquals(1, writes.size)

        val read = edit.refresh { ApiResponse(buildJsonObject { put("id", "1234567"); put("title", "Other client"); put("metadata_version", "7") }, "50") }
        assertEquals("50", read.revision)
        assertEquals("7", edit.version)
        assertEquals("Other client", edit.current)
        assertEquals("My draft", edit.field.text.toString())
        assertFalse(edit.conflict)
        // Refreshing never overwrites by itself.
        assertEquals(1, writes.size)

        edit.save(write)
        assertEquals("7", writes[1].version)
        assertNotEquals(writes[0].key, writes[1].key)
        assertEquals("\"My draft\"", writes[1].title.toString())
    }

    @Test
    fun `a failed conflict refresh keeps both the draft and the save guard`() = runTest {
        val edit = TitleEdit(agent())
        edit.type("My draft")
        edit.conflict = true

        val failed = runCatching { edit.refresh { throw ApiError(503, null, "Unavailable") } }.exceptionOrNull()

        assertEquals(503, (failed as ApiError).status)
        assertTrue(edit.conflict)
        assertEquals("My draft", edit.field.text.toString())
        assertEquals("5", edit.version)
    }

    @Test
    fun `an uncertain edit retains its exact operation for manual retries`() = runTest {
        answers += { throw IOException("Connection lost") }
        val edit = TitleEdit(agent())
        edit.type("My draft")

        assertTrue(runCatching { edit.save(write) }.exceptionOrNull() is IOException)
        assertNotNull(edit.operation)
        edit.type("A different draft")
        assertEquals("Retry the unconfirmed edit before changing its title.", runCatching { edit.save(write) }.exceptionOrNull()?.message)
        assertEquals(1, writes.size)
        edit.type("My draft")
        edit.save(write)

        assertEquals(2, writes.size)
        assertEquals(writes[0], writes[1])
        assertNull(edit.operation)
    }
}
