package org.halo.fleet.quietnav

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

val gutter = 24.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Home(layout: Layout, inbox: Inbox, settings: () -> Unit, create: () -> Unit, open: (Agent) -> Unit) {
    var sections by rememberSaveable { mutableStateOf(false) }
    var detail by rememberSaveable { mutableStateOf<Queue?>(null) }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val drawer = if (layout == Layout.Peek) rememberBottomSheetScaffoldState() else null
    // A single stall leads the sample Ready list. Keep it reachable when it
    // scrolls under the sticky sentence or the expanded drawer covers it.
    val showStall by remember(list, inbox) {
        derivedStateOf {
            if (inbox.ready.firstOrNull()?.stalled != true) return@derivedStateOf false
            val visible = list.layoutInfo.visibleItemsInfo
            if (visible.isEmpty()) return@derivedStateOf false
            val row = visible.find { it.key == "ready-0" } ?: return@derivedStateOf true
            val sentence = visible.find { it.key == "sentence" }
            val top = if (sentence != null) sentence.offset + sentence.size else 0
            val sheet = drawer?.bottomSheetState
            row.offset < top || (sheet?.currentValue == SheetValue.Expanded && row.offset + row.size > sheet.requireOffset())
        }
    }

    Column {
        Row(Modifier.fillMaxWidth().padding(start = gutter, end = 12.dp).heightIn(min = 52.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (showStall) {
                Row(Modifier.weight(1f).heightIn(min = 48.dp).clickable(role = Role.Button, onClickLabel = "Show stalled agent") {
                    scope.launch {
                        drawer?.bottomSheetState?.partialExpand()
                        // Start at the waiting heading, including at large font sizes.
                        list.animateScrollToItem(if (layout == Layout.Ambient) 3 else 2)
                    }
                }, verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(R.drawable.ic_warning), null, Modifier.size(20.dp), colors.error)
                    Text("1 stalled", Modifier.padding(start = 8.dp), color = colors.error, fontWeight = FontWeight.Medium)
                }
            } else {
                Sail(Modifier.size(23.dp))
                Text("Fleet", Modifier.padding(start = 7.dp).weight(1f), fontSize = 20.sp, letterSpacing = (-.6).sp, fontWeight = FontWeight.Bold)
            }
            if (layout == Layout.Ambient) {
                TextButton({ detail = Queue.Settled }) {
                    Icon(painterResource(R.drawable.ic_archive), null, Modifier.size(18.dp))
                    Text("Settled", Modifier.padding(start = 6.dp))
                }
            }
            IconButton(settings) { Icon(painterResource(R.drawable.ic_tune), "Study settings") }
        }
        if (drawer != null) {
            Peek(drawer, inbox, create, open) { padding -> Ready(layout, inbox, list, padding, open) {} }
        } else {
            Ready(layout, inbox, list, PaddingValues(), open) { sections = true }
            Row(Modifier.fillMaxWidth().padding(start = gutter, end = 20.dp, top = 8.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                if (layout == Layout.Inline && inbox.ready.size > 6) {
                    // Title, pair of pins, waiting heading, then the Ready rows.
                    val queues = 3 + inbox.ready.size
                    val pastReady by remember {
                        derivedStateOf { list.firstVisibleItemIndex >= queues || list.layoutInfo.visibleItemsInfo.any { it.key == Queue.Working } }
                    }
                    TextButton({ scope.launch { list.animateScrollToItem(if (pastReady) 0 else queues) } }) {
                        Icon(painterResource(if (pastReady) R.drawable.ic_arrow_upward else R.drawable.ic_arrow_downward),
                            if (pastReady) "Back to Ready" else "Jump to queues", Modifier.size(18.dp))
                        if (LocalDensity.current.fontScale <= 1.15f) {
                            Text(if (pastReady) "Ready" else "Queues", Modifier.padding(start = 6.dp))
                        }
                    }
                    Spacer(Modifier.weight(1f))
                }
                NewAgent(create, compact = inbox.ready.size > 6 && LocalDensity.current.fontScale > 1.15f)
            }
        }
    }
    if (sections || detail != null) {
        SectionSheet(inbox, detail, { detail = it }, { detail = null; sections = false }, open)
    }
}

@Composable
private fun ColumnScope.Ready(
    layout: Layout, inbox: Inbox, list: LazyListState, padding: PaddingValues,
    open: (Agent) -> Unit, sections: () -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(emptyList<Queue>()) }
    val scope = rememberCoroutineScope()
    LazyColumn(Modifier.fillMaxWidth().weight(1f), state = list, contentPadding = padding) {
        item("title", "title") {
            Text(if (layout == Layout.Ambient) "Inbox" else "Ready",
                Modifier.padding(start = gutter, top = 2.dp).semantics { heading() },
                fontSize = 50.sp, lineHeight = 56.sp, letterSpacing = (-2).sp,
                fontFamily = if (layout == Layout.Inline) FontFamily.Serif else FontFamily.SansSerif,
                fontWeight = if (layout == Layout.Ambient) FontWeight.SemiBold else FontWeight.Normal)
        }
        if (layout == Layout.Ambient) {
            stickyHeader("sentence", "sentence") { Sentence(inbox, sections) }
        }
        if (inbox.pins.isNotEmpty()) {
            item("pins", "pins") {
                BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = gutter).padding(top = if (layout == Layout.Ambient) 10.dp else 16.dp)) {
                    if (maxWidth < 290.dp || LocalDensity.current.fontScale > 1.2f) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            inbox.pins.forEach { Pin(it, Modifier.fillMaxWidth(), open) }
                        }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            inbox.pins.forEach { Pin(it, Modifier.weight(1f), open) }
                        }
                    }
                }
            }
        }
        if (inbox.ready.isNotEmpty()) {
            item("waiting", "heading") {
                Text("Waiting for you", Modifier.padding(start = gutter, top = 22.dp, bottom = 6.dp).semantics { heading() },
                    color = colors.primary, fontWeight = FontWeight.Medium, fontSize = 15.sp)
            }
            agents("ready", inbox.ready, open)
        } else {
            item("empty", "empty") {
                Column(Modifier.fillMaxWidth().padding(vertical = 64.dp, horizontal = gutter),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Sail(Modifier.size(52.dp))
                    Text("Nothing waiting for you", Modifier.padding(top = 10.dp), style = MaterialTheme.typography.titleMedium)
                }
            }
        }
        if (layout == Layout.Inline) {
            item("gap", "gap") { Spacer(Modifier.height(10.dp)) }
            disclosures(inbox, Queue.entries, expanded, toggle = { queue ->
                if (queue in expanded) {
                    expanded -= queue
                } else {
                    expanded += queue
                    val row = list.layoutInfo.visibleItemsInfo.find { it.key == queue }
                    if (row != null) scope.launch {
                        withFrameNanos { }
                        list.animateScrollToItem(row.index)
                    }
                }
            }, open)
        }
    }
}

@Composable
private fun Pin(agent: Agent, modifier: Modifier, open: (Agent) -> Unit) {
    val harbor = agent == pip
    val ink = if (harbor) Color(0xFF562821) else Color(0xFF292455)
    Surface(
        { open(agent) }, modifier.semantics { stateDescription = if (harbor) "Pinned, working" else "Pinned, ready" },
        shape = RoundedCornerShape(22.dp), color = if (harbor) Color(0xFFFFE2C4) else Color(0xFFDEDCFF), contentColor = ink,
    ) {
        Column {
            Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_push_pin_filled), null, Modifier.size(17.dp).rotate(30f))
                Text(agent.title, Modifier.padding(start = 3.dp).weight(1f), fontSize = 21.sp, letterSpacing = (-.6).sp, fontWeight = FontWeight.SemiBold)
                Text(agent.time, fontSize = 13.sp)
            }
            Row(Modifier.padding(start = 16.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (harbor) {
                    Wave(Modifier.size(15.dp), ink)
                    Spacer(Modifier.width(5.dp))
                }
                Text(agent.role, fontSize = 14.sp, lineHeight = 20.sp)
            }
            Landscape(harbor)
        }
    }
}

fun LazyListScope.agents(group: String, rows: List<Agent>, open: (Agent) -> Unit) {
    itemsIndexed(rows, key = { i, _ -> "$group-$i" }, contentType = { _, _ -> "agent" }) { i, agent ->
        if (i > 0) HorizontalDivider(Modifier.padding(start = gutter + 40.dp, end = gutter), color = colors.outlineVariant)
        Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { open(agent) }.padding(horizontal = gutter, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically) {
            val secondary = if (agent.stalled) colors.error else colors.onSurfaceVariant
            Icon(painterResource(agent.icon), null, Modifier.size(23.dp), tint = secondary)
            Column(Modifier.padding(start = 17.dp, end = 8.dp).weight(1f)) {
                Text(agent.title, fontSize = 17.sp, letterSpacing = (-.25).sp, lineHeight = 23.sp,
                    fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(if (agent.stalled) "Stalled" else agent.role, fontSize = 14.sp, lineHeight = 20.sp, color = secondary)
            }
            Text(agent.time, color = colors.onSurfaceVariant, fontSize = 14.sp)
        }
    }
}
