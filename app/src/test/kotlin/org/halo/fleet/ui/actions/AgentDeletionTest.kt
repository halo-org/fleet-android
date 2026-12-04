package org.halo.fleet.ui.actions

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.api.WriteOperation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** Deleting an agent and retrying, ported from Fleet Web's `deletion.test.mjs`. */
class AgentDeletionTest {

    private val writes = mutableListOf<WriteOperation>()

    @Test
    fun `deletes once at a time and retries uncertain deletions as sent`() = runTest {
        var answer = CompletableDeferred<ApiResponse>()
        val write: suspend (WriteOperation) -> ApiResponse = {
            writes += it
            answer.await()
        }
        val deletion = AgentDeletion("7")

        var failure: Throwable? = null
        launch { failure = runCatching { deletion.send(write) }.exceptionOrNull() }
        runCurrent()
        assertEquals(DeleteLabel.Deleting, deletion.label)
        assertFalse(deletion.send(write))
        answer.completeExceptionally(IOException("Connection lost"))
        runCurrent()

        assertEquals(1, writes.size)
        assertTrue(deletion.uncertain)
        assertEquals(DeleteLabel.Retry, deletion.label)
        assertEquals("Could not confirm the deletion. Retry to confirm it.", deletionError(failure!!, deletion))

        answer = CompletableDeferred(ApiResponse(null, null))
        assertTrue(deletion.send(write))

        assertFalse(deletion.uncertain)
        assertEquals(DeleteLabel.Delete, deletion.label)
        for (request in writes) {
            assertEquals("/agents/7", request.path)
            assertEquals("DELETE", request.method)
            assertNull(request.body)
            assertNull(request.key)
            assertNull(request.version)
        }
    }

    @Test
    fun `a refused deletion is certain and explains subagents`() = runTest {
        val deletion = AgentDeletion("9")

        val error = runCatching { deletion.send { throw ApiError(403, null, "Forbidden") } }.exceptionOrNull()!!

        assertFalse(deletion.uncertain)
        assertEquals("Subagents can’t be deleted on their own. Delete the agent that created it.", deletionError(error, deletion))
    }

    @Test
    fun `a server error is uncertain and other refusals give Fleet's message`() = runTest {
        val deletion = AgentDeletion("9")

        runCatching { deletion.send { throw ApiError(503, null, "Unavailable") } }
        assertTrue(deletion.uncertain)
        val refused = runCatching { deletion.send { throw ApiError(409, null, "Busy") } }.exceptionOrNull()!!
        assertFalse(deletion.uncertain)
        assertEquals("Busy", deletionError(refused, deletion))
    }
}
