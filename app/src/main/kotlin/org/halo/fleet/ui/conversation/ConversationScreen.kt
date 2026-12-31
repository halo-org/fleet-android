package org.halo.fleet.ui.conversation

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.core.net.toUri
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.halo.fleet.R
import org.halo.fleet.ui.EmptyState
import org.halo.fleet.ui.RetryButton
import org.halo.fleet.ui.LocalHeaderFocus
import org.halo.fleet.ui.back.ViewBackState
import org.halo.fleet.ui.back.viewBack
import org.halo.fleet.ui.itemMotion
import org.halo.fleet.ui.rememberTransitions
import org.halo.fleet.sync.compareDecimal

/**
 * An agent's conversation as chat: its messages oldest first, the response
 * in progress, steering messages not yet taken in, and what the agent is
 * doing, or as [trace] when that is given. Chat and Trace crossfade in
 * place, and [traceBack], the back gesture from Trace to chat, dims Trace
 * as it goes. Loading, failure and deletion take its place.
 *
 * [connectionDown] says that the connection status already reports Fleet
 * lost or offline, which “Loading…” gives way to.
 */
@Composable
fun ConversationBody(
    chat: ChatState,
    images: BlobImages,
    connectionDown: Boolean,
    onRetry: () -> Unit,
    onLoadOlder: () -> Unit,
    onLeave: (ReadingPosition) -> Unit,
    modifier: Modifier = Modifier,
    trace: (@Composable () -> Unit)? = null,
    traceBack: ViewBackState? = null,
) {
    // Trace keeps its last content while it fades out.
    var shownTrace by remember { mutableStateOf(trace) }
    if (trace != null) shownTrace = trace
    val transitions = rememberTransitions()
    val context = LocalContext.current
    val links = remember(context) { ExternalLinks(context) }
    CompositionLocalProvider(LocalUriHandler provides links) {
        when (val load = chat.load) {
            is LoadState.Loading -> if (load.slow && !connectionDown) {
                Notice(null, stringResource(R.string.loading), modifier)
            }
            is LoadState.Failed -> Notice(
                if (load.notFound) R.drawable.ic_search else R.drawable.ic_error,
                stringResource(if (load.notFound) R.string.conversation_not_found else R.string.conversation_failed),
                modifier,
                onRetry = onRetry,
            )
            LoadState.Deleted -> Notice(R.drawable.ic_delete, stringResource(R.string.conversation_deleted), modifier)
            LoadState.Ready -> AnimatedContent(
                targetState = trace != null,
                modifier = modifier,
                transitionSpec = { transitions.crossfade() },
                label = "chat or trace",
            ) { showingTrace ->
                if (showingTrace) {
                    val dimming = traceBack?.let { Modifier.viewBack(it) } ?: Modifier
                    Box(dimming) { shownTrace?.invoke() }
                } else {
                    ChatList(chat, images, onLoadOlder, onLeave, navigation = LocalMessageNavigation.current)
                }
            }
        }
    }
}

/** Says why the conversation is not showing, with **Retry** when there is something to retry. */
@Composable
private fun Notice(icon: Int?, text: String, modifier: Modifier, onRetry: (() -> Unit)? = null) {
    EmptyState(icon, text, modifier.fillMaxSize(), action = onRetry?.let { { RetryButton(it) } })
}

/**
 * The chat itself. Each item is keyed, so updates only recompose what
 * changed, and streamed text only recomposes the preview item.
 * [itemContent] draws each durable item, and is only replaced by tests.
 */
@Composable
internal fun ChatList(
    chat: ChatState,
    images: BlobImages,
    onLoadOlder: () -> Unit,
    onLeave: (ReadingPosition) -> Unit,
    modifier: Modifier = Modifier,
    navigation: MessageNavigation? = null,
    // It captures nothing: a composable lambda that did would recompose every item whenever the chat does.
    itemContent: @Composable LazyItemScope.(
        item: ChatItem,
        images: BlobImages,
        rise: Boolean,
        modifier: Modifier,
        onOpenImage: (OpenedGallery) -> Unit,
    ) -> Unit = { item, images, rise, modifier, onOpenImage -> ChatItemView(item, images, onOpenImage, modifier.riseIn(rise)) },
) {
    val list = rememberLazyListState()
    val earlier = chat.earlier
    val gap = chat.hasGap
    val rows = chat.timeline
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    // The history as the list shows it, for following to find the newest response in.
    val listed = remember { arrayOf(emptyList<ChatItem>()) }
    val scroll = remember(list) {
        with(density) {
            ChatScroll(list, scope, margin = 16.dp.toPx(), latestDistance = 80.dp.toPx(),
                hasNewerPage = { chat.hasGap },
            ) {
                val shown = listed[0]
                if (chat.preview.isNotEmpty()) shown.size else shown.lastIndex.takeIf { it >= 0 && shown[it] is ChatItem.AgentReply }
            }
        }
    }
    var positioned by remember { mutableStateOf(false) }
    var viewing by rememberGallery()
    // Text being selected stays open while the reply it came from gives way to another.
    var selecting by remember { mutableStateOf<List<MarkdownBlock>?>(null) }
    val currentLoadOlder by rememberUpdatedState(onLoadOlder)
    val currentLeave by rememberUpdatedState(onLeave)
    val header = LocalHeaderFocus.current
    // Read here rather than in the list's content, so that the replies in progress leave the list with the
    // history that answers them, and the reader's place is kept by the replies that took their place.
    val liveKeys = remember { derivedStateOf { if (chat.hasGap) emptyList() else chat.preview.map { it.key } } }.value
    // A fold the reader opens or closes draws its messages itself until it settles, how open it is.
    val motions = remember { mutableStateMapOf<String, Animatable<Float, AnimationVector1D>>() }
    val ready = foldsSettled(rows, chat.folds, motions.keys)
    val run = remember(earlier?.run, scroll.jumps) { Any() }
    val history = scroll.historyWhileScrolling(ready, run) { it.key }
    val deferred by rememberUpdatedState(history !== ready)
    // Keep a preview with the page it was drawn on until its replacement can take its place.
    // Only the preview items observe the streaming text.
    val placedPreview = remember { arrayOf(emptyList<String>()) }
    val placedReplies = remember { arrayOf(emptyList<ChatItem.AgentReply>()) }
    val previewKeys = if (deferred) placedPreview[0] else liveKeys
    listed[0] = history
    val pending = if (gap) emptyList() else chat.pending
    val growingReply by rememberUpdatedState(if (pending.isEmpty()) null else previewKeys.lastOrNull())
    val status = if (gap) ChatStatus() else chat.status
    val rising = chat.rising
    // An item that arrived live rises the first time it shows, and only then.
    val rises = @Composable { key: String -> (key in rising).also { if (it) SideEffect { chat.rose(key) } } }
    // Only the newest finished reply shows its actions; the others keep them behind a long-press.

    val folded = remember(rows, chat.folds) { rows.foldedItems(chat.folds) }
    // Messages in view that fold leave the list, which then keeps the reader's place by another item. Their
    // fold closes from the height they took.
    val placed = remember { arrayOfNulls<List<ChatItem>>(1) }
    val closing = remember { mutableStateMapOf<String, Closing>() }
    val foldSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    // The replies in progress last placed, and the cursor they followed.
    val placedAfter = remember { arrayOfNulls<String>(1) }
    val placedRun = remember { arrayOfNulls<Any>(1) }
    if (placed[0] !== history) {
        // A seek explicitly requests an index. Only preserve old keys on ordinary updates.
        if (placed[0] != null && positioned && placedRun[0] === run) {
            val streamed = if (previewKeys.isNotEmpty() || gap) {
                emptyMap()
            } else {
                streamedKeys(rows, placedPreview[0], placedAfter[0]).entries.associate { (key, previewKey) -> previewKey to key }
            }
            closing += list.closedFolds(history, streamed, motions.keys)
            list.keepPlace(history, streamed, previewKeys)
        }
        placed[0] = history
    }
    placedRun[0] = run
    if (!deferred) {
        placedPreview[0] = previewKeys
        placedAfter[0] = chat.previewAfter
        placedReplies[0] = Snapshot.withoutReadObservation { chat.preview }
    }

    // The first layout already shows where the reader left off, or the end.
    val restore = remember { chat.restore?.takeUnless { it.end } }
    val restoreIndex = remember {
        restore?.let { position ->
            history.indexOfPosition(position, chat.folds, previewKeys)
        }
    }
    val itemCount = history.size + previewKeys.size + pending.size +
        (if (status.indicator != null) 1 else 0) + (if (status.background) 1 else 0) + (if (status.empty) 1 else 0)
    val empty by rememberUpdatedState(itemCount == 0)
    val requested = remember { BooleanArray(1) }
    SideEffect {
        if (!requested[0] && itemCount > 0) {
            requested[0] = true
            if (restore != null && restoreIndex != null) {
                list.requestScrollToItem(restoreIndex, restore.offset)
            } else {
                list.requestScrollToItem(itemCount - 1)
            }
        }
    }
    LaunchedEffect(scroll) {
        snapshotFlow { list.layoutInfo.totalItemsCount }.first { it > 0 }
        if (restore != null && restoreIndex != null) scroll.place(restoreIndex, restore.offset) else scroll.toLatest(smooth = false)
        positioned = true
        header?.requestIfNowhere()
        scroll.keepFollowing { growingReply }
    }
    LaunchedEffect(scroll) {
        // Earlier history loads as its top comes into view.
        snapshotFlow { chat.earlier == null && !deferred && (positioned || empty) && chat.older == OlderHistory.Available && list.firstVisibleItemIndex < OLDER_AHEAD }
            .collect { if (it) currentLoadOlder() }
    }
    LaunchedEffect(scroll) {
        // Sending a message glides to the end and follows again.
        snapshotFlow { chat.latestRequests }.drop(1).collect {
            val fromEarlier = chat.hasGap
            navigation?.reset()
            if (fromEarlier) {
                chat.earlier = null
                list.requestScrollToItem(chat.shown.lastIndex.coerceAtLeast(0))
                withFrameNanos { }
            }
            if (positioned) scroll.toLatest(smooth = !fromEarlier)
        }
    }
    DisposableEffect(scroll) {
        chat.position = { scroll.eventPosition { key -> chat.timeline.cursorOf(key as? String) } }
        chat.reading = { key -> scroll.inView(key) }
        onDispose {
            chat.position = null
            chat.reading = null
            if (positioned) currentLeave(scroll.readingPosition())
        }
    }

    val insets = rememberListInsets()
    val background = MaterialTheme.colorScheme.background
    // Focus that moves the view, as keys do, is the reader moving.
    val bringIntoView = LocalBringIntoViewSpec.current
    val focusScrolling = remember(bringIntoView, scroll, insets) { bringIntoView.uncovered(insets).reporting(scroll::stopFollowing) }
    BoxWithConstraints(modifier.fillMaxSize().then(insets.modifier)) {
        val side = readingMargin(maxWidth)
        val selectText = remember { { blocks: List<MarkdownBlock> -> selecting = blocks } }
        val references = remember(images) { MarkdownImages(images) { viewing = it } }
        CompositionLocalProvider(
            LocalBringIntoViewSpec provides focusScrolling,
            LocalSelectText provides selectText,
            LocalMarkdownImages provides references,
            LocalChatPlayback provides chat,
        ) {
            LazyColumn(
                state = list,
                modifier = Modifier
                    .fillMaxSize()
                    .then(remember(insets, list, background) { Modifier.edgeFades(insets, list, background) })
                    .nestedScroll(scroll.readerScrolling),
                contentPadding = remember(insets, side, scroll) { insets.padding(horizontal = side, top = 8.dp, gap = END_GAP, after = { scroll.space }) },
                // In sp, like the space inside replies, so messages stay further apart than paragraphs.
                verticalArrangement = Arrangement.spacedBy(with(density) { MESSAGE_GAP.toDp() }),
            ) {
                // Messages swap in for the reply in progress and the steering they were, so
                // they do not fade in; those that arrive live rise into place instead, folds too. A
                // fold that forms over messages in view fades its line in itself. Nothing moves
                // with a spring, which would trail behind a fold as it closes.
                items(history, key = { it.key }, contentType = { it.contentType }) { item ->
                    val rise = rises(item.key)
                    if (item is ChatItem.Fold) {
                        val open = item.key in chat.folds
                        val motion = motions[item.key]
                        FoldItem(
                            item,
                            open = open,
                            closing = closing[item.key]?.takeUnless { open || motion != null },
                            motion = motion?.let { { it.value } },
                            viewport = { list.layoutInfo.viewportSize.height },
                            images = images,
                            onToggle = {
                                // The reader's choice holds from now, while the fold moves to it.
                                closing -= item.key
                                // Opening a fold is reading, so new activity stops pulling the view to the end.
                                if (!open) scroll.stopFollowing()
                                chat.toggleFold(item.key)
                                val moving = motions.getOrPut(item.key) { Animatable(if (open) 1f else 0f) }
                                scope.launch {
                                    try {
                                        moving.animateTo(if (open) 0f else 1f, foldSpec)
                                    } catch (_: CancellationException) {
                                        // A later tap took the fold the other way.
                                        return@launch
                                    }
                                    motions -= item.key
                                }
                            },
                            onClose = scroll::holdFold,
                            onClosed = {
                                closing -= item.key
                                scroll.releaseFold()
                            },
                            modifier = Modifier.riseIn(rise),
                        )
                    } else {
                        val last = folded[item.key]
                        itemContent(item, images, rise, if (last == null) Modifier else Modifier.foldRule(last, MESSAGE_GAP)) {
                            viewing = it
                        }
                    }
                }
                items(previewKeys, key = { it }, contentType = { REPLY }) { key ->
                    val replies = if (deferred) placedReplies[0] else chat.preview
                    if (!deferred) SideEffect { placedReplies[0] = replies }
                    replies.find { it.key == key }?.let {
                        val motion = Modifier.itemMotion(this, move = false, fadeOut = false)
                        // Make room for new lines gradually so the steering messages below never jump down.
                        val reply = if (key == growingReply) motion.fillMaxWidth().animateContentSize(ReplyGrowth) else motion
                        ChatItemView(it, images, onOpenImage = {}, reply)
                    }
                }
                items(pending, key = { it.key }, contentType = { it.contentType }) { item ->
                    val modifier = Modifier.layout { measurable, constraints ->
                        val child = measurable.measure(constraints)
                        layout(child.width, child.height) {
                            // Read the position so Compose places the child again when the list moves
                            // this item. Otherwise it can reuse the last offset for a frame.
                            coordinates?.positionInParent()
                            child.placeWithLayer(0, -scroll.growthStep())
                        }
                    }
                    itemContent(item, images, rises(item.key), modifier) { viewing = it }
                }
                status.indicator?.let { indicator ->
                    item(key = INDICATOR, contentType = INDICATOR) { WorkingIndicator(indicator, Modifier.itemMotion(this, move = false, fadeOut = false)) }
                }
                if (status.background) {
                    item(key = BACKGROUND, contentType = BACKGROUND) { BackgroundHint(Modifier.itemMotion(this, move = false)) }
                }
                if (status.empty) {
                    item(key = EMPTY, contentType = EMPTY) {
                        val space = Modifier.fillParentMaxHeight(EMPTY_HEIGHT)
                        Box(Modifier.itemMotion(this, move = false, fadeOut = false), contentAlignment = Alignment.Center) {
                            Spacer(space)
                            EmptyState(R.drawable.ic_chat, stringResource(R.string.no_messages))
                        }
                    }
                }
            }
        }
        var loadBefore by remember(earlier) { mutableIntStateOf(0) }
        if (earlier == null || navigation == null) {
            OlderHistoryStatus(chat.older, onLoadOlder, Modifier.align(Alignment.TopCenter))
        } else if (!deferred) {
            HistoryEdges(chat, navigation.index, earlier, list, gap, loadBefore, Modifier.align(Alignment.TopCenter))
        }
        // Back deactivates navigation before the outgoing chat has finished drawing.
        // Keep its dock in place for the rest of the transition.
        val dock = navigation ?: chat.navigation
        AnimatedVisibility(
            visible = dock == null && positioned && scroll.showLatest,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.End))
                .offset { IntOffset(0, -insets.controls) }
                .padding(16.dp),
            enter = fadeIn(MaterialTheme.motionScheme.fastEffectsSpec()) + scaleIn(MaterialTheme.motionScheme.fastSpatialSpec()),
            exit = fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()) + scaleOut(MaterialTheme.motionScheme.fastSpatialSpec()),
        ) {
            SmallFloatingActionButton(onClick = { scope.launch { scroll.toLatest(smooth = true) } }) {
                Icon(painterResource(R.drawable.ic_arrow_downward), contentDescription = stringResource(R.string.scroll_to_latest))
            }
        }
        if (dock != null) {
            val loadOlder: (() -> Unit)? = when {
                earlier == null -> onLoadOlder
                earlier.before != null -> { -> loadBefore++ }
                else -> null
            }
            MessageDock(dock, chat, scroll, history, loadOlder, active = navigation != null)
        }
    }
    PlaybackHost(images, chat)
    viewing?.let { GalleryViewer(it, images, onClose = { viewing = null }) }
    selecting?.let { SelectTextDialog(it, onClose = { selecting = null }) }
}

/**
 * Where the reader was, or the first item from that point on when it is
 * gone or was in Trace. A fold that is not in [open] stands for its events.
 */
internal fun List<ChatItem>.indexOfPosition(position: ReadingPosition, open: Set<String>, previewKeys: List<String>): Int? {
    val key = position.key
    previewKeys.indexOf(key).takeIf { it >= 0 }?.let { return size + it }
    if (key != null) indexOfFirst { it.key == key }.takeIf { it >= 0 }?.let { return it }
    val cursor = position.cursor ?: cursorOf(key) ?: return null
    return indexOfFirst { item ->
        val last = eventCursor(if (item is ChatItem.Fold && item.key !in open) item.items.last().key else item.key)
        last != null && compareDecimal(last, cursor) >= 0
    }.takeIf { it >= 0 }
}

/** The cursor of the event an item's key names, or of a fold's first event. */
private fun List<ChatItem>.cursorOf(key: String?): String? {
    if (key == null || !key.startsWith("fold:")) return key?.let(::eventCursor)
    val event = (find { it.key == key } as? ChatItem.Fold)?.items?.first()?.key ?: key
    return eventCursor(event)
}


/** The keys of the messages in open folds, each with whether it is its fold's last. */
private fun List<ChatItem>.foldedItems(open: Set<String>): Map<String, Boolean> = buildMap {
    for (item in this@foldedItems) {
        if (item !is ChatItem.Fold || item.key !in open) continue
        item.items.forEachIndexed { index, message -> put(message.key, index == item.items.lastIndex) }
    }
}

/** The messages of a fold that were in view as it formed, by key, and the [height] they took. */
@Immutable
private class Closing(val keys: Set<String>, val height: Int)

/**
 * The folds in [after] that formed around messages in view, apart from
 * those [moving] as the reader opens or closes them. Replies in progress
 * were in view as the replies [streamed] gives by their keys.
 */
private fun LazyListState.closedFolds(after: List<ChatItem>, streamed: Map<String, String>, moving: Set<String>): Map<String, Closing> {
    val visible = Snapshot.withoutReadObservation { layoutInfo.visibleItemsInfo }
    val keyOf = { item: LazyListItemInfo -> streamed[item.key] ?: item.key as String }
    return buildMap {
        after.forEachIndexed { index, fold ->
            if (fold !is ChatItem.Fold || fold.key in moving || after.getOrNull(index + 1)?.key == fold.items.first().key) return@forEachIndexed
            val keys = fold.items.mapTo(HashSet()) { it.key }
            val shown = visible.filter { keyOf(it) in keys }
            if (shown.isEmpty()) return@forEachIndexed
            // One message can be taller than a fixed Compose constraint can represent.
            val height = shown.last().let { it.offset + it.size } - shown.first().offset
            put(fold.key, Closing(shown.mapTo(HashSet(), keyOf), minOf(height, layoutInfo.viewportSize.height)))
        }
    }
}

/** Load adjacent events into this same list, including through pages with no visible chat
 * messages. A new seek, leaving chat or resetting history cancels the old request. */
@Composable
private fun HistoryEdges(
    chat: ChatState,
    index: MessageIndex,
    earlier: HistorySpan,
    list: LazyListState,
    gap: Boolean,
    loadBefore: Int,
    modifier: Modifier,
) {
    var failed by remember(earlier, loadBefore) { mutableStateOf(false) }
    var loading by remember(earlier) { mutableStateOf(false) }
    var newer by remember(earlier) { mutableStateOf(false) }
    LaunchedEffect(earlier, gap, failed, loadBefore) {
        if (failed) return@LaunchedEffect
        // Wait for layout to reflect the last page before checking the edges again.
        withFrameNanos { }
        val backward = snapshotFlow {
            val layout = list.layoutInfo
            val last = layout.visibleItemsInfo.lastOrNull()?.index ?: -1
            when {
                loadBefore > 0 -> true
                last < 0 -> null
                gap && last >= layout.totalItemsCount - OLDER_AHEAD -> false
                earlier.before != null && list.firstVisibleItemIndex < OLDER_AHEAD -> true
                else -> null
            }
        }.first { it != null } ?: return@LaunchedEffect
        newer = !backward
        loading = true
        try {
            val extended = index.extend(earlier, backward)
            if (chat.earlier === earlier) chat.earlier = extended
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            failed = true
        } finally {
            loading = false
        }
    }
    val state = when {
        failed -> OlderHistory.Failed
        loading -> OlderHistory.Loading
        else -> OlderHistory.None
    }
    OlderHistoryStatus(state, { failed = false }, modifier, newer)
}

/** Open folds show their messages unless the animating fold itself is drawing them. */
@Composable
private fun foldsSettled(rows: List<ChatItem>, open: Set<String>, moving: Set<String>): List<ChatItem> {
    if (open.isEmpty()) return rows
    return remember(rows, open, moving.toSet()) {
        rows.flatMap { item ->
            if (item is ChatItem.Fold && item.key in open && item.key !in moving) listOf(item) + item.items else listOf(item)
        }
    }
}

/**
 * Keeps the reader's place when items in view leave the list, as messages
 * do when they fold, and replies in progress when the replies [streamed]
 * gives by their keys take their place. LazyList keeps the first item in
 * view in place while it stays. Otherwise the first item in view that
 * stays, or that took the place of one in progress, keeps its offset.
 */
private fun LazyListState.keepPlace(after: List<ChatItem>, streamed: Map<String, String>, preview: List<String>) {
    val visible = Snapshot.withoutReadObservation { layoutInfo.visibleItemsInfo }
    val firstIndex = Snapshot.withoutReadObservation { firstVisibleItemIndex }
    val first = visible.firstOrNull { it.index == firstIndex }?.key ?: return
    val indices = buildMap {
        after.forEachIndexed { index, item -> put(item.key, index) }
        preview.forEachIndexed { index, key -> put(key, after.size + index) }
    }
    val kept = indices[first]
    if (kept != null) {
        if (kept != firstIndex && !isScrollInProgress) requestScrollToItem(kept, firstVisibleItemScrollOffset)
        return
    }
    for (item in visible) {
        val index = indices[streamed[item.key] ?: item.key] ?: continue
        requestScrollToItem(index, -item.offset)
        return
    }
}

/** One message or marker. */
@Composable
internal fun ChatItemView(item: ChatItem, images: BlobImages, onOpenImage: (OpenedGallery) -> Unit, modifier: Modifier = Modifier) {
    when (item) {
        is ChatItem.UserMessage -> UserMessage(item, images, onOpenImage, modifier)
        is ChatItem.AgentReply -> AgentReply(item, modifier)
        is ChatItem.ToolImages -> ToolImages(item, images, onOpenImage, modifier)
        is ChatItem.Marker -> Marker(item.kind, modifier)
        is ChatItem.Refusal -> Refusal(item.message, modifier)
        // The list draws folds, since opening one changes its items.
        is ChatItem.Fold -> Unit
    }
}

@Composable
private fun UserMessage(message: ChatItem.UserMessage, images: BlobImages, onOpenImage: (OpenedGallery) -> Unit, modifier: Modifier) {
    val label = stringResource(R.string.your_message)
    // The images come first and the words under them, the two meeting at tight corners as one message.
    Column(
        modifier
            .fillMaxWidth()
            .padding(start = 56.dp)
            .semantics { contentDescription = label },
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Gallery(message.gallery, images, UserBubble, onOpenImage)
        AudioGroup(message.audio, images, message.key)
        if (message.text.isNotEmpty()) {
            Surface(
                shape = if (message.gallery.isEmpty() && message.audio.isEmpty()) UserBubble else UserBubbleUnderImages,
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ) {
                SelectionContainer {
                    Text(
                        message.text,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
            }
        }
    }
}

@Composable
private fun AgentReply(reply: ChatItem.AgentReply, modifier: Modifier) {
    val label = stringResource(if (reply.streaming) R.string.agent_response_in_progress else R.string.agent_response)
    Column(modifier.fillMaxWidth().semantics { contentDescription = label }) {
        ReplyActions(reply) { MarkdownBlocks(reply.blocks, streaming = reply.streaming) }
        // Every reply has a quiet row of actions under it, its first glyph in line with the text, so nothing
        // moves when a newer reply arrives. A reply in progress keeps that room for the finished reply.
        val text = reply.copyText
        if (text == null) {
            Spacer(Modifier.height(ACTIONS_HEIGHT))
        } else {
            Row(Modifier.height(ACTIONS_HEIGHT).offset(x = -CopyGlyphInset), verticalAlignment = Alignment.CenterVertically) {
                CopyButton({ text }, stringResource(R.string.copy_response))
            }
        }
    }
}

@Composable
private fun ToolImages(item: ChatItem.ToolImages, images: BlobImages, onOpenImage: (OpenedGallery) -> Unit, modifier: Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(if (item.audio.isEmpty() && item.gallery.none { it.video != null }) R.string.tool_images else R.string.tool_attachments),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Gallery(item.gallery, images, MaterialTheme.shapes.large, onOpenImage)
        AudioGroup(item.audio, images, item.key)
    }
}

@Composable
private fun Refusal(message: String, modifier: Modifier) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.request_refused), style = MaterialTheme.typography.labelMedium, color = quiet)
        if (message.isNotBlank()) {
            SelectionContainer { Text(message, style = MaterialTheme.typography.bodyMedium, color = quiet) }
        }
    }
}

/** An interruption or a compaction, as a quiet line of its own in the middle. */
@Composable
private fun Marker(kind: MarkerKind, modifier: Modifier) {
    Box(modifier.fillMaxWidth().heightIn(min = STATUS_HEIGHT), contentAlignment = Alignment.Center) {
        Text(
            stringResource(if (kind == MarkerKind.Compacted) R.string.context_compacted else R.string.interrupted),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * A completed turn's earlier messages as one quiet line, which opens them
 * below it. While [closing], the fold has just formed around messages in
 * view: they fade and are cut off from the top as it closes to its line.
 * [onClose] hears how far it will close and gives what to tell each step,
 * so that what follows can stay where it was, and [onClosed] hears that it
 * stopped. While the reader opens or closes it, [motion] says how open it is,
 * and its messages grow in or shrink back below the line, up to the height
 * of the [viewport], until the list shows them.
 */
@Composable
private fun FoldItem(
    fold: ChatItem.Fold,
    open: Boolean,
    closing: Closing?,
    motion: (() -> Float)?,
    viewport: () -> Int,
    images: BlobImages,
    onToggle: () -> Unit,
    onClose: (by: Float) -> (step: Float) -> Unit,
    onClosed: () -> Unit,
    modifier: Modifier,
) {
    val progress = remember(closing) { Animatable(if (closing == null) 1f else 0f) }
    // Slower and more even than opening or closing one, since more goes at once and the reader did not ask for it.
    val spec = remember { tween<Float>(FORM_MILLIS, easing = FastOutSlowInEasing) }
    val background = MaterialTheme.colorScheme.background
    val gap = with(LocalDensity.current) { MESSAGE_GAP.toDp() }
    val line = remember { IntArray(1) }
    val height = { value: Float -> lerp(maxOf(closing?.height ?: 0, line[0]), line[0], value.coerceIn(0f, 1f)) }
    if (closing != null) {
        LaunchedEffect(closing) {
            var shown = height(0f)
            val shrink = onClose((shown - height(1f)).toFloat())
            try {
                progress.animateTo(1f, spec) {
                    val next = height(value)
                    shrink((shown - next).toFloat())
                    shown = next
                }
            } finally {
                onClosed()
            }
        }
    }
    Layout(
        content = {
            // A line that forms fades in once the messages have faded out, so the two never overlap,
            // and opens once it has formed. One the reader opens or closes stays.
            FoldRow(
                fold,
                open,
                onToggle,
                enabled = closing == null,
                Modifier.graphicsLayer { alpha = if (closing != null) ((progress.value - FADE_THROUGH) / (1 - FADE_THROUGH)).coerceIn(0f, 1f) else 1f },
            )
            if (motion != null) {
                FoldMessages(fold, viewport, motion, images)
            } else if (closing != null) {
                // The messages are cut off, for touch too, while the line keeps its highlight beside them.
                // They fade into the edge as it reaches them, as the list does under the composer.
                Box(Modifier.clipToBounds().cutFade(background) { height(0f) - height(progress.value) }) {
                    Column(
                        Modifier
                            .wrapContentHeight(Alignment.Bottom, unbounded = true)
                            .graphicsLayer { alpha = (1 - progress.value / FADE_THROUGH).coerceIn(0f, 1f) },
                        verticalArrangement = Arrangement.spacedBy(gap),
                    ) {
                        for (item in fold.items) if (item.key in closing.keys) ChatItemView(item, images, onOpenImage = {})
                    }
                }
            }
        },
        modifier = modifier,
    ) { measurables, constraints ->
        val row = measurables[0].measure(constraints.copy(minWidth = 0))
        line[0] = row.height
        val below = measurables.getOrNull(1)
        val messages = when {
            below == null -> null
            motion != null -> below.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
            else -> below.measure(Constraints.fixed(constraints.maxWidth, height(progress.value)))
        }
        val shown = when {
            messages == null -> row.height
            motion != null -> row.height + messages.height
            else -> messages.height
        }
        layout(constraints.maxWidth, shown) {
            messages?.place(0, if (motion != null) row.height else 0)
            row.place(0, 0)
        }
    }
}

/**
 * The messages of a fold the reader opens or closes, below its line and
 * beside its rule as the list shows them when it is open. As many as cover
 * [viewport] are measured, and [openness] of their height shows, fading in
 * with it. They take no input while they move.
 */
@Composable
private fun FoldMessages(fold: ChatItem.Fold, viewport: () -> Int, openness: () -> Float, images: BlobImages) {
    val gap = with(LocalDensity.current) { MESSAGE_GAP.roundToPx() }
    SubcomposeLayout(
        Modifier
            .clipToBounds()
            .graphicsLayer { alpha = openness().coerceIn(0f, 1f) }
            .clearAndSetSemantics {}
            .focusProperties { canFocus = false }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                }
            },
    ) { constraints ->
        val width = constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity)
        val placed = ArrayList<Pair<Placeable, Int>>()
        val height = viewport()
        var bottom = 0
        for ((index, item) in fold.items.withIndex()) {
            if (bottom >= height) break
            val top = bottom + gap
            val placeable = subcompose(item.key) {
                ChatItemView(item, images, onOpenImage = {}, Modifier.foldRule(index == fold.items.lastIndex, MESSAGE_GAP))
            }.single().measure(width)
            placed += placeable to top
            bottom = top + placeable.height
        }
        val shown = (minOf(bottom, height) * openness().coerceIn(0f, 1f)).roundToInt()
        layout(constraints.maxWidth, shown) {
            for ((placeable, top) in placed) placeable.place(0, top)
        }
    }
}

@Composable
private fun FoldRow(fold: ChatItem.Fold, open: Boolean, onToggle: () -> Unit, enabled: Boolean, modifier: Modifier) {
    val turn by animateFloatAsState(if (open) 90f else 0f, MaterialTheme.motionScheme.fastSpatialSpec(), label = "fold chevron")
    val state = stringResource(if (open) R.string.row_expanded else R.string.row_collapsed)
    Row(
        modifier
            .offset(x = -FOLD_INSET)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onToggle)
            .semantics { stateDescription = state }
            .heightIn(min = 48.dp)
            .padding(start = FOLD_INSET, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            painterResource(R.drawable.ic_chevron_right),
            contentDescription = null,
            modifier = Modifier.size(18.dp).graphicsLayer { rotationZ = turn },
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            pluralStringResource(R.plurals.earlier_messages, fold.items.size, fold.items.size),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Fades the top of what a closing fold cuts off into [color], strengthening
 * over its height as [cut] pixels go, so nothing fades before the edge
 * reaches it.
 */
private fun Modifier.cutFade(color: Color, cut: () -> Int): Modifier = drawWithCache {
    val span = CUT_FADE.toPx()
    val brush = Brush.verticalGradient(*fadeStops(color, rising = false), startY = 0f, endY = span)
    onDrawWithContent {
        drawContent()
        val strength = (cut() / span).coerceIn(0f, 1f)
        if (strength > 0f) drawRect(brush, size = Size(size.width, span), alpha = strength)
    }
}

/** A message in an open fold, set in beside a rule that runs on to the next one unless it is the [last]. */
@Composable
private fun Modifier.foldRule(last: Boolean, gap: TextUnit): Modifier {
    val color = MaterialTheme.colorScheme.outlineVariant
    val below = with(LocalDensity.current) { if (last) 0f else gap.toPx() }
    return drawBehind {
        val x = FOLD_RULE.toPx() / 2
        drawLine(color, Offset(x, 0f), Offset(x, size.height + below), strokeWidth = FOLD_RULE.toPx())
    }.padding(start = FOLD_INDENT)
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun WorkingIndicator(indicator: Indicator, modifier: Modifier) {
    Row(
        modifier
            .heightIn(min = STATUS_HEIGHT)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        LoadingIndicator(Modifier.size(STATUS_MARK))
        Text(
            stringResource(
                when (indicator) {
                    Indicator.Working -> R.string.working
                    Indicator.Compacting -> R.string.compacting
                    Indicator.Interrupting -> R.string.agent_interrupting
                },
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Says that async tool calls run on after the turn, without saying what they are. */
@Composable
private fun BackgroundHint(modifier: Modifier) {
    Row(
        modifier
            .heightIn(min = STATUS_HEIGHT)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(STATUS_MARK), contentAlignment = Alignment.Center) {
            Spacer(Modifier.size(8.dp).background(MaterialTheme.colorScheme.tertiary, CircleShape))
        }
        Text(
            stringResource(R.string.running_in_background),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Earlier history loading, or failing with **Retry**, floating over the top of the chat or Trace. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun OlderHistoryStatus(older: OlderHistory, onRetry: () -> Unit, modifier: Modifier, newer: Boolean = false) {
    AnimatedVisibility(
        visible = older == OlderHistory.Loading || older == OlderHistory.Failed,
        modifier = modifier.padding(8.dp),
        enter = fadeIn(MaterialTheme.motionScheme.defaultEffectsSpec()),
        exit = fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()),
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shadowElevation = 2.dp,
        ) {
            if (older == OlderHistory.Failed) {
                Row(
                    Modifier.padding(start = 16.dp, end = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(if (newer) R.string.message_failed else R.string.older_failed), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f, fill = false).widthIn(max = 240.dp))
                    TextButton(onClick = onRetry) { Text(stringResource(R.string.retry)) }
                }
            } else {
                val label = stringResource(if (newer) R.string.loading else R.string.older_loading)
                Box(Modifier.padding(4.dp).semantics { contentDescription = label }) {
                    LoadingIndicator(Modifier.size(32.dp))
                }
            }
        }
    }
}

/**
 * Messages that arrive live at the end rise into place, as gently as a reply
 * in progress fades in. One that starts to [rise] rises all the way, though
 * the next update no longer says it arrived.
 */
@Composable
private fun Modifier.riseIn(rise: Boolean): Modifier {
    val progress = remember { if (rise) Animatable(0f) else null } ?: return this
    val spec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    LaunchedEffect(progress) { progress.animateTo(1f, spec) }
    return graphicsLayer {
        alpha = progress.value
        translationY = (1f - progress.value) * RISE_DISTANCE.toPx()
    }
}

/** Opens links from model output outside the app, and only web and email links. */
private class ExternalLinks(private val context: Context) : UriHandler {
    override fun openUri(uri: String) {
        if (!isOpenable(uri)) return
        val intent = Intent(Intent.ACTION_VIEW, uri.toUri()).addCategory(Intent.CATEGORY_BROWSABLE)
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            // Nothing on the device opens it.
        }
    }
}

private val ChatItem.contentType: String
    get() = when (this) {
        is ChatItem.UserMessage -> USER
        is ChatItem.AgentReply -> REPLY
        is ChatItem.ToolImages -> TOOL_IMAGES
        is ChatItem.Marker -> MARKER
        is ChatItem.Refusal -> REFUSAL
        is ChatItem.Fold -> FOLD
    }

private const val EVENT_PREFIX = "event:"
private const val USER = "user"
private const val REPLY = "reply"
private const val TOOL_IMAGES = "tool-images"
private const val MARKER = "marker"
private const val REFUSAL = "refusal"
private const val FOLD = "fold"
private const val INDICATOR = "indicator"
private const val BACKGROUND = "background"
private const val EMPTY = "empty"
private const val EMPTY_HEIGHT = 0.8f
private const val OLDER_AHEAD = 3
private val STATUS_HEIGHT = 32.dp
private val ACTIONS_HEIGHT = 48.dp
private val MESSAGE_GAP = 24.sp
private val ReplyGrowth = tween<IntSize>(GLIDE_MILLIS.toInt(), easing = { glideProgress(it, duration = 1f) })
private val STATUS_MARK = 28.dp
private val FOLD_INSET = 8.dp
private val FOLD_INDENT = 18.dp
private val FOLD_RULE = 1.dp
private val CUT_FADE = 40.dp

/** How far a forming fold has closed when its messages have faded out and its line starts to fade in. */
private const val FADE_THROUGH = 0.7f

/** How long a fold takes to form over messages in view. */
private const val FORM_MILLIS = 420
private val UserBubble = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp, bottomEnd = 8.dp, bottomStart = 24.dp)
private val UserBubbleUnderImages = RoundedCornerShape(topStart = 24.dp, topEnd = 8.dp, bottomEnd = 8.dp, bottomStart = 24.dp)

/** How wide the chat and Trace read at most, centered in a wider pane. */
val ReadingWidth = 760.dp

/** The space beside content of at most [ReadingWidth] in [width], and at least 16 dp. */
fun readingMargin(width: Dp): Dp = maxOf(16.dp, (width - ReadingWidth) / 2)
private val RISE_DISTANCE = 6.dp
