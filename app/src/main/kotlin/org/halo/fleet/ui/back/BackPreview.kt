package org.halo.fleet.ui.back

import android.content.ContentResolver
import android.provider.Settings
import android.view.RoundedCorner
import androidx.activity.BackEventCompat
import androidx.compose.animation.core.CubicBezierEasing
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
import kotlin.math.abs
import kotlin.math.sign

/**
 * Where back has carried the surface it closes and the one it reveals:
 * how far the gesture went, the [edge] it started from, as a
 * [BackEventCompat] swipe edge, how far the finger has moved up or down
 * since it started, and how far a committed back has played out. A back
 * without a gesture, from a button or key, is not a [gesture]: it plays
 * out the whole way from where nothing has moved.
 */
@Immutable
data class BackPreview(
    val progress: Float,
    val edge: Int = BackEventCompat.EDGE_NONE,
    val dragY: Float = 0f,
    val exit: Float = 0f,
    val gesture: Boolean = true,
)

/** How far the closing surface has gone: the gesture's progress, carried on to the end as back plays out. */
private val BackPreview.closed: Float
    get() = lerp(progress.coerceIn(0f, 1f), 1f, exit.coerceIn(0f, 1f))

/** How far the revealed surface is set back: with the gesture, then settling into place as back plays out. */
private val BackPreview.setBack: Float
    get() = (if (gesture) PreviewEasing.transform(progress.coerceIn(0f, 1f)) else 1f) * (1f - exit.coerceIn(0f, 1f))

/** How dark the scrim over what the surface reveals is: lighter as the gesture goes on, and gone as back plays out. */
internal val BackPreview.scrim: Float
    get() = if (closed <= 0f && gesture) 0f else MAX_SCRIM * (1f - closed) * (1f - exit.coerceIn(0f, 1f))

/** How a surface is drawn for a [BackPreview]. Lengths are in pixels. */
@Immutable
internal data class BackLook(
    val scale: Float,
    val translationX: Float,
    val translationY: Float,
    val cornerRadius: Float,
    val alpha: Float,
)

/** Which way the closing surface moves: away from the gesture's edge. */
private val BackPreview.side: Float
    get() = when (edge) {
        BackEventCompat.EDGE_LEFT -> 1f
        BackEventCompat.EDGE_RIGHT -> -1f
        else -> 0f
    }

/** How far up or down the finger has carried the surfaces, at most what a [margin] from the window's edges allows. */
private fun BackPreview.lift(size: Size, margin: Float): Float {
    val reach = size.height / 2f
    val drag = if (reach > 0f) (abs(dragY) / reach).coerceAtMost(1f) else 0f
    val dragEased = 1f - (1f - drag) * (1f - drag)
    return sign(dragY) * (size.height / 20f - margin).coerceAtLeast(0f) * dragEased
}

/**
 * Android's predictive back look for the closing surface of [size]: it
 * shrinks to 90% with the gesture, keeps a [margin] from the edges as it
 * moves away from the edge the gesture started at and follows the finger
 * up or down, and rounds its corners to [cornerRadius]. As back plays out
 * it carries on [travel] further away and fades.
 */
internal fun BackPreview.look(size: Size, margin: Float, cornerRadius: Float, travel: Float): BackLook {
    val shrink = PreviewEasing.transform(closed)
    val exit = exit.coerceIn(0f, 1f)
    return BackLook(
        scale = 1f - (1f - MIN_SCALE) * shrink,
        translationX = side * ((size.width / 20f - margin).coerceAtLeast(0f) * shrink + travel * exit),
        translationY = lift(size, margin) * shrink * (1f - exit),
        cornerRadius = cornerRadius * (shrink / CORNER_RAMP).coerceAtMost(1f),
        alpha = 1f - (exit / FADE_END).coerceAtMost(1f),
    )
}

/**
 * The look of the surface that back reveals, of [size], under the closing
 * one: set back to 95% and [travel] toward the gesture's edge, following the
 * finger up or down within a [margin] and rounded to [cornerRadius], then
 * settling into place as back plays out.
 */
internal fun BackPreview.revealLook(size: Size, margin: Float, cornerRadius: Float, travel: Float): BackLook {
    val setBack = setBack
    return BackLook(
        scale = 1f - (1f - REVEAL_SCALE) * setBack,
        translationX = 0f - side * travel * setBack,
        translationY = lift(size, margin) * setBack,
        cornerRadius = cornerRadius * (setBack / CORNER_RAMP).coerceAtMost(1f),
        alpha = 1f,
    )
}

/**
 * Draws this surface as back closes it, while [preview] gives a preview,
 * following Android's predictive back design. With [scrim], what the
 * surface reveals is dimmed, less so as the gesture goes on. [color] fills
 * the surface behind content with no background of its own. The corners
 * round to [cornerRadius], or by default to the display's own.
 */
fun Modifier.backPreview(
    scrim: Boolean = false,
    color: Color = Color.Unspecified,
    cornerRadius: Dp? = null,
    preview: () -> BackPreview?,
): Modifier {
    val revealed = if (scrim) drawBehind { preview()?.scrim?.takeIf { it > 0f }?.let { drawRect(Color.Black, alpha = it) } } else this
    val surface = revealed then BackPreviewElement(preview, cornerRadius, revealed = false)
    return if (color.isSpecified) surface.drawBehind { if (preview() != null) drawRect(color) } else surface
}

/**
 * Draws this surface as what back reveals under a closing one, while
 * [preview] gives a preview: set back a little toward the gesture's edge,
 * and settling into place as back plays out.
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
                preview.revealLook(size, MARGIN.toPx(), corner, TRAVEL.toPx())
            } else {
                preview.look(size, MARGIN.toPx(), corner, TRAVEL.toPx())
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

/** Gesture progress eases out, so that the surface answers most at the start of the gesture. */
private val PreviewEasing = CubicBezierEasing(0f, 0f, 0f, 1f)

private const val MIN_SCALE = 0.9f
private const val REVEAL_SCALE = 0.95f
private const val CORNER_RAMP = 0.25f
private const val MAX_SCRIM = 0.2f

/** How far back has played out when the closing surface has faded away. */
private const val FADE_END = 0.5f
private val MARGIN = 8.dp
private val DEFAULT_CORNER = 28.dp

/** How far the revealed surface is set back toward the gesture's edge, and how much further the closing one goes as it leaves. */
private val TRAVEL = 24.dp
