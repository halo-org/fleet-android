package org.halo.fleet.stash

import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnectionWrapper
import androidx.activity.compose.BackHandler
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import kotlinx.coroutines.flow.drop
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.maxLengthReject
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.halo.fleet.R
import org.halo.fleet.ui.RoleChip
import org.halo.fleet.ui.composer.*
import org.halo.fleet.ui.conversation.BlobImages
import org.halo.fleet.ui.conversation.LocalEnclosingOverlay
import org.halo.fleet.ui.queue.QueueSheet
import org.halo.fleet.ui.queue.QueueView

/** Like ComposerBar and QueueEditBar, but without any device pickers, camera or URI reads. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun FlowComposer(flow: StashFlow, images: BlobImages) {
    val sample = flow.sample
    val editor = flow.edit
    val draft = editor?.draft ?: flow.draft
    val overlay = LocalEnclosingOverlay.current
    val focus = remember { FocusRequester() }
    val menu = remember(flow) { DeliveryMenu() }
    val focusManager = LocalFocusManager.current
    val queue = QueueView(sample.queue, trace = false).visible
    val title = when {
        editor == null -> null
        flow.editingStash -> "Edit stashed message"
        else -> "Edit queued message"
    }
    val canSave = editor != null && editor.canSave(flow.original) && !flow.locked
    val colors = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val font = LocalDensity.current
    val wide = with(font) { LocalWindowInfo.current.containerSize.width.toDp() >= 600.dp }
    LaunchedEffect(editor, flow.panel) {
        if (flow.panel != null) focusManager.clearFocus() else if (editor != null) focus.requestFocus()
    }
    LaunchedEffect(draft) {
        snapshotFlow { draft.text.text.toString() to draft.images.map { it.key } }.drop(1).collect {
            if (flow.panel == null) flow.clearFailure()
        }
    }
    BackHandler(editor != null) { flow.endEdit() }
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 8.dp)) {
        if (flow.panel == null) ShortMessageHost(sample.messages, Modifier.layout { measurable, constraints ->
            val box = measurable.measure(constraints.copy(minHeight = 0))
            layout(box.width, 0) { box.place(0, -box.height) }
        })
        if (editor == null) QueuedStack(
            queue, Modifier.weight(1f, fill = false).padding(horizontal = 20.dp).padding(bottom = 2.dp),
            onOpen = { flow.open(Panel.Queue, it) }, onStep = flow::step,
        )
        Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge, color = colors.surfaceContainerHigh) {
            Column {
                if (title != null) Row(
                    Modifier.padding(horizontal = 16.dp).padding(top = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(painterResource(R.drawable.ic_edit), null, Modifier.size(18.dp), colors.primary)
                    Text(title, style = MaterialTheme.typography.labelLarge, color = colors.primary)
                }
                key(draft) {
                    Column(Modifier.onSizeChanged { overlay?.attachments = it.height }) {
                        if (draft.images.isNotEmpty()) AttachmentTiles(
                            draft.images, images, !flow.locked,
                            onRetry = flow.uploads::retry,
                            onRemove = { if (editor != null) editor.remove(it) else flow.uploads.remove(sample.id, it) },
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                    val line = with(font) { MaterialTheme.typography.bodyLarge.lineHeight.toPx() }
                    InterceptPlatformTextInput(FlowKeyboard) {
                        TextField(
                            state = draft.text,
                            modifier = Modifier.weight(1f, fill = false).fillMaxWidth().focusRequester(focus)
                                .semantics { if (title != null) contentDescription = title }
                                .easedHeight(motion.fastSpatialSpec(), motion.defaultSpatialSpec(), line * 1.5f, overlay)
                                .onPreviewKeyEvent { event ->
                                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                    if (menu.open && event.key == Key.Escape) {
                                        menu.close()
                                        return@onPreviewKeyEvent true
                                    }
                                    if (editor != null && event.key == Key.Escape) {
                                        flow.endEdit()
                                        return@onPreviewKeyEvent true
                                    }
                                    val command = composerKey(
                                        event.key == Key.Enter || event.key == Key.NumPadEnter, event.isShiftPressed,
                                        event.isCtrlPressed, event.isAltPressed, event.isMetaPressed,
                                        event.nativeKeyEvent.device?.isVirtual == false, draft.text.composition != null,
                                    ) ?: return@onPreviewKeyEvent false
                                    if (editor != null) {
                                        if (command == ComposerKey.Send) flow.save()
                                    } else flow.submit(if (command == ComposerKey.Queue && sample.busy) Delivery.Queue else Delivery.Steer)
                                    true
                                },
                            readOnly = flow.locked,
                            placeholder = { Text(if (editor == null) "Send a message…" else "Message", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            lineLimits = TextFieldLineLimits.MultiLine(1, 8),
                            inputTransformation = InputTransformation.maxLengthReject(MAX_DRAFT_LENGTH),
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences,
                                imeAction = if (editor == null) ImeAction.Send else ImeAction.Default),
                            onKeyboardAction = if (editor == null) { { flow.submit(Delivery.Steer) } } else null,
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                            ),
                        )
                    }
                }
                if (flow.panel == null) flow.error?.let { problem ->
                    Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        ErrorLabel(problem, Modifier.weight(1f))
                        if (editor == null) TextButton(enabled = flow.ready, onClick = {
                            when (flow.failed) {
                                Write.Queue -> flow.submit(Delivery.Queue)
                                Write.Send -> flow.submit(Delivery.Steer)
                                Write.Stash -> flow.submit(null)
                                else -> Unit
                            }
                        }) { Text("Retry") }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().onSizeChanged { overlay?.actions = it.height }.padding(start = 4.dp, end = 6.dp, bottom = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton({ flow.open(Panel.Picker) }, enabled = !flow.locked, shapes = IconButtonDefaults.shapes()) {
                        Icon(painterResource(R.drawable.ic_add_photo), "Attach media", tint = colors.onSurfaceVariant)
                    }
                    if (editor != null) {
                        Spacer(Modifier.weight(1f))
                        TextButton(flow::endEdit, enabled = !flow.locked, contentPadding = PaddingValues(8.dp)) { Text("Cancel") }
                        Button(flow::save, enabled = canSave, contentPadding = PaddingValues(horizontal = 16.dp)) {
                            if (flow.locked) CircularProgressIndicator(Modifier.size(20.dp))
                            else Text(if (flow.failed == Write.Save) "Retry" else "Save")
                        }
                    } else {
                        Box(Modifier.weight(1f)) { RoleAndBookmark(flow) }
                        val action = composerAction(draft.text.text, draft.images.isNotEmpty(), flow.ready, sample.busy, false, flow.locked)
                        if (action is ComposerAction.Send && action.chooseDelivery) {
                            FilledTonalIconButton({ flow.submit(Delivery.Queue) }, shapes = IconButtonDefaults.shapes()) {
                                Icon(painterResource(R.drawable.ic_schedule), "Queue for the next turn")
                            }
                        }
                        if (action is ComposerAction.Send && action.enabled) FlowSend(flow, menu)
                        else SendButton(action, remember { DeliveryMenu() }, onSend = {},
                            onInterrupt = { sample.messages.show("Interrupt isn’t part of this demo.") })
                    }
                }
            }
        }
    }
    val dismiss = flow::dismiss
    when (flow.panel) {
        Panel.Stash -> StashSheet(wide, dismiss) { SavedMessages(flow, images) }
        Panel.Picker -> StashSheet(wide, dismiss) { FixturePicker(flow, images) }
        Panel.Queue -> QueueSheet(
            queue, true, flow.expanded, wide, sample.messages,
            onExpand = { flow.open(Panel.Queue, it) }, onEdit = flow::startEdit,
            onRemove = { id ->
                if (!flow.locked) {
                    sample.queue = sample.queue.filterNot { it.id == id }
                    flow.open(if (sample.queue.isEmpty()) null else Panel.Queue)
                }
            },
            onMove = flow::move, onDismiss = dismiss,
            extraAction = { item ->
                if (!item.fromTask) Column {
                    flow.error?.let { ErrorLabel(it) }
                    TextButton({ flow.stashQueued(item) }, enabled = !flow.locked) {
                        Icon(painterResource(R.drawable.ic_stash), null, Modifier.size(18.dp))
                        Text(if (flow.error == null) "Stash" else "Retry", Modifier.padding(start = 6.dp))
                    }
                }
            },
        )
        null -> Unit
    }
}

@Composable
private fun RoleAndBookmark(flow: StashFlow) {
    val count = flow.sample.stash.size
    val browse = { flow.open(Panel.Stash) }
    val name = flow.scene.role
    val showName = { flow.sample.messages.show(name) }
    if (flow.scene == Scene.Original && count != 0) {
        MessageControls(flow.sample, Layout.Chip, flow.hasDraft, browse, { flow.submit(null) }, name, showName)
        return
    }
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val compact = maxWidth < 210.dp || LocalDensity.current.fontScale > 1.3f
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 6.dp)) {
            RoleChip(name, showName, Modifier.weight(1f, fill = false))
            if (count == 0 && !flow.hasDraft) return@Row
            val enabled = if (count == 0) flow.ready else !flow.locked
            val label = if (count == 0) "Stash current draft" else "Browse stash, $count stashed"
            Box(Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).clip(CircleShape)
                .clickable(enabled = enabled, role = Role.Button) { if (count == 0) flow.submit(null) else browse() }
                .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
                Surface(shape = CircleShape, color = colors.surfaceContainerLow,
                    contentColor = if (enabled) colors.onSurfaceVariant else colors.onSurface.copy(alpha = 0.38f)) {
                    Row(Modifier.widthIn(min = if (count == 0) 40.dp else 48.dp).heightIn(min = 32.dp)
                        .padding(horizontal = if (compact) 6.dp else 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                        Icon(painterResource(if (count == 0) R.drawable.ic_stash else R.drawable.ic_bookmark), null,
                            Modifier.size(if (count == 0) 20.dp else 18.dp))
                        if (count > 0) Text(if (count > 99) "99+" else "$count",
                            Modifier.padding(start = if (compact) 2.dp else 4.dp).clearAndSetSemantics {},
                            style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
internal fun ErrorLabel(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.semantics { liveRegion = LiveRegionMode.Assertive },
        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
}

// Keep newlines on soft keyboards. As in ComposerBar, only an explicit IME Send submits.
private val FlowKeyboard = PlatformTextInputInterceptor { request, next ->
    next.startInputMethod { info ->
        val connection = request.createInputConnection(info)
        if (info.imeOptions and EditorInfo.IME_MASK_ACTION != EditorInfo.IME_ACTION_SEND) {
            return@startInputMethod connection
        }
        info.imeOptions = info.imeOptions or EditorInfo.IME_FLAG_NO_ENTER_ACTION
        object : InputConnectionWrapper(connection, false) {
            override fun performEditorAction(actionCode: Int): Boolean =
                actionCode == EditorInfo.IME_ACTION_SEND && super.performEditorAction(actionCode)
        }
    }
}
