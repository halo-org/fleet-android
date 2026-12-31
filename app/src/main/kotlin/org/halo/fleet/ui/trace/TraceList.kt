package org.halo.fleet.ui.trace

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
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
import androidx.compose.ui.layout.layout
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
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.halo.fleet.R
import org.halo.fleet.ui.itemMotion
import org.halo.fleet.sync.compareDecimal
import org.halo.fleet.ui.conversation.ChatScroll
import org.halo.fleet.ui.conversation.END_GAP
import org.halo.fleet.ui.conversation.edgeFades
import org.halo.fleet.ui.conversation.historyWhileScrolling
import org.halo.fleet.ui.conversation.rememberListInsets
import org.halo.fleet.ui.conversation.uncovered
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
 * the chat, and selecting a row, which opens its details, stops following.
 * Each new count from [latestRequests], such as after sending, glides to
 * the end. Rows are keyed and keep their arguments while unchanged, so a
 * live update recomposes only the rows it changes. [rowContent] draws each
 * row, and is only replaced by tests.
 */
@Composable
fun TraceList(
    trace: TraceState,
    older: OlderHistory,
    latestRequests: () -> Int,
    onSelectRow: (String) -> Unit,
    onShowCall: (String) -> Unit,
    onRevealed: (String) -> Unit,
    onLoadOlder: () -> Unit,
    onLeave: (ReadingPosition) -> Unit,
    modifier: Modifier = Modifier,
    // It captures nothing: a composable lambda that did would recompose every row whenever Trace does.
    rowContent: @Composable (row: TraceRow, selected: Boolean, onSelect: (String) -> Unit) -> Unit = { row, selected, onSelect ->
        TraceRowView(row, selected, onSelect)
    },
) {
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val scroll = remember(list) {
        with(density) { ChatScroll(list, scope, margin = 16.dp.toPx(), latestDistance = 80.dp.toPx()) { null } }
    }
    var positioned by remember { mutableStateOf(false) }
    val focus = remember { TraceFocus() }
    val header = LocalHeaderFocus.current
    val currentOlder by rememberUpdatedState(older)
    val currentLoadOlder by rememberUpdatedState(onLoadOlder)
    val currentLeave by rememberUpdatedState(onLeave)
    val currentRevealed by rememberUpdatedState(onRevealed)
    val rows = scroll.historyWhileScrolling(trace.rows) { it.key }
    val currentRows by rememberUpdatedState(rows)
    val live = trace.live
    val pending = trace.pending
    val indicator = trace.indicator
    val timelineSize = rows.size + live.size + pending.size + (if (indicator != null) 1 else 0)
    val running = scroll.historyWhileScrolling(trace.running, start = timelineSize + 1) { it.id }
    val selected = trace.selected
    val select: (String) -> Unit = remember(scroll, onSelectRow) {
        { key ->
            // Opening a row's details is reading, so new activity stops pulling the view to the end.
            scroll.stopFollowing()
            onSelectRow(key)
        }
    }

    fun indexOf(position: ReadingPosition): Int? {
        val key = position.key
        if (key?.startsWith("running:") != true) return rows.indexOfPosition(position)
        val id = key.removePrefix("running:")
        val call = running.indexOfFirst { it.id == id }
        return if (call >= 0) timelineSize + 1 + call else null
    }

    // A page can move the anchor beyond lazy layout's key lookup range. A batch of
    // completed calls can do the same thing to a reader in the running list.
    val previousRows = remember { arrayOf(rows) }
    val previousRunning = remember { arrayOf(running) }
    if (previousRows[0] !== rows || previousRunning[0] !== running) {
        SideEffect {
            previousRows[0] = rows
            previousRunning[0] = running
            if (positioned && !scroll.following && !list.isScrollInProgress) {
                val position = scroll.readingPosition()
                val first = list.firstVisibleItemIndex
                if (rows.getOrNull(first)?.key != position.key) {
                    val index = indexOf(position)
                    if (index != null && index != first) list.requestScrollToItem(index, position.offset)
                }
            }
        }
    }

    // The first layout already shows where the reader left off, a call it was opened at, or the end.
    val restore = remember { trace.restore?.takeUnless { it.end } }
    val restoreIndex = remember { restore?.let { indexOf(it) } }
    val itemCount = timelineSize + (if (running.isNotEmpty()) running.size + 1 else 0) + (if (trace.empty) 1 else 0)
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
        // Focus goes to a call opened from its subagent.
        val saved = trace.restore
        val key = saved?.key
        if (saved?.focusRow == true && key != null && restoreIndex != null) focus.target = TraceTarget.Row(key) else header?.requestIfNowhere()
        scroll.keepFollowing()
    }
    LaunchedEffect(scroll) {
        snapshotFlow { positioned && currentOlder == OlderHistory.Available && currentRows === trace.rows && list.firstVisibleItemIndex < OLDER_AHEAD }
            .collect { if (it) currentLoadOlder() }
    }
    LaunchedEffect(scroll) {
        // A call shown from the running list comes into view once its row exists.
        snapshotFlow { if (!positioned) null else trace.reveal?.let { key -> key to currentRows.indexOfFirst { it.key == key } } }
            .collect { found ->
                val (key, index) = found ?: return@collect
                if (index >= 0) {
                    scroll.place(index, 0)
                    scroll.stopFollowing()
                    currentRevealed(key)
                }
            }
    }
    LaunchedEffect(scroll) {
        // Sending a message glides to the end and follows again, as in chat.
        snapshotFlow(latestRequests).drop(1).collect { if (positioned) scroll.toLatest(smooth = true) }
    }
    DisposableEffect(scroll) {
        trace.position = { scroll.eventPosition { key -> trace.rows.find { it.key == key }?.cursor } }
        onDispose {
            trace.position = null
            if (positioned) currentLeave(scroll.readingPosition())
        }
    }
    // Closing a row's details gives focus back to the row.
    var lastSelected by remember { mutableStateOf(selected) }
    LaunchedEffect(selected) {
        val closed = lastSelected.takeIf { selected == null }
        lastSelected = selected
        if (closed != null) focus.target = TraceTarget.Row(closed)
    }
    LaunchedEffect(focus.target) {
        // A target that is not laid out soon, such as a row that went, does not take focus later.
        if (focus.target == null) return@LaunchedEffect
        repeat(TARGET_FRAMES) { withFrameNanos {} }
        focus.target = null
    }
    LaunchedEffect(running) {
        // Focus on a call that finishes goes to the first call still running, or to the header.
        val call = focus.runningCall ?: return@LaunchedEffect
        if (running.any { it.id == call }) return@LaunchedEffect
        focus.runningCall = null
        val next = running.firstOrNull()
        if (next != null) focus.target = TraceTarget.Call(next.id) else header?.request()
    }

    val insets = rememberListInsets()
    val background = MaterialTheme.colorScheme.background
    // Focus that moves the view, as keys do, is the reader moving.
    val bringIntoView = LocalBringIntoViewSpec.current
    val focusScrolling = remember(bringIntoView, scroll, insets) { bringIntoView.uncovered(insets).reporting(scroll::stopFollowing) }
    BoxWithConstraints(modifier.fillMaxSize().then(insets.modifier)) {
        // Rows pad their own content, so they line up with the chat's text.
        val side = readingMargin(maxWidth) - ROW_INSET
        CompositionLocalProvider(LocalBringIntoViewSpec provides focusScrolling, LocalTraceFocus provides focus) {
            LazyColumn(
                state = list,
                modifier = Modifier
                    .fillMaxSize()
                    .then(remember(insets, list, background) { Modifier.edgeFades(insets, list, background) })
                    .nestedScroll(scroll.readerScrolling),
                contentPadding = remember(insets, side) { insets.padding(horizontal = side, top = 8.dp, gap = END_GAP) },
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(rows, key = { it.key }, contentType = { it.kind }) { row ->
                    rowContent(row, row.key == selected, select)
                }
                items(live, key = { it.key }, contentType = { it.kind }) { row ->
                    rowContent(row, row.key == selected, select)
                }
                // Rows stand in for one another as they stream and commit, so only what is added around them fades.
                items(pending, key = { it.key }, contentType = { PENDING }) { line -> PendingLineView(line, Modifier.itemMotion(this, move = false)) }
                if (indicator != null) {
                    item(key = INDICATOR, contentType = INDICATOR) { IndicatorLine(indicator, Modifier.itemMotion(this, move = false, fadeOut = false)) }
                }
                if (running.isNotEmpty()) {
                    item(key = RUNNING, contentType = RUNNING) { RunningHeading(Modifier.itemMotion(this, move = false)) }
                    items(running, key = { "running:${it.id}" }, contentType = { RUNNING_CALL }) { call ->
                        RunningCall(
                            call,
                            onShowCall,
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
    }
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
    val description = if (line.fromTask) stringResource(R.string.trace_pending_task) else label
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .clearAndSetSemantics { contentDescription = "$description: ${line.text}" }
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            painterResource(if (line.fromTask) R.drawable.ic_dot else R.drawable.ic_schedule),
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = if (line.fromTask) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.secondary,
        )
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

/** A running async call: its name, arguments and count of agents created, linking to the call. */
@Composable
private fun RunningCall(
    call: BackgroundCall,
    onShowCall: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val summary = when {
        call.summary.isNotEmpty() -> call.summary
        call.loaded -> stringResource(R.string.trace_no_arguments)
        else -> stringResource(R.string.trace_earlier_call_not_loaded)
    }
    val count = subagentCount(call.subagents)
    val show = stringResource(R.string.trace_show_call)
    val description = listOfNotNull(call.name, summary, count, show).filter { it.isNotEmpty() }.joinToString(" · ")
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = modifier.fillMaxWidth()) {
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
            // One line for the name and arguments, which give way to the count however long the name.
            Text(
                buildAnnotatedString {
                    withStyle(MaterialTheme.typography.labelLarge.toSpanStyle()) { append(call.name) }
                    append("  ")
                    withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurfaceVariant)) { append(summary) }
                },
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (count != null) SubagentCount(count, modifier = Modifier.layout { child, constraints ->
                // Keep room for the name, two gaps and the Show call arrow even at large text.
                val room = (constraints.maxWidth - 42.dp.roundToPx()).coerceAtLeast(0)
                val label = child.measure(constraints.copy(maxWidth = maxOf(room / 2, room - 64.dp.roundToPx())))
                layout(label.width, label.height) { label.place(0, 0) }
            })
            Icon(painterResource(R.drawable.ic_arrow_upward), contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private const val PENDING = "pending"
private const val INDICATOR = "indicator"
private const val RUNNING = "running"
private const val RUNNING_CALL = "running-call"
private const val EMPTY = "empty"
private const val OLDER_AHEAD = 3
private val ROW_INSET = 8.dp
private const val TARGET_FRAMES = 3
