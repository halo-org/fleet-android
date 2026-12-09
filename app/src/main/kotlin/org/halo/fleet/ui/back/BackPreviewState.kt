package org.halo.fleet.ui.back

import android.content.ContentResolver
import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalContext
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * A surface that back closes, previewed as the gesture goes: drawn with
 * [backPreview] from [preview]. When the gesture commits the surface
 * carries on from where it was and fades. Where back [replaces] the
 * surface's content with what was below, which shows under it with
 * [backReveal] meanwhile, back takes effect at once, and the new content
 * takes its place still once the surface has played out. Otherwise back
 * must remove the surface, and takes effect once it has played out. A
 * cancelled gesture springs it back.
 */
@Stable
class BackPreviewState internal constructor(
    private val scope: CoroutineScope,
    private val resolver: ContentResolver,
    private val replaces: Boolean,
    private val backAgain: () -> Unit,
) {
    /** The gesture's preview, from its start until back has played out or the surface has settled back. */
    var preview: BackPreview? by mutableStateOf(null)
        private set

    /** Whether there is a [preview], which changes far less often than the preview itself. */
    val previewing: Boolean by derivedStateOf { preview != null }

    /** Whether a gesture holds the surface, from its start until it commits or the surface has settled back. */
    var following by mutableStateOf(false)
        private set

    /** How many gestures the surface has followed, which tells one from the next. */
    var gestures by mutableIntStateOf(0)
        private set

    private var handOver: CompletableDeferred<Unit>? = null

    private var settling: Job? = null
    private var committed = false
    private var pendingBack: (() -> Unit)? = null
    private var animated = true
    private var startY = Float.NaN
    private var last: BackPreview? = null
    private val velocity = GestureVelocity()

    /**
     * How a gesture starting now goes. One that starts while a committed
     * one plays out ends that at once, with the surface gone. Where back
     * replaces the surface's content, the new gesture then goes back again
     * when it commits, as the content below has it. Otherwise the gesture's
     * handler is the surface's, which must stay until the gesture ends, so
     * the first back takes effect then too.
     */
    internal fun begin(): BackGesture {
        if (committed) {
            settling?.cancel()
            preview = (preview ?: last)?.copy(exit = 1f, bounce = 1f)
            if (replaces) return BackGesture.Again
            val back = pendingBack ?: return BackGesture.Ignored
            pendingBack = null
            back()
            return BackGesture.Ignored
        }
        settling?.cancel()
        animated = animationsOn(resolver)
        startY = Float.NaN
        last = null
        velocity.reset()
        following = true
        gestures++
        return BackGesture.Followed
    }

    internal fun move(event: BackEventCompat) {
        if (startY.isNaN()) startY = event.touchY
        if (animated) {
            velocity.add(event.progress, event.frameTimeMillis)
            last = BackPreview(event.progress, event.swipeEdge, drag(startY, event.touchY)).also { preview = it }
        }
    }

    internal fun cancel() {
        val from = last
        if (from == null) {
            following = false
            return
        }
        settling = scope.launch {
            springBack(from, velocity.current()) { preview = it }
            preview = null
            following = false
        }
    }

    /** Hears that the content below has taken the surface's place after back, so the preview can end. */
    internal fun handedOver() {
        handOver?.complete(Unit)
    }

    /**
     * Hears that the surface shows something newer than where back went,
     * as when another screen opens as back plays out. Back has nothing more
     * to play out, and a gesture now starts afresh.
     */
    internal fun superseded() {
        if (!committed || !replaces) return
        settling?.cancel()
        end()
    }

    /** Plays the surface out and goes back with [onBack]: at once where back replaces its content, and otherwise once it has played out. */
    internal fun commit(onBack: () -> Unit) {
        following = false
        val from = last
        if (from == null) {
            // Back from a button or key, or with animations off, takes effect at once.
            preview = null
            onBack()
            return
        }
        committed = true
        if (replaces) {
            val handedOver = CompletableDeferred<Unit>().also { handOver = it }
            onBack()
            settling = scope.launch {
                playOut(from, velocity.currentEased()) { preview = it }
                // The content below takes over in place once the surface has gone from the screen.
                repeat(HAND_OVER_FRAMES) { if (!handedOver.isCompleted) withFrameNanos {} }
                end()
            }
        } else {
            pendingBack = onBack
            settling = scope.launch {
                playOut(from, velocity.currentEased()) { preview = it }
                pendingBack?.also { pendingBack = null }?.invoke()
                committed = false
            }
        }
    }

    /** Goes back for a gesture that started as a committed one played out, as [begin] says: that one ends, and then, where it [committed], back goes again. */
    internal fun again(committed: Boolean) {
        end()
        if (committed) {
            settling = scope.launch {
                // Once the handler of this gesture has finished with it, and handlers know where back went.
                withFrameNanos {}
                backAgain()
            }
        }
    }

    private fun end() {
        handOver = null
        preview = null
        committed = false
        following = false
    }
}

/** How [BackPreviewState] takes a gesture. */
internal enum class BackGesture {
    /** It previews the gesture, and goes back when it commits. */
    Followed,

    /** It ends the gesture before, which it cut short, and goes back again when this one commits. */
    Again,

    /** It does nothing, the surface having gone. */
    Ignored,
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
    // Back again, after back cut short by it has taken effect, goes to whatever handles back then.
    val again = remember { DirectNavigationEventInput() }
    val dispatcher = LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher
    val currentDispatcher by rememberUpdatedState(dispatcher)
    DisposableEffect(dispatcher, again) {
        dispatcher?.addInput(again)
        onDispose { dispatcher?.removeInput(again) }
    }
    return remember(scope, resolver, replaces) {
        BackPreviewState(scope, resolver, replaces, backAgain = { if (currentDispatcher != null) again.backCompleted() })
    }
}

/** Handles back while [enabled], previewing it on [state]'s surface and then calling [onBack]. */
@Composable
fun BackPreviewHandler(state: BackPreviewState, enabled: Boolean = true, onBack: () -> Unit) {
    val currentOnBack by rememberUpdatedState(onBack)
    PredictiveBackHandler(enabled) { events ->
        val gesture = state.begin()
        try {
            events.collect { if (gesture == BackGesture.Followed) state.move(it) }
        } catch (e: CancellationException) {
            when (gesture) {
                BackGesture.Followed -> state.cancel()
                BackGesture.Again -> state.again(committed = false)
                BackGesture.Ignored -> Unit
            }
            throw e
        }
        when (gesture) {
            BackGesture.Followed -> state.commit { currentOnBack() }
            BackGesture.Again -> state.again(committed = true)
            BackGesture.Ignored -> Unit
        }
    }
}

/** The most frames a pane waits after back has played out for the content below to take its place, should it never hear. */
private const val HAND_OVER_FRAMES = 30
