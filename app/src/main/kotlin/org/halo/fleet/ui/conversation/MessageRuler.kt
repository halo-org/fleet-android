package org.halo.fleet.ui.conversation

import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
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
import kotlin.math.pow
import kotlin.math.roundToInt
import org.halo.fleet.R

/** A tap on the mini ruler opens at the reader. A drag anywhere on it starts a seek. */
private fun Modifier.seek(mini: Boolean, begin: () -> MessageSelection, cancel: () -> Unit) = pointerInput(mini) {
    awaitEachGesture {
        val down = awaitFirstDown()
        down.consume()
        if (size.width == 0) return@awaitEachGesture
        val panel = begin()
        var original = panel.position
        var opening = panel.opening
        val start = down.position
        var last = start.x
        var dragging = false
        var fine = original.toFloat()
        val tolerance = 9.dp.toPx() / size.width
        val current = (original - 1f) / (panel.total - 1).coerceAtLeast(1)
        if (!mini && abs(start.x / size.width - current) > tolerance) panel.seek(start.x / size.width, tolerance)
        try {
            while (true) {
                val pointer = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                // The first page can arrive after the thumb has already shifted into fine mode.
                if (opening && !panel.opening) {
                    opening = false
                    original = panel.position
                    fine = original.toFloat()
                }
                if (pointer == null || pointer.isConsumed) {
                    if (mini) cancel() else panel.select(original)
                    break
                }
                pointer.consume()
                val up = start.y - pointer.position.y
                val x = pointer.position.x
                if (abs(x - start.x) > 4.dp.toPx()) dragging = true
                // Separate entry and exit thresholds so small vertical drift doesn't switch speeds.
                val level = when {
                    panel.total <= 1 -> 0
                    up > 49.dp.toPx() || panel.level == 2 && up > 42.dp.toPx() -> 2
                    up > 24.dp.toPx() || panel.level > 0 && up > 14.dp.toPx() -> 1
                    else -> 0
                }
                if (panel.level != level) {
                    fine = panel.position.toFloat()
                    panel.level = level
                }
                if (level == 0) {
                    if (dragging) panel.seek(x / size.width, tolerance)
                } else {
                    val spacing = if (level == 2) 16.dp.toPx() else 1.8.dp.toPx()
                    fine = (fine + (x - last) / spacing).coerceIn(1f, panel.total.toFloat())
                    panel.select(fine.roundToInt())
                }
                last = x
                if (!pointer.pressed) break
            }
        } finally {
            panel.level = 0
        }
    }
}

/** The same scale at rest and in the panel. One green stroke per visible match, no cluster badges. */
@Composable
internal fun MessageRuler(
    total: Int,
    position: Int,
    modifier: Modifier,
    panel: MessageSelection? = null,
    cancel: () -> Unit = {},
    begin: () -> MessageSelection,
) {
    val colors = MaterialTheme.colorScheme
    val green = matchColor()
    val mini = panel == null
    val start by rememberUpdatedState(begin)
    val onCancel by rememberUpdatedState(cancel)
    val level = panel?.level ?: 0
    val count = (total - 1).coerceAtLeast(1)
    val span = minOf(count, when (level) { 2 -> 20; 1 -> 200; else -> count })
    val first = if (total <= 1) 1 else (position - span / 2).coerceIn(1, total - span)
    val zoom by animateFloatAsState(level.toFloat(), MaterialTheme.motionScheme.fastEffectsSpec())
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
                .seek(mini, { start() }, { onCancel() }),
        ) {
            val w = size.width
            if (w <= 0f) return@Canvas
            val y = center.y
            val middle = minOf(count, 200).toFloat()
            val range = if (zoom <= 1f) count * (middle / count).pow(zoom) else middle * (minOf(count, 20) / middle).pow(zoom - 1)
            val fraction = (position - 1f) / count
            val pivot = fraction + (.5f - fraction) * zoom.coerceIn(0f, 1f)
            val left = (position - pivot * range).coerceIn(1f, maxOf(1f, total - range))
            fun x(i: Int) = w * (i - left) / range
            val selected = x(position)
            fun tick(at: Float, length: Float, width: Float, color: Color) {
                drawLine(color, Offset(at, y - length), Offset(at, y + length), width, StrokeCap.Round)
            }
            val capacity = (w / 5.7.dp.toPx()).toInt().coerceAtLeast(5)
            val spacing = if (zoom <= .001f) 0 else ceil(range / capacity).toInt().coerceAtLeast(1)
            val steps = if (spacing == 0) capacity / 5 * 5 else (range / spacing).toInt() + 1
            for (i in 0..steps) {
                val j = if (spacing > 0) ceil(left / spacing).toInt() + i else i
                val at = if (spacing == 0) w * i / steps else x(j * spacing)
                if (at !in 0f..w || abs(at - selected) < 5.dp.toPx()) continue
                val length = if (j % 5 == 0) (if (mini) 8 else 10) else if (zoom > 1.9f) 7 else 5
                val ink = if (at < selected) colors.primary.copy(alpha = .8f) else colors.outline.copy(alpha = .46f)
                tick(at, length.dp.toPx(), 2.2.dp.toPx(), ink)
            }
            // Skip entire groups of overlapping matches rather than drawing thousands of strokes each frame.
            var next = ceil(left).toInt()
            while (next <= total && hits.isNotEmpty()) {
                val result = hits.binarySearch(next)
                val hit = hits.getOrNull(if (result < 0) -result - 1 else result) ?: break
                val at = x(hit)
                if (at > w) break
                tick(at, 13.dp.toPx(), 4.6.dp.toPx(), green)
                val skip = ceil(4.dp.toPx() * range / w).toInt().coerceAtLeast(1)
                if (total - hit < skip) break
                next = hit + skip
            }
            if (position > 0) {
                val ink = if (hits.binarySearch(position) >= 0) green else colors.primary
                tick(selected, (if (mini) 13 else 15).dp.toPx(), 5.7.dp.toPx(), ink)
                if (!mini) {
                    drawCircle(colors.surfaceContainer, 9.6.dp.toPx(), Offset(selected, y))
                    drawCircle(ink, 7.6.dp.toPx(), Offset(selected, y))
                    drawCircle(colors.surfaceContainer, 3.dp.toPx(), Offset(selected, y))
                }
            }
        }
        if (!mini && total > 0) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(messageNumber(first), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                if (total > 1) Text(messageNumber(first + span), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun messageNumber(value: Int): String = stringResource(R.string.message_number, value)

/** Search marks stay green even with a wallpaper-derived palette. */
@Composable
internal fun matchColor(): Color = if (MaterialTheme.colorScheme.surfaceContainer.luminance() > .4f) {
    Color(0xFF12684D)
} else {
    Color(0xFF83D9BA)
}
