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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.halo.fleet.R
import org.halo.fleet.ui.back.animationsOn

internal val LocalMessageNavigation = staticCompositionLocalOf<MessageNavigation?> { null }

@Composable
internal fun MessageDock(
    navigation: MessageNavigation,
    chat: ChatState,
    scroll: ChatScroll,
    history: List<ChatItem>,
    loadOlder: () -> Unit,
) {
    val overlay = LocalBottomOverlay.current
    val inset = with(LocalDensity.current) { (overlay?.height ?: 0).toDp() }
    val focus = LocalFocusManager.current
    val panel = navigation.panel
    val currentHistory by rememberUpdatedState(history)
    val loaded = remember(history) { LoadedMessages(history) }
    val partial = chat.earlier?.let { it.before != null || chat.hasGap } ?: (chat.older != OlderHistory.None)
    fun anchor(): String? = chat.position?.invoke()?.cursor
    fun open(search: Boolean): MessageSelection {
        if (!search) focus.clearFocus()
        return MessageSelection(loaded, anchor(), search, navigation.index.takeIf { partial }).also { navigation.panel = it }
    }
    fun dismiss() {
        focus.clearFocus()
        navigation.panel = null
    }
    val scope = rememberCoroutineScope()
    val motion = MaterialTheme.motionScheme
    val expansion = remember { Animatable(0f) }
    // Keep the outgoing content just for drawing. Its reads and focus end immediately.
    var outgoing by remember { mutableStateOf<MessageSelection?>(null) }
    val shown = panel ?: outgoing
    LaunchedEffect(panel) {
        if (panel != null) {
            outgoing = panel
            expansion.animateTo(1f, motion.defaultSpatialSpec())
        } else {
            expansion.animateTo(0f, motion.fastSpatialSpec())
            outgoing = null
        }
    }
    val resolver = LocalContext.current.contentResolver
    PredictiveBackHandler(enabled = panel != null) { events ->
        val animated = animationsOn(resolver)
        val from = expansion.value.coerceIn(0f, 1f)
        try {
            events.collect { event ->
                if (animated) expansion.snapTo(from * (1f - .92f * event.progress))
            }
        } catch (cancel: CancellationException) {
            if (navigation.panel === panel) scope.launch { expansion.animateTo(1f, motion.fastSpatialSpec()) }
            throw cancel
        }
        if (navigation.panel === panel) dismiss()
    }
    LaunchedEffect(navigation.shortcut) {
        if (navigation.shortcut != 0) {
            navigation.shortcut = 0
            if (navigation.panel == null) open(true)
        }
    }
    if (panel != null) {
        LaunchedEffect(panel) { panel.open() }
        LaunchedEffect(panel, panel.opening, panel.query, panel.retry) { panel.search() }
        LaunchedEffect(panel, panel.opening, panel.query, panel.searching, panel.position, panel.retry) { panel.loadPreview() }
        LaunchedEffect(panel, panel.jumping) {
            if (!panel.jumping) return@LaunchedEffect
            val cursor = panel.preview?.cursor ?: return@LaunchedEffect
            if (navigation.panel !== panel) return@LaunchedEffect
            val key = "event:$cursor"
            val local = currentHistory.indexOfFirst { it.key == key }
            try {
                if (local >= 0) {
                    scroll.place(local, 0)
                } else {
                    val live = chat.shown.indexOfFirst { it.key == key }
                    val span = if (live < 0) navigation.index.jump(cursor) else null
                    currentCoroutineContext().ensureActive()
                    if (navigation.panel !== panel) return@LaunchedEffect
                    // The live list can have caught up while the request was in flight.
                    val target = if (span == null) live else {
                        val rows = span.history(chat.history, chat.loadedFrom)
                        chat.showing(rows).indexOfFirst { it.key == key }
                    }
                    check(target >= 0)
                    scroll.stopFollowing()
                    chat.earlier = span
                    scroll.list.requestScrollToItem(target)
                }
                if (navigation.panel === panel) {
                    navigation.moved()
                    dismiss()
                }
            } catch (cancel: CancellationException) {
                panel.jumping = false
                throw cancel
            } catch (_: Exception) {
                panel.jumpFailed = true
                panel.jumping = false
            }
        }
    }
    BoxWithConstraints(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            .padding(bottom = inset),
        contentAlignment = Alignment.BottomCenter,
    ) {
        if (shown != null) {
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = .55f * expansion.value.coerceIn(0f, 1f) }
                .background(MaterialTheme.colorScheme.surface)
                .clickable(enabled = panel != null, interactionSource = null, indication = null, onClickLabel = stringResource(R.string.close), onClick = ::dismiss))
        }
        val current by remember(loaded, scroll) {
            derivedStateOf {
                val item = if (scroll.following) null else currentHistory.getOrNull(scroll.list.firstVisibleItemIndex)
                val key = if (item is ChatItem.Fold) item.items.firstOrNull()?.key else item?.key
                loaded.position(key?.let(::eventCursor))
            }
        }
        val numbered = !partial && current > 0 && maxWidth >= 360.dp && LocalDensity.current.fontScale <= 1.3f
        val tight = maxHeight < (if (shown?.limited == true) 340.dp else 300.dp)
        AnimatedVisibility(
            visible = scroll.showLatest || shown != null,
            enter = fadeIn(motion.fastEffectsSpec()) + slideInVertically(motion.defaultSpatialSpec()) { it / 2 },
            exit = fadeOut(motion.fastEffectsSpec()) + slideOutVertically(motion.fastSpatialSpec()) { it / 2 },
        ) {
            SeekerSurface(
                progress = { expansion.value.coerceIn(0f, 1f) },
                open = panel != null,
                mini = {
                    Row(Modifier.widthIn(max = 320.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        IconButton({ open(true) }) {
                            Icon(painterResource(R.drawable.ic_search), stringResource(R.string.message_search))
                        }
                        Box(Modifier.width(1.dp).height(20.dp).background(MaterialTheme.colorScheme.outlineVariant))
                        MessageRuler(loaded.messages.size, current, Modifier.weight(1f).padding(horizontal = 16.dp), cancel = ::dismiss) {
                            open(false)
                        }
                        if (numbered) {
                            Box(Modifier.height(48.dp).clickable { open(false) }.padding(end = 4.dp), contentAlignment = Alignment.Center) {
                                Text(messageNumber(current), style = MaterialTheme.typography.labelLarge)
                            }
                        }
                        IconButton(chat::showLatest) {
                            Icon(painterResource(R.drawable.ic_arrow_downward), stringResource(R.string.scroll_to_latest), tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                },
            ) {
                if (shown != null) MessagePanel(shown, tight, ::dismiss) {
                    dismiss()
                    loadOlder()
                }
            }
        }
    }
}

/** One outline and one shadow, including mid-gesture. Measure each face at its final width so
 * text never reflows during the transform. Keep the small ruler placed for the initiating drag. */
@Composable
private fun SeekerSurface(progress: () -> Float, open: Boolean, mini: @Composable () -> Unit, panel: @Composable () -> Unit) {
    Surface(
        modifier = Modifier.widthIn(max = 656.dp).padding(horizontal = 12.dp, vertical = 8.dp),
        shape = RoundedCornerShape(26.dp), shadowElevation = 6.dp, color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Layout(content = {
            Box(if (open) Modifier.clearAndSetSemantics {} else Modifier) { mini() }
            Box(if (open) Modifier else Modifier.clearAndSetSemantics {}) { panel() }
        }) { measurables, constraints ->
            val bar = measurables[0].measure(constraints)
            val sheet = measurables[1].measure(constraints)
            val t = progress()
            val width = lerp(bar.width, maxOf(bar.width, sheet.width), t)
            val height = lerp(bar.height, maxOf(bar.height, sheet.height), t)
            layout(width, height) {
                bar.placeWithLayer((width - bar.width) / 2, height - bar.height) {
                    alpha = (1f - t * 3f).coerceAtLeast(0f)
                }
                sheet.placeWithLayer((width - sheet.width) / 2, height - sheet.height) {
                    alpha = ((t - .16f) / .72f).coerceIn(0f, 1f)
                    scaleX = .94f + .06f * t
                    scaleY = scaleX
                }
            }
        }
    }
}
