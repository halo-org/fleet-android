package org.halo.fleet.ui.queue

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import org.halo.fleet.R
import org.halo.fleet.ui.FocusWithKeyboard
import org.halo.fleet.ui.composer.ComposerKey
import org.halo.fleet.ui.composer.MAX_DRAFT_LENGTH
import org.halo.fleet.ui.composer.composerKey

/** The text of one queued message as it is edited, and how saving it went. */
@Stable
class QueueEdit(val agent: String, val id: String, val initial: String) {
    val field = TextFieldState(initial, TextRange(initial.length))

    var saving: Boolean by mutableStateOf(false)
        internal set

    /** The last save may have reached Fleet, and saving again repeats it exactly. */
    var uncertain: Boolean by mutableStateOf(false)
        internal set

    /** What the dialog says about the last save. */
    var message: String? by mutableStateOf(null)
        internal set

    /** A changed field is a new edit, which no longer repeats an uncertain one. */
    internal fun typed() {
        uncertain = false
        message = null
    }
}

/**
 * The edit of a queued message whose dialog shows over an agent, kept with
 * the agent's screen so that it outlasts rotation, as Fleet Web's queue view
 * saves one. A field left as it opened changes nothing, and one left as it
 * was when the result was uncertain sends the same request again. Whether
 * Fleet made the edit or the message's turn came first, the edit ends, and
 * the conversation shows the message. An edit of a message that leaves the
 * queue ends with it, unless it is being saved.
 */
class QueueEditor(private val queues: MessageQueues) : ViewModel() {

    var edit: QueueEdit? by mutableStateOf(null)
        private set

    /** The queue and whether it could be changed, as last followed. */
    private var queued: List<QueuedMessage> = emptyList()
    private var editable = false

    fun start(agent: String, message: QueuedMessage) {
        if (edit?.saving == true) return
        edit = QueueEdit(agent, message.id, messageText(message.content))
        queues.editing = agent to message.id
    }

    /** Saves the field into [message], the message as the queue shows it. */
    fun save(message: QueuedMessage?) {
        val edit = edit ?: return
        if (edit.saving || message?.id != edit.id) return
        val retry = edit.uncertain
        val text = edit.field.text.toString()
        if (!retry && text == edit.initial) return end(edit)
        val content = editedContent(message.content, text)
        if (content.isEmpty()) return
        val result = if (retry) queues.retryEdit(edit.agent, edit.id) else queues.edit(edit.agent, edit.id, content)
        if (result == null) return end(edit)
        edit.saving = true
        edit.message = null
        viewModelScope.launch {
            try {
                result.await()
                end(edit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                edit.uncertain = isUncertain(e)
                edit.message = MessageQueues.describe(e, QueueChangeKind.Edit)
            } finally {
                edit.saving = false
                follow(queued, editable)
            }
        }
    }

    /** Leaves the edit, unless it is being saved, and gives up any uncertain save of it. */
    fun cancel() {
        val edit = edit ?: return
        if (edit.saving) return
        queues.cancelEdit(edit.agent, edit.id)
        end(edit)
    }

    /** Ends the edit once its message is no longer among [queued], or can no longer be changed, unless it is being saved. */
    fun follow(queued: List<QueuedMessage>, editable: Boolean) {
        this.queued = queued
        this.editable = editable
        val edit = edit ?: return
        if (!edit.saving && (!editable || queued.none { it.id == edit.id })) end(edit)
    }

    private fun end(edit: QueueEdit) {
        if (this.edit !== edit) return
        this.edit = null
        if (queues.editing == edit.agent to edit.id) queues.editing = null
    }

    override fun onCleared() {
        edit?.let(::end)
    }
}

/**
 * Edits a queued message's text in a dialog. Its images and other
 * attachments stay. Save, or Enter from a hardware keyboard, saves it, and
 * Cancel, back or Escape leave it, except while it saves.
 */
@Composable
fun QueueEditDialog(edit: QueueEdit, message: QueuedMessage?, onSave: () -> Unit, onCancel: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(edit) { snapshotFlow { edit.field.text.toString() }.drop(1).collect { edit.typed() } }
    val empty = message == null || editedContent(message.content, edit.field.text.toString()).isEmpty()
    AlertDialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(dismissOnClickOutside = !edit.saving),
        title = { Text(stringResource(R.string.queued_edit_title)) },
        text = {
            FocusWithKeyboard(focus, key = edit)
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val keeps = message != null && (message.images > 0 || message.others > 0)
                OutlinedTextField(
                    state = edit.field,
                    label = { Text(stringResource(R.string.queued_edit_field)) },
                    supportingText = if (keeps) ({ Text(stringResource(R.string.queued_edit_keeps)) }) else null,
                    readOnly = edit.saving,
                    lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 3, maxHeightInLines = 8),
                    inputTransformation = InputTransformation.maxLength(MAX_DRAFT_LENGTH),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focus)
                        .onPreviewKeyEvent { event ->
                            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            val key = composerKey(
                                enter = event.key == Key.Enter || event.key == Key.NumPadEnter,
                                shift = event.isShiftPressed,
                                ctrl = event.isCtrlPressed,
                                alt = event.isAltPressed,
                                meta = event.isMetaPressed,
                                hardware = event.nativeKeyEvent.device?.isVirtual == false,
                                composing = edit.field.composition != null,
                            )
                            if (key != ComposerKey.Send) return@onPreviewKeyEvent false
                            if (!empty) onSave()
                            true
                        },
                )
                edit.message?.let {
                    Text(
                        it,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = onSave, enabled = !edit.saving && !empty) {
                Text(
                    stringResource(
                        when {
                            edit.saving -> R.string.queued_saving
                            edit.uncertain -> R.string.retry
                            else -> R.string.queued_save
                        },
                    ),
                )
            }
        },
        dismissButton = { TextButton(onClick = onCancel, enabled = !edit.saving) { Text(stringResource(R.string.cancel)) } },
    )
}
