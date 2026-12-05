package org.halo.fleet.ui.conversation

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.BitmapDrawable
import android.util.LruCache
import androidx.compose.runtime.Stable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
) {
    private val bitmaps = object : LruCache<String, Bitmap>(BITMAP_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

    // The viewer shows an image again at a larger size, so recent files are kept too.
    private val files = object : LruCache<String, ByteArray>(FILE_BYTES) {
        override fun sizeOf(key: String, value: ByteArray): Int = value.size
    }

    /** The image already decoded to fit [maxWidth] by [maxHeight] pixels, if it is in memory. */
    fun cached(id: String, maxWidth: Int, maxHeight: Int): ImageBitmap? = bitmaps[key(id, maxWidth, maxHeight)]?.asImageBitmap()

    /**
     * Loads image [id], scaled down to fit [maxWidth] by [maxHeight] pixels.
     * Animated images give their first frame.
     *
     * @throws Exception when it cannot be fetched or decoded.
     */
    suspend fun load(id: String, maxWidth: Int, maxHeight: Int): ImageBitmap {
        val key = key(id, maxWidth, maxHeight)
        bitmaps[key]?.let { return it.asImageBitmap() }
        val bytes = bytes(id)
        val bitmap = withContext(decoding) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ -> fit(decoder, info, maxWidth, maxHeight) }
        }
        bitmaps.put(key, bitmap)
        return bitmap.asImageBitmap()
    }

    /**
     * Loads image [id] to show, as [load] does, except that an animated GIF
     * or WebP comes as its animation. Each call gives an animation of its own.
     */
    suspend fun loadShown(id: String, maxWidth: Int, maxHeight: Int): ShownImage {
        cached(id, maxWidth, maxHeight)?.let { return ShownImage.Still(it) }
        val bytes = bytes(id)
        val drawable = withContext(decoding) {
            ImageDecoder.decodeDrawable(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ -> fit(decoder, info, maxWidth, maxHeight) }
        }
        if (drawable is AnimatedImageDrawable) return ShownImage.Animated(drawable)
        val bitmap = (drawable as BitmapDrawable).bitmap
        bitmaps.put(key(id, maxWidth, maxHeight), bitmap)
        return ShownImage.Still(bitmap.asImageBitmap())
    }

    private suspend fun bytes(id: String): ByteArray = files[id] ?: fetch(id).also { files.put(id, it) }

    private fun fit(decoder: ImageDecoder, info: ImageDecoder.ImageInfo, maxWidth: Int, maxHeight: Int) {
        val width = info.size.width
        val height = info.size.height
        val scale = min(1f, min(maxWidth.toFloat() / width, maxHeight.toFloat() / height))
        if (scale < 1f) decoder.setTargetSize(max(1, (width * scale).roundToInt()), max(1, (height * scale).roundToInt()))
    }

    private fun key(id: String, maxWidth: Int, maxHeight: Int) = "$id:${maxWidth}x$maxHeight"

    private companion object {
        const val BITMAP_BYTES = 32 * 1024 * 1024
        const val FILE_BYTES = 16 * 1024 * 1024
    }
}

/** A decoded image to show: a still, or an animation that plays while it is shown. */
sealed interface ShownImage {
    class Still(val bitmap: ImageBitmap) : ShownImage

    class Animated(val drawable: AnimatedImageDrawable) : ShownImage
}
