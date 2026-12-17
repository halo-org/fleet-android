package org.halo.fleet.api

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.halo.fleet.session.Session
import java.io.IOException
import java.io.InputStream
import kotlin.time.Duration.Companion.seconds

/**
 * A file to upload. [open] reads its bytes from the start, each time it
 * is called. [source] says where they come from, such as a content URI.
 */
class AttachmentFile(
    val name: String?,
    val mediaType: String?,
    val size: Long,
    val source: String? = null,
    val open: () -> InputStream,
)

/** Attachments Fleet accepts, as Fleet Web checks them before uploading. */
object AttachmentLimits {
    val images = setOf("image/png", "image/jpeg", "image/gif", "image/webp")
    val media = setOf("audio/wav", "audio/mpeg", "audio/mp4", "video/mp4")
    val types = images + media
    const val MAX_BYTES = 10L * 1024 * 1024
    const val MAX_COUNT = 20
    const val MAX_TOTAL_BYTES = 40L * 1024 * 1024

    /** Why a file of this type and size cannot be sent, in Fleet Web's words, or null. */
    fun problem(mediaType: String?, size: Long): String? = when {
        mediaType !in types -> "Attach a PNG, JPEG, GIF, WebP, WAV, MP3, M4A or MP4 file."
        mediaType in media -> if (size in 1..MAX_TOTAL_BYTES) null else "Audio and video must be between 1 byte and 40 MiB."
        size < 1 || size > MAX_BYTES -> "Images must be between 1 byte and 10 MiB."
        else -> null
    }
}

/** A problem the upload found itself, worded for the user. */
class UploadProblem(message: String) : Exception(message)

/** One resumable upload. Keep it to retry: its [id] names the same upload on Fleet. */
class AttachmentUpload(val file: AttachmentFile, val id: String = newId())

/** A canonical unsigned 128-bit decimal ID, without signs or padding. */
fun isBlobId(id: String?): Boolean = id != null && id.length in 1..MAX_BLOB_ID.length &&
    (id.length == 1 || id.first() != '0') && id.all { it in '0'..'9' } &&
    (id.length < MAX_BLOB_ID.length || id <= MAX_BLOB_ID)

private const val MAX_BLOB_ID = "340282366920938463463374607431768211455"

/** Only explicit Fleet references identify a blob in Markdown. */
internal fun blobReference(uri: String): String? =
    if (uri.startsWith("fleet://blob/")) uri.removePrefix("fleet://blob/").takeIf(::isBlobId) else null

/**
 * Uploads [upload] and returns the blob ID of the published attachment. It makes
 * up to three attempts. Each creates the upload (which Fleet accepts again
 * for the same ID), asks how much Fleet already holds and sends the rest in
 * 1 MiB chunks, so bytes that arrived before a lost answer are not sent
 * again. An error status below 500 other than 409 is final.
 *
 * @throws ApiError, IOException or [UploadProblem] when the upload fails.
 */
suspend fun FleetApi.upload(session: Session, upload: AttachmentUpload, onProgress: (Float) -> Unit = {}): String =
    withContext(Dispatchers.IO) {
        repeat(UPLOAD_ATTEMPTS - 1) {
            try {
                return@withContext uploadOnce(session, upload, onProgress)
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiError) {
                if (e.status < 500 && e.status != 409) throw e
            } catch (_: Exception) {
                // The next attempt asks Fleet where the upload stands.
            }
            ensureActive()
        }
        uploadOnce(session, upload, onProgress)
    }

/** Discards an upload that will not be sent. A published blob stays. */
suspend fun FleetApi.discardUpload(session: Session, id: String) {
    request(session, "/uploads/$id", method = "DELETE", timeout = DISCARD_TIMEOUT)
}

private suspend fun FleetApi.uploadOnce(session: Session, upload: AttachmentUpload, onProgress: (Float) -> Unit): String {
    val file = upload.file
    val path = "/uploads/${upload.id}"
    request(
        session,
        "/uploads",
        method = "POST",
        body = buildJsonObject {
            put("id", upload.id)
            put("media_type", file.mediaType)
            put("size", file.size)
        },
        timeout = UPLOAD_TIMEOUT,
    )
    var accepted = offset(transfer(session, path, "HEAD", timeout = UPLOAD_TIMEOUT), file.size)
    onProgress(accepted.toFloat() / file.size)
    if (accepted < file.size) {
        readFile { file.open() }.use { input ->
            readFile { input.skipNBytes(accepted) }
            val buffer = ByteArray(minOf(CHUNK_BYTES, file.size).toInt())
            while (accepted < file.size) {
                val end = minOf(accepted + CHUNK_BYTES, file.size)
                val length = (end - accepted).toInt()
                if (readFile { input.readNBytes(buffer, 0, length) } != length) throw UploadProblem(UNREADABLE)
                val headers = transfer(
                    session,
                    path,
                    "PATCH",
                    body = buffer.toRequestBody(OFFSET_STREAM, 0, length),
                    headers = mapOf("Upload-Offset" to accepted.toString()),
                    timeout = UPLOAD_TIMEOUT,
                )
                if (offset(headers, file.size) != end) throw UploadProblem("The server did not accept the complete chunk.")
                accepted = end
                onProgress(accepted.toFloat() / file.size)
            }
        }
    }
    val completed = request(session, "$path/complete", method = "POST", body = JsonObject(emptyMap()), timeout = UPLOAD_TIMEOUT)
    val blob = ((completed.data as? JsonObject)?.get("blob_id") as? JsonPrimitive)?.takeIf { it.isString }?.content
    if (!isBlobId(blob)) throw UploadProblem("Invalid attachment reference.")
    return blob!!
}

private fun offset(headers: Headers, size: Long): Long {
    val value = headers["Upload-Offset"]
    val number = value?.takeIf { it.isNotEmpty() && it.all { c -> c in '0'..'9' } }?.toLongOrNull()
    if (number == null || number > size) throw UploadProblem("The server returned an invalid upload offset.")
    return number
}

/** Runs [block], which reads the file, so that a failure there is not mistaken for a network error. */
private inline fun <T> readFile(block: () -> T): T = try {
    block()
} catch (_: IOException) {
    throw UploadProblem(UNREADABLE)
} catch (_: SecurityException) {
    throw UploadProblem(UNREADABLE)
}

private const val UNREADABLE = "The file could not be read."
private const val UPLOAD_ATTEMPTS = 3
private const val CHUNK_BYTES = 1024L * 1024
private val UPLOAD_TIMEOUT = 30.seconds
private val DISCARD_TIMEOUT = 10.seconds
private val OFFSET_STREAM = "application/offset+octet-stream".toMediaType()
