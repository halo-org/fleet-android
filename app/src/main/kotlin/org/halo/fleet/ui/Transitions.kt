package org.halo.fleet.ui

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.AnimationVector
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.TwoWayConverter
import androidx.compose.animation.core.VectorizedFiniteAnimationSpec
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/**
 * Material's transitions between screens and views, timed by the theme's
 * motion scheme. Between screens the old content fades out before the new
 * one fades in, so the two never show through each other; views switched
 * in place simply crossfade. The system's remove-animations setting makes
 * them instant.
 */
@Immutable
class Transitions internal constructor(private val motion: MotionScheme, private val towardEnd: Int) {

    /**
     * Shared axis on x, for moving through a hierarchy. Going [forward], the
     * new screen slides in a short way from the end side as the old one
     * slides toward the start; going back, both move the other way.
     */
    fun sharedAxisX(forward: Boolean): ContentTransform {
        val shift = if (forward) towardEnd else -towardEnd
        return ContentTransform(
            slideInHorizontally(motion.defaultSpatialSpec()) { shift } + fadeIn(motion.defaultEffectsSpec<Float>().after(OUTGOING_FADE_MILLIS)),
            slideOutHorizontally(motion.defaultSpatialSpec()) { -shift } + fadeOut(motion.fastEffectsSpec()),
        )
    }

    /**
     * Fade through, between places that are not one inside the other: the
     * old one fades out, then the new one fades in as it grows to full size.
     */
    fun fadeThrough(): ContentTransform = ContentTransform(
        fadeIn(motion.defaultEffectsSpec<Float>().after(OUTGOING_FADE_MILLIS)) +
            scaleIn(motion.defaultSpatialSpec<Float>().after(OUTGOING_FADE_MILLIS), initialScale = FADE_THROUGH_SCALE),
        fadeOut(motion.fastEffectsSpec()),
    )

    /**
     * A short crossfade, for switching views in place, such as the list's
     * sections or chat and Trace, where nothing moves or grows.
     */
    fun crossfade(): ContentTransform = ContentTransform(fadeIn(motion.fastEffectsSpec()), fadeOut(motion.fastEffectsSpec()))

    companion object {
        /** No transition, where something else already shows the change, such as a back gesture's preview. */
        val None = ContentTransform(EnterTransition.None, ExitTransition.None)
    }
}

/** The [Transitions] for the theme, the density and the layout direction. */
@Composable
fun rememberTransitions(): Transitions {
    val motion = MaterialTheme.motionScheme
    val distance = with(LocalDensity.current) { SHARED_AXIS_DISTANCE.roundToPx() }
    val direction = LocalLayoutDirection.current
    return remember(motion, distance, direction) {
        Transitions(motion, if (direction == LayoutDirection.Ltr) distance else -distance)
    }
}

/** This animation, started [delayMillis] later. */
private fun <T> FiniteAnimationSpec<T>.after(delayMillis: Int): FiniteAnimationSpec<T> = Delayed(this, delayMillis * 1_000_000L)

private class Delayed<T>(private val spec: FiniteAnimationSpec<T>, private val delayNanos: Long) : FiniteAnimationSpec<T> {
    override fun <V : AnimationVector> vectorize(converter: TwoWayConverter<T, V>): VectorizedFiniteAnimationSpec<V> =
        DelayedVector(spec.vectorize(converter), delayNanos)

    override fun equals(other: Any?): Boolean = other is Delayed<*> && other.spec == spec && other.delayNanos == delayNanos

    override fun hashCode(): Int = spec.hashCode() * 31 + delayNanos.hashCode()
}

private class DelayedVector<V : AnimationVector>(private val spec: VectorizedFiniteAnimationSpec<V>, private val delayNanos: Long) :
    VectorizedFiniteAnimationSpec<V> {
    override fun getValueFromNanos(playTimeNanos: Long, initialValue: V, targetValue: V, initialVelocity: V): V =
        if (playTimeNanos < delayNanos) initialValue else spec.getValueFromNanos(playTimeNanos - delayNanos, initialValue, targetValue, initialVelocity)

    override fun getVelocityFromNanos(playTimeNanos: Long, initialValue: V, targetValue: V, initialVelocity: V): V =
        if (playTimeNanos < delayNanos) {
            initialVelocity
        } else {
            spec.getVelocityFromNanos(playTimeNanos - delayNanos, initialValue, targetValue, initialVelocity)
        }

    override fun getDurationNanos(initialValue: V, targetValue: V, initialVelocity: V): Long =
        delayNanos + spec.getDurationNanos(initialValue, targetValue, initialVelocity)
}

/** How long the old content takes to fade out, before the new content starts to fade in. */
private const val OUTGOING_FADE_MILLIS = 90

/** How far a screen slides along the shared axis. */
private val SHARED_AXIS_DISTANCE = 30.dp

/** How large new content starts as it fades through. */
private const val FADE_THROUGH_SCALE = 0.92f
