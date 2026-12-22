package org.halo.fleet.quietnav

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

@Composable
fun Wave(modifier: Modifier, tint: Color) {
    Canvas(modifier) {
        val step = size.width / 6f
        listOf(1, 3, 5, 2, 3).forEachIndexed { i, length ->
            val x = step * (i + 1)
            val h = length * size.height / 14
            drawLine(tint, Offset(x, center.y - h), Offset(x, center.y + h), step * .6f, StrokeCap.Round)
        }
    }
}

@Composable
private fun QueueIcon(queue: Queue, modifier: Modifier) {
    val tint = colors.primary
    when (queue) {
        Queue.Working -> Wave(modifier, tint)
        Queue.Snoozed -> Canvas(modifier) {
            drawArc(tint, 15f, 240f, false, Offset(size.width * .12f, size.height * .12f),
                size * .76f, style = Stroke(size.width * .085f, cap = StrokeCap.Round))
            drawArc(tint, 69f, 132f, false, Offset(size.width * .34f, -size.height * .08f),
                size * .76f, style = Stroke(size.width * .085f, cap = StrokeCap.Round))
        }
        Queue.Settled -> Icon(painterResource(R.drawable.ic_archive), null, modifier, tint)
    }
}

/** The first study opens as many lists as requested, without replacing Ready. */
fun LazyListScope.disclosures(
    inbox: Inbox, queues: List<Queue>, expanded: List<Queue>, toggle: (Queue) -> Unit, open: (Agent) -> Unit,
) {
    queues.forEach { queue ->
        val rows = inbox.rows(queue)
        val shown = queue in expanded
        item(queue, "disclosure") {
            HorizontalDivider(Modifier.padding(horizontal = gutter), color = colors.outlineVariant)
            Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { toggle(queue) }
                .semantics { stateDescription = if (shown) "Expanded" else "Collapsed" }
                .padding(horizontal = gutter).heightIn(min = 50.dp), verticalAlignment = Alignment.CenterVertically) {
                QueueIcon(queue, Modifier.size(22.dp))
                Text(queue.name, Modifier.padding(start = 18.dp), fontSize = 16.sp)
                if (queue != Queue.Settled) Text("${rows.size}", Modifier.padding(start = 10.dp), color = colors.onSurfaceVariant, fontSize = 14.sp)
                Spacer(Modifier.weight(1f))
                Icon(painterResource(R.drawable.ic_expand_more), null, Modifier.rotate(if (shown) 180f else 0f), colors.onSurfaceVariant)
            }
        }
        if (shown) agents(queue.name, rows, open)
    }
}

/** One sentence, one touch target. Settled also has a direct route in the top bar. */
@Composable
fun Sentence(inbox: Inbox, show: () -> Unit) {
    Row(Modifier.fillMaxWidth().background(colors.surface).clickable(role = Role.Button, onClickLabel = "Show sections", onClick = show)
        .padding(horizontal = gutter).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        FlowRow(Modifier.weight(1f, fill = false), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            for (queue in listOf(Queue.Working, Queue.Snoozed)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (queue == Queue.Snoozed) Text("·", Modifier.padding(end = 10.dp), color = colors.onSurfaceVariant)
                    QueueIcon(queue, Modifier.size(18.dp))
                    Text("${inbox.rows(queue).size} ${queue.name.lowercase()}", Modifier.padding(start = 5.dp),
                        color = colors.primary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
        Icon(painterResource(R.drawable.ic_expand_more), null, Modifier.padding(start = 6.dp), colors.primary)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SectionSheet(inbox: Inbox, detail: Queue?, choose: (Queue?) -> Unit, close: () -> Unit, open: (Agent) -> Unit) {
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
        containerColor = colors.surface) {
        Row(Modifier.fillMaxWidth().padding(start = gutter, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (detail != null) {
                IconButton({ choose(null) }) { Icon(painterResource(R.drawable.ic_arrow_back), "All sections") }
            }
            Text(detail?.name ?: "Sections", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
            IconButton(close) { Icon(painterResource(R.drawable.ic_close), "Close sections") }
        }
        key(detail) {
            LazyColumn(contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)) {
                if (detail != null) {
                    agents(detail.name, inbox.rows(detail), open)
                } else {
                    Queue.entries.forEach { queue ->
                        val rows = inbox.rows(queue)
                        item(queue, "section") {
                            Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { choose(queue) }
                                .padding(horizontal = gutter, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                                QueueIcon(queue, Modifier.size(24.dp))
                                Column(Modifier.padding(horizontal = 16.dp).weight(1f)) {
                                    Text(queue.name, fontWeight = FontWeight.Medium, fontSize = 18.sp)
                                    Text(rows.first().title, fontSize = 14.sp, color = colors.onSurfaceVariant,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                if (queue != Queue.Settled) Text("${rows.size}", color = colors.primary)
                                Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.padding(start = 6.dp), colors.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A persistent, draggable shelf. Its handle and New agent stay put while the lists scroll. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Peek(
    scaffold: BottomSheetScaffoldState, inbox: Inbox, create: () -> Unit, open: (Agent) -> Unit,
    ready: @Composable ColumnScope.(PaddingValues) -> Unit,
) {
    val sheet = scaffold.bottomSheetState
    val scope = rememberCoroutineScope()
    val expanded = sheet.currentValue == SheetValue.Expanded
    val toggle = { scope.launch { if (expanded) sheet.partialExpand() else sheet.expand() }; Unit }
    var settled by rememberSaveable { mutableStateOf(false) }
    BackHandler(expanded) { if (settled) settled = false else toggle() }
    LaunchedEffect(expanded) { if (!expanded) settled = false }
    val live = listOf(Queue.Working, Queue.Snoozed)
    var shown by rememberSaveable { mutableStateOf(live) }
    val height = 104.dp + with(LocalDensity.current) { 42.sp.toDp() - 42.dp }
    BottomSheetScaffold(
        scaffoldState = scaffold, sheetPeekHeight = height, sheetDragHandle = null,
        sheetShape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp), sheetContainerColor = colors.surfaceContainerHigh,
        sheetContent = {
            BoxWithConstraints(Modifier.fillMaxWidth().height(height).clickable(role = Role.Button, onClick = toggle)
                .semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" }) {
                val compact = maxWidth < 380.dp || LocalDensity.current.fontScale > 1.15f
                Box(Modifier.align(Alignment.TopCenter).padding(top = 10.dp).size(36.dp, 4.dp)
                    .background(colors.onSurfaceVariant.copy(alpha = .6f), RoundedCornerShape(2.dp)))
                Row(Modifier.fillMaxSize().padding(start = gutter, end = 18.dp, top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (expanded) {
                        Text(if (settled) "Settled" else "Activity", Modifier.weight(1f).semantics { heading() },
                            style = MaterialTheme.typography.headlineSmall)
                    } else {
                        if (!compact) Wave(Modifier.size(26.dp), colors.primary)
                        Column(Modifier.padding(start = if (compact) 0.dp else 12.dp).weight(1f)) {
                            Text("${inbox.working.size} working", fontSize = 17.sp, lineHeight = 23.sp, fontWeight = FontWeight.Medium)
                            Text("${inbox.rows(Queue.Snoozed).size} snoozed", color = colors.onSurfaceVariant, fontSize = 14.sp, lineHeight = 20.sp)
                        }
                    }
                    NewAgent(create, compact)
                }
            }
            Column(Modifier.weight(1f, fill = false).then(if (expanded) Modifier else Modifier.clearAndSetSemantics {})) {
                key(settled) {
                    LazyColumn(Modifier.weight(1f, fill = false)) {
                        if (settled) agents("archive", inbox.rows(Queue.Settled), open)
                        else disclosures(inbox, live, shown, { shown = if (it in shown) shown - it else shown + it }, open)
                    }
                }
                HorizontalDivider(Modifier.padding(horizontal = gutter), color = colors.outlineVariant)
                Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { settled = !settled }
                    .padding(horizontal = gutter).heightIn(min = 60.dp), verticalAlignment = Alignment.CenterVertically) {
                    val icon = if (settled) R.drawable.ic_arrow_back else R.drawable.ic_archive
                    Icon(painterResource(icon), null, Modifier.size(22.dp), colors.primary)
                    Text(if (settled) "Back to activity" else "Settled", Modifier.padding(start = 18.dp).weight(1f), color = colors.primary)
                    if (!settled) Icon(painterResource(R.drawable.ic_chevron_right), null, tint = colors.primary)
                }
            }
        },
    ) { padding -> Column { ready(padding) } }
}
