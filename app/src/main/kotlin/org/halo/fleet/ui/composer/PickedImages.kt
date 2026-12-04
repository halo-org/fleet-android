package org.halo.fleet.ui.composer

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.halo.fleet.api.ImageFile
import org.halo.fleet.api.ImageLimits
import java.io.IOException

/**
 * Describes images picked, pasted, dropped or shared as content URIs: their
 * names, types and sizes, read off the main thread. Their bytes are read
 * only while uploading, as a stream.
 */
suspend fun imageFiles(resolver: ContentResolver, uris: List<Uri>): List<ImageFile> = withContext(Dispatchers.IO) {
    uris.map { uri ->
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
        ImageFile(name?.ifBlank { null } ?: uri.lastPathSegment ?: DEFAULT_NAME, type, size, uri.toString()) {
            resolver.openInputStream(uri) ?: throw IOException("No content at $uri")
        }
    }
}

/** Counts the bytes of a file whose provider does not give its size, stopping once it is too large. */
private fun measure(resolver: ContentResolver, uri: Uri): Long = try {
    resolver.openInputStream(uri)?.use { input ->
        var total = 0L
        val buffer = ByteArray(BUFFER_BYTES)
        while (total <= ImageLimits.MAX_BYTES) {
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

private const val DEFAULT_NAME = "image"
private const val BUFFER_BYTES = 64 * 1024
