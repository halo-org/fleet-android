package org.halo.fleet.sync

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.api.WriteOperation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** Resuming stalled agents, ported from Fleet Web's `stalled.test.mjs`. */
class ResumeTest {

    private val stalled = StallNotice(own = true, below = 0, reason = null, until = null)

    private fun at(
        revision: String,
        notice: StallNotice? = stalled,
        latest: String? = "9",
        preview: Preview? = null,
        work: Boolean = true,
    ) = Resume.Snapshot(revision, notice, latest, preview, work)

    private val writes = mutableListOf<WriteOperation>()
    private val reads = mutableListOf<String>()

    /** The revision of the activity read after Fleet accepts a resume. */
    private var activityRevision = "43"

    private val write: suspend (WriteOperation) -> ApiResponse = { operation ->
        writes += operation
        ApiResponse(null, null)
    }

    private val read: suspend (String) -> ApiResponse = { path ->
        reads += path
        ApiResponse(buildJsonObject { put("turn", "active") }, activityRevision)
    }

    @Test
    fun `resumes with an empty body, then reads activity to order the outcome`() = runTest {
        val resume = Resume("7")

        val response = resume.send(at("40"), own = true, write, read)

        val sent = writes.single()
        assertEquals("/agents/7/resumes", sent.path)
        assertEquals("POST", sent.method)
        assertEquals(JsonObject(emptyMap()), sent.body)
        assertNotNull(sent.key)
        assertEquals(listOf("/agents/7/activity"), reads)
        assertEquals("43", response?.revision)
        assertNull(resume.operation)
    }

    @Test
    fun `the notice says it is retrying while the resume is sent`() = runTest {
        val answer = CompletableDeferred<ApiResponse>()
        val resume = Resume("7")
        val sending = async { resume.send(at("40"), true, { answer.await() }, { ApiResponse(null, "43") }) }
        runCurrent()

        assertEquals(StallStatus(stalled, retrying = true), resume.status(at("40")))

        answer.complete(ApiResponse(null, null))
        sending.await()
    }

    @Test
    fun `the notice stays in place until Fleet reports how the retry went`() = runTest {
        val resume = Resume("7")
        resume.send(at("40"), true, write, read)

        // Updates from before the resume took effect decide nothing, even a stall below.
        val below = StallNotice(own = true, below = 1, reason = null, until = null)
        assertEquals(StallStatus(stalled, retrying = true), resume.status(at("41", notice = below)))
        // Cleared, with nothing new in the conversation: Fleet is working on the retry.
        assertEquals(StallStatus(stalled, retrying = true), resume.status(at("43", notice = null)))
        // The same error stalls it again. The notice never left.
        assertEquals(StallStatus(stalled, retrying = false), resume.status(at("44")))
        assertNull(resume.retry)
    }

    @Test
    fun `a retry settles once the conversation moves on or no work remains`() {
        val outcomes = listOf<(Resume.Snapshot) -> Resume.Snapshot>(
            { it.copy(latest = "10") },
            { it.copy(preview = Preview(Preview.STREAMING)) },
            { it.copy(work = false) },
        )
        for (outcome in outcomes) {
            val resume = Resume("7")
            resume.retry = Resume.Retry("40", stalled, latest = "9", preview = null, own = true, confirmed = true)

            assertTrue(resume.status(at("41", notice = null)).retrying)
            assertEquals(StallStatus(null, retrying = false), resume.status(outcome(at("41", notice = null))))
        }
    }

    @Test
    fun `output that was already streaming is not progress`() {
        val preview = Preview(Preview.STREAMING, inputCursor = "9")
        val resume = Resume("7")
        resume.retry = Resume.Retry("40", stalled, latest = "9", preview = preview, own = true, confirmed = true)

        assertTrue(resume.status(at("41", notice = null, preview = preview)).retrying)
    }

    @Test
    fun `a subagent's retry settles when Fleet reports its stall cleared`() {
        val resume = Resume("7")
        resume.retry = Resume.Retry("40", stalled, latest = "9", preview = null, own = false, confirmed = true)

        assertTrue(resume.status(at("39")).retrying)
        assertEquals(StallStatus(null, retrying = false), resume.status(at("40", notice = null)))
    }

    @Test
    fun `a reload from before the retry forgets it`() {
        val resume = Resume("7")
        resume.retry = Resume.Retry("40", stalled, latest = "9", preview = null, own = true, confirmed = true)

        resume.reloaded("45")
        assertNotNull(resume.retry)
        resume.reloaded("2")
        assertNull(resume.retry)
    }

    @Test
    fun `a second press while retrying sends nothing`() = runTest {
        val resume = Resume("7")

        val first = async { resume.send(at("40"), true, write, read) }
        val second = async { resume.send(at("40"), true, write, read) }
        first.await()
        second.await()
        resume.send(at("43", notice = null), true, write, read)

        assertEquals(1, writes.size)
    }

    @Test
    fun `an uncertain resume keeps its idempotency key, and a rejected one does not`() = runTest {
        val answers = ArrayDeque<() -> ApiResponse>(
            listOf(
                { throw IOException("Connection lost") },
                { throw ApiError(404, null, "Agent not found") },
                { ApiResponse(null, null) },
            ),
        )
        val failing: suspend (WriteOperation) -> ApiResponse = { operation ->
            writes += operation
            answers.removeFirst()()
        }
        val resume = Resume("7")

        runCatching { resume.send(at("40"), true, failing, read) }
        assertNotNull(resume.operation)
        // A failed request offers Retry again.
        assertEquals(StallStatus(stalled, retrying = false), resume.status(at("40")))
        val rejected = runCatching { resume.send(at("40"), true, failing, read) }.exceptionOrNull()
        assertEquals(404, (rejected as ApiError).status)
        assertNull(resume.operation)
        resume.send(at("40"), true, failing, read)

        val keys = writes.map { it.key }
        assertEquals(keys[0], keys[1])
        assertNotEquals(keys[0], keys[2])
    }

    @Test
    fun `once activity changes, an uncertain resume's key is not reused`() = runTest {
        activityRevision = "50"
        var fail = true
        val flaky: suspend (WriteOperation) -> ApiResponse = { operation ->
            writes += operation
            if (fail) {
                fail = false
                throw IOException("Connection lost")
            }
            ApiResponse(null, null)
        }
        val resume = Resume("7")

        runCatching { resume.send(at("40"), true, flaky, read) }
        // The stall cleared and the agent stalled again. A replayed key would not resume the new stall.
        resume.send(at("42"), true, flaky, read)

        assertNotEquals(writes[0].key, writes[1].key)
    }
}
