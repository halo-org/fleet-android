package org.halo.fleet.ui.back

import android.content.ContentResolver
import androidx.activity.BackEventCompat
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.util.lerp
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavEntryDecorator
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.scene.Scene
import androidx.navigation3.scene.SceneDecoratorStrategy
import androidx.navigation3.scene.SceneDecoratorStrategyScope
import androidx.navigation3.scene.SceneState
import androidx.navigation3.scene.SceneStrategy
import androidx.navigation3.scene.rememberNavigationEventState
import androidx.navigation3.scene.rememberSceneState
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import androidx.navigation3.ui.NavDisplay
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventTransitionState
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.NavigationEventState
import androidx.navigationevent.compose.rememberNavigationEventDispatcherOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * A [NavDisplay] whose back follows Android's predictive back design
 * rather than Navigation 3's default, which shrinks the screen evenly toward
 * the middle. The gesture lifts the current screen off the one below, which
 * shows set back a little under a scrim. When the gesture commits, both
 * carry on from where it left them: the leaving screen fades as it goes and
 * the one below settles into place. When cancelled they spring back. Back
 * without a gesture plays the same way from the start. Other changes of
 * scene use [transitionSpec].
 *
 * NavDisplay plays a committed gesture out by finishing its transition from
 * where the gesture left it, which leaves nothing to play after a long
 * swipe. So NavDisplay follows the gesture through a dispatcher of its own,
 * which holds the gesture in progress until back has played out.
 */
@Composable
fun <T : Any> BackPreviewNavDisplay(
    backStack: List<T>,
    onBack: () -> Unit,
    entryDecorators: List<NavEntryDecorator<T>>,
    sceneStrategies: List<SceneStrategy<T>>,
    transitionSpec: AnimatedContentTransitionScope<Scene<T>>.() -> ContentTransform,
    modifier: Modifier = Modifier,
    entryProvider: (T) -> NavEntry<T>,
) {
    val entries = rememberDecoratedNavEntries(backStack, entryDecorators, entryProvider)
    val scope = rememberCoroutineScope()
    val resolver = LocalContext.current.contentResolver
    val currentBackStack by rememberUpdatedState(backStack)
    val currentOnBack by rememberUpdatedState(onBack)
    val latestScenes = remember { mutableStateOf<SceneState<T>?>(null) }
    // Back again while one plays out is passed on once the screens show where the first went.
    val again = remember { DirectNavigationEventInput() }
    val back = remember(scope, resolver) {
        SceneBack(
            scope = scope,
            resolver = resolver,
            // Back returns to the entries before the current scene, as Navigation 3's own handler does.
            destination = { currentBackStack.take(latestScenes.value?.currentScene?.previousEntries?.size ?: currentBackStack.size) },
            goBack = { to ->
                // The back stack may have changed while back played out: it goes back only where it still can.
                val stack = currentBackStack
                if (to.isNotEmpty() && stack.size > to.size && stack.take(to.size) == to) repeat(stack.size - to.size) { currentOnBack() }
            },
            again = { again.backCompleted() },
        )
    }
    back.startEdge = startEdge(LocalLayoutDirection.current)
    val decorators = remember(back) { listOf(BackPreviewSceneDecorator<T>(back)) }
    val scenes = rememberSceneState(entries, sceneStrategies, decorators, onBack = onBack)
    latestScenes.value = scenes
    val keys = scenes.entries.map { it.contentKey }
    back.popping = remember(keys) { back.popped(keys) }

    val systemBack = rememberNavigationEventState(scenes)
    NavigationBackHandler(
        state = systemBack,
        isBackEnabled = scenes.currentScene.previousEntries.isNotEmpty(),
        onBackCancelled = back::cancel,
        onBackCompleted = back::complete,
    )
    LaunchedEffect(back, systemBack) { back.follow(systemBack) }
    val dispatcher = LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher
    DisposableEffect(dispatcher, again) {
        dispatcher?.addInput(again)
        onDispose { dispatcher?.removeInput(again) }
    }

    val shownBack = rememberNavigationEventState(scenes)
    val shownOwner = rememberNavigationEventDispatcherOwner(parent = null)
    CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides shownOwner) {
        NavigationBackHandler(shownBack, onBackCompleted = {})
    }
    DisposableEffect(shownOwner, back) {
        shownOwner.navigationEventDispatcher.addInput(back.input)
        onDispose { shownOwner.navigationEventDispatcher.removeInput(back.input) }
    }
    NavDisplay(
        sceneState = scenes,
        navigationEventState = shownBack,
        modifier = modifier,
        transitionSpec = transitionSpec,
        popTransitionSpec = { backTransform() },
        predictivePopTransitionSpec = { backTransform() },
    )
}

/**
 * Back between NavDisplay's scenes: the system's gesture, which [input]
 * passes on to NavDisplay and holds in progress until back has played out,
 * and the [preview] the scenes are drawn with meanwhile. Once it has, back
 * goes to [destination], the back stack as it was to become, with [goBack].
 * Back again while one plays out ends that at once and goes [again].
 */
@Stable
private class SceneBack(
    private val scope: CoroutineScope,
    private val resolver: ContentResolver,
    private val destination: () -> List<Any>,
    private val goBack: (List<Any>) -> Unit,
    private val again: () -> Unit,
) {
    val input = DirectNavigationEventInput()

    /** The gesture's preview, kept after back has played out for the screen still leaving. */
    var preview: BackPreview? by mutableStateOf(null)
        private set

    /** Whether a gesture holds NavDisplay's scenes, from its start until back has played out or they have settled back. */
    var following by mutableStateOf(false)
        private set

    /** Whether the last change of entries went back without a gesture. */
    var popping = false

    /** The edge back without one moves as if from, which a gesture that starts at no edge moves from too. */
    var startEdge = BackEventCompat.EDGE_LEFT

    private var keys: List<Any>? = null
    private var tracking = false
    private var startY = 0f
    private var last: NavigationEvent? = null
    private val velocity = GestureVelocity()
    private var playing: Job? = null
    private var ending: (() -> Unit)? = null

    /** Whether entries with content [keys] are an earlier part of the last ones, as NavDisplay judges a pop. */
    fun popped(keys: List<Any>): Boolean {
        val before = this.keys
        this.keys = keys
        return before != null && keys.isNotEmpty() && keys.size < before.size && before.subList(0, keys.size) == keys
    }

    suspend fun follow(system: NavigationEventState<*>) {
        snapshotFlow { system.transitionState }.collect { transition ->
            if (transition is NavigationEventTransitionState.InProgress) {
                if (!tracking) begin(transition.latestEvent)
                if (following) move(transition.latestEvent)
            }
        }
    }

    private fun begin(event: NavigationEvent) {
        endNow()
        tracking = true
        startY = event.touchY
        velocity.reset()
        if (!animationsOn(resolver)) return
        following = true
        last = event
        preview = BackPreview(event.progress, edge(event))
        input.backStarted(event)
    }

    private fun move(event: NavigationEvent) {
        velocity.add(event.progress, event.frameTimeMillis)
        last = event
        preview = BackPreview(event.progress, edge(event), event.touchY - startY)
        input.backProgressed(event)
    }

    private fun edge(event: NavigationEvent): Int = event.swipeEdge.toBackEdge().takeIf { it != BackEventCompat.EDGE_NONE } ?: startEdge

    fun cancel() {
        if (!tracking) return
        tracking = false
        val from = preview?.takeIf { following } ?: return
        play(
            ending = {
                input.backCancelled()
                following = false
                preview = null
            },
        ) { springBack(from, velocity.current()) { preview = it } }
    }

    /** Plays a committed gesture out, then goes back. Back without a gesture goes at once, and NavDisplay plays it. */
    fun complete() {
        val wasTracking = tracking
        tracking = false
        val from = preview?.takeIf { following && wasTracking }
        val event = last
        when {
            from != null && event != null -> {
                val to = destination()
                play(
                    ending = {
                        input.backCompleted()
                        following = false
                        goBack(to)
                    },
                ) {
                    playOut(from, velocity.current()) {
                        preview = it
                        val progress = lerp(from.progress, 1f, it.exit).coerceIn(0f, 1f)
                        input.backProgressed(NavigationEvent(event.swipeEdge, progress, event.touchX, event.touchY))
                    }
                }
            }
            ending != null -> {
                endNow()
                scope.launch {
                    // Once the screens have recomposed where the first back went, and handlers know it.
                    repeat(2) { withFrameNanos {} }
                    again()
                }
            }
            else -> goBack(destination())
        }
    }

    /** Runs [motion] and then [ending], or [ending] at once when another back cuts in. */
    private fun play(ending: () -> Unit, motion: suspend () -> Unit) {
        endNow()
        this.ending = ending
        playing = scope.launch {
            motion()
            endNow()
        }
    }

    private fun endNow() {
        playing?.cancel()
        playing = null
        ending?.also { ending = null }?.invoke()
    }
}

private fun Int.toBackEdge(): Int = when (this) {
    NavigationEvent.EDGE_LEFT -> BackEventCompat.EDGE_LEFT
    NavigationEvent.EDGE_RIGHT -> BackEventCompat.EDGE_RIGHT
    else -> BackEventCompat.EDGE_NONE
}

private class BackPreviewSceneDecorator<T : Any>(private val back: SceneBack) : SceneDecoratorStrategy<T> {
    override fun SceneDecoratorStrategyScope<T>.decorateScene(scene: Scene<T>): Scene<T> = PreviewedScene(scene, back)
}

private class PreviewedScene<T : Any>(private val scene: Scene<T>, private val back: SceneBack) : Scene<T> by scene {
    override val content: @Composable () -> Unit = {
        with(LocalNavAnimatedContentScope.current) {
            BackScreen(following = { back.following }, popping = { back.popping }, preview = { back.preview }, content = scene.content)
        }
    }

    override fun equals(other: Any?): Boolean = other is PreviewedScene<*> && other.scene == scene && other.back === back

    override fun hashCode(): Int = scene.hashCode()
}
