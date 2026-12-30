package org.halo.fleet.ui.conversation

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import org.halo.fleet.R

/** A fast swipe may arrive before the first layout. Apply its latest point once measured. */
internal class RulerScale {
    private var width = 0
    private var pending: ((Int) -> Unit)? = null

    fun measure(pixels: Int) {
        if (pixels <= 0) return
        width = pixels
        pending?.invoke(width)
        pending = null
    }

    fun whenMeasured(move: (Int) -> Unit) {
        if (width > 0) move(width) else pending = move
    }
}

/** Tapping the grip opens at the reader. Dragging scrubs along the expanded ruler. */
private fun Modifier.seek(grip: Boolean, haptics: HapticFeedback, begin: () -> MessageSelection?, cancel: () -> Unit) = pointerInput(grip, haptics) {
    awaitEachGesture {
        val down = awaitFirstDown()
        down.consume()
        if (size.width == 0) return@awaitEachGesture
        val panel = begin() ?: return@awaitEachGesture
        var original = panel.position
        var opening = panel.opening
        val start = down.position.x
        var dragging = false
        val radius = 9.dp.toPx()
        val current = (original - 1f) / (panel.total - 1).coerceAtLeast(1)
        var lastTick = down.uptimeMillis - 100L
        fun move(x: Float, time: Long) {
            // The grip keeps the pointer during expansion. Both views share a
            // center, but only the expanded width defines a drag.
            val offset = x - size.width / 2f
            panel.scale.whenMeasured { width ->
                val before = panel.position
                panel.seek(.5f + offset / width, radius / width)
                if (panel.opening || before == panel.position) return@whenMeasured
                val elapsed = time - lastTick
                if (elapsed < 24L) return@whenMeasured
                lastTick = time
                val distinct = elapsed >= 60L || panel.hits.binarySearch(panel.position) >= 0
                haptics.performHapticFeedback(if (distinct) HapticFeedbackType.SegmentTick else HapticFeedbackType.SegmentFrequentTick)
            }
        }
        if (!grip && abs(start / size.width - current) > radius / size.width) move(start, down.uptimeMillis)
        while (true) {
            val pointer = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
            if (opening && !panel.opening) {
                opening = false
                original = panel.position
            }
            if (pointer == null || pointer.isConsumed) {
                if (grip) cancel() else panel.select(original)
                break
            }
            pointer.consume()
            val x = pointer.position.x
            if (x != start && (!grip || abs(x - start) > 4.dp.toPx())) dragging = true
            if (dragging) move(x, pointer.uptimeMillis)
            if (!pointer.pressed) break
        }
    }
}

/** The grip stays still as history loads and the reader scrolls. */
@Composable
internal fun MessageGrip(modifier: Modifier, cancel: () -> Unit, begin: () -> MessageSelection?) {
    val start by rememberUpdatedState(begin)
    val onCancel by rememberUpdatedState(cancel)
    val label = stringResource(R.string.message_ruler)
    val color = MaterialTheme.colorScheme.outline
    Canvas(
        modifier.height(48.dp)
            .semantics {
                contentDescription = label
                onClick { start() != null }
            }
            .seek(true, LocalHapticFeedback.current, { start() }, { onCancel() }),
    ) {
        val half = Offset(14.dp.toPx(), 0f)
        drawLine(color, center - half, center + half, 4.dp.toPx(), StrokeCap.Round)
    }
}

/** One bold stroke per visible match, no cluster badges. */
@Composable
internal fun MessageRuler(panel: MessageSelection, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val current by rememberUpdatedState(panel)
    val total = if (panel.opening) 0 else panel.total
    val position = if (panel.opening) 0 else panel.position
    val count = (total - 1).coerceAtLeast(1)
    val label = stringResource(R.string.message_ruler)
    val hits = panel.hits
    Canvas(
        modifier.fillMaxWidth().height(48.dp)
            .onSizeChanged { panel.scale.measure(it.width) }
            .semantics {
                contentDescription = label
                if (total > 1) {
                    progressBarRangeInfo = ProgressBarRangeInfo(position.toFloat(), 1f..total.toFloat(), total - 2)
                    setProgress { panel.select(it.roundToInt()); true }
                }
            }
            .seek(false, LocalHapticFeedback.current, { current }, {}),
    ) {
        val w = size.width
        if (w <= 0f) return@Canvas
        val y = center.y
        fun x(i: Int) = w * (i - 1f) / count
        val selected = x(position)
        fun tick(at: Float, length: Float, width: Float, color: Color) {
            drawLine(color, Offset(at, y - length), Offset(at, y + length), width, StrokeCap.Round)
        }
        val capacity = (w / 5.7.dp.toPx()).toInt().coerceAtLeast(5)
        val steps = capacity / 5 * 5
        for (i in 0..steps) {
            val at = w * i / steps
            if (abs(at - selected) < 5.dp.toPx()) continue
            val length = if (i % 5 == 0) 10 else 5
            val ink = if (at < selected) colors.primary.copy(alpha = .8f) else colors.outline.copy(alpha = .46f)
            tick(at, length.dp.toPx(), 2.2.dp.toPx(), ink)
        }
        // Skip entire groups of overlapping matches rather than drawing thousands of strokes each frame.
        val skip = ceil(8.dp.toPx() * count / w).toInt().coerceAtLeast(1)
        var next = 1
        while (next <= total && hits.isNotEmpty()) {
            val result = hits.binarySearch(next)
            val hit = hits.getOrNull(if (result < 0) -result - 1 else result) ?: break
            val at = x(hit)
            if (at > w) break
            if (abs(at - selected) >= 6.dp.toPx()) tick(at, 13.dp.toPx(), 4.6.dp.toPx(), colors.tertiary)
            if (total - hit < skip) break
            next = hit + skip
        }
        if (position > 0) {
            val ink = if (hits.binarySearch(position) >= 0) colors.tertiary else colors.primary
            tick(selected, 15.dp.toPx(), 5.7.dp.toPx(), ink)
            drawCircle(colors.surfaceContainer, 9.6.dp.toPx(), Offset(selected, y))
            drawCircle(ink, 7.6.dp.toPx(), Offset(selected, y))
            drawCircle(colors.surfaceContainer, 3.dp.toPx(), Offset(selected, y))
        }
    }
}
