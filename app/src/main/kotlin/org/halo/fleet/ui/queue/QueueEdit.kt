package org.halo.fleet.ui.queue

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import org.halo.fleet.R
import org.halo.fleet.api.AttachmentFile
import org.halo.fleet.sync.ContentBlock
import org.halo.fleet.ui.back.ViewBackHandler
import org.halo.fleet.ui.back.rememberViewBackState
import org.halo.fleet.ui.back.viewBack
import org.halo.fleet.ui.composer.Attachment
import org.halo.fleet.ui.composer.AttachmentStatus
import org.halo.fleet.ui.composer.Attachments
import org.halo.fleet.ui.composer.ComposerInput
import org.halo.fleet.ui.composer.ComposerKey
import org.halo.fleet.ui.composer.Draft
import org.halo.fleet.ui.composer.ShortMessages
import org.halo.fleet.ui.composer.attachmentFiles
import org.halo.fleet.ui.conversation.BlobImages
import org.halo.fleet.ui.conversation.isMedia

private val ContentBlock.isOther: Boolean get() = this !is ContentBlock.Text && !isMedia

/** An unsaved draft just for this edit. Existing attachments are already on Fleet. */
@Stable
class QueueEdit(val agent: String, original: QueuedMessage, private val uploads: Attachments, val stashed: Boolean = false) {
    val id = original.id
    val fromTask = original.fromTask
    private val initial = messageText(original.content)
    private val originalFiles = original.content.filter { it.isMedia }
    private val images = mutableStateListOf<Attachment>().apply {
        // Pending messages have no sizes. Fleet checks the combined size at save.
        originalFiles.forEachIndexed { index, block ->
            when (block) {
                is ContentBlock.Image -> add(Attachment("Image ${index + 1}", 0L, null, null, AttachmentStatus.Ready(block.blobId)))
                is ContentBlock.Attachment -> add(
                    Attachment(block.name ?: "Attachment ${index + 1}", 0L, null, null, AttachmentStatus.Ready(block.blobId), block.mediaType, block.name),
                )
                else -> Unit
            }
        }
    }
    val draft = Draft(id, TextFieldState(initial, TextRange(initial.length)), images)
    private var reading by mutableIntStateOf(0)
    private var closed = false

    var saving: Boolean by mutableStateOf(false)
        internal set

    /** The last save may have reached Fleet, and saving again repeats it exactly. */
    var uncertain: Boolean by mutableStateOf(false)
        internal set

    /** What the composer says about the last save. */
    var message: String? by mutableStateOf(null)
        internal set

    fun canSave(message: QueuedMessage?): Boolean = !closed && !saving && message?.id == id && reading == 0 &&
        images.all { it.blobId != null } && (images.isNotEmpty() || message.content.any { it.isOther } || draft.text.text.isNotBlank())

    /** Count the time spent reading the picked files as well as uploading them. */
    suspend fun attach(read: suspend () -> List<AttachmentFile>) {
        if (closed || saving) return
        reading++
        try {
            val files = read()
            if (!closed) {
                val count = images.size
                uploads.add(images, files)
                if (images.size != count) changed()
            }
        } finally {
            reading--
        }
    }

    fun remove(image: Attachment) {
        if (closed || saving || !images.remove(image)) return
        uploads.release(image)
        changed()
    }

    fun retry(image: Attachment) {
        if (!closed && !saving && image in images) uploads.retry(image)
    }

    fun close() {
        closed = true
        // A session write may outlive its screen. Do not discard uploads
        // before Fleet can claim them; unclaimed uploads expire server-side.
        if (!saving) images.forEach(uploads::release)
    }

    /** Keep Fleet's latest blocks on a text-only edit, including attachments changed elsewhere. */
    fun content(message: QueuedMessage): List<ContentBlock>? {
        val text = draft.text.text.toString()
        val files = images.map {
            val id = checkNotNull(it.blobId)
            if (it.mediaType == null) ContentBlock.Image(id) else ContentBlock.Attachment(id, it.mediaType, it.filename)
        }
        if (files == originalFiles && text == initial) return null
        val blocks = if (text == initial) message.content else editedContent(message.content, text)
        if (files == originalFiles) return blocks
        // Replace attachments in place so other blocks keep their order.
        val remaining = files.iterator()
        return buildList {
            for (block in blocks) {
                if (!block.isMedia) add(block) else if (remaining.hasNext()) add(remaining.next())
            }
            for (file in remaining) add(file)
        }
    }

    /** A changed field is a new edit, which no longer repeats an uncertain one. */
    internal fun changed() {
        uncertain = false
        message = null
    }
}

/**
 * The edit of a queued message in the composer, kept with the agent's
 * screen so that it outlasts rotation. As in Fleet Web's queue view, an
 * edit left as it opened changes nothing, and one left as it
 * was when the result was uncertain sends the same request again. Whether
 * Fleet made the edit or the message's turn came first, the edit ends, and
 * the conversation shows the message. An edit of a message that leaves the
 * queue ends with it, unless it is being saved.
 */
class QueueEditor(private val queues: MessageQueues, private val uploads: Attachments) : ViewModel() {

    var edit: QueueEdit? by mutableStateOf(null)
        private set

    /** The queue and whether it could be changed, as last followed. */
    private var queued: List<QueuedMessage> = emptyList()
    private var editable = false

    fun start(agent: String, message: QueuedMessage, stashed: Boolean = false) {
        if (edit != null) return
        edit = QueueEdit(agent, message, uploads, stashed)
        queues.editing = agent to message.id
    }

    /** Saves the field into [message], the message as the queue shows it. */
    fun save(message: QueuedMessage?) {
        val edit = edit ?: return
        if (message == null || !edit.canSave(message)) return
        val result = if (edit.uncertain) {
            queues.retryEdit(edit.agent, edit.id, edit.stashed)
        } else {
            val content = edit.content(message) ?: return end(edit)
            if (content.isEmpty()) return
            queues.edit(edit.agent, edit.id, content, edit.stashed)
        }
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
                edit.message = MessageQueues.describe(e, MessageQueues.editKind(edit.stashed))
            } finally {
                edit.saving = false
                finishIfGone()
            }
        }
    }

    /** Leaves the edit, unless it is being saved, and gives up any uncertain save of it. */
    fun cancel() {
        val edit = edit ?: return
        if (edit.saving) return
        end(edit)
    }

    /** Ends the edit once its message is no longer in its list, or can no longer be changed, unless it is being saved. */
    fun follow(messages: List<QueuedMessage>, editable: Boolean, stash: List<QueuedMessage>? = null) {
        this.queued = if (edit?.stashed == true) stash.orEmpty() else messages
        this.editable = editable
        finishIfGone()
    }

    private fun finishIfGone() {
        val edit = edit ?: return
        if (!edit.saving && (!editable || queued.none { it.id == edit.id })) end(edit)
    }

    private fun end(edit: QueueEdit) {
        if (this.edit !== edit) return
        this.edit = null
        edit.close()
        queues.cancelEdit(edit.agent, edit.id, edit.stashed)
        if (queues.editing == edit.agent to edit.id) queues.editing = null
    }

    override fun onCleared() {
        edit?.let(::end)
    }
}

/** The composer's edit mode has its own field. Nothing here can send or change the draft. */
@Composable
internal fun QueueEditBar(
    edit: QueueEdit,
    message: QueuedMessage?,
    messages: ShortMessages,
    images: BlobImages,
    onSave: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    onTop: Boolean = true,
) {
    val back = rememberViewBackState()
    ViewBackHandler(back, enabled = onTop && !edit.saving, onBack = onCancel)
    BackHandler(enabled = onTop && edit.saving) {}
    val focus = remember { FocusRequester() }
    LaunchedEffect(edit, onTop) { if (onTop) focus.requestFocus() }
    LaunchedEffect(edit) { snapshotFlow { edit.draft.text.text.toString() }.drop(1).collect { edit.changed() } }
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    val canSave = edit.canSave(message)
    val title = stringResource(if (edit.stashed) R.string.stashed_edit_title else R.string.queued_edit_title)
    ComposerInput(
        draft = edit.draft,
        placeholder = stringResource(R.string.queued_edit_field),
        enabled = true,
        busy = edit.saving,
        readOnly = edit.saving,
        messages = messages,
        images = images,
        onAttach = { uris -> scope.launch { edit.attach { attachmentFiles(resolver, uris) } } },
        onRetry = edit::retry,
        onRemove = edit::remove,
        modifier = modifier.viewBack(back).onKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown || event.key != Key.Escape) return@onKeyEvent false
            onCancel()
            true
        },
        fieldModifier = Modifier.focusRequester(focus).semantics { contentDescription = title },
        onCommand = { if (it == ComposerKey.Send && canSave) onSave() },
        header = {
            Row(
                Modifier.padding(horizontal = 16.dp).padding(top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(R.drawable.ic_edit), null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
            val others = message?.content?.count { it.isOther } ?: 0
            if (others > 0) {
                Text(
                    pluralStringResource(R.plurals.attachments_count, others, others),
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        },
        supporting = {
            edit.message?.let {
                Text(
                    it,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 16.dp).semantics { liveRegion = LiveRegionMode.Assertive },
                )
            }
        },
    ) {
        Spacer(Modifier.weight(1f))
        TextButton(onClick = onCancel, enabled = !edit.saving) { Text(stringResource(R.string.cancel)) }
        Button(onClick = onSave, enabled = canSave) {
            val label = when {
                edit.saving -> R.string.queued_saving
                edit.uncertain -> R.string.retry
                else -> R.string.queued_save
            }
            Text(stringResource(label))
        }
    }
}
