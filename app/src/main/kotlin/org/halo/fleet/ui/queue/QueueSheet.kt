package org.halo.fleet.ui.queue

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.launch
import org.halo.fleet.R
import org.halo.fleet.ui.composer.Delivery
import org.halo.fleet.ui.conversation.BlobImages
import org.halo.fleet.ui.composer.ShortMessageHost
import org.halo.fleet.ui.composer.ShortMessages
import org.halo.fleet.ui.composer.queueStep
import org.halo.fleet.ui.composer.queuedExtras
import org.halo.fleet.ui.itemMotion
import org.halo.fleet.ui.sheetCatchPoint

/**
 * An agent's queued messages in the order they will be sent: a sheet on
 * phones and a dialog on larger screens, as Fleet Web's queue opens them.
 * A message opens to its whole text with [onExpand], where the queue is
 * [editable] with **Edit**, **Remove** and buttons to move it up or down.
 * Its handle drags it to any place, and Alt with an arrow key or a screen
 * reader's actions move it too. A move names the message it goes before.
 * A subagent's queue opens, but can't be changed. Short [messages], such
 * as a failed change, show within it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QueueSheet(
    queued: List<QueuedMessage>,
    editable: Boolean,
    expanded: String?,
    wide: Boolean,
    messages: ShortMessages,
    onExpand: (id: String?) -> Unit,
    onEdit: (QueuedMessage) -> Unit,
    onRemove: (id: String) -> Unit,
    onMove: (id: String, before: String?) -> Unit,
    onDismiss: () -> Unit,
    images: BlobImages,
    stashed: Boolean = false,
    working: Boolean = false,
    onTransfer: ((QueuedMessage, Delivery) -> Unit)? = null,
) {
    val title = stringResource(if (stashed) R.string.stashed_messages else R.string.queued_messages)
    val list = @Composable {
        QueueList(queued, editable, expanded, messages, onExpand, onEdit, onRemove, onMove, onDismiss, images, stashed, working, onTransfer)
    }
    if (wide) {
        BasicAlertDialog(onDismissRequest = onDismiss, modifier = Modifier.semantics { paneTitle = title }) {
            Surface(
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.heightIn(max = 560.dp),
            ) {
                Column {
                    Row(Modifier.padding(start = 24.dp, end = 8.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        QueueTitle(title, stashed, editable, Modifier.weight(1f))
                        IconButton(onClick = onDismiss) {
                            Icon(painterResource(R.drawable.ic_close), stringResource(if (stashed) R.string.close else R.string.queued_close))
                        }
                    }
                    list()
                }
            }
        }
    } else {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            modifier = Modifier.semantics { paneTitle = title },
        ) {
            QueueTitle(title, stashed, editable, Modifier.padding(horizontal = 24.dp))
            list()
        }
    }
}

@Composable
private fun QueueTitle(title: String, stashed: Boolean, editable: Boolean, modifier: Modifier) {
    Column(modifier) {
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() },
        )
        val detail = when {
            !editable -> R.string.queued_read_only
            stashed -> R.string.stashed_detail
            else -> R.string.queued_detail
        }
        Text(stringResource(detail), Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun QueueList(
    queued: List<QueuedMessage>,
    editable: Boolean,
    expanded: String?,
    messages: ShortMessages,
    onExpand: (id: String?) -> Unit,
    onEdit: (QueuedMessage) -> Unit,
    onRemove: (id: String) -> Unit,
    onMove: (id: String, before: String?) -> Unit,
    onDismiss: () -> Unit,
    images: BlobImages,
    stashed: Boolean,
    working: Boolean,
    onTransfer: ((QueuedMessage, Delivery) -> Unit)?,
) {
    val list = rememberLazyListState(initialFirstVisibleItemIndex = queued.indexOfFirst { it.id == expanded }.coerceAtLeast(0))
    val density = LocalDensity.current
    val reorder = remember(list, density) { with(density) { QueueReorder(list, edge = DRAG_EDGE.toPx(), step = DRAG_SCROLL_STEP.toPx()) } }
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val focus = remember { QueueFocus() }
    val currentQueued by rememberUpdatedState(queued)
    val currentMove by rememberUpdatedState(onMove)
    val shown = reorder.arrange(queued)
    focus.ids = queued.map { it.id }
    // A message whose turn started, or that was withdrawn, ends a drag of it.
    LaunchedEffect(queued) {
        val dragged = reorder.key
        if (dragged != null && queued.none { it.id == dragged && !it.removing }) reorder.cancel()
        focus.follow(queued.map { it.id })
    }
    LaunchedEffect(reorder.key) {
        if (reorder.key != null) reorder.scrollAtEdges { haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick) }
    }
    // Focus moves once the queue has drawn the change that called for it, when the control it goes to can take it.
    val pending = focus.pending
    LaunchedEffect(pending) {
        if (pending == null) return@LaunchedEffect
        withFrameNanos {}
        runCatching { pending.requestFocus() }
        focus.pending = null
    }
    // Moves one place, keeping the message in view.
    val step = { id: String, by: Int ->
        val ids = currentQueued.map { it.id }
        val index = ids.indexOf(id)
        val to = index + by
        if (index >= 0 && to in ids.indices) {
            onMove(id, moveBefore(ids, id, to))
            focus.moved(id, to, ids.size)
            scope.launch {
                withFrameNanos {}
                val info = list.layoutInfo
                val row = info.visibleItemsInfo.find { it.key == id }
                if (row == null || row.offset < info.viewportStartOffset || row.offset + row.size > info.viewportEndOffset) {
                    list.animateScrollToItem(to)
                }
            }
        }
    }
    Column(
        Modifier.onPreviewKeyEvent { event ->
            if (event.key != Key.Escape || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            onDismiss()
            true
        },
    ) {
        // The list gives way to a short message, so that its action stays in reach.
        LazyColumn(
            state = list,
            modifier = Modifier.weight(1f, fill = false).sheetCatchPoint(list),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            itemsIndexed(shown, key = { _, message -> message.id }, contentType = { _, _ -> QUEUED }) { index, message ->
                val dragging = reorder.key == message.id
                var gripTop by remember { mutableFloatStateOf(0f) }
                QueueRow(
                    message = message,
                    images = images,
                    stashed = stashed,
                    working = working,
                    onTransfer = onTransfer,
                    open = expanded == message.id,
                    editable = editable,
                    first = index == 0,
                    last = index == shown.lastIndex,
                    dragging = dragging,
                    focus = focus,
                    onToggle = { onExpand(if (expanded == message.id) null else message.id) },
                    onEdit = { onEdit(message) },
                    onRemove = {
                        onExpand(null)
                        focus.removed(message.id)
                        onRemove(message.id)
                    },
                    onStep = { by -> step(message.id, by) },
                    modifier = Modifier
                        .itemMotion(this, move = !dragging)
                        .zIndex(if (dragging) 1f else 0f)
                        .graphicsLayer { if (dragging) translationY = reorder.translation },
                    handle = Modifier.onPlaced { gripTop = it.positionInParent().y }.pointerInput(message.id) {
                        detectDragGestures(
                            orientationLock = null,
                            shouldAwaitTouchSlop = { true },
                            onDragStart = { _, trigger, overslop ->
                                val grip = gripTop + trigger.position.y - overslop.y
                                if (reorder.start(message.id, currentQueued.map { it.id }, grip)) {
                                    haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                                }
                            },
                            onDrag = { change, amount ->
                                change.consume()
                                if (reorder.drag(amount.y)) haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
                            },
                            onDragEnd = {
                                if (reorder.key == message.id) haptics.performHapticFeedback(HapticFeedbackType.GestureEnd)
                                reorder.drop()?.let { (id, before) -> currentMove(id, before) }
                            },
                            onDragCancel = reorder::cancel,
                        )
                    },
                )
            }
        }
        ShortMessageHost(messages, Modifier.padding(horizontal = 16.dp))
    }
}

/**
 * One queued message: its mark, its text cut to two lines or whole once
 * [open], and its handle. Open in an [editable] queue, it offers its actions.
 */
@Composable
private fun QueueRow(
    message: QueuedMessage,
    images: BlobImages,
    stashed: Boolean,
    working: Boolean,
    onTransfer: ((QueuedMessage, Delivery) -> Unit)?,
    open: Boolean,
    editable: Boolean,
    first: Boolean,
    last: Boolean,
    dragging: Boolean,
    focus: QueueFocus,
    onToggle: () -> Unit,
    onEdit: () -> Unit,
    onRemove: () -> Unit,
    onStep: (by: Int) -> Unit,
    modifier: Modifier,
    handle: Modifier,
) {
    val changeable = editable && !message.removing
    val movable = changeable && !stashed
    val files = remember(message.content) { messageMedia(message.content) }
    val firstFile = files.firstOrNull()
    val extras = if (files.size == 1 && firstFile != null && (firstFile.audio != null || firstFile.video)) {
        stringResource(firstFile.label)
    } else queuedExtras(message)
    val text = if (open) remember(message.content) { messageText(message.content).trim() } else message.text
    val toggle = stringResource(if (open) R.string.queued_show_less else R.string.queued_show_whole)
    val state = stringResource(
        when {
            message.removing -> R.string.queued_removing
            open -> R.string.row_expanded
            else -> R.string.row_collapsed
        },
    )
    val up = stringResource(R.string.queued_move_up)
    val down = stringResource(R.string.queued_move_down)
    // The summary receives taps, but feedback fills the whole row, including the grip and actions.
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val focused by interaction.collectIsFocusedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val colors = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val highlight = when {
        pressed || focused -> 0.10f
        hovered -> 0.06f
        else -> 0f
    }
    val background by animateColorAsState(
        lerp(colors.surface, colors.onSurface, highlight),
        motion.fastEffectsSpec(),
        label = "queue row",
    )
    // Lift with scale and an opaque fill. An elevation animating out over a transparent row leaves a shadow inside it.
    val scale by animateFloatAsState(if (dragging) 1.015f else 1f, motion.fastSpatialSpec(), label = "lift")
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .alpha(if (message.removing) REMOVING_ALPHA else 1f)
            .onFocusChanged { if (it.hasFocus) focus.gained(message.id) else focus.lost(message.id) },
        shape = MaterialTheme.shapes.large,
        color = if (dragging) colors.primaryContainer else background,
        contentColor = when {
            dragging -> colors.onPrimaryContainer
            else -> colors.onSurface
        },
    ) {
        Column(Modifier.animateContentSize(MaterialTheme.motionScheme.defaultSpatialSpec())) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier
                        .weight(1f)
                        .heightIn(min = 56.dp)
                        .focusRequester(focus.row(message.id))
                        // A message being removed keeps focus while it leaves, but no longer opens.
                        .clickable(interactionSource = interaction, indication = null, onClickLabel = toggle) {
                            if (!message.removing) onToggle()
                        }
                        .onPreviewKeyEvent { event ->
                            val by = queueStep(event)?.takeIf { movable } ?: return@onPreviewKeyEvent false
                            onStep(by)
                            true
                        }
                        .semantics {
                            stateDescription = state
                            if (movable) {
                                customActions = listOfNotNull(
                                    CustomAccessibilityAction(up) { onStep(-1); true }.takeIf { !first },
                                    CustomAccessibilityAction(down) { onStep(1); true }.takeIf { !last },
                                )
                            }
                        }
                        .padding(start = 14.dp, end = if (movable) 0.dp else 16.dp, top = 12.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (!open && firstFile != null) Thumbnail(firstFile, images, Modifier.size(56.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        if (message.fromTask) {
                            Text(
                                stringResource(R.string.background_task),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        val summary = text.ifBlank { firstFile?.name.orEmpty() }
                        if (summary.isNotEmpty()) {
                            Text(
                                summary,
                                style = MaterialTheme.typography.bodyLarge,
                                maxLines = if (open) Int.MAX_VALUE else CLOSED_LINES,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (extras.isNotEmpty() && (!open || files.isEmpty() || summary.isEmpty())) {
                            Text(extras, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (stashed) {
                        Icon(painterResource(R.drawable.ic_expand_more), null, Modifier.size(20.dp).rotate(if (open) 180f else 0f), colors.onSurfaceVariant)
                    }
                }
                if (movable) {
                    // Moves have their own buttons and actions, so the handle is for touch and pointers alone.
                    Box(
                        handle.size(48.dp, 56.dp).clearAndSetSemantics {},
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_drag_indicator),
                            contentDescription = null,
                            tint = if (dragging) colors.primary else colors.onSurfaceVariant,
                        )
                    }
                }
            }
            if (open && files.isNotEmpty()) Previews(files, images)
            if (open && changeable) {
                var confirming by remember { mutableStateOf(false) }
                if (confirming) {
                    AlertDialog(
                        onDismissRequest = { confirming = false },
                        title = { Text(stringResource(if (stashed) R.string.remove_stashed else R.string.remove_queued)) },
                        text = { Text(stringResource(if (stashed) R.string.remove_stashed_detail else R.string.remove_queued_detail)) },
                        confirmButton = {
                            TextButton(onClick = { confirming = false; onRemove() }) { Text(stringResource(R.string.queued_remove), color = colors.error) }
                        },
                        dismissButton = { TextButton(onClick = { confirming = false }) { Text(stringResource(R.string.cancel)) } },
                    )
                }
                FlowRow(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = onEdit) { Text(stringResource(R.string.queued_edit)) }
                        TextButton(onClick = { confirming = true }) { Text(stringResource(R.string.queued_remove), color = colors.error) }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                        if (movable) Row {
                            IconButton(
                                onClick = { onStep(-1) },
                                enabled = !first,
                                modifier = Modifier.focusRequester(focus.up(message.id)).onFocusChanged { focus.onMoveButton(-1, it.isFocused) },
                            ) {
                                Icon(painterResource(R.drawable.ic_arrow_upward), up)
                            }
                            IconButton(
                                onClick = { onStep(1) },
                                enabled = !last,
                                modifier = Modifier.focusRequester(focus.down(message.id)).onFocusChanged { focus.onMoveButton(1, it.isFocused) },
                            ) {
                                Icon(painterResource(R.drawable.ic_arrow_downward), down)
                            }
                        }
                        if (onTransfer != null && (stashed || message.canStash)) {
                            TransferButtons(stashed, working) { onTransfer(message, it) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TransferButtons(stashed: Boolean, working: Boolean, transfer: (Delivery) -> Unit) {
    val padding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
    if (!stashed) {
        FilledTonalButton({ transfer(Delivery.Stash) }, contentPadding = padding) {
            Icon(painterResource(R.drawable.ic_bookmark), null, Modifier.size(18.dp))
            Text(stringResource(R.string.stash), Modifier.padding(start = 6.dp))
        }
    } else {
        if (working) FilledTonalButton({ transfer(Delivery.Queue) }, contentPadding = padding) {
            Icon(painterResource(R.drawable.ic_schedule), null, Modifier.size(18.dp))
            Text(stringResource(R.string.queue), Modifier.padding(start = 6.dp))
        }
        Button({ transfer(Delivery.Steer) }, contentPadding = padding) {
            Icon(painterResource(R.drawable.ic_arrow_upward), null, Modifier.size(18.dp))
            Text(stringResource(if (working) R.string.steer else R.string.send_now), Modifier.padding(start = 6.dp))
        }
    }
}

/**
 * Where focus goes as the queue changes under it: to the other move button
 * when one reaches an end, to its line when a message's actions close, and
 * to a neighbour's line when the message leaves.
 */
@Stable
private class QueueFocus {
    private val rows = HashMap<String, FocusRequester>()
    private val ups = HashMap<String, FocusRequester>()
    private val downs = HashMap<String, FocusRequester>()

    /** The queue as last drawn, so that focus lost to a message leaving can be told from focus moving on. */
    var ids: List<String> = emptyList()
    private var followed: List<String> = emptyList()
    private var focused: String? = null

    /** -1 or 1 while a move button has focus. */
    private var button = 0

    /** Where focus goes once the queue has drawn its latest change. */
    var pending: FocusRequester? by mutableStateOf(null)

    fun row(id: String) = rows.getOrPut(id) { FocusRequester() }

    fun up(id: String) = ups.getOrPut(id) { FocusRequester() }

    fun down(id: String) = downs.getOrPut(id) { FocusRequester() }

    fun gained(id: String) {
        focused = id
    }

    fun lost(id: String) {
        if (focused == id && id in ids) focused = null
    }

    fun onMoveButton(by: Int, focused: Boolean) {
        button = if (focused) by else 0
    }

    /** [id] moved to [to] of [size]: at an end, the other move button takes focus from the one now disabled. */
    fun moved(id: String, to: Int, size: Int) {
        if (focused != id) return
        if (button < 0 && to == 0) pending = down(id)
        if (button > 0 && to == size - 1) pending = up(id)
    }

    /** [id]'s actions close as it is removed, so its line takes focus while it leaves. */
    fun removed(id: String) {
        if (focused == id) runCatching { row(id).requestFocus() }
    }

    /** Follows the queue's [ids]: a focused message that left gives focus to the line now in its place. */
    fun follow(ids: List<String>) {
        val gone = focused?.takeIf { it !in ids }
        val index = gone?.let(followed::indexOf) ?: -1
        followed = ids
        val kept = ids.toSet()
        rows.keys.retainAll(kept)
        ups.keys.retainAll(kept)
        downs.keys.retainAll(kept)
        if (gone == null) return
        focused = null
        if (ids.isEmpty()) return
        pending = row(ids[index.coerceIn(0, ids.lastIndex)])
    }
}

/**
 * A drag of one queued message by its handle within [list], as Fleet Web's
 * queue drags one: the message follows the finger, and the others make room
 * for it as its leading edge passes their middle, whatever their heights.
 * The list scrolls while the finger is held within [edge] of either end, by
 * up to [step] a frame. The new order shows only here until the message is
 * dropped, which makes the one move that gives it, if the drag moved it.
 */
@Stable
internal class QueueReorder(private val list: LazyListState, private val edge: Float, private val step: Float) {
    /** The message being dragged, or null. */
    var key: String? by mutableStateOf(null)
        private set
    private var order: List<String> by mutableStateOf(emptyList())
    private var dragged by mutableFloatStateOf(0f)

    /** The messages as last arranged, with any that arrived during the drag. */
    private var shown: List<String> = emptyList()

    /** Where the dragged message was drawn when the drag started, and where the finger held it. */
    private var start = 0
    private var grip = 0f

    /** The message the dragged one went before when the drag started, and whether it has passed any since. */
    private var startBefore: String? = null
    private var moved = false

    /** How far the dragged message is drawn from its place in the list, to stay under the finger. */
    val translation: Float
        get() {
            val item = list.layoutInfo.visibleItemsInfo.find { it.key == key } ?: return 0f
            return start + dragged - item.offset
        }

    /** Starts dragging message [id] of [ids], held [grip] pixels below the top of its row. */
    fun start(id: String, ids: List<String>, grip: Float): Boolean {
        if (key != null) return false
        val item = list.layoutInfo.visibleItemsInfo.find { it.key == id } ?: return false
        key = id
        order = ids
        shown = ids
        start = item.offset
        this.grip = grip
        dragged = 0f
        startBefore = ids.getOrNull(ids.indexOf(id) + 1)
        moved = false
        return true
    }

    /** [queued] in the dragged order while a message is dragged, with any that arrived since after them. */
    fun arrange(queued: List<QueuedMessage>): List<QueuedMessage> {
        if (key == null) return queued
        val byId = queued.associateBy { it.id }
        val arranged = order.mapNotNull(byId::get) + queued.filter { it.id !in order }
        shown = arranged.map { it.id }
        return arranged
    }

    /** Moves the message [delta] pixels. Returns whether it passed another. */
    fun drag(delta: Float): Boolean {
        if (key == null) return false
        dragged += delta
        return pass()
    }

    /**
     * Ends the drag. Returns the message it moved and the message it now
     * goes before, or null at the end, or null when the drag left it where
     * it was.
     */
    fun drop(): Pair<String, String?>? {
        val id = key ?: return null
        pass()
        val ids = shown
        val moved = moved
        val startBefore = startBefore
        cancel()
        if (!moved) return null
        val before = ids.getOrNull(ids.indexOf(id) + 1)
        return if (before == startBefore) null else id to before
    }

    fun cancel() {
        key = null
        order = emptyList()
        shown = emptyList()
        dragged = 0f
    }

    /** Scrolls while the finger holds the message near an end of the list, until the drag ends. */
    suspend fun scrollAtEdges(onPass: () -> Unit) {
        while (key != null) {
            withFrameNanos {}
            val info = list.layoutInfo
            val finger = start + grip + dragged
            val edge = minOf(edge, (info.viewportEndOffset - info.viewportStartOffset) / 4f)
            val speed = when {
                finger < info.viewportStartOffset + edge && list.canScrollBackward ->
                    -step * depth(info.viewportStartOffset + edge - finger, edge)
                finger > info.viewportEndOffset - edge && list.canScrollForward ->
                    step * depth(finger - (info.viewportEndOffset - edge), edge)
                else -> 0f
            }
            if (speed != 0f) {
                list.scrollBy(speed)
                if (pass()) onPass()
            }
        }
    }

    private fun depth(into: Float, edge: Float) = (into / edge).coerceIn(0.2f, 1f)

    /**
     * Places the dragged message after the last message below its place
     * whose middle its bottom edge has passed, or before the first above it
     * whose middle its top edge has passed. The rows are measured from one
     * layout, and placed by key, so a layout that has not caught up with an
     * earlier pass gives the same place rather than another.
     */
    private fun pass(): Boolean {
        val id = key ?: return false
        val items = list.layoutInfo.visibleItemsInfo
        val index = items.indexOfFirst { it.key == id }
        if (index < 0) return false
        val item = items[index]
        val top = start + dragged
        val bottom = top + item.size
        val other = if (top > item.offset) {
            items.subList(index + 1, items.size).lastOrNull { it.offset + it.size / 2f < bottom }
        } else {
            items.subList(0, index).firstOrNull { it.offset + it.size / 2f > top }
        } ?: return false
        val after = other.index > item.index
        val reordered = shown.filter { it != id }.toMutableList()
        val at = reordered.indexOf(other.key)
        if (at < 0) return false
        reordered.add(at + if (after) 1 else 0, id)
        if (reordered == shown) return false
        // The list keeps its first item in place, so a pass there would move the list rather than the messages.
        if (item.index == list.firstVisibleItemIndex || other.index == list.firstVisibleItemIndex) {
            list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        }
        order = reordered
        shown = reordered
        moved = true
        return true
    }
}

private const val QUEUED = "queued"
private val DRAG_EDGE = 40.dp
private val DRAG_SCROLL_STEP = 8.dp
private const val CLOSED_LINES = 2
private const val REMOVING_ALPHA = 0.5f
