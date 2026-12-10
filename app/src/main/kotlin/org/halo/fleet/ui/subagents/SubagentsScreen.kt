package org.halo.fleet.ui.subagents

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.halo.fleet.R
import org.halo.fleet.SignedInSession
import org.halo.fleet.sync.Agents
import org.halo.fleet.sync.ChildSummary
import org.halo.fleet.sync.agentTitle
import org.halo.fleet.sync.link
import org.halo.fleet.sync.newestMetadata
import org.halo.fleet.sync.rememberAncestors
import org.halo.fleet.sync.roleTitle
import org.halo.fleet.ui.DetailChrome
import org.halo.fleet.ui.DetailScreen
import org.halo.fleet.ui.EmptyState
import org.halo.fleet.ui.RetryButton
import org.halo.fleet.ui.agents.StatusDot
import org.halo.fleet.ui.agents.WRAPPED_TITLE_SCALE
import org.halo.fleet.ui.agents.relativeTimeText
import org.halo.fleet.ui.conversation.ReadingWidth
import org.halo.fleet.ui.itemMotion
import org.halo.fleet.ui.roles.SectionHeading
import org.halo.fleet.ui.trace.AgentDot
import org.halo.fleet.ui.trace.agentDot
import org.halo.fleet.ui.trace.callName
import org.halo.fleet.ui.trace.color
import org.halo.fleet.ui.trace.linkRole
import org.halo.fleet.ui.trace.subagentStatus

/**
 * The subagents of agent [parent], or only those its tool [call] created,
 * over the agent in its pane. Its pages and place last as long as the
 * screen's place in the back stack, kept current while it shows, and
 * through process death the place and how many pages were read. A
 * call is named as Trace last showed it, or by its ID when this session
 * has not shown it.
 */
@Composable
fun SubagentsScreen(
    signedIn: SignedInSession,
    parent: String,
    call: String?,
    agents: Agents,
    roleTitles: Map<String, String>,
    chrome: DetailChrome,
) {
    var pages by rememberSaveable { mutableStateOf(IntArray(0)) }
    val known by signedIn.knownAgents.state.collectAsStateWithLifecycle()
    val model = viewModel {
        SubagentsModel(
            parent = parent,
            call = call,
            read = signedIn::read,
            follow = signedIn::follow,
            foreground = signedIn.foreground,
            rootRestarts = signedIn.agents.restarts,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
            restore = pages.takeIf { it.isNotEmpty() },
            // As after process death: an agent deleted meanwhile leaves, as its conversation would.
            parentKnown = agents[parent] != null || known[parent] != null,
            onParent = { details ->
                if (details == null) {
                    // A subagent goes only with its root, so the tree it belongs to is gone.
                    val above = newestMetadata(signedIn.agents.state.value.agents[parent], signedIn.knownAgents[parent])?.parent?.agent
                    signedIn.agents.deleteTree(parent, above)
                } else {
                    signedIn.knownAgents.link(details, signedIn.agents)
                }
            },
        )
    }
    LaunchedEffect(model) {
        snapshotFlow { model.rows }.collect { pages = model.pagesRead() }
    }
    // It follows its subagents only while it shows, and its stream then counts for the connection status, as an open
    // conversation's does.
    val owner = remember { Any() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(model, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            model.showing(true)
            try {
                snapshotFlow { model.streamStatus }.collect { signedIn.conversationStatus(owner, it) }
            } finally {
                model.showing(false)
                signedIn.conversationStatus(owner, null)
            }
        }
    }
    LaunchedEffect(model) { model.show() }
    val summary = agents[parent]
    // The collection starts again without a settled or nested agent after a reconnect, so its newest name is kept.
    LaunchedEffect(summary) { summary?.let(signedIn.knownAgents::remember) }
    val parentMetadata = newestMetadata(summary, known[parent])
    val parentTitle = parentMetadata?.let { agentTitle(it, roleTitles.roleTitle(it.role)) }
        ?: stringResource(R.string.agent_fallback_title, parent.takeLast(6))
    // The screen closes with its root only once the agents between them are known, as after process death.
    val above = parentMetadata?.parent?.agent
    LaunchedEffect(above) {
        if (above == null) return@LaunchedEffect
        try {
            signedIn.knownAgents.rememberAncestors(above, signedIn.agents, signedIn::read)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Showing this screen again tries again.
        }
    }
    // Read once and kept, since a call's name and arguments never change.
    val scope = call?.let {
        rememberSaveable(saver = CallScopeSaver) {
            val name = signedIn.conversations.trace(parent)?.callName(call)
            CallScope(call, name?.name, name?.summary.orEmpty())
        }
    }
    SubagentsContent(
        rows = model.rows,
        roleTitles = roleTitles,
        parentTitle = parentTitle,
        chrome = chrome,
        onLoad = model::load,
        onOpening = signedIn.agents::merge,
        scope = scope,
        onShowAll = { chrome.onOpenSubagents(parent, null) },
    )
}

/** The tool call a Subagents screen lists the subagents of: its [id], and its [name] and arguments when known. */
@Immutable
data class CallScope(val id: String, val name: String? = null, val summary: String = "")

private val CallScopeSaver = listSaver<CallScope, String?>(
    save = { listOf(it.id, it.name, it.summary) },
    restore = { CallScope(it[0]!!, it[1], it[2].orEmpty()) },
)

/**
 * The Subagents screen: one list, the live subagents and then, under
 * “Ended”, the ended ones, each newest first, with **Load more** at its
 * end. A list at its top stays there as new subagents arrive, while one
 * scrolled down keeps its rows where they are. The way back and the pane
 * title name the agent whose subagents these are.
 *
 * Scoped to a tool call, a chip under the top bar names the call as its
 * Trace row does, and removing it shows all of the agent's subagents
 * instead.
 */
@Composable
fun SubagentsContent(
    rows: SubagentRows,
    roleTitles: Map<String, String>,
    parentTitle: String,
    chrome: DetailChrome,
    onLoad: () -> Unit,
    /** Hears of a subagent as it opens, whose summary its screen can show at once. */
    onOpening: (ChildSummary) -> Unit = {},
    scope: CallScope? = null,
    onShowAll: () -> Unit = {},
) {
    val place = rememberSaveable(saver = ScrollPlace.Saver) { ScrollPlace(LazyListState(), restoredKey = null) }
    // The subagent opened last, whose row takes keyboard focus on coming back.
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    // A list with nothing to show but more to read reads on by itself: once as it empties, and again after each read that
    // leaves it empty, however quickly that read ends. A failure waits for Retry.
    val emptied = rows.empty && rows.more && !rows.loading && !rows.failed
    val load by rememberUpdatedState(onLoad)
    LaunchedEffect(emptied, rows.reads) { if (emptied) load() }
    val callName = scope?.let { callLabel(it) }
    DetailScreen(
        title = stringResource(R.string.subagents),
        paneTitle = if (callName == null) {
            stringResource(R.string.subagents_of, parentTitle)
        } else {
            stringResource(R.string.subagents_of_call, parentTitle, callName.spoken)
        },
        listShowing = chrome.listShowing,
        stalled = chrome.stalled,
        connection = chrome.connection,
        live = chrome.live,
        onBack = chrome.onBack,
        onRetryConnection = chrome.onRetryConnection,
        navigationIcon = {
            IconButton(onClick = chrome.onBack) {
                Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.back_to_agent, parentTitle))
            }
        },
    ) {
        Column(Modifier.fillMaxSize()) {
            if (callName != null) ScopeChip(callName, onShowAll)
            SubagentList(
                rows = rows,
                place = place,
                roleTitles = roleTitles,
                returnTo = opened,
                onOpen = { agent ->
                    opened = agent.id
                    onOpening(agent)
                    chrome.onOpenSubagent(agent.id)
                },
                onLoad = onLoad,
            )
        }
    }
}

/** A call as the scope chip shows it: its label, its arguments, and both as one phrase. */
private class CallLabel(val name: String, val summary: String) {
    val spoken: String get() = listOf(name, summary).filter { it.isNotEmpty() }.joinToString(" ")
}

@Composable
private fun callLabel(scope: CallScope): CallLabel =
    CallLabel(scope.name ?: stringResource(R.string.trace_call, scope.id), scope.summary.takeIf { scope.name != null }.orEmpty())

/**
 * The call the list is narrowed to, as an applied filter is shown: a
 * selected input chip with the call's icon, its name and a close icon.
 * Choosing it clears the filter, showing all of the agent's subagents.
 */
@Composable
private fun ScopeChip(call: CallLabel, onShowAll: () -> Unit) {
    val described = stringResource(R.string.subagents_created_by, call.spoken)
    val showAll = stringResource(R.string.subagents_show_all)
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.widthIn(max = ReadingWidth).fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp)) {
            InputChip(
                selected = true,
                onClick = onShowAll,
                label = {
                    Text(
                        buildAnnotatedString {
                            append(call.name)
                            if (call.summary.isNotEmpty()) {
                                append("  ")
                                withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurfaceVariant)) { append(call.summary) }
                            }
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                leadingIcon = {
                    Icon(painterResource(R.drawable.ic_code), contentDescription = null, modifier = Modifier.size(InputChipDefaults.IconSize))
                },
                trailingIcon = {
                    Icon(painterResource(R.drawable.ic_close), contentDescription = null, modifier = Modifier.size(InputChipDefaults.IconSize))
                },
                // Heard as what narrows the list and what choosing it does, rather than as a selected checkbox.
                modifier = Modifier.clearAndSetSemantics {
                    contentDescription = described
                    role = Role.Button
                    onClick(showAll) { onShowAll(); true }
                },
            )
        }
    }
}

@Composable
private fun SubagentList(
    rows: SubagentRows,
    place: ScrollPlace,
    roleTitles: Map<String, String>,
    returnTo: String?,
    onOpen: (ChildSummary) -> Unit,
    onLoad: () -> Unit,
) {
    // Without rows the list is left out, so that it keeps a place restored or left in it until they come.
    if (rows.empty) return EmptyView(rows, onLoad)
    HoldPlace(place, rows)
    val listState = place.list
    val inputMode = LocalInputModeManager.current
    val returning = remember { FocusRequester() }
    // Coming back with a keyboard, focus goes to the subagent left.
    LaunchedEffect(Unit) {
        if (returnTo == null || inputMode.inputMode != InputMode.Keyboard) return@LaunchedEffect
        val index = rows.indexOf(returnTo) ?: return@LaunchedEffect
        withFrameNanos {}
        if (listState.layoutInfo.visibleItemsInfo.none { it.index == index }) {
            listState.scrollToItem(index)
            withFrameNanos {}
        }
        runCatching { returning.requestFocus() }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            state = listState,
            modifier = Modifier.widthIn(max = ReadingWidth).fillMaxSize(),
            contentPadding = PaddingValues(top = 4.dp, bottom = 16.dp),
        ) {
            // Live and ended rows are one list, so that a subagent that ends moves under the heading as one row.
            subagentRows(rows.live, roleTitles, returnTo, returning, onOpen)
            if (rows.ended.isNotEmpty()) {
                item(key = ENDED, contentType = ENDED) {
                    // Aligned with the rows' text.
                    SectionHeading(stringResource(R.string.subagents_ended), Modifier.itemMotion(this).padding(horizontal = 8.dp))
                }
                subagentRows(rows.ended, roleTitles, returnTo, returning, onOpen)
            }
            if (rows.failed) {
                item(key = FAILED, contentType = FAILED) {
                    Row(
                        Modifier.itemMotion(this).fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            stringResource(R.string.subagents_failed),
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                        TextButton(onClick = onLoad) { Text(stringResource(R.string.retry)) }
                    }
                }
            } else if (rows.more) {
                item(key = LOAD_MORE, contentType = LOAD_MORE) {
                    Box(Modifier.itemMotion(this).fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                        LoadMore(rows.loading, onLoad)
                    }
                }
            }
        }
    }
}

private fun LazyListScope.subagentRows(
    rows: List<ChildSummary>,
    roleTitles: Map<String, String>,
    returnTo: String?,
    returning: FocusRequester,
    onOpen: (ChildSummary) -> Unit,
) {
    items(rows, key = { it.id }, contentType = { ROW }) { agent ->
        SubagentRow(
            agent = agent,
            roleTitles = roleTitles,
            onOpen = onOpen,
            modifier = Modifier
                .itemMotion(this)
                .then(if (agent.id == returnTo) Modifier.focusRequester(returning) else Modifier)
                .padding(horizontal = 8.dp),
        )
    }
}

/**
 * Why the list has no rows, a little above the middle as the agent list
 * shows it, scrolling where large text leaves too little room.
 */
@Composable
private fun EmptyView(rows: SubagentRows, onLoad: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).heightIn(min = maxHeight * EMPTY_HEIGHT),
            verticalArrangement = Arrangement.Center,
        ) {
            when {
                rows.failed -> EmptyState(
                    icon = R.drawable.ic_error,
                    text = stringResource(R.string.subagents_failed),
                    action = { RetryButton(onLoad) },
                )
                rows.loading && rows.slow -> EmptyState(null, stringResource(R.string.loading))
                // Those read so far have all moved on, and the next page is read by itself.
                rows.loaded && !rows.loading && !rows.more -> EmptyState(R.drawable.ic_account_tree, stringResource(R.string.subagents_none))
            }
        }
    }
}

/**
 * A subagent as the agent list shows agents: its title and how long it has
 * been in its state, over a dot with its state and role, and any stall's
 * reason. Its dot pulses while it works. Screen readers hear it all as one
 * statement, as Trace's links say it, and it opens the subagent.
 */
@Composable
private fun SubagentRow(agent: ChildSummary, roleTitles: Map<String, String>, onOpen: (ChildSummary) -> Unit, modifier: Modifier) {
    val name = agentTitle(agent, roleTitles.roleTitle(agent.role))
    val roleName = linkRole(agent, roleTitles)
    val status = subagentStatus(agent)
    val time = status.since?.let { relativeTimeText(it) }
    val state = time?.let { stringResource(R.string.agent_status_since, status.state, it) } ?: status.state
    val open = stringResource(R.string.open_agent, name)
    val description = listOfNotNull(name, roleName, state, status.reason).joinToString(" · ")
    val supporting = MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.extraLarge)
            .clickable(onClickLabel = open, role = Role.Button) { onOpen(agent) }
            .clearAndSetSemantics {
                contentDescription = description
                role = Role.Button
                onClick(open) { onOpen(agent); true }
            }
            .heightIn(min = 72.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        // Large text wraps the title once rather than cutting most of it off.
        val titleLines = if (LocalDensity.current.fontScale > WRAPPED_TITLE_SCALE) 2 else 1
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                name,
                modifier = Modifier.weight(1f).alignByBaseline(),
                style = MaterialTheme.typography.titleMedium,
                maxLines = titleLines,
                overflow = TextOverflow.Ellipsis,
            )
            if (time != null) {
                Text(time, modifier = Modifier.alignByBaseline(), style = MaterialTheme.typography.labelMedium, color = supporting, maxLines = 1)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val dot = agentDot(agent)
            StatusDot(dot.color(), pulsing = dot == AgentDot.Busy)
            Text(
                listOfNotNull(status.state, roleName).joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
                color = supporting,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        status.reason?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = supporting) }
    }
}

@Composable
private fun LoadMore(loading: Boolean, onLoad: () -> Unit) {
    FilledTonalButton(onClick = onLoad, enabled = !loading) {
        Text(stringResource(R.string.load_more))
    }
}

/**
 * The list's scroll position, saved with the key of the item first in
 * view, so that after process death the same row returns to its place
 * however many rows arrived above it meanwhile. [restoredKey] is that key
 * until the rows are shown again.
 */
private class ScrollPlace(val list: LazyListState, var restoredKey: String?) {
    companion object {
        val Saver = listSaver<ScrollPlace, Any?>(
            save = { place ->
                val list = place.list
                val first = list.firstVisibleItemIndex
                // The rows may be out of view, as while they are read again, with the items last laid out.
                val key = place.restoredKey ?: list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == first }?.key as? String
                listOf(first, list.firstVisibleItemScrollOffset, key)
            },
            restore = { ScrollPlace(LazyListState(it[0] as Int, it[1] as Int), it[2] as String?) },
        )
    }
}

/**
 * Keeps the reader's place as rows change. A list at its very top stays
 * there as subagents arrive above its first row. Scrolled down, the first
 * row in view that is still listed as it was stays where it was, however
 * many rows came or went above it, while the reader is not scrolling. A row
 * in view that changed may have moved away, so it holds the place only
 * when no row in view is unchanged, and then the view follows the shift
 * that most of the rows in view share. After process death, the row first
 * in view when the place was saved returns to it.
 */
@Composable
private fun HoldPlace(place: ScrollPlace, rows: SubagentRows) {
    val listState = place.list
    // The rows last laid out, while they show.
    val laidOut = remember { arrayOfNulls<SubagentRows>(1) }
    // Where the rows in view were, read as the rows change and before the list lays them out.
    val held = remember(rows.live, rows.ended) {
        Snapshot.withoutReadObservation {
            val first = listState.firstVisibleItemIndex
            val offset = listState.firstVisibleItemScrollOffset
            val before = laidOut[0]
            val restoredKey = place.restoredKey
            Held(
                seen = if (restoredKey != null) {
                    listOf(Seen(restoredKey, first, -offset, item = null))
                } else {
                    // Not simply those laid out, which may include some in the padding above the first.
                    listState.layoutInfo.visibleItemsInfo.filter { it.index >= first }
                        .map { Seen(it.key, it.index, it.offset, before?.itemAt(it.index)) }
                },
                atTop = first == 0 && offset == 0,
            )
        }
    }
    SideEffect {
        laidOut[0] = rows
        place.restoredKey = null
        if (held.done || listState.isScrollInProgress) return@SideEffect
        held.done = true
        if (held.atTop) {
            listState.requestScrollToItem(0)
            return@SideEffect
        }
        val now = rows.find(held.seen.mapTo(HashSet()) { it.key })
        val anchor = held.seen.firstOrNull { seen -> now[seen.key]?.let { seen.item == null || rows.itemAt(it) == seen.item } == true }
            ?: held.seen.filter { it.key in now }.groupBy { now.getValue(it.key) - it.index }.maxByOrNull { it.value.size }?.value?.first()
            ?: return@SideEffect
        val index = now.getValue(anchor.key)
        if (index != anchor.index || anchor !== held.seen.first()) listState.requestScrollToItem(index, -anchor.offset)
    }
}

/** The items in view, as they were last laid out. */
private class Held(val seen: List<Seen>, val atTop: Boolean) {
    var done = false
}

/** An item in view: its key, its index, how far it was from the top of the view, and its row when known. */
private class Seen(val key: Any, val index: Int, val offset: Int, val item: Any?)

/** The item at [index]: a live row, the heading or an ended row, or null for what follows them. */
private fun SubagentRows.itemAt(index: Int): Any? = when {
    index < live.size -> live[index]
    ended.isEmpty() -> null
    index == live.size -> ENDED
    else -> ended.getOrNull(index - live.size - 1)
}

/** Where each of [keys] is now, for those still listed, reading only as far as the last of them. */
private fun SubagentRows.find(keys: Set<Any>): Map<Any, Int> {
    val now = HashMap<Any, Int>(keys.size)
    forEachItem { key, index ->
        if (key in keys) now[key] = index
        if (now.size == keys.size) return now
    }
    return now
}

/** Each item's key and index in the list: the live rows, then the heading and the ended rows when there are any. */
private inline fun SubagentRows.forEachItem(action: (key: Any, index: Int) -> Unit) {
    live.forEachIndexed { index, row -> action(row.id, index) }
    if (ended.isEmpty()) return
    action(ENDED, live.size)
    ended.forEachIndexed { index, row -> action(row.id, live.size + 1 + index) }
}

/** The index in the list of the row of subagent [id], or null without one. */
private fun SubagentRows.indexOf(id: String): Int? {
    forEachItem { key, index -> if (key == id) return index }
    return null
}

private const val ROW = "subagent"
private const val ENDED = "ended"
private const val EMPTY_HEIGHT = 0.8f
private const val FAILED = "failed"
private const val LOAD_MORE = "load-more"
