package org.halo.fleet.api

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import java.math.BigInteger
import java.util.UUID

/**
 * A write prepared once, so that every attempt, including a retry after the
 * app restarts, repeats the same request under the same idempotency key.
 * [version] sends `If-Match` and [create] sends `If-None-Match: *`. A write
 * without a [key], such as a DELETE that Fleet treats as idempotent, sends
 * no `Idempotency-Key`.
 */
@Serializable
data class WriteOperation(
    val path: String,
    val method: String,
    val body: JsonElement?,
    val version: String?,
    val create: Boolean,
    val key: String?,
)

fun prepareWrite(
    path: String,
    body: JsonElement?,
    method: String = "POST",
    version: String? = null,
    create: Boolean = false,
) = WriteOperation(path, method, body, version, create, key = UUID.randomUUID().toString())

/**
 * A write of a file's [content] as it is, rather than JSON, prepared once
 * as [WriteOperation] is. A DELETE has no content.
 */
class FileWrite(
    val path: String,
    val method: String,
    val content: ByteArray?,
    val version: String?,
    val create: Boolean,
    val key: String = UUID.randomUUID().toString(),
)

/** A new ID for something the app creates, as Fleet expects: a random 128-bit number in decimal. */
fun newId(): String = BigInteger(UUID.randomUUID().toString().replace("-", ""), 16).toString()
