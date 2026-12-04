package org.halo.fleet.ui.actions

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.api.WriteOperation
import org.halo.fleet.api.prepareWrite
import org.halo.fleet.sync.AgentDetails
import org.halo.fleet.sync.AgentMetadata
import org.halo.fleet.sync.FleetJson
import org.halo.fleet.sync.MAX_TITLE_LENGTH
import org.halo.fleet.sync.oneLine

/** A title the app will not send, with the reason in Fleet Web's words. */
class TitleProblem(message: String) : Exception(message)

/** An agent read from `GET /agents/{id}`, to merge by its read revision. */
class AgentRead(val agent: AgentDetails, val revision: String?)

/**
 * Renaming an agent, as Fleet Web's `TitleEdit` does: a version-checked
 * `PUT /agents/{id}/title`. An uncertain save keeps its exact operation, so
 * a retry repeats the same key, body and precondition. A conflict keeps the
 * draft and blocks saving until the current title has been read, and the
 * next save then uses the new version and a new key.
 *
 * [field] starts with the current title selected. Use it from the main thread.
 */
@Stable
class TitleEdit(agent: AgentMetadata) {
    val id: String = agent.id

    /** The metadata version saves are checked against. */
    var version: String = agent.metadataVersion
        private set

    /** The title Fleet has, as last read. */
    var current: String? = agent.title
        private set

    val field = TextFieldState(agent.title.orEmpty(), TextRange(0, agent.title.orEmpty().length))

    /** A save whose outcome is unknown. While it is held, the field is locked. */
    var operation: WriteOperation? by mutableStateOf(null)
        private set
    private var operationTitle: String? = null

    /** Fleet refused a save because the title changed, and it has not been read since. */
    var conflict: Boolean by mutableStateOf(false)
        internal set

    var saving: Boolean by mutableStateOf(false)
        internal set

    /** What the dialog says about the last attempt. */
    var message: String? by mutableStateOf(null)
        internal set

    /**
     * Saves the field as one line, or clears the title when it is blank.
     *
     * @throws TitleProblem when the title cannot be sent as it is.
     * @throws ApiError or [java.io.IOException] when the save failed.
     */
    suspend fun save(write: suspend (WriteOperation) -> ApiResponse) {
        if (conflict) throw TitleProblem("Load the current title before saving again.")
        val title = oneLine(field.text.toString()).ifEmpty { null }
        val held = operation
        if (held != null && operationTitle != title) throw TitleProblem("Retry the unconfirmed edit before changing its title.")
        if (title != null && title.codePointCount(0, title.length) > MAX_TITLE_LENGTH) {
            throw TitleProblem("Titles can have at most $MAX_TITLE_LENGTH characters.")
        }
        val pending = held ?: prepareWrite(
            "/agents/$id/title",
            buildJsonObject { if (title == null) put("title", JsonNull) else put("title", title) },
            method = "PUT",
            version = version,
        )
        operation = pending
        operationTitle = title
        try {
            write(pending)
            operation = null
        } catch (e: ApiError) {
            if (e.status < 500) {
                operation = null
                conflict = e.status == 412
            }
            throw e
        }
        // Without an answer, the exact operation is kept for a retry.
    }

    /**
     * Reads the agent's current title and version. The draft stays: reading
     * a conflict is not permission to overwrite it.
     */
    suspend fun refresh(read: suspend (String) -> ApiResponse): AgentRead {
        val response = read("/agents/$id")
        val agent = FleetJson.decodeFromJsonElement(AgentDetails.serializer(), response.data ?: JsonNull)
        version = agent.metadataVersion
        current = agent.title
        conflict = false
        return AgentRead(agent, response.revision)
    }
}
