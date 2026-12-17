package org.halo.fleet.ui.composer

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.halo.fleet.api.AttachmentFile
import org.halo.fleet.api.AttachmentLimits
import java.io.IOException

/**
 * Describes files picked, pasted, dropped or shared as content URIs: their
 * names, types and sizes, read off the main thread. Their bytes are read
 * only while uploading, as a stream.
 */
suspend fun attachmentFiles(resolver: ContentResolver, uris: List<Uri>): List<AttachmentFile> = withContext(Dispatchers.IO) {
    uris.filter { it.scheme == ContentResolver.SCHEME_CONTENT }.map { uri ->
        var name: String? = null
        var size = -1L
        try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    name = cursor.getString(0)
                    if (!cursor.isNull(1)) size = cursor.getLong(1)
                }
            }
        } catch (_: RuntimeException) {
            // A provider that cannot describe the file still may let it be read.
        }
        val type = try {
            resolver.getType(uri)
        } catch (_: RuntimeException) {
            null
        }
        if (size < 0) size = measure(resolver, uri)
        val label = name?.substringAfterLast('/')?.substringAfterLast('\\')?.takeIf {
            it.isNotBlank() && it.length <= 1024 && it.toByteArray().size <= 1024 && it.none(Char::isISOControl)
        }
        AttachmentFile(label, attachmentType(type, label.orEmpty()), size, uri.toString()) {
            resolver.openInputStream(uri) ?: throw IOException("No content at $uri")
        }
    }
}

/** Counts the bytes of a file whose provider does not give its size, stopping once it is too large. */
private fun measure(resolver: ContentResolver, uri: Uri): Long = try {
    resolver.openInputStream(uri)?.use { input ->
        var total = 0L
        val buffer = ByteArray(BUFFER_BYTES)
        while (total <= AttachmentLimits.MAX_TOTAL_BYTES) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
        }
        total
    } ?: 0L
} catch (_: IOException) {
    0L
} catch (_: SecurityException) {
    0L
}

/** Some document providers use legacy audio types or report no MIME type. */
internal fun attachmentType(type: String?, name: String): String? = when (val mime = type?.lowercase()) {
    "audio/x-wav", "audio/wave", "audio/vnd.wave" -> "audio/wav"
    "audio/x-m4a", "audio/m4a" -> "audio/mp4"
    "audio/mp3" -> "audio/mpeg"
    "audio/mpeg", "video/mp4" -> if (name.endsWith(".m4a", ignoreCase = true)) "audio/mp4" else mime
    null, "", "application/octet-stream" -> when (name.substringAfterLast('.').lowercase()) {
        "mp3" -> "audio/mpeg"
        "m4a" -> "audio/mp4"
        "wav" -> "audio/wav"
        "mp4" -> "video/mp4"
        else -> null
    }
    else -> mime
}

private const val BUFFER_BYTES = 64 * 1024
