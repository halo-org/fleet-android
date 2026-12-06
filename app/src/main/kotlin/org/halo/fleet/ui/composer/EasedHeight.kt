package org.halo.fleet.ui.composer

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animate
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.unit.Constraints
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.halo.fleet.ui.conversation.BottomOverlay

/**
 * Eases this element's height to its content's as the content grows or
 * shrinks, with [near] for changes of up to [step] pixels and [far] for
 * larger ones. The content keeps to the bottom, so its last line stays in
 * view as it grows, and its top is clipped until the height catches up.
 * A change in the room it is given takes effect at once, as does any
 * change with animations removed. Each frame moves [overlay], if it is
 * part of one, so lists below follow before it is measured again.
 */
fun Modifier.easedHeight(
    near: FiniteAnimationSpec<Float>,
    far: FiniteAnimationSpec<Float>,
    step: Float,
    overlay: BottomOverlay?,
): Modifier = clipToBounds().then(EasedHeightElement(near, far, step, overlay))

private data class EasedHeightElement(
    val near: FiniteAnimationSpec<Float>,
    val far: FiniteAnimationSpec<Float>,
    val step: Float,
    val overlay: BottomOverlay?,
) : ModifierNodeElement<EasedHeightNode>() {
    override fun create() = EasedHeightNode(near, far, step, overlay)

    override fun update(node: EasedHeightNode) {
        node.near = near
        node.far = far
        node.step = step
        node.overlay = overlay
    }
}

private class EasedHeightNode(
    var near: FiniteAnimationSpec<Float>,
    var far: FiniteAnimationSpec<Float>,
    var step: Float,
    var overlay: BottomOverlay?,
) : Modifier.Node(), LayoutModifierNode {
    private var target = UNMEASURED
    private var room = Constraints()
    private var easing: Job? = null
    private var value by mutableFloatStateOf(0f)
    private var velocity = 0f
    /** The height last told to the overlay, as measured or moved since. */
    private var told = 0

    override val shouldAutoInvalidate = false

    override fun onDetach() {
        target = UNMEASURED
        easing = null
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val placeable = measurable.measure(constraints)
        val goal = placeable.height
        val resized = constraints.maxHeight != room.maxHeight
        room = constraints
        if (goal != target) {
            val from = target
            target = goal
            easing?.cancel()
            if (from == UNMEASURED || resized || coroutineScope.coroutineContext[MotionDurationScale]?.scaleFactor == 0f) {
                easing = null
            } else {
                ease(from, goal)
            }
        }
        val height = shown(if (easing == null) goal.toFloat() else value)
        told = height
        return layout(placeable.width, height) { placeable.place(0, height - placeable.height) }
    }

    /** Eases from where an easing under way has got to, keeping its velocity, or else from [from]. */
    private fun ease(from: Int, goal: Int) {
        if (easing == null) {
            value = from.toFloat()
            velocity = 0f
        }
        val start = value
        val spec = if (abs(goal - start) > step) far else near
        easing = coroutineScope.launch {
            try {
                animate(start, goal.toFloat(), velocity, spec) { now, speed ->
                    value = now
                    velocity = speed
                    val height = shown(now)
                    overlay?.let { it.height += height - told }
                    told = height
                }
            } finally {
                if (easing === coroutineContext[Job]) easing = null
            }
        }
    }

    private fun shown(value: Float): Int = value.roundToInt().coerceIn(room.minHeight, room.maxHeight)

    private companion object {
        const val UNMEASURED = -1
    }
}
