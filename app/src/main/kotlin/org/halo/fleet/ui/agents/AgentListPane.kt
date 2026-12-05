package org.halo.fleet.ui.agents

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.halo.fleet.R
import org.halo.fleet.ui.connection.ConnectionPill
import org.halo.fleet.ui.connection.ConnectionPillState

/**
 * The agent list: pinned agents, then the ready ones, or one of the sections
 * chosen at its foot. It is the home screen on phones and the list pane
 * beside the open agent on wide screens.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AgentListPane(
    serverLabel: String,
    content: AgentListContent,
    section: Section,
    openAgent: String?,
    connection: ConnectionPillState?,
    live: Boolean,
    onChooseSection: (Section) -> Unit,
    onOpenAgent: (String) -> Unit,
    onNewAgent: () -> Unit,
    onLoadSettled: () -> Unit,
    onRetryConnection: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    onAgentActions: ((String) -> Unit)? = null,
    onHideList: (() -> Unit)? = null,
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    val appName = stringResource(R.string.app_name)
    val newAgent = stringResource(R.string.new_agent)
    // Keyboard focus goes to Settings when the connection's button goes away.
    val settingsFocus = remember { FocusRequester() }
    // The agent opened last, whose row takes keyboard focus on returning to the list.
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    val sectionFocus = remember { Section.entries.associateWith { FocusRequester() } }
    val fabExpanded by remember { derivedStateOf { !listState.canScrollBackward || listState.lastScrolledBackward } }
    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection)
            .semantics { paneTitle = appName },
        topBar = {
            TopAppBar(
                title = { Text(appName, Modifier.semantics { heading() }) },
                subtitle = { Text(serverLabel, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                actions = {
                    if (onHideList != null) {
                        IconButton(onClick = onHideList) {
                            Icon(painterResource(R.drawable.ic_left_panel_close), contentDescription = stringResource(R.string.hide_agent_list))
                        }
                    }
                    IconButton(onClick = onOpenSettings, modifier = Modifier.focusRequester(settingsFocus)) {
                        Icon(painterResource(R.drawable.ic_settings), contentDescription = stringResource(R.string.settings))
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        bottomBar = {
            SectionBar(
                section = section,
                working = content.working,
                snoozed = content.snoozed,
                focus = sectionFocus,
                onChoose = { chosen ->
                    onChooseSection(chosen)
                    scope.launch { listState.scrollToItem(0) }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                text = { Text(newAgent) },
                icon = { Icon(painterResource(R.drawable.ic_edit), contentDescription = null) },
                onClick = onNewAgent,
                // Collapsed, or on its way in or out, the button shows no text to name it.
                modifier = Modifier.semantics { contentDescription = newAgent },
                expanded = fabExpanded,
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding)) {
            ConnectionPill(connection, live, onRetryConnection, settingsFocus)
            AgentLazyList(
                content = content,
                openAgent = openAgent,
                returnTo = opened,
                listState = listState,
                onOpenAgent = { id ->
                    opened = id
                    onOpenAgent(id)
                },
                onLoadSettled = onLoadSettled,
                onAgentActions = onAgentActions,
                // A focused row that moves to a section not showing takes focus to the way there.
                onFocusedRowLeft = { moved ->
                    val way = if (moved == Section.Ready) section else moved
                    if (way != Section.Ready) runCatching { sectionFocus.getValue(way).requestFocus() }
                },
            )
        }
    }
}

@Composable
private fun AgentLazyList(
    content: AgentListContent,
    openAgent: String?,
    returnTo: String?,
    listState: LazyListState,
    onOpenAgent: (String) -> Unit,
    onLoadSettled: () -> Unit,
    onAgentActions: ((String) -> Unit)?,
    onFocusedRowLeft: (Section) -> Unit,
) {
    val pinnedHeading = stringResource(R.string.pinned)
    // The row with keyboard focus. It stays known when the row leaves, to send focus after it.
    var focusedRow by remember { mutableStateOf<String?>(null) }
    val currentContent by rememberUpdatedState(content)
    LaunchedEffect(content) {
        val id = focusedRow ?: return@LaunchedEffect
        if (content.itemIndex(id) != null) return@LaunchedEffect
        focusedRow = null
        content.sections[id]?.let(onFocusedRowLeft)
    }
    val returning = remember { FocusRequester() }
    val inputMode = LocalInputModeManager.current
    // Coming back to the list with a keyboard, focus goes to the agent left.
    LaunchedEffect(Unit) {
        if (returnTo == null || inputMode.inputMode != InputMode.Keyboard) return@LaunchedEffect
        val index = content.itemIndex(returnTo) ?: return@LaunchedEffect
        withFrameNanos {}
        if (listState.layoutInfo.visibleItemsInfo.none { it.index == index }) {
            listState.scrollToItem(index)
            withFrameNanos {}
        }
        runCatching { returning.requestFocus() }
    }
    val rowModifier = { id: String ->
        (if (id == returnTo) Modifier.focusRequester(returning) else Modifier).onFocusChanged {
            if (it.isFocused) {
                focusedRow = id
            } else if (focusedRow == id && currentContent.itemIndex(id) != null) {
                focusedRow = null
            }
        }
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        // Room for the floating button over the last row. The pinned heading takes the room above.
        contentPadding = PaddingValues(top = if (content.pinned.isEmpty()) LIST_TOP else 0.dp, bottom = 88.dp),
    ) {
        if (content.pinned.isNotEmpty()) {
            item(key = PINNED_HEADING, contentType = PINNED_HEADING) {
                // Heard by screen readers only. A node without size would be left out.
                Box(Modifier.fillMaxWidth().height(LIST_TOP).semantics { heading(); contentDescription = pinnedHeading })
            }
        }
        items(content.pinned, key = { it.id }, contentType = { AGENT }) { row ->
            AgentRow(
                row,
                selected = row.id == openAgent,
                onClick = { onOpenAgent(row.id) },
                modifier = Modifier.animateItem().then(rowModifier(row.id)),
                onLongClick = onAgentActions?.let { { it(row.id) } },
            )
        }
        if (content.pinned.isNotEmpty()) {
            item(key = DIVIDER, contentType = DIVIDER) {
                HorizontalDivider(Modifier.animateItem().padding(horizontal = 24.dp, vertical = 8.dp))
            }
        }
        items(content.agents, key = { it.id }, contentType = { AGENT }) { row ->
            AgentRow(
                row,
                selected = row.id == openAgent,
                onClick = { onOpenAgent(row.id) },
                modifier = Modifier.animateItem().then(rowModifier(row.id)),
                onLongClick = onAgentActions?.let { { it(row.id) } },
            )
        }
        content.empty?.let { empty ->
            item(key = EMPTY, contentType = EMPTY) {
                Text(
                    stringResource(empty.text),
                    modifier = Modifier.animateItem().padding(horizontal = 24.dp, vertical = 12.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (content.settledFailed) {
            item(key = SETTLED_FAILED, contentType = SETTLED_FAILED) {
                Row(
                    Modifier.animateItem().fillMaxWidth().padding(start = 24.dp, end = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.settled_failed),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                    TextButton(onClick = onLoadSettled) { Text(stringResource(R.string.retry)) }
                }
            }
        }
        if (content.loadMore) {
            item(key = LOAD_MORE, contentType = LOAD_MORE) {
                TextButton(
                    onClick = onLoadSettled,
                    enabled = !content.loadingMore,
                    modifier = Modifier.animateItem().padding(horizontal = 12.dp),
                ) { Text(stringResource(R.string.load_more)) }
            }
        }
    }
}

/** Where the row of agent [id] is among the list's items: below the pinned heading, or below the pinned rows and their divider. */
private fun AgentListContent.itemIndex(id: String): Int? {
    val pinnedRow = pinned.indexOfFirst { it.id == id }
    if (pinnedRow >= 0) return 1 + pinnedRow
    val row = agents.indexOfFirst { it.id == id }
    if (row < 0) return null
    return row + if (pinned.isEmpty()) 0 else pinned.size + 2
}

/**
 * Working, Snoozed and Settled, in a fixed row at the foot of the list.
 * Choosing one lists its agents in place of the ready ones, and choosing it
 * again returns to them. The buttons never move.
 */
@Composable
private fun SectionBar(section: Section, working: Int, snoozed: Int, focus: Map<Section, FocusRequester>, onChoose: (Section) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
    ) {
        val sections = listOf(Section.Working to working, Section.Snoozed to snoozed, Section.Settled to null)
        sections.forEachIndexed { index, (choice, count) ->
            ToggleButton(
                checked = section == choice,
                onCheckedChange = { checked -> onChoose(if (checked) choice else Section.Ready) },
                modifier = Modifier.weight(1f).fillMaxHeight().focusRequester(focus.getValue(choice)),
                shapes = when (index) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    sections.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
            ) {
                // Large fonts put the count under the name rather than cut the name short.
                Text(
                    if (count == null) stringResource(choice.label) else "${stringResource(choice.label)} $count",
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private val Section.label: Int
    get() = when (this) {
        Section.Ready -> R.string.section_ready
        Section.Working -> R.string.section_working
        Section.Snoozed -> R.string.section_snoozed
        Section.Settled -> R.string.section_settled
    }

private val EmptyText.text: Int
    get() = when (this) {
        EmptyText.NothingWaiting -> R.string.empty_nothing_waiting
        EmptyText.NoAgents -> R.string.empty_no_agents
        EmptyText.NoWorking -> R.string.empty_no_working
        EmptyText.NoSnoozed -> R.string.empty_no_snoozed
        EmptyText.NoSettled -> R.string.empty_no_settled
        EmptyText.Loading -> R.string.loading
    }

private val LIST_TOP = 4.dp
private const val AGENT = "agent"
private const val PINNED_HEADING = "pinned-heading"
private const val DIVIDER = "divider"
private const val EMPTY = "empty"
private const val SETTLED_FAILED = "settled-failed"
private const val LOAD_MORE = "load-more"
