package org.halo.fleet.ui.trace

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.halo.fleet.R
import org.halo.fleet.ui.itemMotion
import org.halo.fleet.sync.agentTitle
import org.halo.fleet.sync.compareDecimal
import org.halo.fleet.sync.roleTitle
import org.halo.fleet.ui.conversation.BlobImages
import org.halo.fleet.ui.conversation.ChatScroll
import org.halo.fleet.ui.conversation.ListInsets
import org.halo.fleet.ui.conversation.ImageViewer
import org.halo.fleet.ui.conversation.OlderHistory
import org.halo.fleet.ui.conversation.OlderHistoryStatus
import org.halo.fleet.ui.conversation.ReadingPosition
import org.halo.fleet.ui.conversation.readingMargin
import org.halo.fleet.ui.conversation.reporting
import org.halo.fleet.ui.LocalHeaderFocus

/**
 * An agent's conversation as Trace: a compact timeline of its events, the
 * response in progress, steering messages not yet taken in, what the agent
 * is doing, and the async calls still running. It follows new content like
 * the chat, and opening a row stops following. Each new count from
 * [latestRequests], such as after sending, glides to the end. Rows are
 * keyed and keep their arguments while unchanged, so a live update
 * recomposes only the rows it changes. [rowContent] draws each row, and is
 * only replaced by tests.
 */
@Composable
fun TraceList(
    trace: TraceState,
    older: OlderHistory,
    latestRequests: () -> Int,
    images: BlobImages,
    roleTitles: Map<String, String>,
    onToggleRow: (String) -> Unit,
    onOpenAgent: (String) -> Unit,
    onShowCall: (String) -> Unit,
    onRevealed: (String) -> Unit,
    onRetryChildren: () -> Unit,
    onLoadOlder: () -> Unit,
    onLeave: (ReadingPosition) -> Unit,
    modifier: Modifier = Modifier,
    // It captures nothing: a composable lambda that did would recompose every row whenever Trace does.
    rowContent: @Composable (
        row: TraceRow,
        expanded: Boolean,
        images: BlobImages,
        roleTitles: Map<String, String>,
        onToggle: (String) -> Unit,
        onOpenAgent: (String) -> Unit,
        onOpenImage: (String) -> Unit,
        onRawEvents: (TraceRow) -> Unit,
    ) -> Unit = { row, expanded, images, roleTitles, onToggle, onOpenAgent, onOpenImage, onRawEvents ->
        TraceRowView(row, expanded, images, roleTitles, onToggle, onOpenAgent, onOpenImage, onRawEvents)
    },
) {
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val scroll = remember(list) {
        with(density) { ChatScroll(list, scope, margin = 16.dp.toPx(), latestDistance = 80.dp.toPx()) { null } }
    }
    var positioned by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<String?>(null) }
    var raw by remember { mutableStateOf<TraceRow?>(null) }
    val focus = remember { TraceFocus(scope) }
    val header = LocalHeaderFocus.current
    val currentLoadOlder by rememberUpdatedState(onLoadOlder)
    val currentLeave by rememberUpdatedState(onLeave)
    val currentRevealed by rememberUpdatedState(onRevealed)
    val rows = trace.rows
    val live = trace.live
    val pending = trace.pending
    val indicator = trace.indicator
    val running = trace.running
    val expanded = trace.expanded
    val toggle: (String) -> Unit = remember(scroll, onToggleRow) {
        { key ->
            // Opening a row is reading, so new activity stops pulling the view to the end.
            if (key !in trace.expanded) scroll.stopFollowing()
            onToggleRow(key)
        }
    }

    // The first layout already shows where the reader left off, a call it was opened at, or the end.
    val restore = remember { trace.restore?.takeUnless { it.end } }
    val restoreIndex = remember { restore?.let { rows.indexOfPosition(it) } }
    val itemCount = rows.size + live.size + pending.size + (if (indicator != null) 1 else 0) +
        (if (trace.childrenFailed) 1 else 0) + (if (running.isNotEmpty()) running.size + 1 else 0) + (if (trace.empty) 1 else 0)
    val requested = remember { BooleanArray(1) }
    SideEffect {
        if (!requested[0] && itemCount > 0) {
            requested[0] = true
            if (restore != null && restoreIndex != null) list.requestScrollToItem(restoreIndex, restore.offset) else list.requestScrollToItem(itemCount - 1)
        }
    }
    LaunchedEffect(scroll) {
        snapshotFlow { list.layoutInfo.totalItemsCount }.first { it > 0 }
        if (restore != null && restoreIndex != null) scroll.place(restoreIndex, restore.offset) else scroll.toLatest(smooth = false)
        positioned = true
        // Focus goes back to the agent link it was on, or to a call opened from its subagent.
        val saved = trace.restore
        val key = saved?.key
        when {
            saved?.focusAgent != null -> focus.target = TraceTarget.Link(saved.focusAgent, saved.focusRunning)
            saved?.focusRow == true && key != null && restoreIndex != null -> focus.target = TraceTarget.Row(key)
            else -> header?.requestIfNowhere()
        }
        scroll.keepFollowing()
    }
    LaunchedEffect(scroll) {
        snapshotFlow { positioned && older == OlderHistory.Available && list.firstVisibleItemIndex < OLDER_AHEAD }
            .collect { if (it) currentLoadOlder() }
    }
    LaunchedEffect(scroll) {
        // A call shown from the running list comes into view once its row exists.
        snapshotFlow { trace.reveal?.let { key -> key to trace.rows.indexOfFirst { it.key == key } } }
            .collect { found ->
                val (key, index) = found ?: return@collect
                if (index >= 0 && positioned) {
                    scroll.place(index, 0)
                    focus.target = TraceTarget.Row(key)
                    currentRevealed(key)
                }
            }
    }
    LaunchedEffect(scroll) {
        // Sending a message glides to the end and follows again, as in chat.
        snapshotFlow(latestRequests).drop(1).collect { if (positioned) scroll.toLatest(smooth = true) }
    }
    val oldest = rows.firstOrNull()?.key
    LaunchedEffect(oldest) { scroll.stopGlide() }
    DisposableEffect(scroll) {
        trace.position = { scroll.eventPosition { key -> trace.rows.find { it.key == key }?.cursor } }
        onDispose {
            trace.position = null
            val link = focus.link
            if (positioned) currentLeave(scroll.readingPosition().copy(focusAgent = link?.agent, focusRunning = link?.running == true))
        }
    }
    LaunchedEffect(focus.target) {
        // A target that is not laid out soon, such as a link in a closed row, does not take focus later.
        if (focus.target == null) return@LaunchedEffect
        repeat(TARGET_FRAMES) { withFrameNanos {} }
        focus.target = null
    }
    LaunchedEffect(running) {
        // A finished call takes its links with it. Focus goes to the first call still running, or to the header.
        val call = focus.runningCall ?: return@LaunchedEffect
        if (running.any { it.id == call }) return@LaunchedEffect
        focus.runningCall = null
        val next = running.firstOrNull()
        if (next != null) focus.target = TraceTarget.Call(next.id) else header?.request()
    }

    val insets = remember { ListInsets() }
    // Focus that moves the view, as keys do, is the reader moving.
    val bringIntoView = LocalBringIntoViewSpec.current
    val focusScrolling = remember(bringIntoView, scroll) { bringIntoView.reporting(scroll::stopFollowing) }
    BoxWithConstraints(modifier.fillMaxSize().then(insets.modifier)) {
        // Rows pad their own content, so they line up with the chat's text.
        val side = readingMargin(maxWidth) - ROW_INSET
        CompositionLocalProvider(LocalBringIntoViewSpec provides focusScrolling, LocalTraceFocus provides focus) {
            LazyColumn(
                state = list,
                modifier = Modifier.fillMaxSize().nestedScroll(scroll.readerScrolling),
                contentPadding = PaddingValues(
                    start = side,
                    end = side,
                    top = 8.dp,
                    bottom = 24.dp + insets.bottom(),
                ),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(rows, key = { it.key }, contentType = { it.kind }) { row ->
                    rowContent(row, row.key in expanded, images, roleTitles, toggle, onOpenAgent, { viewing = it }, { raw = it })
                }
                items(live, key = { it.key }, contentType = { it.kind }) { row ->
                    rowContent(row, row.key in expanded, images, roleTitles, toggle, onOpenAgent, { viewing = it }, { raw = it })
                }
                // Rows stand in for one another as they stream and commit, and open in place,
                // so only what is added around them fades.
                items(pending, key = { it.key }, contentType = { PENDING }) { line -> PendingLineView(line, Modifier.itemMotion(this, move = false)) }
                if (indicator != null) {
                    item(key = INDICATOR, contentType = INDICATOR) { IndicatorLine(indicator, Modifier.itemMotion(this, move = false, fadeOut = false)) }
                }
                if (trace.childrenFailed) {
                    item(key = CHILDREN_FAILED, contentType = CHILDREN_FAILED) { ChildrenFailed(onRetryChildren, Modifier.itemMotion(this, move = false)) }
                }
                if (running.isNotEmpty()) {
                    item(key = RUNNING, contentType = RUNNING) { RunningHeading(Modifier.itemMotion(this, move = false)) }
                    items(running, key = { "running:${it.id}" }, contentType = { RUNNING_CALL }) { call ->
                        RunningCall(
                            call,
                            roleTitles,
                            onShowCall,
                            onOpenAgent,
                            Modifier.itemMotion(this, move = false).onFocusChanged {
                                if (it.hasFocus) {
                                    focus.runningCall = call.id
                                } else if (focus.runningCall == call.id && trace.running.any { running -> running.id == call.id }) {
                                    focus.runningCall = null
                                }
                            },
                        )
                    }
                }
                if (trace.empty) {
                    item(key = EMPTY, contentType = EMPTY) {
                        Text(
                            stringResource(R.string.no_messages),
                            modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
        OlderHistoryStatus(older, onLoadOlder, Modifier.align(Alignment.TopCenter))
        AnimatedVisibility(
            visible = positioned && scroll.showLatest,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.End))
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
    raw?.let { row -> RawEventsDialog(row.rawEvents(), onClose = { raw = null }) }
}

/** Where the reader was: its own row, or the first row from its event on. */
internal fun List<TraceRow>.indexOfPosition(position: ReadingPosition): Int? {
    position.key?.let { key -> indexOfFirst { it.key == key }.takeIf { it >= 0 }?.let { return it } }
    val cursor = position.cursor ?: return null
    return indexOfFirst { row -> row.cursor?.let { compareDecimal(it, cursor) >= 0 } == true }.takeIf { it >= 0 }
}

@Composable
private fun PendingLineView(line: PendingLine, modifier: Modifier) {
    val label = stringResource(R.string.trace_pending)
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .clearAndSetSemantics { contentDescription = "$label: ${line.text}" }
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(painterResource(R.drawable.ic_schedule), contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.secondary)
        Text(line.text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun IndicatorLine(indicator: TraceIndicator, modifier: Modifier) {
    val text = when (indicator) {
        TraceIndicator.Working -> stringResource(R.string.working)
        TraceIndicator.Compacting -> stringResource(R.string.compacting)
        TraceIndicator.Interrupting -> stringResource(R.string.agent_interrupting)
        is TraceIndicator.Running -> stringResource(R.string.trace_running_tool, indicator.tool)
        is TraceIndicator.RunningTools -> pluralStringResource(R.plurals.trace_running_tools, indicator.count, indicator.count)
    }
    Row(
        modifier
            .heightIn(min = 40.dp)
            .padding(horizontal = 12.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        LoadingIndicator(Modifier.size(28.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ChildrenFailed(onRetry: () -> Unit, modifier: Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(start = 12.dp)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.trace_subagents_failed),
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
        )
        TextButton(onClick = onRetry) { Text(stringResource(R.string.retry)) }
    }
}

@Composable
private fun RunningHeading(modifier: Modifier) {
    Text(
        stringResource(R.string.running_in_background),
        modifier = modifier
            .padding(start = 12.dp, top = 20.dp, bottom = 4.dp)
            .semantics { heading() },
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
    )
}

/** A running async call: its name and arguments linking to the call, and the agents it created. */
@Composable
private fun RunningCall(
    call: BackgroundCall,
    roleTitles: Map<String, String>,
    onShowCall: (String) -> Unit,
    onOpenAgent: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Agents' titles often repeat the arguments. Their links say enough on their own.
    val repeated = call.children.isNotEmpty() && call.children.all { agentTitle(it, roleTitles.roleTitle(it.role)) == call.summary }
    val summary = when {
        repeated || (call.summary.isEmpty() && call.children.isNotEmpty()) -> ""
        call.summary.isNotEmpty() -> call.summary
        call.loaded -> stringResource(R.string.trace_no_arguments)
        else -> stringResource(R.string.trace_earlier_call_not_loaded)
    }
    val show = stringResource(R.string.trace_show_call)
    val description = listOf(call.name, summary, show).filter { it.isNotEmpty() }.joinToString(" · ")
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(bottom = if (call.children.isEmpty()) 0.dp else 4.dp)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .traceFocus(TraceTarget.Call(call.id))
                    .clickable(onClickLabel = show, role = Role.Button) { onShowCall(call.id) }
                    .clearAndSetSemantics {
                        contentDescription = description
                        role = Role.Button
                        onClick(show) { onShowCall(call.id); true }
                    }
                    .padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(painterResource(R.drawable.ic_schedule), contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.tertiary)
                Text(
                    call.name,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                )
                Text(
                    summary,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Icon(painterResource(R.drawable.ic_arrow_upward), contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (call.children.isNotEmpty()) {
                AgentLinks(call.children, roleTitles, onOpenAgent, Modifier.padding(horizontal = 4.dp), running = true)
            }
        }
    }
}

private const val PENDING = "pending"
private const val INDICATOR = "indicator"
private const val CHILDREN_FAILED = "children-failed"
private const val RUNNING = "running"
private const val RUNNING_CALL = "running-call"
private const val EMPTY = "empty"
private const val OLDER_AHEAD = 3
private val ROW_INSET = 8.dp
private const val TARGET_FRAMES = 3
