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
import androidx.compose.runtime.SideEffect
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
 * commits, back goes at once, and both screens carry on from where it left
 * them: the leaving screen moves on and fades as the one below slides into
 * place. When cancelled they spring back. Back without a gesture plays the
 * same way from the start. Other changes of scene use [transitionSpec],
 * given the scene they come from as the screens show it: where back has
 * taken a scene away, the one back went to.
 *
 * NavDisplay plays a committed gesture out by finishing its transition from
 * where the gesture left it, which leaves nothing to play after a long
 * swipe. So NavDisplay follows the gesture through a dispatcher of its own,
 * which keeps its transition at the start, so that once back has gone the
 * screen leaving stays for the whole of its play-out. Touches pass through
 * that screen to the one below meanwhile. The latest change of the back
 * stack wins: a screen opened meanwhile comes in as it would from the
 * screen below, over the one leaving, and the screen leaving, opened again,
 * returns to its place from where back had taken it.
 */
@Composable
fun <T : Any> BackPreviewNavDisplay(
    backStack: List<T>,
    onBack: () -> Unit,
    entryDecorators: List<NavEntryDecorator<T>>,
    sceneStrategies: List<SceneStrategy<T>>,
    transitionSpec: AnimatedContentTransitionScope<Scene<T>>.(from: Scene<T>) -> ContentTransform,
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
    // Back that comes before the screens show where the last went is passed on once they do.
    val again = remember { DirectNavigationEventInput() }
    val back = remember(scope, resolver) {
        SceneBack(
            scope = scope,
            resolver = resolver,
            // Back returns to the entries before the current scene, as Navigation 3's own handler does.
            destination = { currentBackStack.take(latestScenes.value?.currentScene?.previousEntries?.size ?: currentBackStack.size) },
            goBack = { to ->
                // The back stack may have changed since: it goes back only where it still can.
                val stack = currentBackStack
                if (to.isNotEmpty() && stack.size > to.size && stack.take(to.size) == to) repeat(stack.size - to.size) { currentOnBack() }
            },
            stack = { currentBackStack },
            again = { again.backCompleted() },
            scenes = { gestureScenes.value },
            shownScenes = { latestScenes.value },
        )
    }
    back.entryKeys = entries.map { it.contentKey }
    val decorators = remember(back) { listOf(BackPreviewSceneDecorator<T>(back)) }
    val scenes = rememberSceneState(entries, sceneStrategies, decorators, onBack = onBack)
    latestScenes.value = scenes
    val keys = scenes.entries.map { it.contentKey }
    back.popping = remember(keys) { back.popped(keys) }
    SideEffect { back.composed = backStack.toList() }
    LaunchedEffect(back, keys) { back.stackChanged() }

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
    CompositionLocalProvider(LocalBackStackTop provides backStack.lastOrNull()) {
        NavDisplay(
            sceneState = scenes,
            navigationEventState = shownBack,
            modifier = modifier,
            transitionSpec = { if (back.goesBack(initialState, targetState)) backTransform() else transitionSpec(back.from(initialState)) },
            popTransitionSpec = { backTransform() },
            predictivePopTransitionSpec = { backTransform() },
        )
    }
}

/**
 * The entry on top of the back stack. Back reaches that screen's own
 * handlers, such as a sheet's, first.
 */
val LocalBackStackTop = compositionLocalOf<Any?> { null }

/**
 * Back between NavDisplay's scenes: the system's gesture, which [input]
 * passes on to NavDisplay, and the part each scene plays meanwhile, the
 * current [scenes]' one leaving and the other revealed, with the preview
 * they are drawn with. When it commits, back goes to [destination], the
 * back stack as it is to become, with [goBack] at once, and the scenes play
 * it out. Back again while one plays out ends that at once. Back that comes
 * before the screens are composed for the back [stack] goes [again] once
 * they are.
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
    private val stack: () -> List<Any>,
    private val again: () -> Unit,
    private val scenes: () -> GestureScenes?,
    private val shownScenes: () -> SceneState<*>?,
) {
    val input = DirectNavigationEventInput()

    /** The scene a committed gesture revealed, which NavDisplay is already moving to, until the back stack has gone there. */
    private var revealed: PreviewedScene<*>? = null

    /** The scene back last took away, until it has gone or shows again, and the one it went to. */
    private var closed: PreviewedScene<*>? = null
    private var wentTo: Scene<*>? = null

    /** The scene back took away and the back stack shows again, while it does. */
    private var reopened: SceneId? = null

    /** The gesture's preview. */
    private var preview: BackPreview? by mutableStateOf(null)

    /** The scenes the gesture moves, as they were when it started. */
    private var held: GestureScenes? by mutableStateOf(null)

    /** The scenes the last gesture that went back moved, and where it left them, until the one it closed has gone. */
    private var departed: Departed? by mutableStateOf(null)

    /** Whether a gesture holds NavDisplay's scenes, from its start until it commits or they have settled back. */
    var following by mutableStateOf(false)
        private set

    /** Whether the last change of entries went back without a gesture. */
    var popping = false

    /** The back stack the screens were last composed for. */
    var composed: List<Any> = emptyList()

    private var keys: List<Any>? = null
    private var tracking = false
    private var startY = 0f
    private var last: NavigationEvent? = null
    private val velocity = GestureVelocity()
    private var playing: Job? = null
    private var ending: (() -> Unit)? = null
    private var starting: Job? = null

    /** Whether the screens are yet to be composed for the back stack, and handlers to know it. */
    private fun stale(): Boolean = composed != stack()

    /** Whether entries with content [keys] are an earlier part of the last ones, as NavDisplay judges a pop. */
    fun popped(keys: List<Any>): Boolean {
        val before = this.keys
        this.keys = keys
        return before != null && keys.isNotEmpty() && keys.size < before.size && before.subList(0, keys.size) == keys
    }

    /**
     * The scene on screen that [scene] is again, if any: the one a committed
     * gesture revealed, where back has gone there. NavDisplay carries on to
     * the scene it is moving to, where one made anew in its place would
     * have it start over and come in again.
     *
     * The scene back is taking away is made anew when it is opened again:
     * NavDisplay would take that scene for one a cancelled gesture leaves
     * and settle back to it, which back soon after cuts short and leaves
     * NavDisplay showing a scene it has let go of.
     */
    @Suppress("UNCHECKED_CAST")
    fun <T : Any> reusing(scene: Scene<T>): Scene<T>? = revealed?.takeIf { it.shows(scene) } as Scene<T>?

    /**
     * Whether a change of scene from [initial] to [target] is back, which
     * the screens play themselves: from the scene back took away to the one
     * it went to, though NavDisplay may take it for a change of its own
     * where the back stack has moved on since, or to the scene back took
     * away, opened again, which returns to its place from where back had
     * taken it.
     */
    fun goesBack(initial: Scene<*>, target: Scene<*>): Boolean {
        val closedId = closed?.let(::SceneId)
        return reopened == SceneId(target) || closedId == SceneId(initial) && wentTo?.let(::SceneId) == SceneId(target)
    }

    /**
     * The scene a change of scene from [initial] comes from as the screens
     * show it: where back has taken [initial] away, the one back went to,
     * which shows under it, though NavDisplay may not have moved there yet.
     */
    @Suppress("UNCHECKED_CAST")
    fun <T : Any> from(initial: Scene<T>): Scene<T> =
        wentTo?.takeIf { closed?.let { SceneId(it) } == SceneId(initial) } as Scene<T>? ?: initial

    /** Keeps the scene shown as the one back takes away, to the one before it. */
    private fun close() {
        val shown = shownScenes()
        closed = shown?.currentScene as? PreviewedScene<*>
        wentTo = shown?.previousScenes?.lastOrNull()
    }

    /** Whether the scene [id] is the one the back stack shows, though a transition may still be taking it away. */
    private fun shows(id: SceneId): Boolean = scenes()?.leaving == id

    /** The content keys of the entries of the back stack, as they are being composed. */
    var entryKeys: List<Any> = emptyList()

    /** The part of the back stack that [scene], being made for it, shows: up to its last entry. */
    fun stackShownBy(scene: Scene<*>): List<Any>? {
        val last = entryKeys.lastIndexOf(scene.entries.lastOrNull()?.contentKey ?: return null)
        return if (last < 0) null else stack().take(last + 1)
    }

    /**
     * Whether a scene made to show [stackShown] is the one the back stack
     * shows now. The back stack says so as soon as it changes, before the
     * scenes are made anew for it.
     */
    private fun showing(stackShown: List<Any>?): Boolean = stackShown != null && stackShown == stack().toList()

    /** Whether a scene made to show [stackShown] shows again after back took it away, rather than as a gesture takes it. */
    fun reopened(stackShown: List<Any>?): Boolean = !following && showing(stackShown)

    /** The part the scene [id], made to show [stackShown], plays in back: in the gesture in progress, or the last that went back. */
    fun part(id: SceneId, stackShown: List<Any>?): BackPart? {
        if (following) {
            held?.let {
                if (it.leaving == id) return BackPart.Leaving
                if (it.revealed == id) return BackPart.Revealed
            }
        }
        // The scene it closed stays gone, should it not have been opened again, and the one it revealed settles into place.
        return departed?.let {
            when (id) {
                it.scenes.leaving -> BackPart.Leaving.takeUnless { showing(stackShown) }
                it.scenes.revealed -> if (!showing(stackShown)) null else if (it.playing) BackPart.Revealed else BackPart.Returned
                else -> null
            }
        }
    }

    /** The preview the scene [id] is drawn with for its [part]. */
    fun preview(id: SceneId): BackPreview? {
        if (following && held?.let { it.leaving == id || it.revealed == id } == true) return preview
        return departed?.takeIf { it.scenes.leaving == id || it.playing && it.scenes.revealed == id }?.preview
    }

    /**
     * Hears that the back stack has changed. A gesture it changed under,
     * other than by going back, lets go, so that NavDisplay moves to where
     * the stack is, and the scene it was closing goes at once. A scene
     * opened again as back closes it stays.
     */
    fun stackChanged() {
        revealed = null
        if (reopened?.let(::shows) != true) reopened = null
        closed?.let(::SceneId)?.takeIf(::shows)?.let {
            reopened = it
            closed = null
            wentTo = null
        }
        if (departed?.scenes?.leaving?.let(::shows) == true) {
            playing?.cancel()
            playing = null
            ending = null
            departed = null
        }
        if (!following) return
        playing?.cancel()
        playing = null
        ending = null
        departed = held?.let { Departed(it, preview?.copy(exit = 1f, bounce = 1f)).apply { playing = false } }
        input.backCancelled()
        following = false
        held = null
        preview = null
    }

    /** Hears that the scene [id] has gone from the screen. */
    fun gone(id: SceneId) {
        if (reopened == id) reopened = null
        if (departed?.scenes?.leaving == id) departed = null
        if (closed?.let { SceneId(it.scene) } == id) {
            closed = null
            wentTo = null
        }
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
        endNow()
        tracking = true
        startY = event.touchY
        velocity.reset()
        last = event
        if (!animationsOn(resolver)) return
        if (stale()) {
            // Just after back went, it follows on from where the screens show that back went.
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
        // NavDisplay stays at the start of its transition, to play the whole of it once back goes.
        input.backStarted(NavigationEvent(event.swipeEdge, 0f, event.touchX, event.touchY))
    }

    private fun move(event: NavigationEvent) {
        velocity.add(event.progress, event.frameTimeMillis)
        last = event
        if (!following) return
        preview = BackPreview(event.progress, event.swipeEdge.toBackEdge(), drag(startY, event.touchY))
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

    /** Goes back at once. A committed gesture's scenes then play it out, and without one NavDisplay plays it. */
    fun complete() {
        val wasTracking = tracking
        tracking = false
        starting?.cancel()
        val from = preview?.takeIf { following && wasTracking }
        val moved = held
        when {
            from != null && moved != null -> {
                val to = destination()
                following = false
                held = null
                preview = null
                endNow()
                val left = Departed(moved, from)
                departed = left
                close()
                revealed = shownScenes()?.previousScenes?.lastOrNull() as? PreviewedScene<*>
                goBack(to)
                input.backCompleted()
                play(ending = left::played) { playOut(from, velocity.currentEased()) { left.preview = it } }
            }
            stale() -> {
                endNow()
                val at = stack().toList()
                scope.launch {
                    // Once the screens have recomposed where the last back went, and handlers know it, unless the back stack
                    // has moved on since: back is for the screens as they were.
                    awaitRecomposed()
                    if (at == stack().toList()) again()
                }
            }
            else -> {
                endNow()
                close()
                goBack(destination())
            }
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

    /** Ends what plays at once. */
    private fun endNow() {
        playing?.cancel()
        playing = null
        val ending = ending ?: return
        this.ending = null
        ending()
    }
}

/** Waits until the screens have recomposed after a change of the back stack, and handlers know it. */
internal suspend fun awaitRecomposed() {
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

/**
 * The scenes a gesture that went back moved, and the [preview] they are
 * drawn with: the one leaving until it has gone, and the one revealed while
 * back is [playing] out.
 */
private class Departed(val scenes: GestureScenes, preview: BackPreview?) {
    var preview by mutableStateOf(preview)
    var playing by mutableStateOf(true)

    /** Ends the play-out at once, the leaving scene gone and the revealed one in place. */
    fun played() {
        preview = preview?.copy(exit = 1f, bounce = 1f)
        playing = false
    }
}

private class BackPreviewSceneDecorator<T : Any>(private val back: SceneBack) : SceneDecoratorStrategy<T> {
    override fun SceneDecoratorStrategyScope<T>.decorateScene(scene: Scene<T>): Scene<T> =
        back.reusing(scene) ?: PreviewedScene(scene, back, back.stackShownBy(scene))
}

/** [scene], made to show [stackShown] of the back stack, drawn as back moves it. */
private class PreviewedScene<T : Any>(
    val scene: Scene<T>,
    private val back: SceneBack,
    private val stackShown: List<Any>?,
) : Scene<T> by scene {
    private val id = SceneId(scene)

    override val content: @Composable () -> Unit = {
        with(LocalNavAnimatedContentScope.current) {
            BackScreen(
                part = { back.part(id, stackShown) },
                popping = { back.popping },
                preview = { back.preview(id) },
                reopened = { back.reopened(stackShown) },
                content = scene.content,
            )
        }
        DisposableEffect(back, id) { onDispose { back.gone(id) } }
    }

    /** Whether [other] is this scene made anew: of the same kind and key, showing the same entries over the same back stack. */
    fun shows(other: Scene<*>): Boolean =
        SceneId(other) == id &&
            other.entries.map { it.contentKey } == scene.entries.map { it.contentKey } &&
            other.previousEntries.map { it.contentKey } == scene.previousEntries.map { it.contentKey }

    override fun equals(other: Any?): Boolean = other is PreviewedScene<*> && other.scene == scene && other.back === back

    override fun hashCode(): Int = scene.hashCode()
}
