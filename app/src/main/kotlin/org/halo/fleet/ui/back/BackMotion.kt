package org.halo.fleet.ui.back

import android.os.SystemClock
import androidx.activity.BackEventCompat
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.TargetBasedAnimation
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.input.pointer.util.VelocityTracker1D
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.currentCoroutineContext

/** How fast a back gesture's progress is changing, and the surfaces following it, from the times of its events. */
internal class GestureVelocity {
    private val raw = VelocityTracker1D(isDataDifferential = false)
    private val eased = VelocityTracker1D(isDataDifferential = false)

    fun reset() {
        raw.resetTracking()
        eased.resetTracking()
    }

    /** Adds the gesture's [progress] at [frameTimeMillis], or now where the event has no time. */
    fun add(progress: Float, frameTimeMillis: Long) {
        val time = if (frameTimeMillis > 0) frameTimeMillis else SystemClock.uptimeMillis()
        raw.addDataPoint(time, progress)
        eased.addDataPoint(time, BackGestureEasing.transform(progress.coerceIn(0f, 1f)))
    }

    /** Progress per second. */
    fun current(): Float = raw.calculateVelocity().takeIf { it.isFinite() } ?: 0f

    /** Progress per second as the surfaces follow it, eased. */
    fun currentEased(): Float = eased.calculateVelocity().takeIf { it.isFinite() } ?: 0f
}

/**
 * Plays a committed back out from [from], where the gesture left it, to
 * its end, as Android's default cross-activity animation does: both
 * surfaces move on over a fixed time, while the speed of the surfaces at
 * release, [easedVelocity] in eased progress per second, shrinks them a
 * little and lets them bounce back.
 */
internal suspend fun playOut(from: BackPreview, easedVelocity: Float, onFrame: (BackPreview) -> Unit) {
    val durationScale = currentCoroutineContext()[MotionDurationScale]
    val bounce = TargetBasedAnimation(FlingSpring, Float.VectorConverter, 1f, 1f, -releaseBounce(from, easedVelocity))
    var played = 0L
    var last = -1L
    do {
        withFrameNanos { now ->
            val scale = durationScale?.scaleFactor ?: 1f
            if (last >= 0) played = if (scale > 0f) played + ((now - last) / scale).toLong() else POST_COMMIT_NANOS
            last = now
        }
        val exit = (played.toFloat() / POST_COMMIT_NANOS).coerceAtMost(1f)
        onFrame(from.copy(exit = exit, bounce = if (exit < 1f) bounce.getValueFromNanos(played).coerceAtMost(1f) else 1f))
    } while (exit < 1f)
}

/**
 * How fast a release shrinks the surfaces, in scale per second, from their
 * speed at [from], [easedVelocity]: more from an edge, and at least a
 * little for a quick release early in the gesture.
 */
internal fun releaseBounce(from: BackPreview, easedVelocity: Float): Float {
    val fromEdge = if (from.edge == BackEventCompat.EDGE_LEFT || from.edge == BackEventCompat.EDGE_RIGHT) 2f else 1f
    val speed = easedVelocity * (1f - MIN_SCALE) * fromEdge
    val early = BackGestureEasing.transform(from.progress.coerceIn(0f, 1f)) < 0.1f
    return (if (early) speed.coerceAtLeast(MIN_RELEASE_BOUNCE) else speed).coerceIn(0f, MAX_RELEASE_BOUNCE)
}

/** How far the finger has moved down since [startY], or not at all for back from a button, which has no touch. */
internal fun drag(startY: Float, touchY: Float): Float = (touchY - startY).takeIf { it.isFinite() } ?: 0f

/** Springs a cancelled gesture's surfaces back from [from] into place, starting at the gesture's [velocity]. */
internal suspend fun springBack(from: BackPreview, velocity: Float, onFrame: (BackPreview) -> Unit) {
    animate(from.progress, 0f, velocity, CancelSpring) { progress, _ -> onFrame(from.copy(progress = progress)) }
}

/**
 * The content transform for back between screens, which [BackScreen]
 * draws: the screen below shows at once, at [zIndex] under the one leaving,
 * which stays until the transition ends.
 */
internal fun AnimatedContentTransitionScope<*>.backTransform(zIndex: Float = 0f): ContentTransform =
    ContentTransform(EnterTransition.None, ExitTransition.KeepUntilTransitionsFinished, targetContentZIndex = zIndex)

/**
 * A screen of an AnimatedContent drawn as back moves between screens. While
 * a back gesture is [following], it has the gesture's [preview], whether it
 * is leaving or revealed below, and a revealed screen stays hidden from
 * accessibility services until back has taken effect. When [popping], a
 * back without a gesture, it plays out the same way from the start, timed
 * by the transition, which should use [backTransform].
 */
@Composable
internal fun AnimatedVisibilityScope.BackScreen(
    following: () -> Boolean,
    popping: () -> Boolean,
    preview: () -> BackPreview?,
    content: @Composable () -> Unit,
) {
    val leaving = transition.targetState == EnterExitState.PostExit
    val revealed = transition.targetState == EnterExitState.Visible && transition.currentState == EnterExitState.PreEnter
    val moving = leaving || revealed
    // Whether the screen moves with a gesture or a pop is settled as it starts to move.
    val withGesture = remember(moving) { moving && following() }
    val withPop = remember(moving) { moving && !withGesture && popping() }
    // Only back plays out over time here, so that other transitions take no longer than their own.
    val settled by transition.animateFloat({ if (withGesture || withPop) PopTween else snap() }, label = "back") { if (it == EnterExitState.Visible) 0f else 1f }
    val scrim = if (isSystemInDarkTheme()) DARK_SCRIM else LIGHT_SCRIM
    val look: () -> BackPreview? = when {
        withGesture -> preview
        withPop -> { { BackPreview(0f, exit = if (leaving) settled else 1f - settled) } }
        else -> NoPreview
    }
    val modifier = when {
        leaving -> Modifier.backPreview(scrim = scrim, preview = look)
        withGesture -> Modifier.backReveal(preview = look).semantics { hideFromAccessibility() }
        else -> Modifier.backReveal(preview = look)
    }
    Box(modifier, propagateMinConstraints = true) { content() }
}

private val NoPreview: () -> BackPreview? = { null }

/** How long a committed back plays out, as Android's default cross-activity animation does. */
private const val POST_COMMIT_MILLIS = 450
private const val POST_COMMIT_NANOS = POST_COMMIT_MILLIS * 1_000_000L

/** Back without a gesture plays out in the same time, eased as a released gesture is by [BackPreview]. */
private val PopTween = tween<Float>(POST_COMMIT_MILLIS, easing = LinearEasing)

/** How a released gesture's speed shrinks the surfaces and lets them bounce back. */
private val FlingSpring = spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessLow, visibilityThreshold = 0.0001f)

/** How a cancelled gesture's progress settles back, as the system's does. */
private val CancelSpring = spring<Float>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium)

/** The least and most a release shrinks the surfaces, in scale per second. */
private const val MIN_RELEASE_BOUNCE = 1.2f
private const val MAX_RELEASE_BOUNCE = 10f

/** How dark the scrim over the revealed screen is, in light and dark themes, as the system's. */
internal const val LIGHT_SCRIM = 0.2f
internal const val DARK_SCRIM = 0.8f
