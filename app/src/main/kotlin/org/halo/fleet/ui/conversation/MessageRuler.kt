package org.halo.fleet.ui.conversation

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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

/** A tap on the mini ruler opens at the reader. A drag anywhere on it starts a seek. */
private fun Modifier.seek(mini: Boolean, haptics: HapticFeedback, begin: () -> MessageSelection, cancel: () -> Unit) = pointerInput(mini, haptics) {
    awaitEachGesture {
        val down = awaitFirstDown()
        down.consume()
        if (size.width == 0) return@awaitEachGesture
        val panel = begin()
        var original = panel.position
        var opening = panel.opening
        val start = down.position.x
        var dragging = false
        val tolerance = 9.dp.toPx() / size.width
        val current = (original - 1f) / (panel.total - 1).coerceAtLeast(1)
        // A dense ruler can cross hundreds of messages in one frame. Tick for
        // perceptible travel, not every index. A search match gets a distinct notch.
        var lastX = start
        var lastTick = down.uptimeMillis - 100L
        val spacing = 10.dp.toPx()
        fun move(x: Float, time: Long, tap: Boolean = false) {
            val before = panel.position
            panel.seek(x / size.width, tolerance)
            if (panel.opening || before == panel.position) return
            val match = panel.hits.binarySearch(panel.position) >= 0
            if (!tap && !match && abs(x - lastX) < spacing) return
            if (time - lastTick < (if (match) 40 else 80)) return
            lastX = x
            lastTick = time
            haptics.performHapticFeedback(if (match || tap) HapticFeedbackType.SegmentTick else HapticFeedbackType.SegmentFrequentTick)
        }
        if (!mini && abs(start / size.width - current) > tolerance) move(start, down.uptimeMillis, tap = true)
        while (true) {
            val pointer = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
            if (opening && !panel.opening) {
                opening = false
                original = panel.position
            }
            if (pointer == null || pointer.isConsumed) {
                if (mini) cancel() else panel.select(original)
                break
            }
            pointer.consume()
            val x = pointer.position.x
            if (abs(x - start) > 4.dp.toPx()) dragging = true
            if (dragging) move(x, pointer.uptimeMillis)
            if (!pointer.pressed) break
        }
    }
}

/** The same scale at rest and in the panel. One bold stroke per visible match, no cluster badges. */
@Composable
internal fun MessageRuler(
    total: Int,
    position: Int,
    modifier: Modifier,
    panel: MessageSelection? = null,
    cancel: () -> Unit = {},
    labels: Boolean = true,
    begin: () -> MessageSelection,
) {
    val colors = MaterialTheme.colorScheme
    val mini = panel == null
    val start by rememberUpdatedState(begin)
    val onCancel by rememberUpdatedState(cancel)
    val count = (total - 1).coerceAtLeast(1)
    val label = stringResource(R.string.message_ruler)
    val hits = panel?.hits.orEmpty()
    Column(modifier) {
        Canvas(
            Modifier.fillMaxWidth().height(48.dp)
                .semantics {
                    contentDescription = label
                    if (mini) onClick { start().let { true } }
                    if (!mini && total > 1) {
                        progressBarRangeInfo = ProgressBarRangeInfo(position.toFloat(), 1f..total.toFloat(), total - 2)
                        setProgress { panel.select(it.roundToInt()); true }
                    }
                }
                .seek(mini, LocalHapticFeedback.current, { start() }, { onCancel() }),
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
                val length = if (i % 5 == 0) (if (mini) 8 else 10) else 5
                val ink = if (at < selected) colors.primary.copy(alpha = .8f) else colors.outline.copy(alpha = .46f)
                tick(at, length.dp.toPx(), 2.2.dp.toPx(), ink)
            }
            // Skip entire groups of overlapping matches rather than drawing thousands of strokes each frame.
            var next = 1
            while (next <= total && hits.isNotEmpty()) {
                val result = hits.binarySearch(next)
                val hit = hits.getOrNull(if (result < 0) -result - 1 else result) ?: break
                val at = x(hit)
                if (at > w) break
                tick(at, 13.dp.toPx(), 4.6.dp.toPx(), colors.tertiary)
                val skip = ceil(4.dp.toPx() * count / w).toInt().coerceAtLeast(1)
                if (total - hit < skip) break
                next = hit + skip
            }
            if (position > 0) {
                val ink = if (hits.binarySearch(position) >= 0) colors.tertiary else colors.primary
                tick(selected, (if (mini) 13 else 15).dp.toPx(), 5.7.dp.toPx(), ink)
                if (!mini) {
                    drawCircle(colors.surfaceContainer, 9.6.dp.toPx(), Offset(selected, y))
                    drawCircle(ink, 7.6.dp.toPx(), Offset(selected, y))
                    drawCircle(colors.surfaceContainer, 3.dp.toPx(), Offset(selected, y))
                }
            }
        }
        if (!mini && labels && total > 0) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(messageNumber(1), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                if (total > 1) Text(messageNumber(total), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun messageNumber(value: Int): String = stringResource(R.string.message_number, value)
