package org.halo.fleet.ui.back

import android.content.ContentResolver
import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * A surface that back closes, previewed as the gesture goes: drawn with
 * [backPreview] from [preview]. When the gesture commits the surface plays
 * out and fades, and then back takes effect. Where the surface stays to show
 * what replaces it, [replaces], that fades in; otherwise back must remove the
 * surface. A cancelled gesture springs it back.
 */
@Stable
class BackPreviewState internal constructor(
    private val scope: CoroutineScope,
    private val resolver: ContentResolver,
    private val replaces: Boolean,
) {
    var preview: BackPreview? by mutableStateOf(null)
        private set

    private var settling: Job? = null
    private var committed = false
    private var animated = true
    private var startY = Float.NaN
    private var last: BackPreview? = null

    /** Whether a gesture starting now is followed: not while a committed one plays out, nor after one removed the surface. */
    internal fun begin(): Boolean {
        if (committed) return false
        settling?.cancel()
        animated = animationsOn(resolver)
        startY = Float.NaN
        last = null
        return true
    }

    internal fun move(event: BackEventCompat) {
        if (startY.isNaN()) startY = event.touchY
        if (animated) {
            last = BackPreview(event.progress, event.swipeEdge, event.touchY - startY).also { preview = it }
        }
    }

    internal fun cancel() {
        last?.let { from -> settling = scope.launch { springBack(from) } }
    }

    /** Plays the surface out, then goes back with [onBack]. */
    internal fun commit(onBack: () -> Unit) {
        val from = last
        if (from == null) {
            // Back from a button or key, or with animations off, takes effect at once.
            preview = null
            onBack()
            return
        }
        committed = true
        settling = scope.launch {
            animate(0f, 1f, animationSpec = tween(EXIT_MILLIS, easing = ExitEasing)) { t, _ ->
                preview = from.copy(progress = lerp(from.progress, 1f, t), exit = t)
            }
            onBack()
            if (replaces) {
                committed = false
                animate(1f, 0f, animationSpec = tween(ENTER_MILLIS, easing = LinearOutSlowInEasing)) { exit, _ ->
                    preview = BackPreview(progress = 0f, exit = exit)
                }
                preview = null
            }
        }
    }

    private suspend fun springBack(from: BackPreview) {
        animate(from.progress, 0f, animationSpec = spring(dampingRatio = 0.9f, stiffness = 1400f)) { progress, _ ->
            preview = from.copy(progress = progress)
        }
        preview = null
    }
}

/**
 * Remembers a [BackPreviewState]. Where the surface [replaces] itself, as
 * when back returns a screen to an earlier view, it stays and shows the new
 * view; otherwise back removes it.
 */
@Composable
fun rememberBackPreviewState(replaces: Boolean): BackPreviewState {
    val scope = rememberCoroutineScope()
    val resolver = LocalContext.current.contentResolver
    return remember(scope, resolver, replaces) { BackPreviewState(scope, resolver, replaces) }
}

/** Handles back while [enabled], previewing it on [state]'s surface and then calling [onBack]. */
@Composable
fun BackPreviewHandler(state: BackPreviewState, enabled: Boolean = true, onBack: () -> Unit) {
    val currentOnBack by rememberUpdatedState(onBack)
    PredictiveBackHandler(enabled) { events ->
        val following = state.begin()
        try {
            events.collect { if (following) state.move(it) }
        } catch (e: CancellationException) {
            if (following) state.cancel()
            throw e
        }
        if (following) state.commit { currentOnBack() }
    }
}

/** The system's own easing for a surface leaving after back commits. */
private val ExitEasing = CubicBezierEasing(0.1f, 0.1f, 0f, 1f)

private const val EXIT_MILLIS = 250
private const val ENTER_MILLIS = 200
