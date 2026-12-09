package org.halo.fleet.ui.subagents

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterExitState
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
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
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
import org.halo.fleet.ui.rememberTransitions
import org.halo.fleet.ui.trace.AgentDot
import org.halo.fleet.ui.trace.agentDot
import org.halo.fleet.ui.trace.callName
import org.halo.fleet.ui.trace.color
import org.halo.fleet.ui.trace.linkRole
import org.halo.fleet.ui.trace.subagentStatus

/**
 * The subagents of agent [parent], or only those its tool [call] created,
 * over the agent in its pane. Its pages, view and places last as long as
 * the screen's place in the back stack, kept current while it shows, and
 * through process death the view, places and how many pages were read. A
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
        snapshotFlow { model.live to model.ended }.collect { pages = model.pagesRead() }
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
    var view by rememberSaveable { mutableStateOf(SubagentView.Live) }
    LaunchedEffect(model, view) { model.show(view) }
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
        view = view,
        live = model.live,
        ended = model.ended,
        roleTitles = roleTitles,
        parentTitle = parentTitle,
        chrome = chrome,
        onChooseView = { view = it },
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
 * The Subagents screen: **Live** and **Ended** as tabs under the top bar,
 * each a list of subagents newest first with **Load more** at its end.
 * Each view keeps its own scroll position, and a view at its top stays
 * there as new subagents arrive, while one scrolled down keeps its rows
 * where they are. The way back and the pane title name the agent whose
 * subagents these are.
 *
 * Scoped to a tool call, a chip under the tabs names the call as its Trace
 * row does, and removing it shows all of the agent's subagents instead.
 */
@Composable
fun SubagentsContent(
    view: SubagentView,
    live: SubagentRows,
    ended: SubagentRows,
    roleTitles: Map<String, String>,
    parentTitle: String,
    chrome: DetailChrome,
    onChooseView: (SubagentView) -> Unit,
    onLoad: (SubagentView) -> Unit,
    /** Hears of a subagent as it opens, whose summary its screen can show at once. */
    onOpening: (ChildSummary) -> Unit = {},
    scope: CallScope? = null,
    onShowAll: () -> Unit = {},
) {
    val liveList = rememberSaveable(saver = LazyListState.Saver) { LazyListState() }
    val endedList = rememberSaveable(saver = LazyListState.Saver) { LazyListState() }
    // The subagent opened last, whose row takes keyboard focus on coming back.
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    // A view with nothing to show but more to read reads on by itself: once as it empties, and again after each read that
    // leaves it empty, however quickly that read ends. A failure waits for Retry.
    val showing = if (view == SubagentView.Live) live else ended
    val emptied = showing.rows.isEmpty() && showing.more && !showing.loading && !showing.failed
    val load by rememberUpdatedState(onLoad)
    LaunchedEffect(view, emptied, showing.reads) { if (emptied) load(view) }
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
            ViewTabs(view, onChooseView)
            if (callName != null) ScopeChip(callName, onShowAll)
            val transitions = rememberTransitions()
            // The two views are one list, so only the rows crossfade.
            AnimatedContent(
                targetState = view,
                transitionSpec = { transitions.crossfade() },
                label = "subagents",
            ) { shown ->
                val rows = if (shown == SubagentView.Live) live else ended
                // Focus returns to the subagent left on coming back to the screen, not on choosing the other view.
                val returning = remember { transition.currentState == EnterExitState.Visible }
                SubagentList(
                    view = shown,
                    rows = rows,
                    listState = if (shown == SubagentView.Live) liveList else endedList,
                    roleTitles = roleTitles,
                    returnTo = opened.takeIf { returning },
                    onOpen = { agent ->
                        opened = agent.id
                        onOpening(agent)
                        chrome.onOpenSubagent(agent.id)
                    },
                    onLoad = { onLoad(shown) },
                )
            }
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

/** **Live** and **Ended**, two peer views of the same subagents, as fixed tabs as wide as the list. */
@Composable
private fun ViewTabs(view: SubagentView, onChooseView: (SubagentView) -> Unit) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        PrimaryTabRow(selectedTabIndex = view.ordinal, modifier = Modifier.widthIn(max = ReadingWidth)) {
            for (choice in SubagentView.entries) {
                Tab(
                    selected = view == choice,
                    onClick = { onChooseView(choice) },
                    text = { Text(stringResource(choice.label), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    selectedContentColor = MaterialTheme.colorScheme.primary,
                    unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SubagentList(
    view: SubagentView,
    rows: SubagentRows,
    listState: LazyListState,
    roleTitles: Map<String, String>,
    returnTo: String?,
    onOpen: (ChildSummary) -> Unit,
    onLoad: () -> Unit,
) {
    // Without rows the list is left out, so that it keeps a place restored or left in it until they come.
    if (rows.rows.isEmpty()) return EmptyView(view, rows, onLoad)
    HoldPlace(listState, rows.rows)
    val inputMode = LocalInputModeManager.current
    val returning = remember { FocusRequester() }
    // Coming back with a keyboard, focus goes to the subagent left.
    LaunchedEffect(Unit) {
        if (returnTo == null || inputMode.inputMode != InputMode.Keyboard) return@LaunchedEffect
        val index = rows.rows.indexOfFirst { it.id == returnTo }.takeIf { it >= 0 } ?: return@LaunchedEffect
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
            items(rows.rows, key = { it.id }, contentType = { ROW }) { agent ->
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

/**
 * Why a view has no rows, a little above the middle as the agent list
 * shows it, scrolling where large text leaves too little room.
 */
@Composable
private fun EmptyView(view: SubagentView, rows: SubagentRows, onLoad: () -> Unit) {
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
                rows.loaded && !rows.loading && !rows.more -> EmptyState(view.icon, stringResource(view.empty))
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
 * Keeps the reader's place as rows change. A list at its very top stays
 * there as subagents arrive above its first row. Scrolled down, the rows in
 * view stay where they were, however many rows came or went above them,
 * while the reader is not scrolling. A row in view that changes state moves
 * away, so the view follows the shift that most of the rows in view share.
 */
@Composable
private fun HoldPlace(listState: LazyListState, rows: List<ChildSummary>) {
    // Where the rows in view were, read as the rows change and before the list lays them out.
    val place = remember(rows) {
        Snapshot.withoutReadObservation {
            val first = listState.firstVisibleItemIndex
            Place(
                // Not simply those laid out, which may include some in the padding above the first.
                seen = listState.layoutInfo.visibleItemsInfo.filter { it.index >= first }.map { Seen(it.key, it.index, it.offset) },
                atTop = first == 0 && listState.firstVisibleItemScrollOffset == 0,
            )
        }
    }
    SideEffect {
        if (place.held || listState.isScrollInProgress) return@SideEffect
        place.held = true
        if (place.atTop) {
            listState.requestScrollToItem(0)
            return@SideEffect
        }
        val keys = place.seen.mapTo(HashSet()) { it.key }
        val now = HashMap<Any, Int>(keys.size)
        rows.forEachIndexed { index, row -> if (row.id in keys) now[row.id] = index }
        val shifts = place.seen.mapNotNull { seen -> now[seen.key]?.let { it - seen.index } }
        val shift = shifts.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: return@SideEffect
        val anchor = place.seen.first { now[it.key]?.minus(it.index) == shift }
        if (shift != 0 || anchor !== place.seen.first()) listState.requestScrollToItem(anchor.index + shift, -anchor.offset)
    }
}

/** The rows in view, as the rows last laid out. */
private class Place(val seen: List<Seen>, val atTop: Boolean) {
    var held = false
}

/** A row in view: its key, its index and how far it was from the top of the view. */
private class Seen(val key: Any, val index: Int, val offset: Int)

private val SubagentView.label: Int
    get() = when (this) {
        SubagentView.Live -> R.string.subagents_live
        SubagentView.Ended -> R.string.subagents_ended
    }

private val SubagentView.empty: Int
    get() = when (this) {
        SubagentView.Live -> R.string.subagents_none_live
        SubagentView.Ended -> R.string.subagents_none_ended
    }

private val SubagentView.icon: Int
    get() = when (this) {
        SubagentView.Live -> R.drawable.ic_account_tree
        SubagentView.Ended -> R.drawable.ic_archive
    }

private const val ROW = "subagent"
private const val EMPTY_HEIGHT = 0.8f
private const val FAILED = "failed"
private const val LOAD_MORE = "load-more"
