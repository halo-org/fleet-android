package org.halo.fleet.ui.composer

import android.net.Uri
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnectionWrapper
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.content.MediaType
import androidx.compose.foundation.content.ReceiveContentListener
import androidx.compose.foundation.content.TransferableContent
import androidx.compose.foundation.content.consume
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.content.hasMediaType
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import androidx.compose.ui.window.PopupProperties
import org.halo.fleet.R
import org.halo.fleet.ui.RoleChip
import org.halo.fleet.ui.menuItemShapes
import org.halo.fleet.api.AttachmentLimits
import org.halo.fleet.ui.conversation.BlobImages
import org.halo.fleet.ui.conversation.BottomOverlay
import org.halo.fleet.ui.conversation.LocalEnclosingOverlay
import org.halo.fleet.ui.queue.QueuedMessage

/**
 * The composer: short messages and queued messages above a rounded field
 * with the draft's attachments, its text, and a row of actions. Files can
 * be picked, captured, pasted, inserted from the keyboard or dropped on it.
 *
 * [enabled] is false until Fleet says whether the agent takes messages.
 * [chips], such as the new-agent page's role and options, go beside the
 * attachment button.
 * [onSend] gets the delivery chosen, if any, and whether the field had
 * focus. Sending never takes focus from the field, so the keyboard stays up.
 * A queued message opens the queue with [onOpenQueued], and Alt with an
 * arrow key moves it with [onStepQueued]. Short messages show only while
 * [showMessages], as when nothing shows over the composer that has its own.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalFoundationApi::class)
@Composable
fun ComposerBar(
    draft: Draft,
    placeholder: String,
    action: ComposerAction,
    enabled: Boolean,
    sending: Boolean,
    role: String?,
    queued: List<QueuedMessage>,
    messages: ShortMessages,
    images: BlobImages,
    onSend: (Delivery?, focused: Boolean) -> Unit,
    onInterrupt: () -> Unit,
    onAttach: (List<Uri>) -> Unit,
    onRetry: (Attachment) -> Unit,
    onRemove: (Attachment) -> Unit,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester = remember { FocusRequester() },
    menu: DeliveryMenu = remember { DeliveryMenu() },
    onOpenRole: (() -> Unit)? = null,
    chips: @Composable RowScope.() -> Unit = {},
    onOpenQueued: ((id: String) -> Unit)? = null,
    onStepQueued: ((id: String, by: Int) -> Unit)? = null,
    showMessages: Boolean = true,
    stashCount: Int? = null,
    onOpenStash: () -> Unit = {},
) {
    var focused by remember { mutableStateOf(false) }
    val choose = action is ComposerAction.Send && action.chooseDelivery
    val canStash = enabled && stashCount != null
    val send: (Delivery?) -> Unit = { onSend(it, focused) }

    DisposableEffect(menu, choose, canStash, action.enabled) {
        onDispose { menu.close() }
    }

    ComposerInput(
        draft = draft,
        placeholder = placeholder,
        enabled = enabled,
        busy = sending,
        messages = messages.takeIf { showMessages },
        images = images,
        onAttach = onAttach,
        onRetry = onRetry,
        onRemove = onRemove,
        modifier = modifier,
        fieldModifier = Modifier.focusRequester(focusRequester).onFocusChanged { focused = it.isFocused },
        onCommand = { send(if (it == ComposerKey.Queue && choose) Delivery.Queue else null) },
        // Unlike Enter, an explicit Send includes the keyboard's still-underlined word.
        onImeSend = { if (enabled && !sending) send(null) },
        menu = menu,
        queued = queued.isNotEmpty(),
        above = {
            // Queued messages sit on the composer's top edge, as tabs on a folder. They take the room the composer leaves.
            QueuedStack(
                queued,
                Modifier.weight(1f, fill = false).padding(horizontal = 20.dp).padding(bottom = 2.dp),
                onOpen = onOpenQueued,
                onStep = onStepQueued,
            )
        },
    ) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (role != null) RoleChip(role, onOpenRole, Modifier.weight(1f, fill = false))
            if (canStash && stashCount > 0) StashButton(stashCount, onOpenStash)
            chips()
        }
        SendButton(action, menu, onSend = send, onInterrupt = onInterrupt, canStash = canStash)
    }
}

@Composable
private fun StashButton(count: Int, browse: () -> Unit) {
    val description = pluralStringResource(R.plurals.browse_stash, count, count)
    Box(
        Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).clip(CircleShape)
            .clickable(role = Role.Button, onClick = browse).semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerLow, contentColor = MaterialTheme.colorScheme.onSurfaceVariant) {
            Row(
                Modifier.widthIn(min = 48.dp).heightIn(min = 32.dp).padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(painterResource(R.drawable.ic_bookmark), null, Modifier.size(18.dp))
                Text(count.toString(), Modifier.padding(start = 4.dp).clearAndSetSemantics {}, style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
        }
    }
}

/** The same field, attachment tiles and attachment controls for a draft and a queued message. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ComposerInput(
    draft: Draft,
    placeholder: String,
    enabled: Boolean,
    busy: Boolean,
    messages: ShortMessages?,
    images: BlobImages,
    onAttach: (List<Uri>) -> Unit,
    onRetry: (Attachment) -> Unit,
    onRemove: (Attachment) -> Unit,
    modifier: Modifier,
    fieldModifier: Modifier,
    onCommand: (ComposerKey) -> Unit,
    onImeSend: KeyboardActionHandler? = null,
    readOnly: Boolean = false,
    menu: DeliveryMenu? = null,
    queued: Boolean = false,
    above: @Composable ColumnScope.() -> Unit = {},
    header: @Composable () -> Unit = {},
    supporting: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit,
) {
    var dropping by remember { mutableStateOf(false) }
    val attachEnabled = enabled && !busy
    val currentAttach by rememberUpdatedState(onAttach)
    val currentAttachEnabled by rememberUpdatedState(attachEnabled)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(AttachmentLimits.MAX_COUNT)) { uris ->
        if (uris.isNotEmpty()) onAttach(uris)
    }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) currentAttach(uris)
    }
    val camera = rememberCameraCapture(video = false) { currentAttach(listOf(it)) }
    val video = rememberCameraCapture(video = true) { currentAttach(listOf(it)) }
    val receiver = remember {
        object : ReceiveContentListener {
            override fun onDragEnter() {
                dropping = true
            }

            override fun onDragExit() {
                dropping = false
            }

            override fun onDragEnd() {
                dropping = false
            }

            override fun onReceive(transferableContent: TransferableContent): TransferableContent? {
                if (!currentAttachEnabled || !(transferableContent.hasMediaType(MediaType.Image) ||
                    transferableContent.hasMediaType(MediaType("audio/*")) || transferableContent.hasMediaType(MediaType("video/*")))
                ) return transferableContent
                val uris = ArrayList<Uri>()
                val rest = transferableContent.consume { item ->
                    val uri = item.uri
                    if (uri != null) uris += uri
                    uri != null
                }
                if (uris.isNotEmpty()) currentAttach(uris)
                return rest
            }
        }
    }
    val attachMenu = remember { AttachMenu() }
    // A menu hidden while attaching is unavailable would still take Back, and show again after.
    LaunchedEffect(attachEnabled) { if (!attachEnabled) attachMenu.close() }
    // Menus opened by touch leave the keyboard up and take no focus, so Back closes them here.
    BackHandler(enabled = (menu?.open == true && !menu.byKeyboard) || (attachMenu.open && !attachMenu.byKeyboard)) {
        menu?.close()
        attachMenu.close()
    }
    val overlay = LocalEnclosingOverlay.current
    // A scrolling composer would clip the snackbar. Its host belongs above the whole stack.
    if (overlay != null) DisposableEffect(overlay, messages, queued) {
        overlay.messages = messages
        overlay.queued = queued
        onDispose {
            overlay.messages = null
            overlay.queued = false
        }
    }
    Column(modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 8.dp)) {
        // Short messages float above the composer rather than pushing the conversation up.
        if (overlay == null && messages != null) ShortMessageHost(messages, Modifier.above())
        above()
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = if (dropping) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
            modifier = Modifier
                .fillMaxWidth()
                .contentReceiver(receiver),
        ) {
            Column {
                Column(Modifier.wrapContentHeight(unbounded = true).onSizeChanged { overlay?.editHeader = it.height }) { header() }
                // The row keeps its last tiles while it goes.
                var tiles by remember { mutableStateOf(draft.images) }
                if (draft.images.isNotEmpty()) tiles = draft.images
                Column(Modifier.onSizeChanged { overlay?.attachments = it.height }) {
                    AnimatedVisibility(
                        visible = draft.images.isNotEmpty(),
                        enter = expandVertically(MaterialTheme.motionScheme.defaultSpatialSpec(), expandFrom = Alignment.Bottom) +
                            fadeIn(MaterialTheme.motionScheme.defaultEffectsSpec()),
                        exit = shrinkVertically(MaterialTheme.motionScheme.defaultSpatialSpec(), shrinkTowards = Alignment.Bottom) +
                            fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()),
                    ) {
                        AttachmentTiles(
                            tiles,
                            images,
                            enabled = attachEnabled,
                            onRetry = onRetry,
                            onRemove = onRemove,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
                // The field alone gives way when room is short, after the tiles and actions have theirs.
                // It eases to its new height a line at a time as text comes and goes, and more slowly over larger changes.
                val lineHeight = MaterialTheme.typography.bodyLarge.lineHeight
                val motion = MaterialTheme.motionScheme
                val step = with(LocalDensity.current) { lineHeight.toPx() } * 1.5f
                InterceptPlatformTextInput(ComposerKeyboard) {
                    TextField(
                        state = draft.text,
                        modifier = fieldModifier
                            .weight(1f, fill = false)
                            .yielding(lineHeight, overlay)
                            .easedHeight(near = motion.fastSpatialSpec(), far = motion.defaultSpatialSpec(), step = step, overlay = overlay)
                            .fillMaxWidth()
                            .onPreviewKeyEvent { event ->
                                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                if (event.key == Key.Escape && (menu?.open == true || attachMenu.open)) {
                                    menu?.close()
                                    attachMenu.close()
                                    return@onPreviewKeyEvent true
                                }
                                val command = composerKey(
                                    enter = event.key == Key.Enter || event.key == Key.NumPadEnter,
                                    shift = event.isShiftPressed,
                                    ctrl = event.isCtrlPressed,
                                    alt = event.isAltPressed,
                                    meta = event.isMetaPressed,
                                    hardware = event.nativeKeyEvent.device?.isVirtual == false,
                                    composing = draft.text.composition != null,
                                ) ?: return@onPreviewKeyEvent false
                                onCommand(command)
                                true
                            },
                        enabled = enabled,
                        readOnly = readOnly,
                        placeholder = { Text(placeholder, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 1, maxHeightInLines = 8),
                        inputTransformation = InputTransformation.maxLength(MAX_DRAFT_LENGTH),
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Sentences,
                            imeAction = if (onImeSend != null) ImeAction.Send else ImeAction.Default,
                        ),
                        onKeyboardAction = onImeSend,
                        textStyle = MaterialTheme.typography.bodyLarge,
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            disabledContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            disabledIndicatorColor = Color.Transparent,
                        ),
                    )
                }
                Column(Modifier.wrapContentHeight(unbounded = true).onSizeChanged { overlay?.editError = it.height }) { supporting() }
                Row(
                    Modifier.fillMaxWidth().onSizeChanged { overlay?.actions = it.height }.padding(start = 4.dp, end = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    AttachButton(
                        menu = attachMenu,
                        enabled = attachEnabled,
                        onPhotos = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) },
                        onCamera = camera,
                        onVideo = video,
                        onBrowse = { files.launch((AttachmentLimits.types + setOf("audio/x-wav", "audio/wave", "audio/vnd.wave", "audio/x-m4a", "audio/m4a", "audio/mp3")).toTypedArray()) },
                    )
                    actions()
                }
            }
        }
    }
}

/**
 * Compose drops NO_ENTER_ACTION for an explicit action. Keep Enter for newlines
 * and let keyboards with a separate Send key offer both. Compose calls the same
 * handler for other editor actions, so don't let Done or Next send a message.
 */
private val ComposerKeyboard = PlatformTextInputInterceptor { request, next ->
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

/**
 * Takes at most half the room it is given, so what is above the composer
 * keeps some, but no less than [MIN_LINES] lines of [lineHeight] while the
 * room has them. The field scrolls what it cannot show.
 */
private fun Modifier.yielding(lineHeight: TextUnit, overlay: BottomOverlay?): Modifier = layout { measurable, constraints ->
    val room = constraints.maxHeight
    val limit = if (room == Constraints.Infinity) {
        room
    } else {
        val least = (lineHeight.toPx() * MIN_LINES + FIELD_PADDING.toPx()).roundToInt()
        // Keep the original half-height budget unless the field itself would cover navigation.
        val original = room + (overlay?.navigationSpace ?: 0)
        val queue = if (overlay?.queued == true) 42.dp.roundToPx() else 0
        maxOf(minOf(original / 2, room - queue), least).coerceAtMost(room)
    }
    val placeable = measurable.measure(constraints.copy(maxHeight = limit))
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}

/** Takes no space, and draws the content just above where it is placed. */
private fun Modifier.above(): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints.copy(minHeight = 0))
    layout(placeable.width, 0) { placeable.place(0, -placeable.height) }
}

private const val MIN_LINES = 2
/** The text field's padding above and below its text. */
private val FIELD_PADDING = 32.dp

/** An icon button's size, and the touch target around it. */
private val ICON_BUTTON = 40.dp
private val TOUCH_TARGET = 48.dp

/** Whether the attach menu is open, and whether a keyboard opened it, so that it took focus. */
@Stable
private class AttachMenu {
    var open by mutableStateOf(false)
        private set
    var byKeyboard by mutableStateOf(false)
        private set

    fun open(byKeyboard: Boolean) {
        this.byKeyboard = byKeyboard
        open = true
    }

    fun close() {
        open = false
    }
}

/**
 * A menu opened from a keyboard takes focus, and one opened
 * by touch leaves the keyboard up.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AttachButton(
    menu: AttachMenu,
    enabled: Boolean,
    onPhotos: () -> Unit,
    onCamera: (() -> Unit)?,
    onVideo: (() -> Unit)?,
    onBrowse: () -> Unit,
) {
    val inputMode = LocalInputModeManager.current
    val density = LocalDensity.current
    val position = remember(density) {
        with(density) { AboveButton(MENU_GAP.roundToPx(), alignStart = true, inset = ((TOUCH_TARGET - ICON_BUTTON) / 2).roundToPx()) }
    }
    Box {
        IconButton(
            onClick = {
                menu.open(byKeyboard = inputMode.inputMode == InputMode.Keyboard)
            },
            enabled = enabled,
            shapes = IconButtonDefaults.shapes(),
            colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
        ) {
            Icon(painterResource(R.drawable.ic_add_photo), contentDescription = stringResource(R.string.attach_media))
        }
        DropdownMenuPopup(
            expanded = menu.open && enabled,
            onDismissRequest = menu::close,
            popupPositionProvider = position,
            properties = PopupProperties(focusable = menu.byKeyboard),
        ) {
            DropdownMenuGroup(shapes = MenuDefaults.groupShape(0, 1)) {
                val choices = listOfNotNull(
                    Triple(R.string.attach_photos, R.drawable.ic_photo_library, onPhotos),
                    onCamera?.let { Triple(R.string.attach_camera, R.drawable.ic_photo_camera, it) },
                    onVideo?.let { Triple(R.string.attach_video, R.drawable.ic_video, it) },
                    Triple(R.string.browse_files, R.drawable.ic_upload_file, onBrowse),
                )
                choices.forEachIndexed { index, (label, icon, pick) ->
                    DropdownMenuItem(
                        text = { Text(stringResource(label)) },
                        shape = menuItemShapes(index, choices.size).shape,
                        leadingIcon = { Icon(painterResource(icon), contentDescription = null) },
                        onClick = {
                            menu.close()
                            pick()
                        },
                    )
                }
            }
        }
    }
}
