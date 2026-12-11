package org.halo.fleet.ui.conversation

import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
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
