package org.halo.fleet.stash

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.launch
import org.halo.fleet.R
import org.halo.fleet.sync.ContentBlock
import org.halo.fleet.ui.composer.Delivery
import org.halo.fleet.ui.composer.queueStep
import org.halo.fleet.ui.conversation.BlobImages
import org.halo.fleet.ui.itemMotion
import org.halo.fleet.ui.queue.QueueReorder
import org.halo.fleet.ui.queue.QueuedMessage
import org.halo.fleet.ui.queue.messageText
import org.halo.fleet.ui.sheetCatchPoint

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DemoSheet(title: String, wide: Boolean, dismiss: () -> Unit, content: @Composable () -> Unit) {
    val pane = Modifier.semantics { paneTitle = title }.onPreviewKeyEvent {
        if (it.type != KeyEventType.KeyDown || it.key != Key.Escape) return@onPreviewKeyEvent false
        dismiss()
        true
    }
    if (wide) {
        BasicAlertDialog(onDismissRequest = dismiss, modifier = pane) {
            Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Column(Modifier.heightIn(max = 600.dp).padding(top = 16.dp)) { content() }
            }
        }
    } else {
        ModalBottomSheet(onDismissRequest = dismiss, modifier = pane,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) { content() }
    }
}

@Composable
internal fun MessageSheet(flow: StashFlow, images: BlobImages, wide: Boolean) {
    val queued = flow.panel == Panel.Queue
    val title = if (queued) "Queued messages" else "Stashed messages"
    DemoSheet(title, wide, flow::dismiss) {
        Column {
            Row(Modifier.padding(start = 22.dp, end = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                    Text(if (queued) "Sent in order after this turn." else "Only sent when you choose.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp))
                }
                if (wide) IconButton(flow::dismiss) { Icon(painterResource(R.drawable.ic_close), "Close") }
            }
            MessageList(flow, images, queued)
        }
    }
}

@Composable
private fun MessageList(flow: StashFlow, images: BlobImages, queued: Boolean) {
    val messages = if (queued) flow.queue else flow.sample.stash
    val list = rememberLazyListState()
    val density = LocalDensity.current
    val reorder = remember(list, density) { with(density) { QueueReorder(list, edge = 40.dp.toPx(), step = 8.dp.toPx()) } }
    val shown = reorder.arrange(messages)
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val inputMode = LocalInputModeManager.current
    val neighbor = remember { FocusRequester() }
    var removalIndex by remember { mutableIntStateOf(-1) }
    // At the same index: the original on failure, its neighbor on success.
    val focusAfterRemoval = messages.getOrNull(minOf(removalIndex, messages.lastIndex))?.id
    LaunchedEffect(flow.locked, focusAfterRemoval) {
        val id = focusAfterRemoval ?: return@LaunchedEffect
        if (flow.locked) return@LaunchedEffect
        val index = messages.indexOfFirst { it.id == id }
        if (index >= 0) {
            if (list.layoutInfo.visibleItemsInfo.none { it.key == id }) list.scrollToItem(index)
            withFrameNanos {}
            neighbor.requestFocus()
        }
        removalIndex = -1
    }
    LaunchedEffect(flow.expanded) {
        val index = messages.indexOfFirst { it.id == flow.expanded }
        if (index >= 0) list.scrollToItem(index)
    }
    LaunchedEffect(reorder.key) {
        if (reorder.key != null) reorder.scrollAtEdges { haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick) }
    }
    LazyColumn(
        Modifier.heightIn(max = 680.dp).sheetCatchPoint(list), state = list,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        itemsIndexed(shown, key = { _, item -> item.id }, contentType = { _, _ -> "message" }) { index, item ->
            val dragging = reorder.key == item.id
            var gripTop by remember { mutableFloatStateOf(0f) }
            fun step(by: Int) {
                flow.step(item.id, by)
                scope.launch {
                    withFrameNanos {}
                    val info = list.layoutInfo
                    val row = info.visibleItemsInfo.find { it.key == item.id }
                    if (row == null || row.offset < info.viewportStartOffset || row.offset + row.size > info.viewportEndOffset) {
                        list.animateScrollToItem(index + by)
                    }
                }
            }
            val movable = queued && !flow.locked
            MessageRow(
                item, flow, images, queued, dragging,
                up = if (movable && index > 0) ({ step(-1) }) else null,
                down = if (movable && index < shown.lastIndex) ({ step(1) }) else null,
                summary = if (focusAfterRemoval == item.id) Modifier.focusRequester(neighbor) else Modifier,
                remove = {
                    if (inputMode.inputMode == InputMode.Keyboard) {
                        removalIndex = index
                    }
                    flow.remove(item)
                },
                modifier = Modifier.itemMotion(this, move = !dragging).zIndex(if (dragging) 1f else 0f)
                    .graphicsLayer { if (dragging) translationY = reorder.translation },
                // QueueReorder measures the finger from the row top, not the centered handle.
                grip = Modifier.onPlaced { gripTop = it.positionInParent().y }.pointerInput(item.id, flow.locked) {
                    if (flow.locked) return@pointerInput
                    detectDragGestures(
                        orientationLock = null,
                        shouldAwaitTouchSlop = { true },
                        onDragStart = { _, trigger, overslop ->
                            // onDrag also receives the part of the first move past touch slop.
                            val grip = gripTop + trigger.position.y - overslop.y
                            if (reorder.start(item.id, flow.queue.map { it.id }, grip)) {
                                haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                            }
                        },
                        onDrag = { change, delta ->
                            change.consume()
                            if (reorder.drag(delta.y)) haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
                        },
                        onDragEnd = {
                            haptics.performHapticFeedback(HapticFeedbackType.GestureEnd)
                            reorder.drop()?.let { (id, before) -> flow.move(id, before) }
                        },
                        onDragCancel = reorder::cancel,
                    )
                },
            )
        }
    }
}

@Composable
private fun MessageRow(
    item: QueuedMessage, flow: StashFlow, images: BlobImages, queued: Boolean, dragging: Boolean,
    up: (() -> Unit)?, down: (() -> Unit)?, remove: () -> Unit,
    modifier: Modifier, summary: Modifier, grip: Modifier,
) {
    val open = item.id == flow.expanded
    val colors = MaterialTheme.colorScheme
    val files = remember(item) {
        item.content.mapNotNull {
            when (it) {
                is ContentBlock.Image -> it.blobId
                is ContentBlock.Attachment -> it.blobId
                else -> null
            }
        }
    }
    val first = files.firstOrNull()?.let(Fixture::of)
    val detail = when (files.size) {
        0 -> ""
        1 -> if (first == Fixture.Audio || first == Fixture.Video) first.detail else "1 image"
        else -> "${files.size} files"
    }
    Surface(modifier, shape = MaterialTheme.shapes.large, color = if (dragging) colors.primaryContainer else colors.surface) {
        Column {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(summary.weight(1f).clickable(enabled = !flow.locked, role = Role.Button,
                    onClickLabel = if (open) "Collapse" else "Expand") { flow.open(flow.panel, if (open) null else item.id) }
                    .onPreviewKeyEvent { event ->
                        if (!queued) return@onPreviewKeyEvent false
                        val by = queueStep(event) ?: return@onPreviewKeyEvent false
                        if (by < 0) up?.invoke() else down?.invoke()
                        true
                    }
                    .semantics {
                        stateDescription = if (open) "Expanded" else "Collapsed"
                        if (queued) customActions = listOfNotNull(
                            up?.let { CustomAccessibilityAction("Move up") { it(); true } },
                            down?.let { CustomAccessibilityAction("Move down") { it(); true } },
                        )
                    }
                    .heightIn(min = 60.dp).padding(start = 14.dp, top = 12.dp, bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (!open && first != null) Thumbnail(files.first(), images, Modifier.size(56.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val text = if (open) messageText(item.content) else item.text
                        Text(text.ifBlank { first?.filename.orEmpty() }, style = MaterialTheme.typography.bodyLarge,
                            maxLines = if (open) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
                        if (!open && detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                    }
                    if (!queued) Box(Modifier.width(36.dp).padding(end = 16.dp)) {
                        Icon(painterResource(R.drawable.ic_expand_more), null, Modifier.size(20.dp).rotate(if (open) 180f else 0f), colors.onSurfaceVariant)
                    }
                }
                if (queued) Box(grip.size(48.dp, 56.dp).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
                    Icon(painterResource(R.drawable.ic_drag_indicator), null, tint = colors.onSurfaceVariant)
                }
            }
            if (open) {
                if (files.isNotEmpty()) Previews(files, item, images)
                flow.error?.let { problem ->
                    Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        ErrorLabel(problem, Modifier.weight(1f))
                        TextButton({
                            when (flow.failed) {
                                Write.Move -> flow.stashQueued(item)
                                Write.Release -> flow.release(item, flow.releaseMode)
                                Write.Remove -> remove()
                                else -> Unit
                            }
                        }) { Text("Retry") }
                    }
                }
                MessageActions(item, flow, queued, up, down, remove)
            }
        }
    }
}

@Composable
private fun MessageActions(
    item: QueuedMessage, flow: StashFlow, queued: Boolean, up: (() -> Unit)?, down: (() -> Unit)?, remove: () -> Unit,
) {
    var confirm by remember { mutableStateOf(false) }
    val enabled = !flow.locked
    val busy = flow.sample.busy
    val padding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
        Row {
            TextButton({ flow.startEdit(item) }, enabled = enabled) { Text("Edit") }
            TextButton({ confirm = true }, enabled = enabled, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                Text(if (flow.pending == Write.Remove) "Removing…" else "Remove")
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            if (queued) {
                MoveButtons(up, down)
                if (!item.fromTask) FilledTonalButton({ flow.stashQueued(item) }, enabled = enabled, contentPadding = padding) {
                    Icon(painterResource(R.drawable.ic_bookmark), null, Modifier.size(18.dp))
                    Text(if (flow.pending == Write.Move) "Stashing…" else "Stash", Modifier.padding(start = 6.dp))
                }
            } else {
                if (busy) FilledTonalButton({ flow.release(item, Delivery.Queue) }, enabled = enabled, contentPadding = padding) {
                    Icon(painterResource(R.drawable.ic_schedule), null, Modifier.size(18.dp))
                    val pending = flow.pending == Write.Release && flow.releaseMode == Delivery.Queue
                    Text(if (pending) "Queueing…" else "Queue", Modifier.padding(start = 6.dp))
                }
                Button({ flow.release(item, Delivery.Steer) }, enabled = enabled, contentPadding = padding) {
                    Icon(painterResource(R.drawable.ic_arrow_upward), null, Modifier.size(18.dp))
                    val pending = flow.pending == Write.Release && flow.releaseMode == Delivery.Steer
                    Text(if (pending) "Sending…" else if (busy) "Steer" else "Send now", Modifier.padding(start = 6.dp))
                }
            }
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(if (queued) "Remove queued message?" else "Remove stashed message?") },
        text = { Text("This removes the message and its attachments from the ${if (queued) "queue" else "stash"}.") },
        confirmButton = { TextButton({ confirm = false; remove() }) { Text("Remove", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton({ confirm = false }) { Text("Cancel") } },
    )
}

@Composable
private fun MoveButtons(up: (() -> Unit)?, down: (() -> Unit)?) {
    val inputMode = LocalInputModeManager.current
    val upFocus = remember { FocusRequester() }
    val downFocus = remember { FocusRequester() }
    var moved by remember { mutableIntStateOf(0) }
    LaunchedEffect(moved) {
        if (moved == 0) return@LaunchedEffect
        if (inputMode.inputMode == InputMode.Keyboard) {
            if (moved < 0 && up == null) downFocus.requestFocus()
            if (moved > 0 && down == null) upFocus.requestFocus()
        }
        moved = 0
    }
    Row {
        IconButton({ moved = -1; up?.invoke() }, Modifier.focusRequester(upFocus), enabled = up != null) {
            Icon(painterResource(R.drawable.ic_arrow_upward), "Move up")
        }
        IconButton({ moved = 1; down?.invoke() }, Modifier.focusRequester(downFocus), enabled = down != null) {
            Icon(painterResource(R.drawable.ic_arrow_downward), "Move down")
        }
    }
}
