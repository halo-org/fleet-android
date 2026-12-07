package org.halo.fleet.ui.back

import android.content.ContentResolver
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Back between two views of one place, such as a list section back to
 * Ready or Trace back to chat. These are not pages, so the gesture lifts
 * nothing away: the view showing dims a little as it goes, drawn with
 * [viewBack]. A cancelled gesture brightens it again. A committed one goes
 * back on release, and the view left keeps its dimming as it crossfades
 * to the next.
 */
@Stable
class ViewBackState internal constructor(
    private val scope: CoroutineScope,
    private val resolver: ContentResolver,
    private val settle: FiniteAnimationSpec<Float>,
) {
    /** How opaque the view showing is: 1 at rest, less as a gesture goes on. */
    var alpha by mutableFloatStateOf(1f)
        private set

    /** How many gestures have gone back, so that a view can tell whether one left it. */
    internal var commits by mutableIntStateOf(0)
        private set

    /** How opaque the view the last committed gesture left stays as it fades out. */
    internal var leftAlpha by mutableFloatStateOf(1f)
        private set

    private var settling: Job? = null
    private var animated = true

    internal fun begin() {
        settling?.cancel()
        animated = animationsOn(resolver)
    }

    internal fun move(progress: Float) {
        if (animated) alpha = 1f - (1f - MIN_ALPHA) * FastOutSlowInEasing.transform(progress.coerceIn(0f, 1f))
    }

    internal fun cancel() = brighten()

    internal fun commit(onBack: () -> Unit) {
        settling?.cancel()
        leftAlpha = alpha
        commits++
        alpha = 1f
        onBack()
    }

    private fun brighten() {
        val from = alpha
        if (from == 1f) return
        settling = scope.launch { animate(from, 1f, animationSpec = settle) { value, _ -> alpha = value } }
    }
}

/** Remembers a [ViewBackState]. A cancelled gesture's dimming lifts as fast as views crossfade. */
@Composable
fun rememberViewBackState(): ViewBackState {
    val scope = rememberCoroutineScope()
    val resolver = LocalContext.current.contentResolver
    val settle = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    return remember(scope, resolver, settle) { ViewBackState(scope, resolver, settle) }
}

/** Handles back while [enabled], dimming [state]'s view with the gesture and then calling [onBack]. */
@Composable
fun ViewBackHandler(state: ViewBackState, enabled: Boolean = true, onBack: () -> Unit) {
    val currentOnBack by rememberUpdatedState(onBack)
    PredictiveBackHandler(enabled) { events ->
        state.begin()
        try {
            events.collect { state.move(it.progress) }
        } catch (e: CancellationException) {
            state.cancel()
            throw e
        }
        state.commit { currentOnBack() }
    }
}

/**
 * Dims this view as [state]'s back gesture goes on. A view that a committed
 * gesture left keeps the dimming it had as it fades out, and views shown
 * after it start undimmed.
 */
fun Modifier.viewBack(state: ViewBackState): Modifier = this then ViewBackElement(state)

private data class ViewBackElement(val state: ViewBackState) : ModifierNodeElement<ViewBackNode>() {
    override fun create() = ViewBackNode(state)

    override fun update(node: ViewBackNode) {
        node.update(state)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "viewBack"
    }
}

private class ViewBackNode(initialState: ViewBackState) : Modifier.Node(), LayoutModifierNode {
    // Held as state, which the layer block reads, so that a new one re-runs the block.
    private var state by mutableStateOf(initialState)
    private var shownAfter = commitsOf(initialState)

    fun update(state: ViewBackState) {
        if (state == this.state) return
        shownAfter = commitsOf(state)
        this.state = state
    }

    private fun commitsOf(state: ViewBackState) = Snapshot.withoutReadObservation { state.commits }

    private val layer: GraphicsLayerScope.() -> Unit = {
        val state = state
        alpha = if (state.commits == shownAfter) state.alpha else state.leftAlpha
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) { placeable.placeWithLayer(0, 0, layerBlock = layer) }
    }
}

/** How far a view dims at the end of a back gesture. */
private const val MIN_ALPHA = 0.6f
