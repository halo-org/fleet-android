package org.halo.fleet.ui.back

import android.content.ContentResolver
import androidx.activity.BackEventCompat
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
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
import kotlin.reflect.KClass

/**
 * A [NavDisplay] whose back looks like the system's default back between
 * activities rather than Navigation 3's default, which shrinks the screen
 * evenly toward the middle. The gesture lifts the current screen off the
 * one below, which waits to the left under a scrim. When the gesture
 * commits, both carry on from where it left them: the leaving screen moves
 * on and fades as the one below slides into place. When cancelled they
 * spring back. Back without a gesture plays the same way from the start.
 * Other changes of scene use [transitionSpec].
 *
 * NavDisplay plays a committed gesture out by finishing its transition from
 * where the gesture left it, which leaves nothing to play after a long
 * swipe. So NavDisplay follows the gesture through a dispatcher of its own,
 * which holds the gesture in progress until back has played out. Screens
 * read the top of the back stack from [LocalBackStackTop], which is where
 * back goes from the moment it commits.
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
    val gestureScenes = remember {
        derivedStateOf {
            latestScenes.value?.let { scenes ->
                GestureScenes(leaving = SceneId(scenes.currentScene), revealed = scenes.previousScenes.lastOrNull()?.let(::SceneId))
            }
        }
    }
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
            scenes = { gestureScenes.value },
        )
    }
    val decorators = remember(back) { listOf(BackPreviewSceneDecorator<T>(back)) }
    val scenes = rememberSceneState(entries, sceneStrategies, decorators, onBack = onBack)
    latestScenes.value = scenes
    val keys = scenes.entries.map { it.contentKey }
    back.popping = remember(keys) { back.popped(keys) }
    LaunchedEffect(back, keys) { back.supersede() }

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
    val returning = back.returning?.takeIf { backStack.size > it.size && backStack.take(it.size) == it }
    CompositionLocalProvider(LocalBackStackTop provides (returning ?: backStack).lastOrNull()) {
        NavDisplay(
            sceneState = scenes,
            navigationEventState = shownBack,
            modifier = modifier,
            transitionSpec = transitionSpec,
            popTransitionSpec = { backTransform() },
            predictivePopTransitionSpec = { backTransform() },
        )
    }
}

/**
 * The entry on top of the back stack as navigation has it: the last one,
 * or from the moment back commits, the one it returns to, while the screen
 * it closes still plays out. Back reaches that screen's own handlers, such
 * as a sheet's, first.
 */
val LocalBackStackTop = compositionLocalOf<Any?> { null }

/**
 * Back between NavDisplay's scenes: the system's gesture, which [input]
 * passes on to NavDisplay and holds in progress until back has played out,
 * and the part each scene plays meanwhile, the current [scenes]' one
 * leaving and the other revealed, with the preview they are drawn with.
 * Once back has played out, it goes to [destination], the back stack as it
 * was to become, with [goBack]. Back again while one plays out ends that at
 * once and goes [again].
 *
 * The parts are the scenes' own rather than the transition's: a gesture can
 * start while NavDisplay is still moving between scenes, as when one has
 * just opened, and that leaves its transition between them part way.
 */
@Stable
private class SceneBack(
    private val scope: CoroutineScope,
    private val resolver: ContentResolver,
    private val destination: () -> List<Any>,
    private val goBack: (List<Any>) -> Unit,
    private val again: () -> Unit,
    private val scenes: () -> GestureScenes?,
) {
    val input = DirectNavigationEventInput()

    /** The gesture's preview. */
    private var preview: BackPreview? by mutableStateOf(null)

    /** The scenes the gesture moves, as they were when it started. */
    private var held: GestureScenes? by mutableStateOf(null)

    /** The scenes the last gesture that went back moved, and where it left them, until the one it closed has gone. */
    private var departed: Departed? by mutableStateOf(null)

    /** Whether a gesture holds NavDisplay's scenes, from its start until back has played out or they have settled back. */
    var following by mutableStateOf(false)
        private set

    /** The back stack a committed gesture returns to, while back plays out. */
    var returning: List<Any>? by mutableStateOf(null)
        private set

    /** Whether the last change of entries went back without a gesture. */
    var popping = false

    private var keys: List<Any>? = null
    private var tracking = false
    private var startY = 0f
    private var last: NavigationEvent? = null
    private val velocity = GestureVelocity()
    private var playing: Job? = null
    private var ending: (() -> Unit)? = null
    private var endingGoesBack = false
    private var starting: Job? = null

    /** Whether entries with content [keys] are an earlier part of the last ones, as NavDisplay judges a pop. */
    fun popped(keys: List<Any>): Boolean {
        val before = this.keys
        this.keys = keys
        return before != null && keys.isNotEmpty() && keys.size < before.size && before.subList(0, keys.size) == keys
    }

    /** The part the scene [id] plays in back: in the gesture in progress, or the last that went back. */
    fun part(id: SceneId): BackPart? {
        if (following) {
            held?.let {
                if (it.leaving == id) return BackPart.Leaving
                if (it.revealed == id) return BackPart.Revealed
            }
        }
        // The scene it closed stays gone, should it not have been opened again, and the one it revealed in place while it shows.
        val shows = scenes()?.leaving
        return departed?.scenes?.let {
            when (id) {
                it.leaving -> BackPart.Leaving.takeIf { id != shows }
                it.revealed -> BackPart.Returned.takeIf { id == shows }
                else -> null
            }
        }
    }

    /** The preview the scene [id] is drawn with for its [part]. */
    fun preview(id: SceneId): BackPreview? {
        if (following && held?.let { it.leaving == id || it.revealed == id } == true) return preview
        return departed?.takeIf { it.scenes.leaving == id }?.preview
    }

    /**
     * Lets a gesture go when the back stack has changed under it, other
     * than by going back, so that NavDisplay moves to where the stack is.
     * The scene it was closing goes at once.
     */
    fun supersede() {
        if (!following) return
        playing?.cancel()
        playing = null
        ending = null
        departed = held?.let { Departed(it, preview?.copy(exit = 1f, bounce = 1f)) }
        returning = null
        input.backCancelled()
        following = false
        held = null
        preview = null
    }

    /** Hears that the scene [id] has gone from the screen. */
    fun gone(id: SceneId) {
        if (departed?.scenes?.leaving == id) departed = null
    }

    suspend fun follow(system: NavigationEventState<*>) {
        snapshotFlow { system.transitionState }.collect { transition ->
            if (transition is NavigationEventTransitionState.InProgress) {
                if (!tracking) begin(transition.latestEvent)
                move(transition.latestEvent)
            }
        }
    }

    private fun begin(event: NavigationEvent) {
        val wentBack = endNow()
        tracking = true
        startY = event.touchY
        velocity.reset()
        last = event
        if (!animationsOn(resolver)) return
        if (wentBack) {
            // Cutting short a back that went, it follows on from where the screens show that back went.
            starting = scope.launch {
                awaitRecomposed()
                start()
            }
        } else {
            start()
        }
    }

    private fun start() {
        val event = last ?: return
        held = scenes()
        following = true
        preview = BackPreview(event.progress, event.swipeEdge.toBackEdge(), drag(startY, event.touchY))
        input.backStarted(event)
    }

    private fun move(event: NavigationEvent) {
        velocity.add(event.progress, event.frameTimeMillis)
        last = event
        if (!following) return
        preview = BackPreview(event.progress, event.swipeEdge.toBackEdge(), drag(startY, event.touchY))
        input.backProgressed(event)
    }

    fun cancel() {
        if (!tracking) return
        tracking = false
        starting?.cancel()
        val from = preview?.takeIf { following } ?: return
        play(
            ending = {
                input.backCancelled()
                following = false
                held = null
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
                returning = to
                play(
                    goesBack = true,
                    ending = {
                        // Cut short by another back, the leaving scene goes at once.
                        departed = held?.let { Departed(it, preview?.copy(exit = 1f, bounce = 1f)) }
                        input.backCompleted()
                        following = false
                        held = null
                        preview = null
                        goBack(to)
                        returning = null
                    },
                ) {
                    playOut(from, velocity.currentEased()) {
                        preview = it
                        val progress = lerp(from.progress, 1f, it.exit).coerceIn(0f, 1f)
                        input.backProgressed(NavigationEvent(event.swipeEdge, progress, event.touchX, event.touchY))
                    }
                }
            }
            ending != null || starting?.isActive == true -> {
                starting?.cancel()
                endNow()
                scope.launch {
                    // Once the screens have recomposed where the first back went, and handlers know it.
                    awaitRecomposed()
                    again()
                }
            }
            else -> goBack(destination())
        }
    }

    /** Runs [motion] and then [ending], or [ending] at once when another back cuts in. Where it [goesBack], so does [ending]. */
    private fun play(goesBack: Boolean = false, ending: () -> Unit, motion: suspend () -> Unit) {
        endNow()
        this.ending = ending
        endingGoesBack = goesBack
        playing = scope.launch {
            motion()
            endNow()
        }
    }

    /** Ends what plays at once, giving whether that went back. */
    private fun endNow(): Boolean {
        playing?.cancel()
        playing = null
        val ending = ending ?: return false
        this.ending = null
        ending()
        return endingGoesBack
    }
}

/** Waits until the screens have recomposed after a change of the back stack, and handlers know it. */
private suspend fun awaitRecomposed() {
    repeat(2) { withFrameNanos {} }
}

private fun Int.toBackEdge(): Int = when (this) {
    NavigationEvent.EDGE_LEFT -> BackEventCompat.EDGE_LEFT
    NavigationEvent.EDGE_RIGHT -> BackEventCompat.EDGE_RIGHT
    else -> BackEventCompat.EDGE_NONE
}

/** Identifies a scene as NavDisplay does, by its kind and key. */
private data class SceneId(val type: KClass<*>, val key: Any)

private fun SceneId(scene: Scene<*>): SceneId {
    val undecorated = (scene as? PreviewedScene<*>)?.scene ?: scene
    return SceneId(undecorated::class, undecorated.key)
}

/** The scenes a gesture moves: the one it would close, and the one it reveals. */
private data class GestureScenes(val leaving: SceneId, val revealed: SceneId?)

/** The scenes a gesture that went back moved, and the [preview] the one leaving keeps until it has gone. */
private class Departed(val scenes: GestureScenes, val preview: BackPreview?)

private class BackPreviewSceneDecorator<T : Any>(private val back: SceneBack) : SceneDecoratorStrategy<T> {
    override fun SceneDecoratorStrategyScope<T>.decorateScene(scene: Scene<T>): Scene<T> = PreviewedScene(scene, back)
}

private class PreviewedScene<T : Any>(val scene: Scene<T>, private val back: SceneBack) : Scene<T> by scene {
    private val id = SceneId(scene)

    override val content: @Composable () -> Unit = {
        with(LocalNavAnimatedContentScope.current) {
            BackScreen(part = { back.part(id) }, popping = { back.popping }, preview = { back.preview(id) }, content = scene.content)
        }
        DisposableEffect(back, id) { onDispose { back.gone(id) } }
    }

    override fun equals(other: Any?): Boolean = other is PreviewedScene<*> && other.scene == scene && other.back === back

    override fun hashCode(): Int = scene.hashCode()
}
