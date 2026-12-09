package org.halo.fleet.ui.back

import android.os.SystemClock
import androidx.activity.BackEventCompat
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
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
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.input.pointer.util.VelocityTracker1D
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.util.lerp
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

/** Plays back without a gesture out from the start, as [BackScreen] plays a pop. */
internal suspend fun popOut(onFrame: (BackPreview) -> Unit) {
    animate(0f, 1f, animationSpec = PopTween) { exit, _ -> onFrame(BackPreview(0f, exit = exit)) }
}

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

/** The part a screen plays in back between screens. */
internal enum class BackPart {
    /** Closed by the gesture in progress, or by the last one, which went back. */
    Leaving,

    /** Revealed by the gesture in progress. */
    Revealed,

    /** Revealed by the last gesture, which went back: in place. */
    Returned,
}

/**
 * A screen of an AnimatedContent drawn as back moves between screens.
 * While a back gesture moves it, as its [part] says, it has the gesture's
 * [preview], and a revealed screen stays hidden from accessibility
 * services until back has taken effect. A gesture can take over screens
 * that are still moving, as one that opens: the opening screen carries on
 * into the gesture's look, and the one it covered returns to sit set back
 * under it. When [popping], a back without a gesture, the screen plays out
 * the same way from the start, while the transition, which should use
 * [backTransform], keeps it until back has played out. Touches pass through
 * a screen back takes away to the one below. The screen carries on from
 * where back left it should back stop moving it before it has played out:
 * opened again, it returns to its place, and still leaving, as when another
 * screen opens over it, it goes on out quickly. Pages the screen opens over
 * the whole window show with [WindowPages].
 */
@Composable
internal fun AnimatedVisibilityScope.BackScreen(
    part: () -> BackPart?,
    popping: () -> Boolean,
    preview: () -> BackPreview?,
    reopened: () -> Boolean = NotReopened,
    content: @Composable () -> Unit,
) {
    val composedPart = part()
    // Until the screen recomposes for a part it starts to play, it draws no preview for the part it played.
    val preview: () -> BackPreview? = remember(composedPart, part, preview) { { if (part() == composedPart) preview() else null } }
    val part = composedPart
    val leaving = transition.targetState == EnterExitState.PostExit && !reopened()
    val revealed = transition.targetState == EnterExitState.Visible && transition.currentState == EnterExitState.PreEnter
    // Whether the screen moves with a pop, rather than a gesture, is settled as it starts to move, or turns, as when back comes again.
    val withPop = remember(leaving, revealed) { (leaving || revealed) && part == null && popping() }
    // Back keeps the transition, and so the screen leaving, going while it plays out; other transitions take no longer than their own.
    transition.animateFloat({ if (withPop || part != null) PopTween else snap() }, label = "back") { if (it == EnterExitState.Visible) 0f else 1f }
    // A pop plays out from where the screen is as it starts, which a back cut short by another leaves in place.
    val popped = remember(leaving, revealed) { Animatable(0f) }
    if (withPop && part == null) LaunchedEffect(popped) { popped.animateTo(1f, PopTween) }
    // Where back last drew the screen leaving, to carry on from should back stop moving it.
    val drawn = remember { DrawnLeaving() }
    val carried = remember(leaving, part, withPop) { if (part == null && !withPop) drawn.takeOver(leaving) else null }
    val scrim = if (isSystemInDarkTheme()) DARK_SCRIM else LIGHT_SCRIM
    val modifier = when (part) {
        BackPart.Leaving -> Modifier.backPreview(scrim = scrim, preview = drawn.recording(preview))
        BackPart.Revealed -> {
            // A screen still in view when the gesture took it over, as one an opening screen was covering, moves to where it waits.
            val inView = remember { transition.currentState == EnterExitState.Visible }
            val spec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
            val setBack = remember { Animatable(if (inView) 0f else 1f) }
            LaunchedEffect(setBack) { setBack.animateTo(1f, spec) }
            Modifier.backReveal { preview()?.let { if (setBack.value < 1f) it.copy(setBack = setBack.value) else it } }
                .semantics { hideFromAccessibility() }
        }
        BackPart.Returned -> Modifier.backReveal(preview = NoPreview)
        null -> when {
            carried != null && carried.drawn -> {
                LaunchedEffect(carried) { carried.play() }
                Modifier.backPreview(scrim = scrim, preview = drawn.recording(carried::look))
            }
            withPop && leaving -> Modifier.backPreview(scrim = scrim, preview = drawn.recording { BackPreview(0f, exit = popped.value) })
            withPop -> Modifier.backReveal { BackPreview(0f, exit = popped.value) }
            leaving -> Modifier.backPreview(scrim = scrim, preview = NoPreview)
            else -> Modifier.backReveal(preview = NoPreview)
        }
    }
    val moved: () -> Boolean = when {
        part == BackPart.Leaving || part == BackPart.Revealed -> { { preview() != null } }
        carried != null && carried.drawn -> carried::moving
        part == null && withPop -> Moving
        else -> Still
    }
    val closing = leaving && (withPop || part == BackPart.Leaving || carried != null)
    TouchesPassing(closing, modifier) { UnfocusedWhile(moved) { WindowPages(content) } }
}

/** Where back last drew a screen leaving, until something carries on from there. */
private class DrawnLeaving {
    private var look: BackPreview? = null

    /**
     * [preview], noting each look it gives. Where it gives none, as when
     * back stops moving the screen before the screen has recomposed for
     * that, the screen stays where it was drawn last.
     */
    fun recording(preview: () -> BackPreview?): () -> BackPreview? = { preview()?.also { look = it } ?: look }

    /**
     * The motion that carries on from the look last drawn, if it is away
     * from rest: on out where the screen is still [leaving], and otherwise
     * back to its place.
     */
    fun takeOver(leaving: Boolean): CarriedOn? {
        val from = look?.takeIf { it.progress > 0f || it.exit > 0f }
        look = null
        return from?.let { CarriedOn(it, leaving) }
    }
}

/**
 * A screen back stopped moving part way, which carries on from [from]: on
 * out where [leaving], where it stays gone, and otherwise back to its
 * place, where it is drawn as usual again.
 */
private class CarriedOn(private val from: BackPreview, val leaving: Boolean) {
    private val played = Animatable(0f)

    /** Whether the screen is still drawn with [look]. */
    var drawn by mutableStateOf(true)
        private set

    fun look(): BackPreview = if (leaving) from.copy(exit = lerp(from.exit, 1f, played.value)) else from.copy(returned = played.value)

    fun moving(): Boolean = played.value < 1f

    suspend fun play() {
        played.animateTo(1f, if (leaving) CarryOutTween else ReturnTween)
        drawn = leaving
    }
}

/**
 * [content] drawn with [modifier], while touches pass through it to what
 * is below where it is [passing]. It is then drawn from a copy, as what is
 * clipped away is not touched, and hidden from accessibility services.
 */
@Composable
private fun TouchesPassing(passing: Boolean, modifier: Modifier, content: @Composable () -> Unit) {
    val copy = rememberGraphicsLayer()
    val drawn = if (passing) modifier.drawWithContent { drawContent(); drawLayer(copy) }.semantics { hideFromAccessibility() } else modifier
    Box(drawn, propagateMinConstraints = true) {
        val untouchable = if (passing) {
            Modifier
                .graphicsLayer {
                    clip = true
                    shape = NoArea
                }
                .drawWithContent { copy.record { this@drawWithContent.drawContent() } }
        } else {
            Modifier
        }
        Box(untouchable, propagateMinConstraints = true) { content() }
    }
}

/** A shape with no area, which nothing touches. */
private val NoArea = GenericShape { _, _ -> }

/**
 * [content], whose window counts as out of focus while back [moved] it:
 * text fields keep focus and the keyboard, but hide their cursor and
 * handles. The handles are windows of their own, which cannot follow the
 * screen as back scales and moves it, and would blink in and out as it
 * does.
 */
@Composable
private fun UnfocusedWhile(moved: () -> Boolean, content: @Composable () -> Unit) {
    val window = LocalWindowInfo.current
    val currentMoved by rememberUpdatedState(moved)
    val shown = remember(window) {
        val moving = derivedStateOf { currentMoved() }
        object : WindowInfo {
            override val isWindowFocused get() = window.isWindowFocused && !moving.value
            override val keyboardModifiers get() = window.keyboardModifiers
            override val containerSize get() = window.containerSize
            override val containerDpSize get() = window.containerDpSize
        }
    }
    CompositionLocalProvider(LocalWindowInfo provides shown, content = content)
}

private val NotReopened: () -> Boolean = { false }
private val Moving: () -> Boolean = { true }
private val Still: () -> Boolean = { false }

private val NoPreview: () -> BackPreview? = { null }

/** How long a committed back plays out, as Android's default cross-activity animation does. */
private const val POST_COMMIT_MILLIS = 450
private const val POST_COMMIT_NANOS = POST_COMMIT_MILLIS * 1_000_000L

/** How long a screen still leaving takes to go once back no longer moves it, and how long one opened again takes to return. */
private val CarryOutTween = tween<Float>(150, easing = LinearEasing)
private val ReturnTween = tween<Float>(350, easing = FastOutSlowInEasing)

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
