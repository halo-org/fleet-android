package org.halo.fleet.ui.actions

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.api.WriteOperation
import org.halo.fleet.api.failureMessage

/** What the confirm button of a deletion says. */
enum class DeleteLabel { Delete, Deleting, Retry }

/**
 * Deleting a root agent, which takes its subagents with it. Fleet treats
 * deleting an agent that is already gone as success, so the request carries
 * no idempotency key, and a retry after an uncertain answer repeats it.
 * Only one request runs at a time. Use it from the main thread.
 */
@Stable
class AgentDeletion(val id: String) {
    var deleting: Boolean by mutableStateOf(false)
        private set

    /** The last request failed without a certain answer. */
    var uncertain: Boolean by mutableStateOf(false)
        private set

    /** What the confirmation says about the last attempt. */
    var message: String? by mutableStateOf(null)
        internal set

    val label: DeleteLabel
        get() = when {
            deleting -> DeleteLabel.Deleting
            uncertain -> DeleteLabel.Retry
            else -> DeleteLabel.Delete
        }

    /**
     * Sends `DELETE /agents/{id}`, unless a request is already running.
     * Returns whether this call sent it.
     */
    suspend fun send(write: suspend (WriteOperation) -> ApiResponse): Boolean {
        if (deleting) return false
        deleting = true
        try {
            write(WriteOperation("/agents/$id", "DELETE", body = null, version = null, create = false, key = null))
            uncertain = false
            return true
        } catch (e: Exception) {
            uncertain = e !is ApiError || e.status >= 500
            throw e
        } finally {
            deleting = false
        }
    }
}

/** What to say about a failed deletion. */
fun deletionError(error: Throwable, deletion: AgentDeletion): String = when {
    error is ApiError && error.status == 403 -> "Subagents can’t be deleted on their own. Delete the agent that created it."
    deletion.uncertain -> "Could not confirm the deletion. Retry to confirm it."
    else -> failureMessage(error)
}
