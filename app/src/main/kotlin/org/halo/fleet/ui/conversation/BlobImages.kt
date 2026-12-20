package org.halo.fleet.ui.conversation

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.BitmapDrawable
import android.os.SystemClock
import android.util.LruCache
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.media3.exoplayer.source.MediaSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.OutputStream
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Images stored as Fleet blobs, fetched with the session's token by [fetch],
 * decoded off the main thread, downsampled to the size they are shown at,
 * and kept in a small memory cache. Nothing is written to storage.
 */
@Stable
class BlobImages(
    private val fetch: suspend (id: String) -> ByteArray,
    private val decoding: CoroutineDispatcher = Dispatchers.Default,
    internal val transfers: CoroutineScope? = null,
    internal val mediaSource: (String) -> MediaSource = { error("No playback") },
    internal val save: suspend (String, OutputStream) -> Unit = { _, _ -> error("No storage") },
    private val poster: suspend (String) -> Bitmap? = { null },
    internal val mediaType: suspend (String) -> String? = { null },
) {
    internal var playback by mutableStateOf<Playback?>(null)
        private set
    internal val saves = mutableStateMapOf<String, SaveStatus>()

    /** One decoder for the session, independent of whether the playing row is visible. */
    internal fun play(next: Playback?) {
        playback?.player?.release()
        playback = next
    }

    private val bitmaps = object : LruCache<String, Bitmap>(BITMAP_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

    // The viewer shows an image again at a larger size, so recent files are kept too.
    private val files = object : LruCache<String, ByteArray>(FILE_BYTES) {
        override fun sizeOf(key: String, value: ByteArray): Int = value.size
    }

    /** The image already decoded for [width] by [height] pixels with [fit], if it is in memory. */
    fun cached(id: String, width: Int, height: Int, fit: Fit = Fit.Within): ImageBitmap? =
        bitmaps[key(id, width, height, fit)]?.asImageBitmap()

    /**
     * Loads image [id], scaled down to fit [width] by [height] pixels as
     * [fit] says. Animated images give their first frame.
     *
     * @throws Exception when it cannot be fetched or decoded.
     */
    suspend fun load(id: String, width: Int, height: Int, fit: Fit = Fit.Within): ImageBitmap {
        val key = key(id, width, height, fit)
        bitmaps[key]?.let { return it.asImageBitmap() }
        val bytes = bytes(id)
        val bitmap = withContext(decoding) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ -> scale(decoder, info, width, height, fit) }
        }
        bitmaps.put(key, bitmap)
        return bitmap.asImageBitmap()
    }

    /**
     * Loads image [id] to show, as [load] does, except that an animated GIF
     * or WebP comes as its animation. Each call gives an animation of its own.
     */
    suspend fun loadShown(id: String, width: Int, height: Int, fit: Fit = Fit.Within): ShownImage {
        cached(id, width, height, fit)?.let { return ShownImage.Still(it) }
        val bytes = bytes(id)
        val drawable = withContext(decoding) {
            ImageDecoder.decodeDrawable(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ -> scale(decoder, info, width, height, fit) }
        }
        if (drawable is AnimatedImageDrawable) return ShownImage.Animated(drawable)
        val bitmap = (drawable as BitmapDrawable).bitmap
        bitmaps.put(key(id, width, height, fit), bitmap)
        return ShownImage.Still(bitmap.asImageBitmap())
    }

    private val posterLocks = object : LruCache<String, Mutex>(64) {
        override fun create(key: String) = Mutex()
    }
    private val missedPosters = LruCache<String, Long>(64)

    internal fun cachedVideoFrame(id: String): ImageBitmap? = bitmaps["video:$id"]?.asImageBitmap()

    /** Share a read across visible copies. Scrolling past a broken clip need not keep fetching it. */
    internal suspend fun videoFrame(id: String): ImageBitmap? = checkNotNull(posterLocks[id]).withLock {
        cachedVideoFrame(id)?.let { return it }
        val retryAt = missedPosters[id]
        if (retryAt != null && SystemClock.elapsedRealtime() < retryAt) return null
        val frame = try {
            poster(id)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (frame == null) missedPosters.put(id, SystemClock.elapsedRealtime() + POSTER_RETRY_MS)
        else bitmaps.put("video:$id", frame)
        frame?.asImageBitmap()
    }

    /** Original bytes for a linked file the viewer could not decode as an image. */
    internal fun cachedFile(id: String): ByteArray? = files[id]

    private suspend fun bytes(id: String): ByteArray = files[id] ?: fetch(id).also { files.put(id, it) }

    private fun scale(decoder: ImageDecoder, info: ImageDecoder.ImageInfo, width: Int, height: Int, fit: Fit) {
        val scale = decodedScale(info.size.width, info.size.height, width, height, fit)
        val scaledWidth = max(1, (info.size.width * scale).roundToInt())
        val scaledHeight = max(1, (info.size.height * scale).roundToInt())
        if (scale < 1f) decoder.setTargetSize(scaledWidth, scaledHeight)
        // Only the middle shows when cropped to the box, so a very long image costs no more than the box.
        if (fit == Fit.Cover) decoder.crop = centerCrop(scaledWidth, scaledHeight, width, height)
    }

    private fun key(id: String, width: Int, height: Int, fit: Fit) = "$id:${width}x$height:$fit"

    private companion object {
        const val BITMAP_BYTES = 32 * 1024 * 1024
        const val POSTER_RETRY_MS = 120_000L
        const val FILE_BYTES = 16 * 1024 * 1024
    }
}

/** How an image is decoded for a box: [Within] it, whole, or to [Cover] it, cropped to the box's proportions. */
enum class Fit { Within, Cover }

/**
 * The scale, never above 1, that decodes an image [sourceWidth] by
 * [sourceHeight] pixels for a box [width] by [height] pixels as [fit] says.
 */
internal fun decodedScale(sourceWidth: Int, sourceHeight: Int, width: Int, height: Int, fit: Fit): Float {
    val across = width.toFloat() / sourceWidth
    val down = height.toFloat() / sourceHeight
    return min(1f, if (fit == Fit.Within) min(across, down) else max(across, down))
}

/** The middle of an image [width] by [height] pixels in the proportions of a box [boxWidth] by [boxHeight]. */
internal fun centerCrop(width: Int, height: Int, boxWidth: Int, boxHeight: Int): Rect {
    val cropWidth = min(width, max(1, (height.toLong() * boxWidth / boxHeight).toInt()))
    val cropHeight = min(height, max(1, (width.toLong() * boxHeight / boxWidth).toInt()))
    val left = (width - cropWidth) / 2
    val top = (height - cropHeight) / 2
    return Rect(left, top, left + cropWidth, top + cropHeight)
}

/** A decoded image to show: a still, or an animation that plays while it is shown. */
sealed interface ShownImage {
    class Still(val bitmap: ImageBitmap) : ShownImage

    class Animated(val drawable: AnimatedImageDrawable) : ShownImage
}
