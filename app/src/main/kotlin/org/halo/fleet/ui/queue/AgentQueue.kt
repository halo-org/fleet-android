package org.halo.fleet.ui.queue

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import org.halo.fleet.ui.composer.ShortMessages

/** Whether an agent's queue shows, and which of its messages is open in it. */
@Stable
class QueueSheetState(open: Boolean = false, expanded: String? = null) {
    var open: Boolean by mutableStateOf(open)
        private set
    var expanded: String? by mutableStateOf(expanded)

    /** Shows the queue with message [id] open. */
    fun show(id: String) {
        expanded = id
        open = true
    }

    fun close() {
        open = false
        expanded = null
    }

    companion object {
        val Saver = listSaver<QueueSheetState, Any?>(
            save = { listOf(it.open, it.expanded) },
            restore = { QueueSheetState(it[0] as Boolean, it[1] as String?) },
        )
    }
}

@Composable
fun rememberQueueSheet(): QueueSheetState = rememberSaveable(saver = QueueSheetState.Saver) { QueueSheetState() }

/**
 * What opens from [agent]'s queued messages: the queue, which closes once
 * it is empty, and the dialog editing one of them. [queued] is the queue as
 * the stack shows it, with the reader's changes, and [editable] is false for
 * a subagent, whose queue can't be changed.
 */
@Composable
fun QueueWindows(
    agent: String,
    queued: List<QueuedMessage>,
    editable: Boolean,
    sheet: QueueSheetState,
    queues: MessageQueues,
    messages: ShortMessages,
) {
    val editor = viewModel(key = "queue-editor") { QueueEditor(queues) }
    LaunchedEffect(queued, editable) { editor.follow(queued, editable) }
    val empty = queued.isEmpty()
    LaunchedEffect(empty) { if (empty) sheet.close() }
    if (sheet.open && !empty) {
        val window = LocalWindowInfo.current.containerSize.width
        val wide = with(LocalDensity.current) { window.toDp() } >= WIDE_QUEUE
        QueueSheet(
            queued = queued,
            editable = editable,
            expanded = sheet.expanded,
            wide = wide,
            messages = messages,
            onExpand = { sheet.expanded = it },
            onEdit = { editor.start(agent, it) },
            onRemove = { queues.remove(agent, it) },
            onMove = { id, before -> queues.move(agent, id, before) },
            onDismiss = sheet::close,
        )
    }
    editor.edit?.takeIf { it.agent == agent }?.let { edit ->
        val message = queued.find { it.id == edit.id }
        QueueEditDialog(edit, message, onSave = { editor.save(message) }, onCancel = editor::cancel)
    }
}

/** Moves message [id] of [queued] one place up (-1) or down (1), as Alt with an arrow key does. */
fun MessageQueues.step(agent: String, queued: List<QueuedMessage>, id: String, by: Int) {
    val ids = queued.map { it.id }
    val index = ids.indexOf(id)
    val to = index + by
    if (index >= 0 && to in ids.indices) move(agent, id, moveBefore(ids, id, to))
}

/** How wide a window must be for the queue to open as a dialog rather than a sheet. */
private val WIDE_QUEUE = 600.dp
