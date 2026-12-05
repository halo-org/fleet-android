package org.halo.fleet.ui.skills

import android.content.ContentResolver
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.halo.fleet.skills.SkillLimits
import org.halo.fleet.skills.SkillProblem
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer

/**
 * Files picked to upload, with their names and sizes read off the main
 * thread. Their bytes are read only as each is uploaded, and a file larger
 * than Fleet takes is refused rather than read.
 */
suspend fun pickedFiles(resolver: ContentResolver, uris: List<Uri>): List<PickedFile> = withContext(Dispatchers.IO) {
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
        val label = name?.ifBlank { null } ?: uri.lastPathSegment?.substringAfterLast('/') ?: DEFAULT_NAME
        PickedFile(label, size) {
            readLimited(resolver, uri, SkillLimits.MAX_FILE_BYTES, label)
                ?: throw SkillProblem("$label is larger than 10 MiB, the most a skill file can be.")
        }
    }
}

/** The bytes of a zip archive picked to import, refusing one larger than a skill could come from. */
suspend fun archiveBytes(resolver: ContentResolver, uri: Uri): ByteArray =
    readLimited(resolver, uri, MAX_ARCHIVE_BYTES, "the archive") ?: throw SkillProblem("The archive is larger than 64 MiB, more than a skill can hold.")

/**
 * The bytes at [uri], or null when there are more than [limit]. A file
 * that cannot be read is a problem named by its [label].
 */
private suspend fun readLimited(resolver: ContentResolver, uri: Uri, limit: Long, label: String): ByteArray? = withContext(Dispatchers.IO) {
    try {
        (resolver.openInputStream(uri) ?: throw IOException("No content at $uri")).use { input ->
            val bytes = ByteArrayOutputStream()
            val buffer = ByteArray(BUFFER_BYTES)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (bytes.size() + read > limit) return@withContext null
                bytes.write(buffer, 0, read)
            }
            bytes.toByteArray()
        }
    } catch (_: IOException) {
        throw SkillProblem("Could not read $label on this device.")
    } catch (_: SecurityException) {
        throw SkillProblem("Could not read $label on this device.")
    }
}

/** An image file's bytes as a bitmap no larger than the screen needs, or null when they cannot be decoded. */
fun decodeImage(bytes: ByteArray): ImageBitmap? = try {
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
        val largest = maxOf(info.size.width, info.size.height)
        if (largest > MAX_IMAGE_SIDE) {
            val scale = MAX_IMAGE_SIDE.toFloat() / largest
            decoder.setTargetSize(maxOf(1, (info.size.width * scale).toInt()), maxOf(1, (info.size.height * scale).toInt()))
        }
    }.asImageBitmap()
} catch (_: IOException) {
    null
} catch (_: RuntimeException) {
    null
}

private const val DEFAULT_NAME = "file"
private const val BUFFER_BYTES = 64 * 1024
private const val MAX_ARCHIVE_BYTES = 64L * 1024 * 1024
private const val MAX_IMAGE_SIDE = 2048
