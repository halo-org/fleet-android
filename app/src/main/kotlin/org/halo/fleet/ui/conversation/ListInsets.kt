package org.halo.fleet.ui.conversation

import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.onConsumedWindowInsetsChanged
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.halo.fleet.ui.composer.ShortMessages

/**
 * Content that floats over the bottom of the lists below it, such as the
 * composer, above the keyboard and navigation bar. Its [height] leaves
 * those out, since lists read them from the window as they move.
 */
@Stable
class BottomOverlay {
    var height by mutableIntStateOf(0)
    internal var attachments by mutableIntStateOf(0)
    internal var actions by mutableIntStateOf(0)
    internal var editHeader by mutableIntStateOf(0)
    internal var editError by mutableIntStateOf(0)
    internal var queued by mutableStateOf(false)
    internal var messages by mutableStateOf<ShortMessages?>(null)
    internal var feedback by mutableIntStateOf(0)
    internal var navigationSpace by mutableIntStateOf(0)
}

/** What floats over the bottom of the lists below, or null when nothing does. */
val LocalBottomOverlay = staticCompositionLocalOf<BottomOverlay?> { null }

/**
 * The [BottomOverlay] that content floats in, or null outside one. Content
 * that animates its height moves the overlay's [BottomOverlay.height] by as
 * much each frame, so lists below follow it in the same frame rather than
 * after the overlay is measured.
 */
val LocalEnclosingOverlay = staticCompositionLocalOf<BottomOverlay?> { null }

/**
 * What covers the bottom of a list that scrolls behind it: the keyboard and
 * navigation bar, less what something around it already keeps clear of,
 * and the [BottomOverlay] over it. Apply [modifier] to the list's container.
 */
@Stable
internal class ListInsets(private val window: WindowInsets, private val overlay: BottomOverlay?, private val density: Density, private val reserved: Int = 0) {
    private var consumed by mutableStateOf(WindowInsets(0, 0, 0, 0))

    val modifier = Modifier.onConsumedWindowInsetsChanged { consumed = it }

    /** How far up from the list's bottom it is covered, in pixels. Read in layout or drawing, it changes without recomposing. */
    val covered: Int
        get() = (window.getBottom(density) - consumed.getBottom(density)).coerceAtLeast(0) + (overlay?.height ?: 0) + reserved

    // Transient feedback must not cover the controls or move the list.
    val controls: Int get() = covered + (overlay?.feedback ?: 0)

    /**
     * Padding that keeps a list's end [gap] clear of what covers its bottom,
     * with [after] pixels more, which follows them without recomposing.
     */
    fun padding(horizontal: Dp, top: Dp, gap: Dp, after: () -> Int = { 0 }): PaddingValues = object : PaddingValues {
        override fun calculateLeftPadding(layoutDirection: LayoutDirection) = horizontal
        override fun calculateRightPadding(layoutDirection: LayoutDirection) = horizontal
        override fun calculateTopPadding() = top
        override fun calculateBottomPadding() = gap + with(density) { (covered + after()).toDp() }
    }
}

/** This spec, bringing items into the part of a list that [insets] leave uncovered, as keyboard focus moves. */
internal fun BringIntoViewSpec.uncovered(insets: ListInsets): BringIntoViewSpec {
    val spec = this
    return object : BringIntoViewSpec {
        override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
            spec.calculateScrollDistance(offset, size, (containerSize - insets.covered).coerceAtLeast(0f))
    }
}

@Composable
internal fun rememberListInsets(reserve: Dp = 0.dp): ListInsets {
    val window = WindowInsets.safeDrawing
    val overlay = LocalBottomOverlay.current
    val density = LocalDensity.current
    return remember(window, overlay, density, reserve) { ListInsets(window, overlay, density, with(density) { reserve.roundToPx() }) }
}

/**
 * Fades a list into [color] as it scrolls under what covers its bottom, and
 * under the top bar once it leaves its top, so that content goes behind them
 * rather than being cut off. It only draws, so scrolling and what covers the
 * list changing never recompose or measure anything for it.
 */
internal fun Modifier.edgeFades(insets: ListInsets, list: LazyListState, color: Color): Modifier = drawWithCache {
    val above = BOTTOM_FADE.toPx()
    val bottom = Brush.verticalGradient(*fadeStops(color, rising = true), startY = 0f, endY = above)
    val topSpan = TOP_FADE.toPx()
    val top = Brush.verticalGradient(*fadeStops(color, rising = false), startY = 0f, endY = topSpan)
    onDrawWithContent {
        drawContent()
        // Strengthens over its own height as the list leaves its top, so nothing appears at once.
        val scrolled = if (list.firstVisibleItemIndex > 0) topSpan else list.firstVisibleItemScrollOffset.toFloat()
        if (scrolled > 0f) drawRect(top, size = Size(size.width, topSpan), alpha = (scrolled / topSpan).coerceAtMost(1f))
        val start = size.height - insets.covered - above
        translate(top = start) { drawRect(bottom, size = Size(size.width, above)) }
        if (insets.covered > 0) drawRect(color, topLeft = Offset(0f, start + above), size = Size(size.width, insets.covered.toFloat()))
    }
}

/** Stops between clear and [color], [rising] toward it or not, eased so the fade has no visible start or end. */
internal fun fadeStops(color: Color, rising: Boolean): Array<Pair<Float, Color>> =
    Array(FADE_STEPS + 1) { step ->
        val at = step.toFloat() / FADE_STEPS
        val toward = if (rising) at else 1f - at
        at to color.copy(alpha = toward * toward * (3f - 2f * toward))
    }

/** How far content fades above what covers the list's bottom, which barely touches the last item [END_GAP] above it. */
private val BOTTOM_FADE = 40.dp

private val TOP_FADE = 12.dp
private const val FADE_STEPS = 8

/** The room after a list's last item, above what covers the list. */
internal val END_GAP = 32.dp
