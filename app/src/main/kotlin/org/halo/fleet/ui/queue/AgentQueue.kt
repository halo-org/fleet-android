package org.halo.fleet.ui.queue

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import org.halo.fleet.ui.composer.Composer
import org.halo.fleet.ui.conversation.BlobImages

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
private fun rememberQueueSheet(): QueueSheetState = rememberSaveable(saver = QueueSheetState.Saver) { QueueSheetState() }

/**
 * Opens [agent]'s queue over [composer]. Edit closes the sheet and takes
 * the place of the draft until the edit ends. [queue] includes the reader's
 * changes, and [editable] is false for a subagent, whose queue can't be changed.
 */
@Composable
fun WithQueue(
    agent: String,
    queue: QueueView,
    editable: Boolean,
    queues: MessageQueues,
    composer: Composer,
    images: BlobImages,
    modifier: Modifier = Modifier,
    onTop: Boolean = true,
    content: @Composable (QueueSheetState) -> Unit,
) {
    val sheet = rememberQueueSheet()
    val messages = composer.messages
    val editor = viewModel(key = "queue-editor:$agent") { QueueEditor(queues, composer.attachments) }
    LaunchedEffect(queue.all, editable) { editor.follow(queue.all, editable) }
    val empty = queue.visible.isEmpty()
    LaunchedEffect(empty) { if (empty) sheet.close() }
    val edit = editor.edit?.takeIf { editable && it.agent == agent }
    val hidden = edit?.fromTask == true && !queue.trace
    LaunchedEffect(edit?.message) {
        if (hidden) edit?.message?.let { messages.show("$it Review the edit in Trace.", agent = agent) }
    }
    if (edit == null || hidden) {
        content(sheet)
    } else {
        val message = queue.visible.find { it.id == edit.id }
        QueueEditBar(edit, message, messages, images, onSave = { editor.save(message) }, onCancel = editor::cancel, modifier, onTop)
    }
    if (sheet.open && !empty) {
        val window = LocalWindowInfo.current.containerSize.width
        val wide = with(LocalDensity.current) { window.toDp() } >= WIDE_QUEUE
        QueueSheet(
            queued = queue.visible,
            editable = editable,
            expanded = sheet.expanded,
            wide = wide,
            messages = messages,
            onExpand = { sheet.expanded = it },
            onEdit = {
                sheet.close()
                if (edit == null) editor.start(agent, it)
                else messages.show("Finish editing the queued message in Trace first.", agent = agent)
            },
            onRemove = { queues.remove(agent, it) },
            onMove = { id, before -> queues.move(agent, id, queue.moveTarget(id, before)) },
            onDismiss = sheet::close,
        )
    }
}

/** Moves message [id] one visible place up (-1) or down (1), as Alt with an arrow key does. */
fun MessageQueues.step(agent: String, queue: QueueView, id: String, by: Int) {
    val ids = queue.visible.map { it.id }
    val index = ids.indexOf(id)
    val to = index + by
    if (index >= 0 && to in ids.indices) move(agent, id, queue.moveTarget(id, moveBefore(ids, id, to)))
}

/** How wide a window must be for the queue to open as a dialog rather than a sheet. */
private val WIDE_QUEUE = 600.dp
