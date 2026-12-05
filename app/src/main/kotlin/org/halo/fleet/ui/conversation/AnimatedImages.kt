package org.halo.fleet.ui.conversation

import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import kotlinx.coroutines.awaitCancellation
import kotlin.math.roundToInt

/** Paints [image]. An animation plays while it is shown, unless the system has animations off. */
@Composable
fun rememberShownPainter(image: ShownImage): Painter = when (image) {
    is ShownImage.Still -> remember(image) { BitmapPainter(image.bitmap) }
    is ShownImage.Animated -> {
        val painter = remember(image) { AnimatedImagePainter(image.drawable) }
        LaunchedEffect(image) {
            val scale = coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
            if (scale == 0f) return@LaunchedEffect
            image.drawable.start()
            try {
                awaitCancellation()
            } finally {
                image.drawable.stop()
            }
        }
        painter
    }
}

/**
 * Draws an [AnimatedImageDrawable] in Compose. The drawable asks for each
 * frame through its callback, which redraws the painter.
 */
private class AnimatedImagePainter(private val drawable: AnimatedImageDrawable) : Painter(), Drawable.Callback {
    private var frame by mutableIntStateOf(0)
    private val handler = Handler(Looper.getMainLooper())

    init {
        drawable.callback = this
    }

    override val intrinsicSize: Size = Size(drawable.intrinsicWidth.toFloat(), drawable.intrinsicHeight.toFloat())

    override fun DrawScope.onDraw() {
        // Read so that a new frame draws again.
        frame
        drawIntoCanvas { canvas ->
            drawable.setBounds(0, 0, size.width.roundToInt(), size.height.roundToInt())
            drawable.draw(canvas.nativeCanvas)
        }
    }

    override fun invalidateDrawable(who: Drawable) {
        frame++
    }

    override fun scheduleDrawable(who: Drawable, what: Runnable, `when`: Long) {
        handler.postAtTime(what, `when`)
    }

    override fun unscheduleDrawable(who: Drawable, what: Runnable) {
        handler.removeCallbacks(what)
    }
}
