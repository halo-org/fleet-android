package org.halo.fleet.ui.agents

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.Density
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.ZeroCornerSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.halo.fleet.R
import org.halo.fleet.ui.itemMotion
import org.halo.fleet.ui.EmptyState
import org.halo.fleet.ui.connection.ConnectionPill
import org.halo.fleet.ui.connection.ConnectionPillState

/**
 * The agent list: pinned agents, then the ready ones, or one of the sections
 * chosen in the floating toolbar at its foot, beside **New agent**. It is
 * the home screen on phones and the list pane beside the open agent on wide
 * screens.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AgentListPane(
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
    rowMenu: RowMenu? = null,
    onHideList: (() -> Unit)? = null,
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    val title = stringResource(if (section == Section.Ready) R.string.agents_title else section.label)
    // Keyboard focus goes to Settings when the connection's button goes away.
    val settingsFocus = remember { FocusRequester() }
    // The agent opened last, whose row takes keyboard focus on returning to the list.
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    val sectionFocus = remember { Section.entries.associateWith { FocusRequester() } }
    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection)
            .semantics { paneTitle = title },
        topBar = {
            TopAppBar(
                title = { Text(title, Modifier.semantics { heading() }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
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
    ) { padding ->
        val direction = LocalLayoutDirection.current
        val bottom = padding.calculateBottomPadding()
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .padding(
                    top = padding.calculateTopPadding(),
                    start = padding.calculateStartPadding(direction),
                    end = padding.calculateEndPadding(direction),
                ),
        ) {
            Column {
                ConnectionPill(connection, live, onRetryConnection, settingsFocus)
                AgentLazyList(
                    content = content,
                    openAgent = openAgent,
                    returnTo = opened,
                    listState = listState,
                    bottom = bottom + TOOLBAR_ROOM,
                    onOpenAgent = { id ->
                        opened = id
                        onOpenAgent(id)
                    },
                    onLoadSettled = onLoadSettled,
                    rowMenu = rowMenu,
                    // A focused row that moves to a section not showing takes focus to the way there.
                    onFocusedRowLeft = { moved ->
                        val way = if (moved == Section.Ready) section else moved
                        if (way != Section.Ready) runCatching { sectionFocus.getValue(way).requestFocus() }
                    },
                )
            }
            SectionToolbar(
                section = section,
                working = content.working,
                snoozed = content.snoozed,
                focus = sectionFocus,
                onChoose = { chosen ->
                    onChooseSection(chosen)
                    scope.launch { listState.scrollToItem(0) }
                },
                onNewAgent = onNewAgent,
                width = maxWidth,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = bottom + FloatingToolbarDefaults.ScreenOffset),
            )
        }
    }
}

/**
 * The list's rows. Each row is keyed and gets the same arguments while its
 * agent is unchanged, so a live update recomposes only the rows it changes.
 * [rowContent] draws each row, and is only replaced by tests.
 */
@Composable
internal fun AgentLazyList(
    content: AgentListContent,
    openAgent: String?,
    returnTo: String?,
    listState: LazyListState,
    bottom: Dp,
    onOpenAgent: (String) -> Unit,
    onLoadSettled: () -> Unit,
    rowMenu: RowMenu?,
    onFocusedRowLeft: (Section) -> Unit,
    // It captures nothing: a composable lambda that did would recompose every row whenever the list does.
    rowContent: @Composable (row: AgentRowModel, selected: Boolean, onClick: () -> Unit, modifier: Modifier, onLongClick: (() -> Unit)?) -> Unit =
        { row, selected, onClick, modifier, onLongClick -> AgentRow(row, selected, onClick, modifier, onLongClick) },
) {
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
    val menuState = remember { RowMenuState() }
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
        // Room below the last row for the floating toolbar.
        contentPadding = PaddingValues(top = LIST_TOP, bottom = bottom),
    ) {
        itemsIndexed(content.pinned, key = { _, row -> row.id }, contentType = { _, _ -> AGENT }) { index, row ->
            val tracking = remember(row.id, returnTo) { rowModifier(row.id) }
            val group = Modifier.background(MaterialTheme.colorScheme.surfaceContainer, pinnedShape(index, content.pinned.size))
            RowWithMenu(row.id, rowMenu, menuState, Modifier.itemMotion(this).then(tracking).padding(horizontal = 8.dp).then(group)) { onLongClick ->
                rowContent(row, row.id == openAgent, { onOpenAgent(row.id) }, Modifier, onLongClick)
            }
        }
        if (content.pinned.isNotEmpty()) {
            item(key = PINNED_GAP, contentType = PINNED_GAP) { Spacer(Modifier.itemMotion(this).height(12.dp)) }
        }
        items(content.agents, key = { it.id }, contentType = { AGENT }) { row ->
            val tracking = remember(row.id, returnTo) { rowModifier(row.id) }
            RowWithMenu(row.id, rowMenu, menuState, Modifier.itemMotion(this).then(tracking).padding(horizontal = 8.dp)) { onLongClick ->
                rowContent(row, row.id == openAgent, { onOpenAgent(row.id) }, Modifier, onLongClick)
            }
        }
        content.empty?.let { empty ->
            item(key = EMPTY, contentType = EMPTY) {
                // Below pins it is a line; on its own it sits in the middle of the list.
                if (content.pinned.isEmpty()) {
                    EmptyState(empty.icon, stringResource(empty.text), Modifier.itemMotion(this).fillParentMaxHeight(EMPTY_HEIGHT))
                } else {
                    EmptyLine(empty, Modifier.itemMotion(this))
                }
            }
        }
        if (content.settledFailed) {
            item(key = SETTLED_FAILED, contentType = SETTLED_FAILED) {
                Row(
                    Modifier.itemMotion(this).fillMaxWidth().padding(start = 24.dp, end = 12.dp),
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
                Box(Modifier.itemMotion(this).fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                    FilledTonalButton(onClick = onLoadSettled, enabled = !content.loadingMore) {
                        Text(stringResource(R.string.load_more))
                    }
                }
            }
        }
    }
}

/**
 * The pinned row at [index] of [count] as a piece of one tonal group, each row
 * its own item so that rows still move in and out of it.
 */
@Composable
private fun pinnedShape(index: Int, count: Int): Shape {
    val outer = MaterialTheme.shapes.extraLarge
    val first = index == 0
    val last = index == count - 1
    return when {
        first && last -> outer
        first -> outer.copy(bottomStart = ZeroCornerSize, bottomEnd = ZeroCornerSize)
        last -> outer.copy(topStart = ZeroCornerSize, topEnd = ZeroCornerSize)
        else -> RectangleShape
    }
}

@Composable
private fun EmptyLine(empty: EmptyText, modifier: Modifier) {
    Text(
        stringResource(empty.text),
        modifier = modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** Where the row of agent [id] is among the list's items: among the pinned rows, or below them and the gap after them. */
private fun AgentListContent.itemIndex(id: String): Int? {
    val pinnedRow = pinned.indexOfFirst { it.id == id }
    if (pinnedRow >= 0) return pinnedRow
    val row = agents.indexOfFirst { it.id == id }
    if (row < 0) return null
    return row + if (pinned.isEmpty()) 0 else pinned.size + 1
}

/**
 * Working, Snoozed and Settled in a floating toolbar, with **New agent**
 * beside it. Choosing a section lists its agents in place of the ready
 * ones, and choosing it again returns to them. The buttons keep their
 * places and sizes. Where the pane's [width] leaves too little room for
 * their names beside their counts, the names go under icons, as in a
 * navigation bar, and with large text the icons show alone.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SectionToolbar(
    section: Section,
    working: Int,
    snoozed: Int,
    focus: Map<Section, FocusRequester>,
    onChoose: (Section) -> Unit,
    onNewAgent: () -> Unit,
    width: Dp,
    modifier: Modifier = Modifier,
) {
    val room = (width - TOOLBAR_CHROME) / 3
    val iconsOnly = LocalDensity.current.fontScale > LARGE_TEXT
    val stacked = !iconsOnly && room < SECTION_WIDTH
    val itemWidth = when {
        iconsOnly -> room.coerceIn(48.dp, COMPACT_SECTION_WIDTH)
        stacked -> room.coerceIn(56.dp, STACKED_SECTION_WIDTH)
        else -> SECTION_WIDTH
    }
    val colors = MaterialTheme.colorScheme
    val toggleColors = ToggleButtonDefaults.colors(
        containerColor = Color.Transparent,
        contentColor = colors.onSurfaceVariant,
        checkedContainerColor = colors.primary,
        checkedContentColor = colors.onPrimary,
    )
    HorizontalFloatingToolbar(
        expanded = true,
        floatingActionButton = {
            FloatingToolbarDefaults.VibrantFloatingActionButton(
                onClick = onNewAgent,
                containerColor = colors.primaryContainer,
                contentColor = colors.onPrimaryContainer,
            ) {
                Icon(painterResource(R.drawable.ic_edit), contentDescription = stringResource(R.string.new_agent))
            }
        },
        modifier = modifier,
        colors = FloatingToolbarDefaults.standardFloatingToolbarColors(),
    ) {
        val sections = listOf(Section.Working to working, Section.Snoozed to snoozed, Section.Settled to null)
        Row(horizontalArrangement = Arrangement.spacedBy(SECTION_GAP), verticalAlignment = Alignment.CenterVertically) {
            for ((choice, count) in sections) {
                val checked = section == choice
                ToggleButton(
                    checked = checked,
                    onCheckedChange = { onChoose(if (it) choice else Section.Ready) },
                    modifier = Modifier
                        .width(itemWidth)
                        .then(if (stacked) Modifier.heightIn(min = STACKED_SECTION_HEIGHT) else Modifier)
                        .focusRequester(focus.getValue(choice)),
                    colors = toggleColors,
                    contentPadding = PaddingValues(horizontal = if (stacked) 4.dp else 8.dp),
                ) {
                    val badge = @Composable {
                        if (count != null && count > 0) {
                            Badge(
                                containerColor = if (checked) colors.onPrimary else colors.secondaryContainer,
                                contentColor = if (checked) colors.primary else colors.onSecondaryContainer,
                            ) { Text(count.toString()) }
                        }
                    }
                    if (iconsOnly || stacked) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            // A count over a small icon stays small with large text, so that it does not hide the icon.
                            val density = LocalDensity.current
                            val badgeDensity = Density(density.density, minOf(density.fontScale, BADGE_TEXT_SCALE))
                            BadgedBox(badge = { CompositionLocalProvider(LocalDensity provides badgeDensity) { badge() } }) {
                                Icon(
                                    painterResource(choice.icon),
                                    contentDescription = if (iconsOnly) stringResource(choice.label) else null,
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                            if (stacked) {
                                Text(
                                    stringResource(choice.label),
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    } else {
                        Text(stringResource(choice.label), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        if (count != null && count > 0) {
                            Spacer(Modifier.width(6.dp))
                            badge()
                        }
                    }
                }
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

private val Section.icon: Int
    get() = when (this) {
        Section.Ready -> R.drawable.ic_move_to_inbox
        Section.Working -> R.drawable.ic_autorenew
        Section.Snoozed -> R.drawable.ic_snooze
        Section.Settled -> R.drawable.ic_archive
    }

/** The empty list's icon, or null while it loads. */
private val EmptyText.icon: Int?
    get() = when (this) {
        EmptyText.NothingWaiting -> R.drawable.ic_wb_sunny
        EmptyText.NoAgents -> R.drawable.ic_chat
        EmptyText.NoWorking -> R.drawable.ic_autorenew
        EmptyText.NoSnoozed -> R.drawable.ic_snooze
        EmptyText.NoSettled -> R.drawable.ic_archive
        EmptyText.Loading -> null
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
private const val EMPTY_HEIGHT = 0.8f
private const val LARGE_TEXT = 1.3f
private val SECTION_WIDTH = 96.dp
private val SECTION_GAP = 4.dp

/** What the floating toolbar takes besides its buttons: margins, its own padding, the gaps and the button. */
private val TOOLBAR_CHROME = 16.dp * 2 + 8.dp * 2 + SECTION_GAP * 2 + 8.dp + 56.dp
private val STACKED_SECTION_WIDTH = 72.dp
private val STACKED_SECTION_HEIGHT = 56.dp
private val COMPACT_SECTION_WIDTH = 56.dp

/** The floating toolbar's height, with names under icons, and the space around it. */
private val TOOLBAR_ROOM = 72.dp + 32.dp
private const val AGENT = "agent"
private const val PINNED_GAP = "pinned-gap"
private const val EMPTY = "empty"
private const val SETTLED_FAILED = "settled-failed"
private const val LOAD_MORE = "load-more"

private const val BADGE_TEXT_SCALE = 1.3f
