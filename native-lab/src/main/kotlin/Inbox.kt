@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package org.halo.fleet.nativelab

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
fun InboxScreen(
    inbox: Inbox,
    scroll: LazyListState,
    compact: Boolean,
    statusLine: Boolean,
    settings: () -> Unit,
    queues: () -> Unit,
    create: () -> Unit,
    open: (Agent) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Inbox") },
                actions = {
                    IconButton(onClick = settings) {
                        Icon(painterResource(R.drawable.ic_settings), "Study settings")
                    }
                },
            )
        },
        bottomBar = {
            val bar = Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            if (statusLine) {
                Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                    QueueButton(inbox, true, bar, queues)
                }
            } else {
                Row(
                    bar.padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    QueueButton(inbox, false, Modifier.weight(1f), queues)
                    NewAgentFab(create, expanded = LocalDensity.current.fontScale <= 1.3f)
                }
            }
        },
        floatingActionButton = { if (statusLine) NewAgentFab(create) },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding), state = scroll,
            contentPadding = PaddingValues(bottom = if (statusLine) 88.dp else 8.dp),
        ) {
            if (inbox.pins.isNotEmpty()) {
                item("pinned", "heading") { Heading("Pinned") }
                if (compact) {
                    item("shortcuts", "shortcuts") { Shortcuts(inbox.pins, open) }
                } else {
                    itemsIndexed(inbox.pins, key = { _, pin -> pin.id }, contentType = { _, _ -> "pin" }) { index, pin ->
                        SegmentedListItem(
                            onClick = { open(pin) },
                            colors = ListItemDefaults.segmentedColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                            shapes = ListItemDefaults.segmentedShapes(index, inbox.pins.size),
                            modifier = Modifier.padding(horizontal = 8.dp).padding(bottom = ListItemDefaults.SegmentedGap),
                            supportingContent = { PinStatus(pin, pin.role) },
                            trailingContent = { Text(pin.time, style = MaterialTheme.typography.labelMedium) },
                        ) { Text(pin.title, style = MaterialTheme.typography.titleMedium) }
                    }
                }
            }
            if (inbox.ready.isEmpty() && inbox.pins.any { it.needsAttention }) return@LazyColumn
            item("ready", "heading") {
                Heading("Ready", Modifier.padding(top = if (inbox.pins.isEmpty()) 0.dp else 12.dp))
            }
            items(inbox.ready, key = { it.id }, contentType = { "agent" }) { AgentRow(it, open) }
            if (inbox.ready.isEmpty()) item("empty", "empty") {
                Text(
                    "Nothing waiting",
                    Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

@Composable
private fun NewAgentFab(create: () -> Unit, expanded: Boolean = true) {
    ExtendedFloatingActionButton(
        onClick = create,
        expanded = expanded,
        modifier = Modifier.semantics { contentDescription = "New agent" },
        icon = { Icon(painterResource(R.drawable.ic_edit), null) },
        text = { Text("New agent") },
    )
}

@Composable
fun Heading(label: String, modifier: Modifier = Modifier, icon: Int? = null) {
    Row(
        modifier.padding(horizontal = 24.dp, vertical = 8.dp).semantics { heading() },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(painterResource(icon), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
        Text(label, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
private fun Dot(color: Color) = Box(Modifier.size(8.dp).background(color, CircleShape))

// Fleet's two-line AgentRow, with fixed sample times rather than a running clock.
@Composable
fun AgentRow(row: Agent, open: (Agent) -> Unit) {
    val supporting = MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        Modifier.padding(horizontal = 8.dp).fillMaxWidth().clip(MaterialTheme.shapes.extraLarge)
            .clickable { open(row) }
            .semantics { stateDescription = row.status.name + if (row.pin != null) ", pinned" else "" }
            .heightIn(min = 72.dp).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                row.title, Modifier.weight(1f).alignByBaseline(), style = MaterialTheme.typography.titleMedium,
                maxLines = if (LocalDensity.current.fontScale > 1.3f) 2 else 1, overflow = TextOverflow.Ellipsis,
            )
            Row(Modifier.alignByBaseline(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (row.pin != null) Icon(painterResource(R.drawable.ic_push_pin_filled), null, Modifier.size(14.dp), tint = supporting)
                Text(row.time, style = MaterialTheme.typography.labelMedium, color = supporting, maxLines = 1)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val stalled = row.status == Status.Stalled
            if (stalled) Dot(MaterialTheme.colorScheme.error)
            Text(if (stalled) "Stalled" else row.role, style = MaterialTheme.typography.bodyMedium, color = supporting)
        }
    }
}

@Composable
private fun PinStatus(pin: Agent, detail: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Dot(if (pin.status == Status.Working) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary)
        Text("${pin.status} · $detail", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Shortcuts(pins: List<Agent>, open: (Agent) -> Unit) {
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
        maxItemsInEachRow = if (LocalDensity.current.fontScale > 1.3f) 1 else 2,
    ) {
        for (pin in pins) {
            Surface(
                onClick = { open(pin) },
                modifier = Modifier.weight(1f, fill = pins.size > 1),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainer,
            ) {
                Row(
                    Modifier.padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val icon = if (pin.pin == 1) R.drawable.ic_code else R.drawable.ic_search
                    Icon(painterResource(icon), pin.role, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(pin.title, style = MaterialTheme.typography.titleSmall)
                        PinStatus(pin, pin.time)
                    }
                }
            }
        }
    }
}

@Composable
private fun QueueButton(inbox: Inbox, statusLine: Boolean, modifier: Modifier, open: () -> Unit) {
    val text = buildList {
        if (inbox.working.isNotEmpty()) add("${inbox.working.size}\u00a0working")
        if (inbox.snoozed.isNotEmpty()) add("${inbox.snoozed.size}\u00a0snoozed")
        if (statusLine || isEmpty()) add("Settled")
    }.joinToString("  ·  ")
    Row(
        modifier.clickable(
            role = Role.Button, onClickLabel = if (inbox.noQueues) "Open Settled" else "Show queues and Settled", onClick = open,
        ).heightIn(min = 52.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, if (statusLine) Alignment.CenterHorizontally else Alignment.Start),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (inbox.noQueues) {
            Icon(painterResource(R.drawable.ic_archive), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        } else if (!statusLine) {
            UpIcon()
        }
        Text(text, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (statusLine && !inbox.noQueues) UpIcon()
    }
}

@Composable
private fun UpIcon() {
    Icon(
        painterResource(R.drawable.ic_expand_more), null, Modifier.size(20.dp).rotate(180f),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
fun LabSheet(dismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(
        onDismissRequest = dismiss,
        sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
        content = content,
    )
}

@Composable
fun QueueSheet(inbox: Inbox, open: (Agent) -> Unit, settled: () -> Unit, dismiss: () -> Unit) {
    LabSheet(dismiss) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 16.dp)) {
            LazyColumn(Modifier.weight(1f, fill = false)) {
                if (inbox.working.isNotEmpty()) {
                    item("working", "heading") { Heading("Working · ${inbox.working.size}", icon = R.drawable.ic_autorenew) }
                    items(inbox.working, key = { it.id }, contentType = { "agent" }) { AgentRow(it, open) }
                }
                if (inbox.snoozed.isNotEmpty()) {
                    item("snoozed", "heading") { Heading("Snoozed · ${inbox.snoozed.size}", Modifier.padding(top = 12.dp), R.drawable.ic_snooze) }
                    items(inbox.snoozed, key = { it.id }, contentType = { "agent" }) { AgentRow(it, open) }
                }
            }
            Row(
                Modifier.fillMaxWidth().clickable(onClick = settled).padding(horizontal = 24.dp, vertical = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(R.drawable.ic_archive), null)
                Text("Settled", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Icon(painterResource(R.drawable.ic_chevron_right), null)
            }
        }
    }
}
