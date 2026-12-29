package org.halo.fleet.ui.conversation

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.halo.fleet.R
import org.halo.fleet.ui.back.ViewBackHandler
import org.halo.fleet.ui.back.rememberViewBackState
import org.halo.fleet.ui.back.viewBack

internal val LocalMessageNavigation = staticCompositionLocalOf<MessageNavigation?> { null }
internal val RulerHeight = 64.dp

/** Browsing a distant page must not create a fictitious contiguous chat or change the live resume cursor. */
internal fun ReadingWindow.chat() = ChatState(
    load = LoadState.Ready,
    history = items,
    restore = ReadingPosition(end = false, key = items.firstOrNull()?.key),
)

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
    val back = rememberViewBackState()
    val panel = navigation.panel
    val window = navigation.window
    val origin = navigation.origin
    val scope = rememberCoroutineScope()
    val currentHistory by rememberUpdatedState(history)
    val loaded = remember(chat.history) { LoadedMessages(chat.history) }
    val partial = chat.older != OlderHistory.None
    fun anchor(): String? = chat.position?.invoke()?.cursor
    fun open(search: Boolean): MessageSelection {
        focus.clearFocus()
        return MessageSelection(loaded, anchor(), search, navigation.index.takeIf { partial }).also { navigation.panel = it }
    }
    fun dismiss() {
        focus.clearFocus()
        navigation.panel = null
    }
    fun returnToChat() {
        navigation.reset()
        if (window != null || origin == null) return
        scope.launch {
            navigation.moved()
            val index = currentHistory.indexOfPosition(origin, chat.folds, chat.preview.map { it.key })
            if (index != null) scroll.place(index, origin.offset) else scroll.toLatest(smooth = false)
        }
    }
    ViewBackHandler(back, panel != null || window != null || origin != null) {
        if (panel != null) dismiss() else returnToChat()
    }
    LaunchedEffect(navigation.shortcut) {
        if (navigation.shortcut != 0) {
            navigation.shortcut = 0
            if (window == null) open(true)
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
                    val here = chat.position?.invoke()
                    scroll.place(local, 0)
                    if (navigation.origin == null) navigation.origin = here
                } else {
                    val result = navigation.index.jump(cursor)
                    currentCoroutineContext().ensureActive()
                    if (navigation.panel !== panel) return@LaunchedEffect
                    navigation.window = result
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
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)),
        contentAlignment = Alignment.BottomCenter,
    ) {
        val bottom = Modifier.padding(bottom = inset + 8.dp)
        when {
            window != null -> WindowControls(navigation, window, bottom.viewBack(back), ::returnToChat)
            origin != null -> FilledTonalButton(::returnToChat, bottom.viewBack(back)) {
                Icon(painterResource(R.drawable.ic_reply), null)
                Text(stringResource(R.string.message_return), Modifier.padding(start = 8.dp))
            }
            else -> {
                val current by remember(loaded, scroll) {
                    derivedStateOf {
                        val item = if (scroll.following) null else currentHistory.getOrNull(scroll.list.firstVisibleItemIndex)
                        val key = if (item is ChatItem.Fold) item.items.firstOrNull()?.key else item?.key
                        loaded.position(key?.let(::eventCursor))
                    }
                }
                // Keep the initiating pointer on the mini ruler even after the panel covers it.
                val visible = if (panel == null) Modifier else Modifier.alpha(0f).clearAndSetSemantics {}
                Surface(
                    bottom.then(visible).widthIn(max = (maxWidth - 144.dp).coerceIn(128.dp, 320.dp)).fillMaxWidth(),
                    shape = CircleShape, shadowElevation = 4.dp, color = MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton({ open(true) }) {
                            Icon(painterResource(R.drawable.ic_search), stringResource(R.string.message_search))
                        }
                        Box(Modifier.width(1.dp).height(20.dp).background(MaterialTheme.colorScheme.outlineVariant))
                        MessageRuler(
                            loaded.messages.size, current, Modifier.weight(1f).padding(horizontal = 16.dp),
                            cancel = ::dismiss,
                        ) { open(false) }
                        if (!partial && current > 0 && this@BoxWithConstraints.maxWidth >= 360.dp && LocalDensity.current.fontScale <= 1.3f) {
                            Box(Modifier.height(48.dp).clickable { open(false) }.padding(end = 16.dp), contentAlignment = Alignment.Center) {
                                Text(messageNumber(current), style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
            }
        }
        if (panel != null) {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface.copy(alpha = .55f))
                .clickable(interactionSource = null, indication = null, onClickLabel = stringResource(R.string.close), onClick = ::dismiss))
            val room = (maxHeight - 320.dp).coerceAtLeast(0.dp)
            MessagePanel(panel, Modifier.padding(bottom = minOf(inset, room) + 8.dp).viewBack(back), ::dismiss) {
                dismiss()
                loadOlder()
            }
        }
    }
}

@Composable
private fun WindowControls(navigation: MessageNavigation, window: ReadingWindow, modifier: Modifier, back: () -> Unit) {
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    fun turn(from: String, backwards: Boolean) {
        loading = true
        failed = false
        scope.launch {
            try {
                val page = navigation.index.window(from, backwards)
                if (navigation.window === window) {
                    if (page.hasEvents) navigation.window = page else window.exhausted(backwards)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                failed = true
            } finally {
                loading = false
            }
        }
    }
    Box(modifier, contentAlignment = Alignment.BottomCenter) {
        if (failed || window.items.isEmpty()) {
            Text(stringResource(if (failed) R.string.message_failed else R.string.message_window_empty), Modifier.padding(bottom = 52.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            IconButton({ window.before?.let { turn(it, true) } }, enabled = !loading && window.before != null) {
                Icon(painterResource(R.drawable.ic_chevron_right), stringResource(R.string.message_window_before), Modifier.rotate(180f))
            }
            FilledTonalButton(back) { Text(stringResource(R.string.back_to_chat)) }
            IconButton({ window.after?.let { turn(it, false) } }, enabled = !loading && window.after != null) {
                Icon(painterResource(R.drawable.ic_chevron_right), stringResource(R.string.message_window_after))
            }
        }
    }
}
