package org.halo.fleet.ui.conversation

import android.graphics.Bitmap
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.halo.fleet.api.VideoRange
import java.io.IOException

private val posterWorkers = Semaphore(2)
private const val FRAME_EDGE = 768
private const val CHUNK = 256 * 1024
private const val MAX_CHUNKS = 8

/** Ask Android for a scaled keyframe without giving it a URL, credentials or a file on disk. */
internal suspend fun videoPoster(read: suspend (Long, Int) -> VideoRange): Bitmap? = posterWorkers.withPermit {
    withTimeoutOrNull(12_000) {
        VideoData(coroutineContext.job, read(0, CHUNK), read).use { data ->
            withContext(Dispatchers.IO) {
                MediaMetadataRetriever().use { reader ->
                    reader.setDataSource(data)
                    reader.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, FRAME_EDGE, FRAME_EDGE)
                }
            }
        }
    }
}

/** MP4 indexes may be at the end. Cache only chunks requested by the extractor, up to 2 MiB. */
internal class VideoData(
    private val job: Job,
    first: VideoRange,
    private val read: suspend (Long, Int) -> VideoRange,
) : MediaDataSource() {
    private val length = first.total
    private val chunks = mutableMapOf(0L to first.bytes)

    override fun getSize() = length

    @Synchronized
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (size == 0) return 0
        if (position !in 0 until length || !job.isActive) return -1
        val count = minOf(size.toLong(), length - position).toInt()
        var copied = 0
        while (copied < count) {
            val cursor = position + copied
            val start = cursor / CHUNK * CHUNK
            val bytes = chunk(start)
            val index = (cursor - start).toInt()
            val take = minOf(count - copied, bytes.size - index)
            if (take <= 0) throw IOException("Incomplete thumbnail range")
            bytes.copyInto(buffer, offset + copied, index, index + take)
            copied += take
        }
        return count
    }

    private fun chunk(start: Long): ByteArray = chunks.getOrPut(start) {
        if (chunks.size >= MAX_CHUNKS) throw IOException("Thumbnail read limit reached")
        // Android calls synchronously on media threads. Tie the HTTP call to the tile's lifetime.
        val part = runBlocking(job) { read(start, CHUNK) }
        if (part.total != length) throw IOException("Video size changed")
        part.bytes
    }

    override fun close() = Unit
}
