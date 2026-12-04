package org.halo.fleet.api

import kotlinx.serialization.json.JsonElement

/** A successful answer: its JSON, or null for an empty body, and the `Read-Revision` it was read at. */
data class ApiResponse(val data: JsonElement?, val revision: String?)

/** Fleet answered with an error status. The message is Fleet's own when it gave one. */
class ApiError(val status: Int, val code: String?, message: String) : Exception(message)
