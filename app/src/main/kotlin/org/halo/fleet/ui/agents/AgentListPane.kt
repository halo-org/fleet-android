package org.halo.fleet.ui.agents

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationItemIconPosition
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ShortNavigationBar
import androidx.compose.material3.ShortNavigationBarArrangement
import androidx.compose.material3.ShortNavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.halo.fleet.R
import org.halo.fleet.ui.back.BackPreviewHandler
import org.halo.fleet.ui.back.backPreview
import org.halo.fleet.ui.back.rememberBackPreviewState
import org.halo.fleet.ui.Transitions
import org.halo.fleet.ui.itemMotion
import org.halo.fleet.ui.rememberTransitions
import org.halo.fleet.ui.EmptyState
import org.halo.fleet.ui.connection.ConnectionPill
import org.halo.fleet.ui.connection.ConnectionPillState

/**
 * The agent list: pinned agents, then the ready ones, or the section chosen
 * in the navigation bar at its foot, with **New agent** above it. It is the
 * home screen on phones and the list pane beside the open agent on wide
 * screens. Back from another section returns to Ready while [handlesBack].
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
    handlesBack: Boolean = true,
) {
    // Each section opens at its top.
    val listState = rememberSaveable(section, saver = LazyListState.Saver) { LazyListState() }
    val scope = rememberCoroutineScope()
    // The bar tints while the list is scrolled, read from the list itself so that switching sections clears it too.
    val barColor by animateColorAsState(
        if (listState.canScrollBackward) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.surface,
        MaterialTheme.motionScheme.defaultEffectsSpec(),
        label = "barColor",
    )
    val title = stringResource(if (section == Section.Ready) R.string.agents_title else section.label)
    // Keyboard focus goes to Settings when the connection's button goes away.
    val settingsFocus = remember { FocusRequester() }
    // The agent opened last, whose row takes keyboard focus on returning to the list.
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    val sectionFocus = remember { Section.entries.associateWith { FocusRequester() } }
    val atTop by remember(listState) { derivedStateOf { listState.firstVisibleItemIndex == 0 } }
    val backToReady = rememberBackPreviewState(replaces = true)
    BackPreviewHandler(backToReady, enabled = handlesBack && section != Section.Ready) { onChooseSection(Section.Ready) }
    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .semantics { paneTitle = title },
        topBar = {
            // The navigation bar names the section, so the bar holds only its buttons. Hiding the list sits where showing it does.
            TopAppBar(
                title = {},
                navigationIcon = {
                    if (onHideList != null) {
                        IconButton(onClick = onHideList) {
                            Icon(painterResource(R.drawable.ic_left_panel_close), contentDescription = stringResource(R.string.hide_agent_list))
                        }
                    }
                },
                actions = {
                    IconButton(onClick = onOpenSettings, modifier = Modifier.focusRequester(settingsFocus)) {
                        Icon(painterResource(R.drawable.ic_settings), contentDescription = stringResource(R.string.settings))
                    }
                },
                expandedHeight = if (onHideList != null) TopAppBarDefaults.TopAppBarExpandedHeight else BUTTONS_ONLY_BAR_HEIGHT,
                colors = TopAppBarDefaults.topAppBarColors(containerColor = barColor),
            )
        },
        bottomBar = {
            SectionBar(
                section = section,
                working = content.working,
                snoozed = content.snoozed,
                focus = sectionFocus,
                onChoose = { chosen ->
                    if (chosen != section) onChooseSection(chosen) else scope.launch { listState.animateScrollToItem(0) }
                },
            )
        },
        floatingActionButton = {
            val newAgent = stringResource(R.string.new_agent)
            ExtendedFloatingActionButton(
                onClick = onNewAgent,
                expanded = atTop,
                icon = { Icon(painterResource(R.drawable.ic_edit), contentDescription = null) },
                text = { Text(newAgent) },
                // Named whether or not its label shows, and while it grows or shrinks.
                modifier = Modifier.semantics { contentDescription = newAgent },
            )
        },
    ) { padding ->
        val direction = LocalLayoutDirection.current
        Column(
            Modifier
                .fillMaxSize()
                .padding(
                    top = padding.calculateTopPadding(),
                    start = padding.calculateStartPadding(direction),
                    end = padding.calculateEndPadding(direction),
                )
                // Going back to Ready lifts the section away under the finger, and Ready fades in.
                .backPreview(scrim = true, color = MaterialTheme.colorScheme.background) { backToReady.preview },
        ) {
            ConnectionPill(connection, live, onRetryConnection, settingsFocus)
            val transitions = rememberTransitions()
            // Sections are peers, so one fades through to another, unless going back to Ready already showed it.
            AnimatedContent(
                targetState = SectionList(section, content, listState),
                transitionSpec = { if (backToReady.preview != null) Transitions.None else transitions.fadeThrough() },
                contentKey = { it.section },
                label = "section",
            ) { shown ->
                // Focus returns to the agent left on coming back to the list, not on choosing another section.
                val returning = remember { transition.currentState == EnterExitState.Visible }
                AgentLazyList(
                    content = shown.content,
                    openAgent = openAgent,
                    returnTo = opened.takeIf { returning },
                    listState = shown.listState,
                    bottom = padding.calculateBottomPadding() + FAB_ROOM,
                    onOpenAgent = { id ->
                        opened = id
                        onOpenAgent(id)
                    },
                    onLoadSettled = onLoadSettled,
                    rowMenu = rowMenu,
                    // A focused row that moves to a section not showing takes focus to that section's item.
                    onFocusedRowLeft = { moved -> runCatching { sectionFocus.getValue(moved).requestFocus() } },
                )
            }
        }
    }
}

/** A section's rows as they show, which stay as they were while the section fades out. */
private data class SectionList(val section: Section, val content: AgentListContent, val listState: LazyListState)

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
        // Room below the last row for New agent.
        contentPadding = PaddingValues(top = LIST_TOP, bottom = bottom),
    ) {
        items(content.pinned, key = { it.id }, contentType = { AGENT }) { row ->
            val tracking = remember(row.id, returnTo) { rowModifier(row.id) }
            RowWithMenu(row.id, rowMenu, menuState, Modifier.itemMotion(this).then(tracking).padding(horizontal = 8.dp)) { onLongClick ->
                rowContent(row, row.id == openAgent, { onOpenAgent(row.id) }, Modifier, onLongClick)
            }
        }
        if (content.pinned.isNotEmpty()) {
            // A quiet line under the pins, whose own mark is the pin beside their time; a tint would read as selected.
            item(key = PINNED_GAP, contentType = PINNED_GAP) {
                HorizontalDivider(
                    Modifier.itemMotion(this).padding(horizontal = 24.dp, vertical = 8.dp),
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
            }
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
 * The four sections in a navigation bar, with the counts of Working and
 * Snoozed. Items stack their names under their icons, and sit beside them
 * where the pane is wide.
 */
@Composable
private fun SectionBar(
    section: Section,
    working: Int,
    snoozed: Int,
    focus: Map<Section, FocusRequester>,
    onChoose: (Section) -> Unit,
) {
    BoxWithConstraints {
        val wide = maxWidth >= WIDE_BAR
        ShortNavigationBar(arrangement = if (wide) ShortNavigationBarArrangement.Centered else ShortNavigationBarArrangement.EqualWeight) {
            for (choice in Section.entries) {
                val count = when (choice) {
                    Section.Working -> working
                    Section.Snoozed -> snoozed
                    else -> 0
                }
                ShortNavigationBarItem(
                    selected = section == choice,
                    onClick = { onChoose(choice) },
                    icon = { SectionIcon(choice, count) },
                    label = { Text(stringResource(choice.label), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    modifier = Modifier.focusRequester(focus.getValue(choice)),
                    iconPosition = if (wide) NavigationItemIconPosition.Start else NavigationItemIconPosition.Top,
                )
            }
        }
    }
}

@Composable
private fun SectionIcon(section: Section, count: Int) {
    // A count over a small icon stays small with large text, so that it does not hide the icon.
    val density = LocalDensity.current
    val badgeDensity = Density(density.density, minOf(density.fontScale, BADGE_TEXT_SCALE))
    BadgedBox(
        badge = {
            if (count > 0) {
                CompositionLocalProvider(LocalDensity provides badgeDensity) { Badge(
                        // A count, not an alert: red stays for stalled agents.
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    ) { Text(count.toString()) } }
            }
        },
    ) {
        Icon(painterResource(section.icon), contentDescription = null)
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
        Section.Ready -> R.drawable.ic_inbox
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

/** A top bar with no title, only Settings, needs no more height than its button. */
private val BUTTONS_ONLY_BAR_HEIGHT = 48.dp
private const val EMPTY_HEIGHT = 0.8f

/** The pane width from which the navigation bar's items put their names beside their icons. */
private val WIDE_BAR = 600.dp

/** Room below the last row for **New agent** and its margins. */
private val FAB_ROOM = 56.dp + 16.dp * 2
private const val AGENT = "agent"
private const val PINNED_GAP = "pinned-gap"
private const val EMPTY = "empty"
private const val SETTLED_FAILED = "settled-failed"
private const val LOAD_MORE = "load-more"

private const val BADGE_TEXT_SCALE = 1.3f
