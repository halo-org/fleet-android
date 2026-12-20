package org.halo.fleet.ui.conversation

import android.graphics.Bitmap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.halo.fleet.api.VideoRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream

/** Images are decoded no larger than the box they are shown in needs. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BlobImagesTest {

    private fun png(width: Int, height: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    private fun images(width: Int, height: Int) = BlobImages(fetch = { png(width, height) }, decoding = Dispatchers.Unconfined)

    private fun size(width: Int, height: Int, boxWidth: Int, boxHeight: Int, fit: Fit) = runBlocking {
        images(width, height).load("1", boxWidth, boxHeight, fit).let { it.width to it.height }
    }

    @Test
    fun `a video frame is reused without fetching the full blob`() = runBlocking {
        var loads = 0
        val images = BlobImages(fetch = { error("not an image") }, poster = {
            loads++
            Bitmap.createBitmap(100, 50, Bitmap.Config.ARGB_8888)
        })
        repeat(2) { assertEquals(100, images.videoFrame("1")?.width) }
        assertEquals(1, loads)
    }

    @Test
    fun `two tiles share a poster miss and scrolling back does not fetch it again`() = runBlocking {
        var loads = 0
        val finish = CompletableDeferred<Unit>()
        val images = BlobImages(fetch = { error("not an image") }, poster = {
            loads++
            finish.await()
            null
        })
        val tiles = List(2) { async { images.videoFrame("1") } }
        kotlinx.coroutines.yield()
        assertEquals(1, loads)
        finish.complete(Unit)
        tiles.forEach { assertEquals(null, it.await()) }
        assertEquals(null, images.videoFrame("1"))
        assertEquals(1, loads)
    }

    @Test
    fun `a video index at the end is read once without loading the middle`() {
        val size = 4 * 1024 * 1024L + 3
        val reads = mutableListOf<Long>()
        val data = VideoData(Job(), VideoRange(size, byteArrayOf(1))) { start, _ ->
            reads += start
            VideoRange(size, byteArrayOf(2, 3, 4))
        }
        val buffer = ByteArray(3)
        assertEquals(1, data.readAt(0, buffer, 0, 1))
        repeat(2) { assertEquals(2, data.readAt(size - 2, buffer, 1, 2)) }
        assertEquals(listOf<Byte>(1, 3, 4), buffer.toList())
        assertEquals(-1, data.readAt(size, buffer, 0, 1))
        assertEquals(listOf(size - 3), reads)
    }

    @Test
    fun `a frame can straddle chunks but the extractor cannot read more than two MiB`() {
        val chunk = 256 * 1024
        val size = 16L * chunk
        val data = VideoData(Job(), VideoRange(size, ByteArray(chunk))) { start, _ ->
            VideoRange(size, ByteArray(chunk) { (start / chunk).toByte() })
        }
        val buffer = ByteArray(2)
        for (i in 1..7) {
            assertEquals(2, data.readAt(i.toLong() * chunk - 1, buffer, 0, 2))
            assertEquals(listOf((i - 1).toByte(), i.toByte()), buffer.toList())
        }
        val limit = runCatching { data.readAt(8L * chunk, buffer, 0, 1) }
        assertTrue(limit.exceptionOrNull() is java.io.IOException)
    }

    @Test
    fun `within a box a wide image is scaled to the box's width`() {
        assertEquals(100 to 50, size(400, 200, 100, 100, Fit.Within))
    }

    @Test
    fun `to cover a box a wide image is scaled to its height and its middle kept`() {
        assertEquals(100 to 100, size(400, 200, 100, 100, Fit.Cover))
    }

    @Test
    fun `a very long image covering a box costs no more than the box`() {
        assertEquals(100 to 100, size(100, 4000, 100, 100, Fit.Cover))
    }

    @Test
    fun `an image smaller than the box is never scaled up, only cut to its proportions`() {
        assertEquals(40 to 20, size(40, 20, 100, 100, Fit.Within))
        assertEquals(20 to 20, size(40, 20, 100, 100, Fit.Cover))
    }
}
