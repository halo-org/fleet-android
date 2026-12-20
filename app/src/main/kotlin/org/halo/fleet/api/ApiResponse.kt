package org.halo.fleet.api

import kotlinx.serialization.json.JsonElement

/** A successful answer: its JSON, or null for an empty body, and the `Read-Revision` it was read at. */
data class ApiResponse(val data: JsonElement?, val revision: String?)

/** Bytes Fleet gave, and the `ETag` they were read at. */
class Download(val bytes: ByteArray, val etag: String?)

/** A slice of an MP4 and the size of the whole file. */
internal class VideoRange(val total: Long, val bytes: ByteArray)

/** Fleet answered with an error status. The message is Fleet's own when it gave one. */
class ApiError(val status: Int, val code: String?, message: String) : Exception(message)

/**
 * What to tell the user about a request that failed: Fleet's own message
 * when it answered, or what went wrong on the way.
 */
fun failureMessage(error: Throwable): String = when (error) {
    is ApiError, is UploadProblem -> error.message.orEmpty()
    is java.io.InterruptedIOException -> "Fleet did not answer in time."
    else -> "Could not reach Fleet."
}
