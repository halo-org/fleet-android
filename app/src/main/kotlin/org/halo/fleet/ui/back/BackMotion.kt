package org.halo.fleet.ui.back

import android.os.SystemClock
import androidx.activity.BackEventCompat
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.util.VelocityTracker1D
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection

/** How fast a back gesture's progress is changing, from the times of its events. */
internal class GestureVelocity {
    private val tracker = VelocityTracker1D(isDataDifferential = false)

    fun reset() = tracker.resetTracking()

    /** Adds the gesture's [progress] at [frameTimeMillis], or now where the event has no time. */
    fun add(progress: Float, frameTimeMillis: Long) {
        tracker.addDataPoint(if (frameTimeMillis > 0) frameTimeMillis else SystemClock.uptimeMillis(), progress)
    }

    /** Progress per second. */
    fun current(): Float = tracker.calculateVelocity().takeIf { it.isFinite() } ?: 0f
}

/**
 * Plays a committed back out from [from], where the gesture left it, to
 * its end. The surfaces carry on at the gesture's [velocity], in progress
 * per second, so a quick swipe keeps its speed, and settle without a jump.
 */
internal suspend fun playOut(from: BackPreview, velocity: Float, onFrame: (BackPreview) -> Unit) {
    val remaining = 1f - from.progress.coerceIn(0f, 1f)
    val start = if (remaining > 0.01f) (velocity / remaining).coerceIn(0f, MAX_EXIT_VELOCITY) else 0f
    animate(0f, 1f, start, BackSpring) { exit, _ -> onFrame(from.copy(exit = exit)) }
}

/** Springs a cancelled gesture's surfaces back from [from] into place, starting at the gesture's [velocity]. */
internal suspend fun springBack(from: BackPreview, velocity: Float, onFrame: (BackPreview) -> Unit) {
    animate(from.progress, 0f, velocity, CancelSpring) { progress, _ -> onFrame(from.copy(progress = progress)) }
}

/** The edge a back without a gesture moves as if from: the start, as the shared axis goes back. */
internal fun startEdge(direction: LayoutDirection): Int =
    if (direction == LayoutDirection.Ltr) BackEventCompat.EDGE_LEFT else BackEventCompat.EDGE_RIGHT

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
    val settled by transition.animateFloat({ BackSpring }, label = "back") { if (it == EnterExitState.Visible) 0f else 1f }
    val leaving = transition.targetState == EnterExitState.PostExit
    val revealed = transition.targetState == EnterExitState.Visible && transition.currentState == EnterExitState.PreEnter
    val moving = leaving || revealed
    // Whether the screen moves with a gesture or a pop is settled as it starts to move.
    val withGesture = remember(moving) { moving && following() }
    val withPop = remember(moving) { moving && !withGesture && popping() }
    val edge = startEdge(LocalLayoutDirection.current)
    val look: () -> BackPreview? = when {
        withGesture -> preview
        withPop -> { { BackPreview(0f, edge, exit = if (leaving) settled else 1f - settled, gesture = false) } }
        else -> NoPreview
    }
    val modifier = when {
        leaving -> Modifier.backPreview(scrim = true, preview = look)
        withGesture -> Modifier.backReveal(preview = look).semantics { hideFromAccessibility() }
        else -> Modifier.backReveal(preview = look)
    }
    Box(modifier, propagateMinConstraints = true) { content() }
}

private val NoPreview: () -> BackPreview? = { null }

/** How back plays out once committed, or without a gesture: quickly, and without overshoot. */
private val BackSpring = spring<Float>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 500f)

private val CancelSpring = spring<Float>(dampingRatio = 0.9f, stiffness = 1400f)

/** The fastest a release carries back on, in play-out per second, which the spring takes without overshoot. */
private const val MAX_EXIT_VELOCITY = 20f
