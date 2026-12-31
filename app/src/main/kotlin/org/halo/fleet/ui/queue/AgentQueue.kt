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
import org.halo.fleet.ui.composer.Delivery
import org.halo.fleet.ui.conversation.BlobImages

/** Whether an agent's queue shows, and which of its messages is open in it. */
@Stable
class QueueSheetState(open: Boolean = false, expanded: String? = null, stashed: Boolean = false) {
    var stashed by mutableStateOf(stashed)
        private set
    var open: Boolean by mutableStateOf(open)
        private set
    var expanded: String? by mutableStateOf(expanded)

    /** Shows the queue with message [id] open. */
    fun show(id: String) {
        stashed = false
        expanded = id
        open = true
    }

    fun showStash() {
        stashed = true
        expanded = null
        open = true
    }

    fun close() {
        open = false
        expanded = null
    }

    companion object {
        val Saver = listSaver<QueueSheetState, Any?>(
            save = { listOf(it.open, it.expanded, it.stashed) },
            restore = { QueueSheetState(it[0] as Boolean, it[1] as String?, it[2] as Boolean) },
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
    stash: List<QueuedMessage>? = null,
    working: Boolean = false,
    content: @Composable (QueueSheetState) -> Unit,
) {
    val sheet = rememberQueueSheet()
    val messages = composer.messages
    val editor = viewModel(key = "queue-editor:$agent") { QueueEditor(queues, composer.attachments) }
    val stashed = sheet.stashed
    val rows = if (stashed) stash.orEmpty() else queue.visible
    val edit = editor.edit?.takeIf { editable && it.agent == agent }
    val hidden = edit?.fromTask == true && !queue.trace
    LaunchedEffect(queue.all, editable, stash, edit) { editor.follow(queue.all, editable, stash) }
    LaunchedEffect(rows.isEmpty(), hidden) {
        if (rows.isEmpty() || hidden) sheet.close()
    }
    LaunchedEffect(edit?.message) {
        if (hidden) edit.message?.let { messages.show("$it Review the edit in Trace.", agent = agent) }
    }
    if (edit == null || hidden) {
        content(sheet)
    } else {
        val message = (if (edit.stashed) stash.orEmpty() else queue.visible).find { it.id == edit.id }
        QueueEditBar(edit, message, messages, images, onSave = { editor.save(message) }, onCancel = editor::cancel, modifier, onTop)
    }
    // Leave the selected row in place behind the editor for Save and Cancel.
    if (sheet.open && rows.isNotEmpty() && (edit == null || hidden)) {
        val window = LocalWindowInfo.current.containerSize.width
        val wide = with(LocalDensity.current) { window.toDp() } >= WIDE_QUEUE
        QueueSheet(
            queued = rows,
            editable = editable,
            expanded = sheet.expanded,
            wide = wide,
            messages = messages,
            onExpand = { sheet.expanded = it },
            onEdit = {
                if (edit == null) editor.start(agent, it, stashed)
                else {
                    sheet.close()
                    messages.show("Finish editing the queued message in Trace first.", agent = agent)
                }
            },
            onRemove = { queues.remove(agent, it, stashed) },
            onMove = { id, before -> queues.move(agent, id, queue.moveTarget(id, before)) },
            onDismiss = sheet::close,
            images = images,
            stashed = stashed,
            working = working,
            onTransfer = if (stash == null || !editable) null else { message, delivery ->
                if (delivery == Delivery.Stash) queues.stash(agent, message)
                else queues.release(agent, message.id, delivery)
            },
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
