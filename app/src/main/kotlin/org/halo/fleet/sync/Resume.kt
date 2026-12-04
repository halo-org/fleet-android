package org.halo.fleet.sync

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.api.WriteOperation
import org.halo.fleet.api.prepareWrite

/** The stall notice to show, and whether a retry of it is still settling. */
data class StallStatus(val notice: StallNotice?, val retrying: Boolean)

/**
 * Resuming an agent's stalled subtree with `POST /agents/{id}/resumes`, as
 * Fleet Web's `Resume` does. An uncertain request keeps its idempotency key
 * until the agent's activity revision changes: by then it either took effect
 * or a new stall needs a new request.
 *
 * A retry keeps its notice in place until Fleet reports how it went, so a
 * stall that returns reads as one operation. Fleet's 202 carries no
 * revision, so an activity read after it marks the first state that includes
 * the resume; a stall from there on is a new one. The agent's own stall
 * settles once the conversation moves on, with a new event or newly streamed
 * output, or once no work remains. Fleet reports no progress for agents
 * below, so their stalls settle as soon as Fleet reports them cleared.
 *
 * Use it from one thread.
 */
class Resume(private val id: String) {

    /** What a retry needs from the conversation. */
    data class Snapshot(
        /** The activity revision. */
        val revision: String,
        val notice: StallNotice?,
        /** The newest loaded event's cursor. */
        val latest: String?,
        val preview: Preview?,
        /** An active turn, pending tool calls or unconsumed messages remain. */
        val work: Boolean,
    )

    /** The state a retry started from, until its outcome is known. */
    class Retry internal constructor(
        var revision: String,
        val notice: StallNotice,
        val latest: String?,
        val preview: Preview?,
        val own: Boolean,
        var confirmed: Boolean = false,
    )

    /** A request whose outcome is unknown, kept to repeat exactly. */
    var operation: WriteOperation? = null
        private set
    private var operationRevision: String? = null

    var sending = false
        private set

    var retry: Retry? = null
        internal set

    /** The notice to show for [current], held in place while a retry settles. */
    fun status(current: Snapshot): StallStatus {
        val retry = retry ?: return StallStatus(current.notice, retrying = false)
        val reported = compareDecimal(current.revision, retry.revision) >= (if (retry.confirmed) 0 else 1)
        if (sending || !reported) return StallStatus(retry.notice, retrying = true)
        if (current.notice == null && retry.own && current.work && !progressed(retry, current)) {
            return StallStatus(retry.notice, retrying = true)
        }
        this.retry = null
        return StallStatus(current.notice, retrying = false)
    }

    /** Forgets a retry once a reload reads an earlier revision, as when Fleet's store was replaced. */
    fun reloaded(revision: String) {
        val retry = retry ?: return
        if (!sending && compareDecimal(revision, retry.revision) < 0) this.retry = null
    }

    /**
     * Resumes from [current], with [own] true for the agent's own stall.
     * Returns the activity read after Fleet accepted, or null when it could
     * not be read or nothing was sent: a second press while a retry settles
     * sends nothing.
     *
     * @throws ApiError or [java.io.IOException] when the resume failed. An
     *   uncertain failure keeps [operation] for the next press.
     */
    suspend fun send(
        current: Snapshot,
        own: Boolean,
        write: suspend (WriteOperation) -> ApiResponse,
        read: suspend (String) -> ApiResponse,
    ): ApiResponse? {
        val notice = current.notice
        if (status(current).retrying || notice == null) return null
        if (operation == null || operationRevision != current.revision) {
            operation = prepareWrite("/agents/$id/resumes", JsonObject(emptyMap()))
            operationRevision = current.revision
        }
        val retry = Retry(current.revision, notice, current.latest, current.preview, own)
        this.retry = retry
        sending = true
        try {
            write(checkNotNull(operation))
            operation = null
            val response = try {
                read("/agents/$id/activity")
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Without the read, any later activity is taken as the outcome.
                return null
            }
            val revision = response.revision ?: return null
            retry.revision = revision
            retry.confirmed = true
            return response
        } catch (e: Exception) {
            if (e is ApiError && e.status < 500) operation = null
            this.retry = null
            throw e
        } finally {
            sending = false
        }
    }

    private fun progressed(retry: Retry, current: Snapshot): Boolean {
        val latest = current.latest
        return (latest != null && (retry.latest == null || compareDecimal(latest, retry.latest) > 0)) ||
            (current.preview?.status == Preview.STREAMING && current.preview != retry.preview)
    }
}
