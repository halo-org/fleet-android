package org.halo.fleet.ui.conversation

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.util.lerp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.halo.fleet.R
import org.halo.fleet.ui.back.BackGestureEasing
import org.halo.fleet.ui.back.animationsOn

internal val LocalMessageNavigation = staticCompositionLocalOf<MessageNavigation?> { null }

@Composable
internal fun MessageDock(
    navigation: MessageNavigation,
    chat: ChatState,
    scroll: ChatScroll,
    history: List<ChatItem>,
    loadOlder: (() -> Unit)?,
    active: Boolean,
) {
    if (!navigation.historyReady) return
    val generation = navigation.generation
    val overlay = LocalBottomOverlay.current
    val inset = with(LocalDensity.current) { ((overlay?.height ?: 0) + (overlay?.feedback ?: 0)).toDp() }
    val focus = LocalFocusManager.current
    val panel = if (active) navigation.panel else null
    val currentHistory by rememberUpdatedState(history)
    val loadedFrom = if (chat.earlier == null) chat.loadedFrom else null
    val timeline = chat.timeline
    val loaded = remember(timeline, loadedFrom) { LoadedMessages(timeline, loadedFrom) }
    val partial = chat.earlier?.let { it.before != null || chat.hasGap } ?: chat.partialHistory
    val pages = if (partial) {
        val latest = if (chat.earlier == null) loaded.last else remember(chat.history) {
            LoadedMessages(chat.history).last
        }
        remember(navigation, generation, latest) { MessagePages() }
    } else null
    if (active && pages != null && scroll.showLatest && panel == null) LoadMarker(navigation.index, pages, loaded)
    fun open(search: Boolean): MessageSelection? {
        if (!active || !navigation.historyReady || generation != navigation.generation) return null
        if (!search) focus.clearFocus()
        val at = chat.position?.invoke()
        val selection = MessageSelection(
            loaded, at?.cursor, search, if (pages == null) null else navigation.index,
            pages ?: MessagePages(), messageRun(at?.key),
        )
        navigation.panel = selection
        return selection
    }
    fun dismiss() {
        focus.clearFocus()
        navigation.panel = null
    }
    val scope = rememberCoroutineScope()
    val motion = MaterialTheme.motionScheme
    val expansion = remember { Animatable(0f) }
    val back = remember { Animatable(0f) }
    // Keep the outgoing content just for drawing. Its reads and focus end immediately.
    var outgoing by remember { mutableStateOf<MessageSelection?>(null) }
    val shown = panel ?: outgoing
    LaunchedEffect(panel) {
        if (panel != null) {
            outgoing = panel
            if (back.value > 0f) launch { back.animateTo(0f, motion.fastSpatialSpec()) }
            expansion.animateTo(1f, motion.defaultSpatialSpec())
        } else {
            expansion.animateTo(0f, motion.fastSpatialSpec())
            back.snapTo(0f)
            outgoing = null
        }
    }
    val resolver = LocalContext.current.contentResolver
    PredictiveBackHandler(enabled = panel != null) { events ->
        val animated = animationsOn(resolver)
        try {
            events.collect { event ->
                if (animated) back.snapTo(BackGestureEasing.transform(event.progress.coerceIn(0f, 1f)))
            }
        } catch (cancel: CancellationException) {
            if (navigation.panel === panel) scope.launch { back.animateTo(0f, motion.fastSpatialSpec()) }
            throw cancel
        }
        if (navigation.panel === panel) dismiss()
    }
    if (active) LaunchedEffect(navigation.shortcut) {
        if (navigation.shortcut != 0) {
            navigation.shortcut = 0
            if (navigation.panel == null) open(true)
        }
    }
    if (panel != null) {
        LaunchedEffect(panel) { panel.open() }
        LaunchedEffect(panel, panel.opening, panel.query, panel.retry) { panel.search() }
        val request = panel.previewRequest
        if (request != null) LaunchedEffect(panel, panel.query, request) { panel.loadPreview() }
        val destination = panel.target
        if (destination != null) LaunchedEffect(panel, destination) {
            if (navigation.panel !== panel) return@LaunchedEffect
            val key = destination.key
            val local = currentHistory.indexOfFirst { it.key == key }
            try {
                if (local >= 0) {
                    scroll.place(local, 0)
                } else {
                    val span = when {
                        chat.timeline.foldContaining(key) != null -> chat.earlier
                        chat.history.any { it.key == key } || chat.history.foldContaining(key) != null -> null
                        else -> navigation.index.jump(destination.cursor, destination.run)
                    }
                    currentCoroutineContext().ensureActive()
                    if (navigation.panel !== panel) return@LaunchedEffect
                    // The live list can have caught up while the request was in flight.
                    val rows = if (span === chat.earlier) chat.timeline else chat.timelineFor(span)
                    val fold = rows.foldContaining(key)
                    check(fold != null || rows.any { it.key == key })
                    if (span !== chat.earlier) chat.earlier = span
                    if (fold != null) chat.folds = chat.folds + fold.key
                    val target = chat.showing(chat.timeline).indexOfFirst { it.key == key }
                    check(target >= 0)
                    scroll.jumpOnLayout(target)
                }
                if (navigation.panel === panel) {
                    navigation.moved()
                    dismiss()
                }
            } catch (cancel: CancellationException) {
                panel.target = null
                throw cancel
            } catch (_: Exception) {
                panel.jumpFailed = true
                panel.target = null
            }
        }
    }
    BoxWithConstraints(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            .padding(bottom = inset),
        contentAlignment = Alignment.BottomCenter,
    ) {
        if (shown != null) {
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = .55f * expansion.value.coerceIn(0f, 1f) * (1f - .6f * back.value) }
                .background(MaterialTheme.colorScheme.surface)
                .clickable(enabled = panel != null, interactionSource = null, indication = null, onClickLabel = stringResource(R.string.close), onClick = ::dismiss))
        }
        val panelHeight = maxHeight - 16.dp
        AnimatedVisibility(
            visible = scroll.showLatest || shown != null,
            enter = fadeIn(motion.fastEffectsSpec()) + slideInVertically(motion.defaultSpatialSpec()) { it / 2 },
            exit = fadeOut(motion.fastEffectsSpec()) + slideOutVertically(motion.fastSpatialSpec()) { it / 2 },
        ) {
            SeekerSurface(
                progress = { expansion.value.coerceIn(0f, 1f) },
                back = { back.value.coerceIn(0f, 1f) },
                open = panel != null,
                mini = {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        IconButton({ open(true) }) {
                            Icon(
                                painterResource(R.drawable.ic_search), stringResource(R.string.message_search),
                                Modifier.size(21.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        MessageGrip(Modifier.weight(1f), cancel = ::dismiss) { open(false) }
                        IconButton({ if (active) chat.showLatest() }) {
                            Icon(
                                painterResource(R.drawable.ic_arrow_downward), stringResource(R.string.scroll_to_latest),
                                Modifier.size(21.dp), tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                },
            ) {
                if (shown != null) MessagePanel(
                    shown, panelHeight, maxWidth - 24.dp, ::dismiss,
                    onScope = { scope ->
                        if (navigation.panel === shown && scope != shown.scope && !shown.jumping) {
                            navigation.panel = shown.filtered(scope)
                        }
                    },
                    loadOlder = loadOlder?.let { load -> { dismiss(); load() } },
                )
            }
        }
    }
}

private fun List<ChatItem>.foldContaining(key: String): ChatItem.Fold? =
    firstOrNull { it is ChatItem.Fold && it.items.any { child -> child.key == key } } as? ChatItem.Fold

/** Warm the scale for an immediate drag. New messages change the total even when the reader is far from live history.
 * Prepending history, on the other hand, leaves the end of the range in place. */
@Composable
private fun LoadMarker(index: MessageIndex, pages: MessagePages, loaded: LoadedMessages) {
    val end = loaded.end ?: return
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    if (pages.marker?.end == end) return
    LaunchedEffect(lifecycle, pages, end) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            // A fleeting glimpse of the dock, or opening it immediately, needs no lookup.
            delay(150)
            val page = try {
                index.open(end, loaded.scope, limit = 1)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                null
            } ?: return@repeatOnLifecycle
            currentCoroutineContext().ensureActive()
            val row = page.messages.singleOrNull() ?: return@repeatOnLifecycle
            if (loaded.last == null || row.cursor == end) {
                pages.pin(page, MessageMarker(end, row.position, page.total))
            }
        }
    }
}

/** One outline and one shadow, including mid-gesture. Measure each face at its final width so
 * text never reflows during the transform. Keep the grip placed for the initiating drag. */
@Composable
private fun SeekerSurface(progress: () -> Float, back: () -> Float, open: Boolean, mini: @Composable () -> Unit, panel: @Composable () -> Unit) {
    val outline = RoundedCornerShape(26.dp)
    Surface(
        modifier = Modifier.widthIn(max = 656.dp).padding(horizontal = 12.dp, vertical = 8.dp).graphicsLayer {
            val t = progress()
            shape = outline
            shadowElevation = lerp(1.dp.toPx(), 6.dp.toPx(), t)
            // As on a bottom sheet, preview dismissal from the bottom edge. Keep the
            // content intact throughout the gesture and only collapse after commit.
            transformOrigin = TransformOrigin(.5f, 1f)
            val shrink = minOf(.1f, 48.dp.toPx() / size.width, 24.dp.toPx() / size.height)
            scaleX = 1f - shrink * back() * t
            scaleY = scaleX
        },
        shape = outline, color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Layout(content = {
            Box(if (open) Modifier.clearAndSetSemantics {} else Modifier) { mini() }
            Box(if (open) Modifier else Modifier.clearAndSetSemantics {}) { panel() }
        }) { measurables, constraints ->
            // Inset both sides by whole pixels, even mid-animation. A half-pixel
            // difference between grip and ruler centers can span many messages.
            val inset = (constraints.maxWidth - 152.dp.roundToPx()).coerceAtLeast(0) / 2
            val bar = measurables[0].measure(constraints.offset(horizontal = -2 * inset))
            val sheet = measurables[1].measure(constraints)
            val t = progress()
            val width = bar.width + 2 * lerp(0, (sheet.width - bar.width).coerceAtLeast(0) / 2, t)
            val height = lerp(bar.height, maxOf(bar.height, sheet.height), t)
            layout(width, height) {
                bar.placeWithLayer((width - bar.width) / 2, height - bar.height) {
                    alpha = (1f - t * 1.9f).coerceAtLeast(0f)
                }
                sheet.placeWithLayer((width - sheet.width) / 2, height - sheet.height) {
                    alpha = ((t - .44f) / .55f).coerceIn(0f, 1f)
                    scaleX = .94f + .06f * t
                    scaleY = scaleX
                }
            }
        }
    }
}
