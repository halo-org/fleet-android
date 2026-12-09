package org.halo.fleet.ui.back

import android.content.ContentResolver
import android.provider.Settings
import android.view.RoundedCorner
import androidx.activity.BackEventCompat
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sign

/**
 * Where back has carried the surface it closes and the one it reveals:
 * how far the gesture went, the [edge] it started from, as a
 * [BackEventCompat] swipe edge, how far the finger has moved up or down
 * since it started, how far a committed back has played out, from 0 to 1
 * in even steps of time, and how much a released gesture's speed briefly
 * shrinks both surfaces as they settle. A back without a preview, from a
 * button or key, plays out the whole way from where the gesture starts.
 * The revealed surface waits set back to the left, all the way unless
 * [setBack] says it is still on its way there, as when the gesture takes
 * over a screen that was in view. A closing surface opened again before
 * back has played out [returned] to its place, from where back had taken
 * it, 0, to at rest, 1.
 */
@Immutable
data class BackPreview(
    val progress: Float,
    val edge: Int = BackEventCompat.EDGE_NONE,
    val dragY: Float = 0f,
    val exit: Float = 0f,
    val bounce: Float = 1f,
    val setBack: Float = 1f,
    val returned: Float = 0f,
)

/** How far the surfaces have followed the gesture. */
private val BackPreview.moved: Float
    get() = BackGestureEasing.transform(progress.coerceIn(0f, 1f))

/** How far back has played out as the system's animator has it, which eases time with its default accelerate-decelerate curve. */
private val BackPreview.played: Float
    get() = (cos((exit.coerceIn(0f, 1f) + 1f) * PI.toFloat()) / 2f) + 0.5f

/** How far the surfaces have moved from where the gesture left them toward where back leaves them. */
private val BackPreview.settled: Float
    get() = EmphasizedEasing.transform(played)

/** How dark a scrim of at most [max] over what the surface reveals is: at its darkest until back plays out, then fading. */
internal fun BackPreview.scrim(max: Float): Float = max * (1f - played) * (1f - returned.coerceIn(0f, 1f))

/** How a surface is drawn for a [BackPreview]. Lengths are in pixels. */
@Immutable
internal data class BackLook(
    val scale: Float,
    val translationX: Float,
    val translationY: Float,
    val cornerRadius: Float,
    val alpha: Float,
)

/** How far the gesture shrinks both surfaces. */
private val BackPreview.gestureScale: Float
    get() = 1f - (1f - MIN_SCALE) * moved

/**
 * How far up or down the finger carries both surfaces, which are at
 * [scale], within a [margin] of the window's edges: easing off as the
 * finger nears half the window's height away from where it started.
 */
private fun BackPreview.lift(size: Size, scale: Float, margin: Float): Float {
    val reach = size.height / 2f
    val drag = if (reach > 0f) (abs(dragY) / reach).coerceAtMost(1f) else 0f
    val dragEased = 1f - (1f - drag) * (1f - drag)
    return sign(dragY) * (size.height * (1f - scale) / 2f - margin).coerceAtLeast(0f) * dragEased
}

/**
 * Android's default cross-activity back look for the closing surface of
 * [size]. The gesture shrinks it to 90%, toward the right edge and a
 * [margin] from it, or in place for a gesture from the right edge, and the
 * finger carries it up or down. As back plays out it grows back to full
 * size while it moves [offset] further right and fades away fast.
 */
internal fun BackPreview.look(size: Size, margin: Float, cornerRadius: Float, offset: Float): BackLook {
    val scale = gestureScale
    val shiftX = if (edge != BackEventCompat.EDGE_RIGHT) (size.width * (1f - MIN_SCALE) / 2f - margin) * moved else 0f
    val left = size.width * (1f - scale) / 2f + shiftX
    val settled = settled
    val drawnScale = lerp(scale, 1f, settled) * bounce
    return BackLook(
        scale = drawnScale,
        translationX = lerp(shiftX, left + offset, settled),
        translationY = lerp(lift(size, scale, margin), 0f, settled),
        cornerRadius = rounding(cornerRadius, drawnScale),
        alpha = (1f - played / FADE_END).coerceAtLeast(0f),
    ).returning(returned, cornerRadius)
}

/**
 * This look carried [returned] of the way back to rest. The surface turns
 * opaque early in its return, so that what it covers does not show
 * through as it settles.
 */
private fun BackLook.returning(returned: Float, cornerRadius: Float): BackLook {
    if (returned <= 0f) return this
    val returnedScale = lerp(scale, 1f, returned.coerceAtMost(1f))
    return BackLook(
        scale = returnedScale,
        translationX = lerp(translationX, 0f, returned.coerceAtMost(1f)),
        translationY = lerp(translationY, 0f, returned.coerceAtMost(1f)),
        cornerRadius = rounding(cornerRadius, returnedScale),
        alpha = lerp(alpha, 1f, (returned / OPAQUE_RETURNED).coerceAtMost(1f)),
    )
}

/**
 * The look of the surface that back reveals, of [size], under the closing
 * one: [offset] to the left, shrinking with the gesture and following the
 * finger up or down within a [margin], then settling into place as back
 * plays out.
 */
internal fun BackPreview.revealLook(size: Size, margin: Float, cornerRadius: Float, offset: Float): BackLook {
    val scale = gestureScale
    val settled = settled
    val drawnScale = lerp(scale, 1f, settled) * bounce
    return BackLook(
        scale = drawnScale,
        translationX = lerp(-offset * setBack, 0f, settled),
        translationY = lerp(lift(size, scale, margin), 0f, settled),
        cornerRadius = rounding(cornerRadius, drawnScale),
        alpha = 1f,
    )
}

/** Corners round to [cornerRadius] as soon as a surface is drawn smaller than the window, and square again at full size. */
private fun rounding(cornerRadius: Float, scale: Float): Float =
    cornerRadius * ((1f - scale) / ((1f - MIN_SCALE) * CORNER_RAMP)).coerceIn(0f, 1f)

/**
 * Draws this surface as back closes it, while [preview] gives a preview,
 * following Android's predictive back design. With a [scrim] alpha, what
 * the surface reveals is dimmed by it until back plays out. [color] fills
 * the surface behind content with no background of its own. The corners
 * round to [cornerRadius], or by default to the display's own.
 */
fun Modifier.backPreview(
    scrim: Float = 0f,
    color: Color = Color.Unspecified,
    cornerRadius: Dp? = null,
    preview: () -> BackPreview?,
): Modifier {
    val revealed = if (scrim > 0f) drawBehind { preview()?.scrim(scrim)?.takeIf { it > 0f }?.let { drawRect(Color.Black, alpha = it) } } else this
    val surface = revealed then BackPreviewElement(preview, cornerRadius, revealed = false)
    return if (color.isSpecified) surface.drawBehind { if (preview() != null) drawRect(color) } else surface
}

/**
 * Draws this surface as what back reveals under a closing one, while
 * [preview] gives a preview: set back to the left and shrinking with the
 * gesture, and settling into place as back plays out.
 */
fun Modifier.backReveal(cornerRadius: Dp? = null, preview: () -> BackPreview?): Modifier =
    this then BackPreviewElement(preview, cornerRadius, revealed = true)

private data class BackPreviewElement(
    val preview: () -> BackPreview?,
    val cornerRadius: Dp?,
    val revealed: Boolean,
) : ModifierNodeElement<BackPreviewNode>() {
    override fun create() = BackPreviewNode(preview, cornerRadius, revealed)

    override fun update(node: BackPreviewNode) {
        node.update(preview, cornerRadius, revealed)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = if (revealed) "backReveal" else "backPreview"
        properties["cornerRadius"] = cornerRadius
    }
}

private class BackPreviewNode(
    initialPreview: () -> BackPreview?,
    initialCornerRadius: Dp?,
    private var revealed: Boolean,
) : Modifier.Node(), LayoutModifierNode, CompositionLocalConsumerModifierNode {
    // Held as state, which the layer block reads, so that a new preview re-runs the block.
    private var preview by mutableStateOf(initialPreview)
    private var cornerRadius by mutableStateOf(initialCornerRadius)
    private var displayCorner = DEFAULT_CORNER

    override fun onAttach() {
        displayCorner = displayCornerRadius()
    }

    fun update(preview: () -> BackPreview?, cornerRadius: Dp?, revealed: Boolean) {
        this.preview = preview
        this.cornerRadius = cornerRadius
        this.revealed = revealed
    }

    private val layer: GraphicsLayerScope.() -> Unit = {
        preview()?.let { preview ->
            val corner = (cornerRadius ?: displayCorner).toPx()
            val look = if (revealed) {
                preview.revealLook(size, MARGIN.toPx(), corner, ENTERING_OFFSET.toPx())
            } else {
                preview.look(size, MARGIN.toPx(), corner, ENTERING_OFFSET.toPx())
            }
            scaleX = look.scale
            scaleY = look.scale
            translationX = look.translationX
            translationY = look.translationY
            alpha = look.alpha
            shape = RoundedCornerShape(look.cornerRadius)
            clip = true
        }
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) { placeable.placeWithLayer(0, 0, layerBlock = layer) }
    }

    /** The radius of the display's corners, which the system's own back animations round to. */
    private fun displayCornerRadius(): Dp {
        val context = currentValueOf(LocalContext)
        val radius = runCatching { context.display.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius }.getOrNull()
        return if (radius == null || radius <= 0) DEFAULT_CORNER else (radius / context.resources.displayMetrics.density).dp
    }
}

/** Whether the system's remove-animations setting leaves animations on. */
internal fun animationsOn(resolver: ContentResolver): Boolean =
    Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f

/** How the surfaces follow the gesture's progress, as Android's back animations do: quickening a little at first, then easing out. */
internal val BackGestureEasing = CubicBezierEasing(0.1f, 0.1f, 0f, 1f)

/** Material's emphasized easing, with which Android's back animations play out: two cubic curves that meet at (0.166666, 0.4). */
internal val EmphasizedEasing = Easing { fraction ->
    if (fraction < EMPHASIZED_JOIN_X) {
        EMPHASIZED_JOIN_Y * EmphasizedStart.transform(fraction / EMPHASIZED_JOIN_X)
    } else {
        lerp(EMPHASIZED_JOIN_Y, 1f, EmphasizedEnd.transform((fraction - EMPHASIZED_JOIN_X) / (1f - EMPHASIZED_JOIN_X)))
    }
}
private val EmphasizedStart = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)
private val EmphasizedEnd = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
private const val EMPHASIZED_JOIN_X = 0.166666f
private const val EMPHASIZED_JOIN_Y = 0.4f

internal const val MIN_SCALE = 0.9f

/** How far a surface shrinks, as part of the way to [MIN_SCALE], before its corners are fully round. */
private const val CORNER_RAMP = 0.25f

/** How far a surface opened again has returned to its place when it is opaque again. */
private const val OPAQUE_RETURNED = 0.4f

/** How far back has played out, as the system's animator has it, when the closing surface has faded away. */
private const val FADE_END = 0.2f

/** The space the surfaces keep from the window's edges. */
private val MARGIN = 8.dp
private val DEFAULT_CORNER = 28.dp

/** How far left the revealed surface starts, and how much further right the closing one goes as it leaves. */
private val ENTERING_OFFSET = 96.dp
