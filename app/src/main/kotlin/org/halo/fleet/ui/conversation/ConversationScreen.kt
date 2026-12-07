package org.halo.fleet.ui.conversation

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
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
                    ChatList(chat, images, onLoadOlder, onLeave)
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
    // It captures nothing: a composable lambda that did would recompose every item whenever the chat does.
    itemContent: @Composable LazyItemScope.(item: ChatItem, images: BlobImages, rise: Boolean, onOpenImage: (String) -> Unit) -> Unit =
        { item, images, rise, onOpenImage -> ChatItemView(item, images, onOpenImage, Modifier.riseIn(rise)) },
) {
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val scroll = remember(list) {
        with(density) {
            ChatScroll(list, scope, margin = 16.dp.toPx(), latestDistance = 80.dp.toPx()) {
                if (chat.preview != null) chat.history.size else chat.history.lastIndex.takeIf { it >= 0 && chat.history[it] is ChatItem.AgentReply }
            }
        }
    }
    var positioned by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<String?>(null) }
    val currentLoadOlder by rememberUpdatedState(onLoadOlder)
    val currentLeave by rememberUpdatedState(onLeave)
    val header = LocalHeaderFocus.current
    val showPreview by remember { derivedStateOf { chat.preview != null } }
    val history = chat.history
    val pending = chat.pending
    val status = chat.status
    val rising = chat.rising
    // Only the newest finished reply shows its actions; the others keep them behind a long-press.

    // The first layout already shows where the reader left off, or the end.
    val restore = remember { chat.restore?.takeUnless { it.end } }
    val restoreIndex = remember { restore?.let { history.indexOfPosition(it) } }
    val itemCount = history.size + (if (showPreview) 1 else 0) + pending.size +
        (if (status.indicator != null) 1 else 0) + (if (status.background) 1 else 0) + (if (status.empty) 1 else 0)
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
        scroll.keepFollowing()
    }
    LaunchedEffect(scroll) {
        // Earlier history loads as its top comes into view.
        snapshotFlow { positioned && chat.older == OlderHistory.Available && list.firstVisibleItemIndex < OLDER_AHEAD }
            .collect { if (it) currentLoadOlder() }
    }
    LaunchedEffect(scroll) {
        // Sending a message glides to the end and follows again.
        snapshotFlow { chat.latestRequests }.drop(1).collect { if (positioned) scroll.toLatest(smooth = true) }
    }
    // Earlier history moves everything below it, so a glide's place is no longer where it was.
    val oldest = history.firstOrNull()?.key
    LaunchedEffect(oldest) { scroll.stopGlide() }
    DisposableEffect(scroll) {
        chat.position = { scroll.eventPosition { key -> (key as? String)?.takeIf { it.startsWith(EVENT_PREFIX) }?.removePrefix(EVENT_PREFIX) } }
        onDispose {
            chat.position = null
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
        CompositionLocalProvider(LocalBringIntoViewSpec provides focusScrolling) {
            LazyColumn(
                state = list,
                modifier = Modifier
                    .fillMaxSize()
                    .then(remember(insets, list, background) { Modifier.edgeFades(insets, list, background) })
                    .nestedScroll(scroll.readerScrolling),
                contentPadding = remember(insets, side) { insets.padding(horizontal = side, top = 8.dp, gap = END_GAP) },
                // In sp, like the space inside replies, so messages stay further apart than paragraphs.
                verticalArrangement = Arrangement.spacedBy(with(density) { MESSAGE_GAP.toDp() }),
            ) {
                // Messages swap in for the reply in progress and the steering they were, so
                // they neither fade nor move; those that arrive live rise into place instead.
                items(history, key = { it.key }, contentType = { it.contentType }) { item ->
                    itemContent(item, images, item.key in rising) { viewing = it }
                }
                if (showPreview) {
                    item(key = ChatItem.PREVIEW, contentType = REPLY) {
                        chat.preview?.let { ChatItemView(it, images, onOpenImage = {}, Modifier.itemMotion(this, move = false, fadeOut = false)) }
                    }
                }
                items(pending, key = { it.key }, contentType = { it.contentType }) { item ->
                    itemContent(item, images, item.key in rising) { viewing = it }
                }
                status.indicator?.let { indicator ->
                    item(key = INDICATOR, contentType = INDICATOR) { WorkingIndicator(indicator, Modifier.itemMotion(this, move = false, fadeOut = false)) }
                }
                if (status.background) {
                    item(key = BACKGROUND, contentType = BACKGROUND) { BackgroundHint(Modifier.itemMotion(this, move = false)) }
                }
                if (status.empty) {
                    item(key = EMPTY, contentType = EMPTY) {
                        NoMessages(Modifier.itemMotion(this, move = false, fadeOut = false).fillParentMaxHeight(EMPTY_HEIGHT))
                    }
                }
            }
        }
        OlderHistoryStatus(chat.older, onLoadOlder, Modifier.align(Alignment.TopCenter))
        AnimatedVisibility(
            visible = positioned && scroll.showLatest,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.End))
                .offset { IntOffset(0, -insets.covered) }
                .padding(16.dp),
            enter = fadeIn(MaterialTheme.motionScheme.fastEffectsSpec()) + scaleIn(MaterialTheme.motionScheme.fastSpatialSpec()),
            exit = fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()) + scaleOut(MaterialTheme.motionScheme.fastSpatialSpec()),
        ) {
            SmallFloatingActionButton(onClick = { scope.launch { scroll.toLatest(smooth = true) } }) {
                Icon(painterResource(R.drawable.ic_arrow_downward), contentDescription = stringResource(R.string.scroll_to_latest))
            }
        }
    }
    viewing?.let { ImageViewer(it, images, onClose = { viewing = null }) }
}

/** Where the reader was, or the first item from that point on when it is gone or was in Trace. */
private fun List<ChatItem>.indexOfPosition(position: ReadingPosition): Int? {
    val key = position.key
    if (key != null) indexOfFirst { it.key == key }.takeIf { it >= 0 }?.let { return it }
    val cursor = position.cursor ?: key?.takeIf { it.startsWith(EVENT_PREFIX) }?.removePrefix(EVENT_PREFIX) ?: return null
    return indexOfFirst { it.key.startsWith(EVENT_PREFIX) && compareDecimal(it.key.removePrefix(EVENT_PREFIX), cursor) >= 0 }
        .takeIf { it >= 0 }
}

/** One message or marker. */
@Composable
internal fun ChatItemView(item: ChatItem, images: BlobImages, onOpenImage: (String) -> Unit, modifier: Modifier = Modifier) {
    when (item) {
        is ChatItem.UserMessage -> UserMessage(item, images, onOpenImage, modifier)
        is ChatItem.AgentReply -> AgentReply(item, modifier)
        is ChatItem.ToolImages -> ToolImages(item, images, onOpenImage, modifier)
        is ChatItem.Marker -> Marker(item.kind, modifier)
    }
}

@Composable
private fun UserMessage(message: ChatItem.UserMessage, images: BlobImages, onOpenImage: (String) -> Unit, modifier: Modifier) {
    val label = stringResource(R.string.your_message)
    Column(
        modifier
            .fillMaxWidth()
            .padding(start = 56.dp)
            .semantics { contentDescription = label },
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (message.text.isNotEmpty()) {
            Surface(
                shape = UserBubble,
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
        if (message.images.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (id in message.images) BlobImage(id, images, onOpenImage)
            }
        }
    }
}

@Composable
private fun AgentReply(reply: ChatItem.AgentReply, modifier: Modifier) {
    val label = stringResource(if (reply.streaming) R.string.agent_response_in_progress else R.string.agent_response)
    Column(modifier.fillMaxWidth().semantics { contentDescription = label }) {
        ReplyActions(reply) { MarkdownBlocks(reply.blocks) }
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
private fun ToolImages(item: ChatItem.ToolImages, images: BlobImages, onOpenImage: (String) -> Unit, modifier: Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(R.string.tool_images),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (id in item.images) BlobImage(id, images, onOpenImage)
        }
    }
}

/** A turn that ended early or a compaction, as a quiet line of its own in the middle. */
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

@Composable
private fun NoMessages(modifier: Modifier) {
    EmptyState(R.drawable.ic_chat, stringResource(R.string.no_messages), modifier)
}

/** Earlier history loading, or failing with **Retry**, floating over the top of the chat or Trace. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun OlderHistoryStatus(older: OlderHistory, onRetry: () -> Unit, modifier: Modifier) {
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
                    Text(stringResource(R.string.older_failed), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.widthIn(max = 240.dp))
                    TextButton(onClick = onRetry) { Text(stringResource(R.string.retry)) }
                }
            } else {
                val label = stringResource(R.string.older_loading)
                Box(Modifier.padding(4.dp).semantics { contentDescription = label }) {
                    LoadingIndicator(Modifier.size(32.dp))
                }
            }
        }
    }
}

/** Messages that arrive live at the end rise into place. */
@Composable
private fun Modifier.riseIn(rise: Boolean): Modifier {
    if (!rise) return this
    val progress = remember { Animatable(0f) }
    val spec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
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
    }

private const val EVENT_PREFIX = "event:"
private const val USER = "user"
private const val REPLY = "reply"
private const val TOOL_IMAGES = "tool-images"
private const val MARKER = "marker"
private const val INDICATOR = "indicator"
private const val BACKGROUND = "background"
private const val EMPTY = "empty"
private const val EMPTY_HEIGHT = 0.8f
private const val OLDER_AHEAD = 3
private val STATUS_HEIGHT = 32.dp
private val ACTIONS_HEIGHT = 48.dp
private val MESSAGE_GAP = 24.sp
private val STATUS_MARK = 28.dp
private val UserBubble = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp, bottomEnd = 8.dp, bottomStart = 24.dp)

/** How wide the chat and Trace read at most, centered in a wider pane. */
val ReadingWidth = 760.dp

/** The space beside content of at most [ReadingWidth] in [width], and at least 16 dp. */
fun readingMargin(width: Dp): Dp = maxOf(16.dp, (width - ReadingWidth) / 2)
private val RISE_DISTANCE = 6.dp
