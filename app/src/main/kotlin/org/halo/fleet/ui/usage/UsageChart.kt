package org.halo.fleet.ui.usage

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.Density
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.material3.ListItemDefaults
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import org.halo.fleet.ui.back.animationsOn
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import org.halo.fleet.R
import org.halo.fleet.usage.Bar
import org.halo.fleet.usage.UsageView

/**
 * The bar whose figures show, chosen by touch, a pointer or focus and
 * shared by the token chart and the cache trend.
 */
@Stable
class BarSelection {
    var index: Int? by mutableStateOf(null)
        private set

    /** The bar chosen last, which stays bright while the others brighten again. */
    var last: Int? = null
        private set

    /** Whether focus chose the bar, so that focus leaving the chart puts it away. */
    var byFocus = false
        private set

    fun choose(index: Int?, focus: Boolean = false) {
        if (index != null) last = index
        byFocus = focus && index != null
        this.index = index
    }
}

/** The chart's scale: the labels of its top and half, and the [gutter] they take beside the bars. */
@Immutable
class ChartScale(val top: TextLayoutResult?, val half: TextLayoutResult?, val gutter: Dp, val labelHeight: Dp)

/** The room the scale of [scale] tokens takes: only as wide as its labels, so the bars keep the rest. */
@Composable
fun rememberChartScale(scale: Long, format: UsageFormat): ChartScale {
    val measurer = rememberTextMeasurer()
    val style = chartLabelStyle()
    val density = LocalDensity.current
    return remember(scale, format, style, density) {
        val height = with(density) { measurer.measure("0", style).size.height.toDp() }
        if (scale <= 0) return@remember ChartScale(null, null, 0.dp, height)
        val top = measurer.measure(format.tokens(scale.toDouble()), style)
        val half = measurer.measure(format.tokens(scale / 2.0), style)
        val gutter = with(density) { max(top.size.width, half.size.width).toDp() } + ScaleGap
        ChartScale(top, half, gutter, height)
    }
}

/** The figures under the chart's bars, and in the cache trend. */
@Composable
fun chartLabelStyle(): TextStyle = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum")

/**
 * Tokens over a period in stacked bars, the largest series at the bottom.
 * Touching a bar or sliding a finger across the chart shows the figures of
 * the bar under it, found from where the finger is so thin bars are as
 * easy to reach; a mouse shows them on hover. Each bar is also a node of
 * its own for TalkBack and focus, which reads its figures.
 */
@Composable
fun TokenChart(
    view: UsageView,
    selection: BarSelection,
    focus: ChartFocus,
    scale: ChartScale,
    text: UsageText,
    colors: SeriesColors,
    exact: Boolean,
    plotHeight: Dp,
    modifier: Modifier = Modifier,
) {
    val count = view.bars.size
    val haptics = LocalHapticFeedback.current
    val scheme = MaterialTheme.colorScheme
    val style = chartLabelStyle()
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val seriesColors = remember(view, colors) { view.stacked.map { colors.of(it.slot) } }
    // Bars grow into place when what they chart changes, unless the system has removed animations; read again, they change in place.
    val resolver = LocalContext.current.contentResolver
    val reveal = remember(view.period, view.by, view.filter) { Animatable(if (animationsOn(resolver)) 0f else 1f) }
    val growth = MaterialTheme.motionScheme.slowEffectsSpec<Float>()
    LaunchedEffect(reveal) { reveal.animateTo(1f, growth) }
    val dim = rememberDim(selection)
    val axis = remember(view, text.format, style) {
        text.format.axisLabels(view.period, view.buckets, view.data.zone).map { label -> label.ifEmpty { null }?.let { measurer.measure(it, style) } }
    }
    val top = maxOf(ChartTop, scale.labelHeight / 2 + 4.dp)
    var width by remember { mutableIntStateOf(0) }
    val inset = with(density) { ChartPadding.toPx() }
    val gutter = with(density) { scale.gutter.toPx() }
    val barAt = { x: Float ->
        val bars = width - 2 * inset - gutter
        if (count == 0 || bars <= 0) null else floor((x - inset) / bars * count).toInt().coerceIn(0, count - 1)
    }
    Box(
        modifier
            .fillMaxWidth()
            .onSizeChanged { width = it.width }
            .pointerInput(selection, count, width, gutter) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    // A right click is not a tap: the chart has nothing to offer it.
                    if (count == 0 || !currentEvent.buttons.isPrimaryPressed && down.type == PointerType.Mouse) return@awaitEachGesture
                    // A tap shows a bar or puts it away. Sliding sideways, or holding still, follows the finger; sliding up or down scrolls.
                    val start = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                        decide(down, viewConfiguration.touchSlop) { x ->
                            val index = barAt(x)
                            selection.choose(if (index == selection.index) null else index)
                            if (selection.index != null) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        }
                    }
                    val position = when (start) {
                        // Held still: the finger is where it went down.
                        null -> down.position
                        is Decision.Follow -> start.position
                        Decision.Leave -> return@awaitEachGesture
                    }
                    follow(down, position) { x ->
                        val index = barAt(x)
                        if (index != selection.index) {
                            selection.choose(index)
                            haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
                        }
                    }
                }
            }
            .pointerInput(selection, count, width, gutter) {
                // A mouse shows the bar it points at, as on the web.
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.first()
                        if (change.type != PointerType.Mouse || change.pressed) continue
                        when (event.type) {
                            PointerEventType.Move, PointerEventType.Enter -> barAt(change.position.x)?.let { if (it != selection.index) selection.choose(it) }
                            PointerEventType.Exit -> if (!selection.byFocus) selection.choose(null)
                        }
                    }
                }
            },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(cardColor(), CardShape)
                .padding(start = ChartPadding, end = ChartPadding, top = top, bottom = 12.dp)
                .semantics {
                    contentDescription = text.chartTitle(view.period) + ". " + text.chartSummary(view)
                    isTraversalGroup = true
                },
        ) {
            Box(Modifier.fillMaxWidth().height(plotHeight)) {
                // What depends on the size and the figures is laid out once; drawing a frame of a drag or an animation allocates nothing.
                Spacer(
                    Modifier.fillMaxSize().drawWithCache {
                        val bars = size.width - gutter
                        val dash = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx()))
                        val shapes = if (view.scale > 0) BarShapes(this, view.bars, view.scale, bars, size.height) else null
                        val highlight = CornerRadius(6.dp.toPx())
                        onDrawBehind {
                            drawGrid(scale, bars, scheme.outlineVariant, scheme.onSurfaceVariant, dash, levels = shapes != null)
                            if (shapes == null) return@onDrawBehind
                            val shown = selection.index ?: selection.last
                            val dimmed = dim.value
                            if (shown != null && dimmed > 0f) {
                                drawRoundRect(
                                    scheme.surfaceContainerHigh,
                                    topLeft = Offset(shown * shapes.column, 0f),
                                    size = Size(shapes.column, size.height),
                                    cornerRadius = highlight,
                                    alpha = dimmed,
                                )
                            }
                            val grown = reveal.value
                            if (grown >= 1f) {
                                drawBars(view.bars, shapes, seriesColors, shown, dimmed)
                            } else {
                                scale(1f, grown, pivot = Offset(0f, shapes.bottom)) { drawBars(view.bars, shapes, seriesColors, shown, dimmed) }
                            }
                        }
                    },
                )
                // Bars are drawn and touched from the left in every language, so their nodes are too.
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    BarTargets(view, selection, focus, text, exact, Modifier.padding(end = scale.gutter))
                }
            }
            Spacer(Modifier.height(6.dp))
            Spacer(
                Modifier.fillMaxWidth().height(scale.labelHeight).clearAndSetSemantics {}.drawWithCache {
                    val placed = placeAxis(axis, size.width - gutter, size.width, 4.dp.toPx())
                    onDrawBehind { drawAxis(axis, placed, scheme.onSurfaceVariant) }
                },
            )
        }
        SelectedDetail(view, selection, text, seriesColors, exact, top, scale.gutter, Modifier.fillMaxWidth())
    }
}

/** What a touch on the chart is for: following the finger from [Follow.position], or leaving it to tap or scroll. */
private sealed interface Decision {
    class Follow(val position: Offset) : Decision

    data object Leave : Decision
}

/**
 * Waits to see what a touch at [down] is for: following the finger once
 * it slides sideways past [slop], which the chart then keeps from the
 * page, or not once it lifts, as a tap at [onTap]'s x, or slides up or
 * down to scroll.
 */
private suspend fun AwaitPointerEventScope.decide(down: PointerInputChange, slop: Float, onTap: (Float) -> Unit): Decision {
    while (true) {
        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return Decision.Leave
        if (!change.pressed) {
            // A cancelled touch lifts too, but consumed, and is no tap.
            if (change.changedToUp()) onTap(change.position.x)
            return Decision.Leave
        }
        if (change.isConsumed) return Decision.Leave
        val moved = change.position - down.position
        if (abs(moved.x) > slop && abs(moved.x) >= abs(moved.y)) {
            change.consume()
            return Decision.Follow(change.position)
        }
        if (abs(moved.y) > slop) return Decision.Leave
    }
}

/** Follows the finger that went [down] from [position] until it lifts, keeping its moves from the page. */
private suspend fun AwaitPointerEventScope.follow(down: PointerInputChange, position: Offset, onMove: (Float) -> Unit) {
    onMove(position.x)
    while (true) {
        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return
        if (!change.pressed) return
        change.consume()
        onMove(change.position.x)
    }
}

/** The bar a keyboard was last on, by its start, which a redraw keeps. */
@Stable
class ChartFocus {
    var start: Long? = null
}

/**
 * One node for each bar, for TalkBack to read and double-tap to show. A
 * keyboard reaches the chart as one stop, and its arrow keys, Home and End
 * move between the bars, as on the web.
 */
@Composable
private fun BarTargets(view: UsageView, selection: BarSelection, focus: ChartFocus, text: UsageText, exact: Boolean, modifier: Modifier) {
    val labels = remember(view, text, exact) { view.bars.indices.map { text.barLabel(view, it, exact) } }
    val last = view.bars.lastIndex
    fun current() = focus.start?.let { start -> view.buckets.indexOfFirst { it.start == start } }?.takeIf { it >= 0 } ?: last
    fun show(index: Int) {
        focus.start = view.buckets[index].start
        selection.choose(index, focus = true)
    }
    var focused by remember { mutableStateOf(false) }
    // A redraw while the keyboard is on the chart shows the same bar, or the last.
    LaunchedEffect(view) { if (focused) show(current()) }
    Row(
        modifier
            .fillMaxSize()
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) show(current()) else if (selection.byFocus) selection.choose(null)
            }
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                val from = selection.index ?: current()
                val to = when (event.key) {
                    Key.DirectionLeft -> from - 1
                    Key.DirectionRight -> from + 1
                    Key.MoveHome -> 0
                    Key.MoveEnd -> last
                    else -> return@onKeyEvent false
                }
                show(to.coerceIn(0, last))
                true
            }
            .focusable(),
    ) {
        labels.forEachIndexed { index, label ->
            BarTarget(index, label, selection, Modifier.weight(1f))
        }
    }
}

/** A bar's node, which TalkBack reads and marks selected while its figures show. */
@Composable
private fun BarTarget(index: Int, label: String, selection: BarSelection, modifier: Modifier) {
    val chosen by remember(selection, index) { derivedStateOf { selection.index == index } }
    Box(
        modifier
            .fillMaxHeight()
            .semantics {
                contentDescription = label
                selected = chosen
                onClick {
                    selection.choose(index)
                    true
                }
            },
    )
}

/** The figures of the bar [selection] shows, if any, which recompose alone as the finger moves. */
@Composable
private fun SelectedDetail(view: UsageView, selection: BarSelection, text: UsageText, colors: List<Color>, exact: Boolean, top: Dp, gutter: Dp, modifier: Modifier) {
    val index = selection.index ?: return
    BarDetail(view, index, text, colors, exact, top, gutter, modifier)
}

/** How far the bars other than the chosen one have dimmed, read where they are drawn. */
@Composable
private fun rememberDim(selection: BarSelection): State<Float> {
    val pointing by remember(selection) { derivedStateOf { selection.index != null } }
    return animateFloatAsState(if (pointing) 1f else 0f, MaterialTheme.motionScheme.fastEffectsSpec(), label = "dim")
}

/**
 * A bar's figures beside it, on a side where they fit, preferring the
 * side with more room. Where they fit on neither, they keep to the side
 * with more room and may cover the bar. TalkBack reads them with the bar.
 */
@Composable
private fun BarDetail(view: UsageView, index: Int, text: UsageText, colors: List<Color>, exact: Boolean, top: Dp, gutter: Dp, modifier: Modifier) {
    val bar = view.bars[index]
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.surface.luminance() < 0.5f
    val shape = RoundedCornerShape(12.dp)
    Layout(
        content = {
            Column(
                Modifier
                    .width(IntrinsicSize.Max)
                    .widthIn(min = 136.dp)
                    // Raised over the chart as a rich tooltip is: by a shadow in light, by a lighter container in dark.
                    .shadow(3.dp, shape)
                    .background(if (dark) scheme.surfaceContainerHighest else scheme.surfaceContainerLowest, shape)
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .clearAndSetSemantics {},
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                val small = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum")
                Text(text.barTime(view, index), style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
                if (!bar.used) {
                    Text(text.string(R.string.usage_none), style = MaterialTheme.typography.titleSmall)
                    return@Column
                }
                Text(
                    text.string(R.string.usage_total_line, text.tokens(bar.tokens, text.format.figure(bar.tokens, exact)), text.calls(bar.sum.calls, exact)),
                    style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                    modifier = Modifier.padding(bottom = 4.dp),
                )
                bar.values.forEachIndexed { slot, value ->
                    if (value == 0L) return@forEachIndexed
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Swatch(colors[slot], size = 8.dp)
                        Text(
                            text.label(view.by, view.stacked[slot]),
                            style = small,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(text.format.figure(value, exact), style = small, modifier = Modifier.padding(start = 4.dp))
                    }
                }
                bar.sum.cacheShare?.let {
                    Text(
                        text.string(R.string.usage_from_cache, text.format.share(it)),
                        style = small,
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        },
        modifier = modifier,
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val edge = 4.dp.roundToPx()
        val most = min(width - 2 * edge, DetailMaxWidth.roundToPx())
        val detail = measurables.first().measure(Constraints(maxWidth = most))
        val inset = ChartPadding.toPx()
        val bars = width - 2 * inset - gutter.toPx()
        val column = bars / view.bars.size
        val after = inset + (index + 1) * column + 4.dp.toPx()
        val before = inset + index * column - 4.dp.toPx()
        val roomAfter = width - edge - after
        val roomBefore = before - edge
        val size = detail.width
        val x = when {
            size <= roomAfter && (roomAfter >= roomBefore || size > roomBefore) -> after
            size <= roomBefore -> before - size
            roomAfter >= roomBefore -> (width - edge - size).toFloat()
            else -> edge.toFloat()
        }
        // Participate in sizing the chart box so a tall selection never covers the next section.
        val y = top.roundToPx() - edge
        layout(width, y + detail.height + edge) {
            detail.place(x.toInt(), y)
        }
    }
}

/**
 * The scale's lines at the top, the half and the base, across the bars,
 * with the figures of the top and the half beside their lines in the
 * gutter. Before there are figures, only the base shows.
 */
private fun DrawScope.drawGrid(scale: ChartScale, bars: Float, line: Color, label: Color, dash: PathEffect, levels: Boolean) {
    val stroke = 1.dp.toPx()
    if (levels) {
        drawLevel(scale.top, 0f, bars, line, label, stroke, dash)
        drawLevel(scale.half, size.height / 2, bars, line, label, stroke, dash)
    }
    drawLine(line, Offset(0f, size.height - stroke / 2), Offset(bars, size.height - stroke / 2), stroke)
}

private fun DrawScope.drawLevel(text: TextLayoutResult?, y: Float, bars: Float, line: Color, label: Color, stroke: Float, dash: PathEffect) {
    drawLine(line, Offset(0f, y), Offset(bars, y), stroke, pathEffect = dash)
    text?.let { drawText(it, label, Offset(bars + ScaleGap.toPx(), y - it.size.height / 2f)) }
}

/**
 * Each bar's outline at full height, rounded at the top and at least a
 * sliver tall when it has any tokens, with the room its series share and
 * the gap between them. Parts of a short bar are drawn without the gaps,
 * which would take all its height.
 */
private class BarShapes(density: Density, bars: List<Bar>, scale: Long, width: Float, height: Float) {
    val column = width / bars.size
    val barWidth: Float
    val bottom: Float
    val left = FloatArray(bars.size)
    val room = FloatArray(bars.size)
    val spacing = FloatArray(bars.size)
    val outlines = arrayOfNulls<Path>(bars.size)

    init {
        with(density) {
            barWidth = min(column * 0.64f, 32.dp.toPx())
            bottom = height - 1.dp.toPx()
            val gap = 1.dp.toPx()
            val least = 2.dp.toPx()
            bars.forEachIndexed { index, bar ->
                if (bar.tokens <= 0) return@forEachIndexed
                val full = bar.tokens.toFloat() / scale * bottom
                val tall = max(full, least)
                val x = index * column + (column - barWidth) / 2
                val radius = min(min(4.dp.toPx(), barWidth / 2), tall)
                val foot = min(1.dp.toPx(), tall / 2)
                left[index] = x
                val parts = bar.values.count { it > 0 }
                spacing[index] = if (full >= bottom * 0.05f && parts > 1) gap else 0f
                room[index] = tall - spacing[index] * (parts - 1)
                outlines[index] = Path().apply {
                    addRoundRect(
                        RoundRect(
                            x, bottom - tall, x + barWidth, bottom,
                            topLeftCornerRadius = CornerRadius(radius),
                            topRightCornerRadius = CornerRadius(radius),
                            bottomRightCornerRadius = CornerRadius(foot),
                            bottomLeftCornerRadius = CornerRadius(foot),
                        ),
                    )
                }
            }
        }
    }
}

/** The bars in [shapes], each a column of its series with the largest at the bottom, those but [shown] dimmed by [dim]. */
private fun DrawScope.drawBars(bars: List<Bar>, shapes: BarShapes, colors: List<Color>, shown: Int?, dim: Float) {
    for (index in bars.indices) {
        val outline = shapes.outlines[index] ?: continue
        val values = bars[index].values
        val tokens = bars[index].tokens
        val alpha = if (shown != null && index != shown) lerp(1f, 0.4f, dim) else 1f
        val spacing = shapes.spacing[index]
        val room = shapes.room[index]
        val left = shapes.left[index]
        clipPath(outline) {
            var y = shapes.bottom
            for (slot in values.indices) {
                val value = values[slot]
                if (value <= 0) continue
                val part = room * value / tokens
                drawRect(colors[slot], Offset(left, y - part), Size(shapes.barWidth, part + if (spacing == 0f) 0.5f else 0f), alpha = alpha)
                y -= part + spacing
            }
        }
    }
}

/**
 * Where the labels under the bars go, as their left edges, or NaN for one
 * left out: centered on their bar and kept inside the chart. Where they
 * would crowd each other, as with large text or a narrow window, every
 * other one is left out, counting back from the bar in progress, until
 * they fit.
 */
private fun placeAxis(labels: List<TextLayoutResult?>, bars: Float, width: Float, gap: Float): FloatArray {
    val placed = FloatArray(labels.size) { Float.NaN }
    if (labels.isEmpty()) return placed
    val column = bars / labels.size
    val candidates = labels.indices.filter { labels[it] != null }
    fun left(index: Int): Float {
        val label = labels[index]!!
        return ((index + 0.5f) * column - label.size.width / 2f).coerceIn(0f, max(0f, width - label.size.width))
    }
    var step = 1
    while (step < candidates.size) {
        val chosen = candidates.filterIndexed { rank, _ -> (candidates.size - 1 - rank) % step == 0 }
        val fits = chosen.zipWithNext().all { (a, b) -> left(a) + labels[a]!!.size.width + gap <= left(b) }
        if (fits) break
        step++
    }
    candidates.forEachIndexed { rank, index ->
        if ((candidates.size - 1 - rank) % step == 0) placed[index] = left(index)
    }
    return placed
}

private fun DrawScope.drawAxis(labels: List<TextLayoutResult?>, placed: FloatArray, color: Color) {
    for (index in labels.indices) {
        val left = placed[index]
        if (!left.isNaN()) drawText(labels[index]!!, color, Offset(left, 0f))
    }
}

/**
 * The share of input read from cache in each bar, beneath the token
 * chart's bars and with the same bar picked out.
 */
@Composable
fun CacheTrend(view: UsageView, selection: BarSelection, gutter: Dp, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val dim = rememberDim(selection)
    val shares = remember(view) { view.bars.map { it.sum.cacheShare } }
    Spacer(
        modifier.fillMaxWidth().height(40.dp).drawWithCache {
            val column = (size.width - gutter.toPx()) / shares.size
            val barWidth = min(column * 0.64f, 32.dp.toPx())
            val radius = CornerRadius(min(3.dp.toPx(), barWidth / 2))
            val tracks = shares.mapIndexed { index, share ->
                share?.let {
                    val left = index * column + (column - barWidth) / 2
                    Path().apply { addRoundRect(RoundRect(left, 0f, left + barWidth, size.height, radius)) }
                }
            }
            onDrawBehind {
                val shown = selection.index ?: selection.last
                val dimmed = dim.value
                for (index in shares.indices) {
                    val share = shares[index] ?: continue
                    val left = index * column + (column - barWidth) / 2
                    val alpha = if (shown != null && index != shown) lerp(1f, 0.4f, dimmed) else 1f
                    clipPath(tracks[index]!!) {
                        drawRect(scheme.surfaceContainerHighest, Offset(left, 0f), Size(barWidth, size.height), alpha = alpha)
                        val fill = (size.height * share).toFloat()
                        drawRect(scheme.primary, Offset(left, size.height - fill), Size(barWidth, fill), alpha = alpha)
                    }
                }
            }
        },
    )
}

/** The color of Usage's cards, as the app's grouped rows. */
@Composable
fun cardColor(): Color = ListItemDefaults.segmentedColors().containerColor

val CardShape = RoundedCornerShape(20.dp)

/** The space around a chart's plot in its card, which the cache trend shares to line up with it. */
val ChartPadding = 16.dp
private val ChartTop = 16.dp
private val ScaleGap = 6.dp
private val DetailMaxWidth = 280.dp
