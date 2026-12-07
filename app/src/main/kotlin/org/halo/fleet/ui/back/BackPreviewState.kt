package org.halo.fleet.ui.back

import android.content.ContentResolver
import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * A surface that back closes, previewed as the gesture goes: drawn with
 * [backPreview] from [preview]. When the gesture commits the surface
 * carries on from where it was and fades, and then back takes effect. Where
 * back [replaces] the surface's content with what was below, which shows
 * under it with [backReveal] meanwhile, the new content takes its place
 * still; otherwise back must remove the surface. A cancelled gesture springs
 * it back.
 */
@Stable
class BackPreviewState internal constructor(
    private val scope: CoroutineScope,
    private val resolver: ContentResolver,
    private val replaces: Boolean,
    private val startEdge: Int,
) {
    /** The gesture's preview, from its start until back has taken effect or the surface has settled back. */
    var preview: BackPreview? by mutableStateOf(null)
        private set

    /** Whether there is a [preview], which changes far less often than the preview itself. */
    val previewing: Boolean by derivedStateOf { preview != null }

    private var handOver: CompletableDeferred<Unit>? = null

    private var settling: Job? = null
    private var committed = false
    private var animated = true
    private var startY = Float.NaN
    private var last: BackPreview? = null
    private val velocity = GestureVelocity()

    /** Whether a gesture starting now is followed: not while a committed one plays out, nor after one removed the surface. */
    internal fun begin(): Boolean {
        if (committed) return false
        settling?.cancel()
        animated = animationsOn(resolver)
        startY = Float.NaN
        last = null
        velocity.reset()
        return true
    }

    internal fun move(event: BackEventCompat) {
        if (startY.isNaN()) startY = event.touchY
        if (animated) {
            velocity.add(event.progress, event.frameTimeMillis)
            val edge = event.swipeEdge.takeIf { it != BackEventCompat.EDGE_NONE } ?: startEdge
            last = BackPreview(event.progress, edge, event.touchY - startY).also { preview = it }
        }
    }

    internal fun cancel() {
        last?.let { from ->
            settling = scope.launch {
                springBack(from, velocity.current()) { preview = it }
                preview = null
            }
        }
    }

    /** Hears that the content below has taken the surface's place after back, so the preview can end. */
    internal fun handedOver() {
        handOver?.complete(Unit)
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
            playOut(from, velocity.current()) { preview = it }
            if (replaces) {
                // The content below already shows in place: it takes over, and the preview ends once it has.
                val handedOver = CompletableDeferred<Unit>().also { handOver = it }
                onBack()
                repeat(HAND_OVER_FRAMES) { if (!handedOver.isCompleted) withFrameNanos {} }
                handOver = null
                preview = null
                committed = false
            } else {
                onBack()
            }
        }
    }
}

/**
 * Remembers a [BackPreviewState]. Where back [replaces] the surface's
 * content, as when it returns a pane to an earlier screen, the surface stays
 * and shows the new content; otherwise back removes it.
 */
@Composable
fun rememberBackPreviewState(replaces: Boolean): BackPreviewState {
    val scope = rememberCoroutineScope()
    val resolver = LocalContext.current.contentResolver
    val edge = startEdge(LocalLayoutDirection.current)
    return remember(scope, resolver, replaces, edge) { BackPreviewState(scope, resolver, replaces, edge) }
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

/** The most frames a pane waits for the content below to take its place after back, should it never hear. */
private const val HAND_OVER_FRAMES = 30
