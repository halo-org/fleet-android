package org.halo.fleet.ui.back

import android.content.ContentResolver
import androidx.activity.BackEventCompat
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavEntryDecorator
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.scene.NavigationBackHandler
import androidx.navigation3.scene.Scene
import androidx.navigation3.scene.SceneDecoratorStrategy
import androidx.navigation3.scene.SceneDecoratorStrategyScope
import androidx.navigation3.scene.SceneStrategy
import androidx.navigation3.scene.rememberNavigationEventState
import androidx.navigation3.scene.rememberSceneState
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import androidx.navigation3.ui.NavDisplay
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventTransitionState
import androidx.navigationevent.compose.NavigationEventState

/**
 * A [NavDisplay] whose back gesture lifts the current screen off the one
 * below, as Android's predictive back design has it, instead of shrinking it
 * toward the middle. The screen below stays still. When the gesture commits
 * the screen carries on and fades away; when cancelled it settles back.
 * Other changes of scene use [transitionSpec], or [popTransitionSpec] for
 * back without a gesture.
 */
@Composable
fun <T : Any> BackPreviewNavDisplay(
    backStack: List<T>,
    onBack: () -> Unit,
    entryDecorators: List<NavEntryDecorator<T>>,
    sceneStrategies: List<SceneStrategy<T>>,
    transitionSpec: AnimatedContentTransitionScope<Scene<T>>.() -> ContentTransform,
    popTransitionSpec: AnimatedContentTransitionScope<Scene<T>>.() -> ContentTransform,
    modifier: Modifier = Modifier,
    entryProvider: (T) -> NavEntry<T>,
) {
    val entries = rememberDecoratedNavEntries(backStack, entryDecorators, entryProvider)
    val gesture = remember { SceneGesture() }
    val decorators = remember(gesture) { listOf(BackPreviewSceneDecorator<T>(gesture)) }
    val sceneState = rememberSceneState(entries, sceneStrategies, decorators, onBack = onBack)
    val navigationEventState = rememberNavigationEventState(sceneState)
    NavigationBackHandler(sceneState, navigationEventState, onBackCompleted = onBack)
    val resolver = LocalContext.current.contentResolver
    LaunchedEffect(gesture, navigationEventState, resolver) { gesture.follow(navigationEventState, resolver) }
    NavDisplay(
        sceneState = sceneState,
        navigationEventState = navigationEventState,
        modifier = modifier,
        transitionSpec = transitionSpec,
        popTransitionSpec = popTransitionSpec,
        // The screen below shows as it is, and the leaving screen draws its own preview.
        predictivePopTransitionSpec = { ContentTransform(EnterTransition.None, ExitTransition.KeepUntilTransitionsFinished) },
    )
}

/** The back gesture NavDisplay follows, kept after it ends for the screen still leaving. */
@Stable
private class SceneGesture {
    private var state: NavigationEventState<*>? by mutableStateOf(null)
    private var animated by mutableStateOf(true)
    private var progress by mutableFloatStateOf(0f)
    private var edge by mutableIntStateOf(BackEventCompat.EDGE_NONE)
    private var startY by mutableFloatStateOf(0f)
    private var dragY by mutableFloatStateOf(0f)

    val inProgress: Boolean
        get() = state?.transitionState is NavigationEventTransitionState.InProgress

    suspend fun follow(state: NavigationEventState<*>, resolver: ContentResolver) {
        this.state = state
        var following = false
        snapshotFlow { state.transitionState }.collect { transition ->
            if (transition !is NavigationEventTransitionState.InProgress) {
                following = false
                return@collect
            }
            val event = transition.latestEvent
            if (!following) {
                following = true
                animated = animationsOn(resolver)
                startY = event.touchY
            }
            progress = event.progress
            edge = event.swipeEdge.toBackEdge()
            dragY = event.touchY - startY
        }
    }

    /**
     * The preview of a leaving screen [leaving] of the way through its
     * transition, which during the gesture is the gesture's progress.
     * After a commit the rest of the transition fades the screen away.
     */
    fun preview(leaving: Float): BackPreview? {
        if (!animated) return null
        val exit = if (inProgress || progress >= 1f) 0f else ((leaving - progress) / (1f - progress)).coerceIn(0f, 1f)
        return BackPreview(leaving, edge, dragY, exit)
    }
}

private fun Int.toBackEdge(): Int = when (this) {
    NavigationEvent.EDGE_LEFT -> BackEventCompat.EDGE_LEFT
    NavigationEvent.EDGE_RIGHT -> BackEventCompat.EDGE_RIGHT
    else -> BackEventCompat.EDGE_NONE
}

private class BackPreviewSceneDecorator<T : Any>(private val gesture: SceneGesture) : SceneDecoratorStrategy<T> {
    override fun SceneDecoratorStrategyScope<T>.decorateScene(scene: Scene<T>): Scene<T> = PreviewedScene(scene, gesture)
}

private class PreviewedScene<T : Any>(private val scene: Scene<T>, private val gesture: SceneGesture) : Scene<T> by scene {
    override val content: @Composable () -> Unit = { LeavingScene(gesture, scene.content) }

    override fun equals(other: Any?): Boolean = other is PreviewedScene<*> && other.scene == scene && other.gesture === gesture

    override fun hashCode(): Int = scene.hashCode()
}

/** A scene that a back gesture previews leaving, while it does. */
@Composable
private fun LeavingScene(gesture: SceneGesture, content: @Composable () -> Unit) {
    val transition = LocalNavAnimatedContentScope.current.transition
    // How far through its transition the scene is, which NavDisplay seeks with the gesture and then plays out.
    val leaving = transition.animateFloat({ tween(SCENE_MILLIS, easing = LinearEasing) }, label = "leaving") {
        if (it == EnterExitState.PostExit) 1f else 0f
    }
    val exiting = transition.targetState == EnterExitState.PostExit
    val previewed = remember(exiting) { exiting && gesture.inProgress }
    Box(Modifier.backPreview(scrim = true) { if (previewed) gesture.preview(leaving.value) else null }, propagateMinConstraints = true) {
        content()
    }
}

/**
 * How long a scene's transition lasts in all. After a gesture commits the
 * rest of it plays out, so a screen let go of halfway takes half of it.
 */
private const val SCENE_MILLIS = 500
