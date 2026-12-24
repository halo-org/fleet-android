package org.halo.fleet.ui.trace

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheet
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scrim
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.halo.fleet.R
import org.halo.fleet.sync.EventPayload
import org.halo.fleet.ui.back.BackPreviewHandler
import org.halo.fleet.ui.back.backPreview
import org.halo.fleet.ui.back.rememberBackPreviewState
import org.halo.fleet.ui.conversation.Gallery
import org.halo.fleet.ui.conversation.AudioGroup
import org.halo.fleet.ui.conversation.OpenedGallery
import org.halo.fleet.ui.conversation.rememberGallery
import org.halo.fleet.ui.conversation.BlobImages
import org.halo.fleet.ui.conversation.CopyButton
import org.halo.fleet.ui.conversation.CopyGlyphInset
import org.halo.fleet.ui.conversation.GalleryViewer
import org.halo.fleet.ui.sheetCatchPoint

/**
 * An agent's screen, [content], with the details of its selected Trace row
 * while Trace shows: in a pane beside the screen where it is at least
 * 720 dp wide or the agent list will make room ([listMakesRoom]), and
 * otherwise in a bottom sheet. Back closes the pane or the sheet before it
 * reaches the screen. [onBeside] hears whether the pane shows while the
 * screen is on top.
 *
 * The sheet is part of the screen rather than a window over every screen,
 * so it leaves with the screen when another opens over it, shows under
 * that screen as back previews the way back, and is there as it was left
 * once back has gone. Back and focus reach the pane and the sheet only
 * while the screen is [onTop]. A call that created agents opens its
 * Subagents screen with [onOpenSubagents], and a message from a background
 * task leads to the call that sent it with [onShowCall].
 */
@Composable
fun WithTraceDetails(
    trace: TraceState,
    images: BlobImages,
    onOpenSubagents: (call: String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    onTop: Boolean = true,
    listMakesRoom: Boolean = false,
    onBeside: (Boolean) -> Unit = {},
    onShowCall: (call: String) -> Unit = {},
    content: @Composable () -> Unit,
) {
    // Only which row's details are open is read here, so a streamed token recomposes the details alone.
    val openRow by remember(trace) { derivedStateOf { trace.selected?.let(trace::row)?.identity?.takeIf { trace.showing } } }
    val open = openRow != null
    // The sheet's place, kept while it hides under another screen and dropped when its details close.
    val sheetPlaces = rememberSaveableStateHolder()
    var placedSheet by rememberSaveable { mutableStateOf<String?>(null) }
    // Shared by the pane and the sheet, so focus comes back to **Subagents** whichever shows on return.
    val subagents = rememberSubagentsReturn(onOpenSubagents)
    BoxWithConstraints(modifier.fillMaxSize()) {
        val beside = listMakesRoom || maxWidth >= TraceBesideDetails
        val paneWidth = (maxWidth * PANE_SHARE).coerceIn(MIN_PANE, MAX_PANE)
        val inPane = open && beside
        val sheetRow = openRow.takeIf { !beside }
        // The pane keeps its row while it leaves.
        var paneRow by remember { mutableStateOf<String?>(null) }
        if (inPane) paneRow = trace.selected
        val motion = MaterialTheme.motionScheme
        Row(Modifier.fillMaxSize()) {
            Box(
                Modifier
                    .weight(1f)
                    .then(if (inPane) Modifier.consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.End)) else Modifier)
                    .behindSheet(sheetRow != null),
            ) { content() }
            AnimatedVisibility(
                visible = inPane,
                enter = expandHorizontally(motion.defaultSpatialSpec(), expandFrom = Alignment.Start) + fadeIn(motion.defaultEffectsSpec()),
                exit = shrinkHorizontally(motion.fastSpatialSpec(), shrinkTowards = Alignment.Start) + fadeOut(motion.fastEffectsSpec()),
            ) {
                paneRow?.let { key ->
                    // Each time the pane shows it is closed afresh. Opened after the screen's own handlers, back closes it first.
                    val back = rememberBackPreviewState(replaces = false)
                    BackPreviewHandler(back, enabled = inPane && onTop, onBack = onClose)
                    DetailsPane(
                        trace,
                        key,
                        images,
                        subagents,
                        onShowCall,
                        onClose,
                        onTop,
                        // The pane's surface rounds its own corners.
                        Modifier
                            .width(paneWidth)
                            .backPreview(cornerRadius = 0.dp) { back.preview },
                    )
                }
            }
        }
        if (sheetRow != placedSheet) {
            placedSheet?.let(sheetPlaces::removeState)
            placedSheet = sheetRow
        }
        if (sheetRow != null) {
            sheetPlaces.SaveableStateProvider(sheetRow) {
                trace.selected?.let { key -> DetailsSheet(trace, key, images, subagents, onShowCall, onClose, onTop) }
            }
        }
        if (inPane && onTop) {
            val currentBeside by rememberUpdatedState(onBeside)
            DisposableEffect(Unit) {
                currentBeside(true)
                onDispose { currentBeside(false) }
            }
        }
    }
}

/** The details of the row [key] in a pane of their own, with a way to close them. */
@Composable
private fun DetailsPane(
    trace: TraceState,
    key: String,
    images: BlobImages,
    subagents: SubagentsReturn,
    onShowCall: (call: String) -> Unit,
    onClose: () -> Unit,
    onTop: Boolean,
    modifier: Modifier,
) {
    val row = trace.row(key) ?: return
    val title = detailsTitle(row)
    val close = remember { FocusRequester() }
    // Opening details from the keyboard moves focus into them, once their screen is on top, and coming back from
    // the call's subagents gives it back to **Subagents**. A preview row committing keeps them as they are.
    LaunchedEffect(row.identity, onTop) {
        if (onTop && !subagents.returned()) runCatching { close.requestFocus() }
    }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.extraLarge,
        modifier = modifier
            .fillMaxHeight()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.End))
            .padding(top = 8.dp, end = 12.dp, bottom = 12.dp)
            .semantics { paneTitle = title }
            .onKeyEvent { event ->
                val escape = event.type == KeyEventType.KeyDown && event.key == Key.Escape
                if (escape) onClose()
                escape
            },
    ) {
        Column {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                DetailsTitle(row, title, Modifier.weight(1f))
                IconButton(onClick = onClose, modifier = Modifier.focusRequester(close)) {
                    Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.trace_close_details))
                }
            }
            DetailsBody(row, key(row.identity) { rememberScrollState() }, images, subagents, onShowCall)
        }
    }
}

/**
 * The details of the row [key] in a modal sheet over the screen, drawn in
 * the screen's own layout: it starts partway up and drags to full height,
 * and a scrim over the screen closes it. It opens once, and when its saved
 * place comes back, as on returning from another screen, it shows there at
 * once. Opening it from the keyboard moves focus into it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DetailsSheet(
    trace: TraceState,
    key: String,
    images: BlobImages,
    subagents: SubagentsReturn,
    onShowCall: (call: String) -> Unit,
    onClose: () -> Unit,
    onTop: Boolean,
) {
    val row = trace.row(key) ?: return
    val title = detailsTitle(row)
    @Suppress("DEPRECATION") // Its sheet starts halfway up only when its details are taller than that, as ModalBottomSheet's.
    val state = rememberModalBottomSheetState()
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val currentClose by rememberUpdatedState(onClose)
    val dismiss: () -> Unit = {
        scope.launch { state.hide() }.invokeOnCompletion { if (!state.isVisible) currentClose() }
    }
    LaunchedEffect(state) { if (state.targetValue == SheetValue.Hidden) state.show() }
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(row.identity, onTop) {
        if (onTop) {
            // As a sheet's window would, it takes focus from the composer, which hides the keyboard.
            focusManager.clearFocus()
            // Focus enters the sheet once it is laid out, as it would enter a window, or goes back to **Subagents**.
            withFrameNanos {}
            if (!subagents.returned()) runCatching { focus.requestFocus() }
        }
    }
    val scrimShows by remember(state) { derivedStateOf { state.targetValue != SheetValue.Hidden } }
    val scrimAlpha by animateFloatAsState(if (scrimShows) 1f else 0f, MaterialTheme.motionScheme.defaultEffectsSpec(), label = "scrim")
    Box(Modifier.fillMaxSize().semantics { isTraversalGroup = true }) {
        Scrim(stringResource(R.string.trace_close_sheet), onClick = dismiss, alpha = { scrimAlpha }, color = BottomSheetDefaults.ScrimColor)
        BottomSheet(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .consumeWindowInsets(remember(state) { SheetTopInsets(state) })
                .semantics { paneTitle = title }
                .onKeyEvent { event ->
                    val escape = event.type == KeyEventType.KeyDown && event.key == Key.Escape
                    if (escape) dismiss()
                    escape
                }
                .focusRequester(focus)
                .focusGroup(),
            state = state,
            onDismissRequest = onClose,
            backHandlerEnabled = onTop,
            tonalElevation = 0.dp,
            contentWindowInsets = { BottomSheetDefaults.modalWindowInsets },
        ) {
            DetailsTitle(row, title, Modifier.fillMaxWidth().padding(horizontal = 16.dp))
            DetailsBody(row, scroll, images, subagents, onShowCall)
        }
    }
}

/** The screen's top insets that a sheet's [state] leaves below its top, so its details reach under the status bar only once it does. */
@OptIn(ExperimentalMaterial3Api::class)
private class SheetTopInsets(private val state: SheetState) : WindowInsets {
    override fun getTop(density: Density): Int = runCatching { state.requireOffset() }.getOrDefault(0f).toInt().coerceAtLeast(0)

    override fun getLeft(density: Density, layoutDirection: LayoutDirection): Int = 0

    override fun getRight(density: Density, layoutDirection: LayoutDirection): Int = 0

    override fun getBottom(density: Density): Int = 0

    override fun equals(other: Any?): Boolean = other is SheetTopInsets && other.state === state

    override fun hashCode(): Int = state.hashCode()
}

/** The screen under the open details sheet, if it is [behind] one: hidden from accessibility services, and closed to keyboard focus. */
private fun Modifier.behindSheet(behind: Boolean): Modifier =
    then(if (behind) Modifier.semantics { hideFromAccessibility() } else Modifier)
        .focusProperties { if (behind) onEnter = { cancelFocusChange() } }
        .focusGroup()

/** What the details are titled: the row's name, or its kind. */
@Composable
private fun detailsTitle(row: TraceRow): String = row.name?.takeIf { it.isNotEmpty() } ?: kindLabel(row)

/** The row's icon and title, with its kind and status below when the title is a name. */
@Composable
private fun DetailsTitle(row: TraceRow, title: String, modifier: Modifier = Modifier) {
    val kind = kindLabel(row)
    val line = listOfNotNull(kind.takeIf { it != title }, statusLabel(row)).joinToString(" · ")
    Row(modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(painterResource(rowIcon(row)), contentDescription = null, modifier = Modifier.size(20.dp), tint = rowIconTint(row))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (line.isNotEmpty()) {
                Text(line, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/**
 * The row's details, scrolling on their own with [scroll]: **Subagents**
 * for a call that created agents, its sections and **Raw events**. Its
 * caller gives another row a fresh [scroll], so it starts at the top, and
 * keeps a preview row's when it commits.
 */
@Composable
private fun DetailsBody(row: TraceRow, scroll: ScrollState, images: BlobImages, subagents: SubagentsReturn, onShowCall: (call: String) -> Unit) {
    var viewing by rememberGallery()
    var raw by remember { mutableStateOf<TraceRow?>(null) }
    Column(Modifier.fillMaxWidth().sheetCatchPoint(scroll).verticalScroll(scroll)) {
        RowDetails(row, images, subagents, onShowCall, { viewing = it }, { raw = it })
    }
    viewing?.let { GalleryViewer(it, images, onClose = { viewing = null }) }
    raw?.let { shown -> RawEventsDialog(shown.rawEvents(), onClose = { raw = null }) }
}

@Composable
private fun RowDetails(
    row: TraceRow,
    images: BlobImages,
    subagents: SubagentsReturn,
    onShowCall: (call: String) -> Unit,
    onOpenImage: (OpenedGallery) -> Unit,
    onRawEvents: (TraceRow) -> Unit,
) {
    val sections = remember(row) { detailSections(row) }
    Column(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val call = row.call
        // A call's first subagent opens the way to them while its details show, easing the sections down rather than
        // moving them at once. Another row's details show as they are.
        key(row.identity) {
            AnimatedVisibility(
                visible = call != null && row.subagents > 0,
                enter = expandVertically(MaterialTheme.motionScheme.defaultSpatialSpec(), expandFrom = Alignment.Top) +
                    fadeIn(MaterialTheme.motionScheme.defaultEffectsSpec()),
                exit = shrinkVertically(MaterialTheme.motionScheme.defaultSpatialSpec(), shrinkTowards = Alignment.Top) +
                    fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()),
            ) {
                if (call != null) SubagentsRow(row.subagents, subagents.focus) { subagents.open(call.id) }
            }
        }
        row.sentBy?.let { call -> SendingCallRow(call) { onShowCall(call.id) } }
        // Keyed by what they hold, so output arriving before a section keeps that section's state.
        for (section in sections) key(section.kind.slot) { Section(row, section, images, onOpenImage) }
        Footer(row, onRawEvents)
    }
}

@Composable
private fun Section(row: TraceRow, section: DetailSection, images: BlobImages, onOpenImage: (OpenedGallery) -> Unit) {
    val label = when (section.kind) {
        SectionKind.Arguments -> stringResource(R.string.trace_arguments)
        SectionKind.ArgumentsGenerating -> stringResource(R.string.trace_arguments_generating)
        SectionKind.Detached -> stringResource(R.string.trace_detached)
        SectionKind.DetachedError -> stringResource(R.string.trace_detached_error)
        SectionKind.DetachedStructuredOutput ->
            if ((row.detach?.payload as? EventPayload.ToolCallDetached)?.output?.isError == true) {
                stringResource(R.string.trace_detached_error_structured_output)
            } else {
                stringResource(R.string.trace_detached_structured_output)
            }
        SectionKind.Result -> stringResource(R.string.trace_result)
        SectionKind.Error -> stringResource(R.string.trace_error)
        SectionKind.StructuredOutput -> stringResource(R.string.trace_structured_output)
        SectionKind.Content -> kindLabel(row)
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
            SectionLabel(label, Modifier.weight(1f))
            section.copy?.let { text ->
                val copy = when (section.kind) {
                    SectionKind.Arguments, SectionKind.ArgumentsGenerating -> R.string.trace_copy_arguments
                    SectionKind.Detached, SectionKind.DetachedError -> R.string.trace_copy_detached
                    SectionKind.DetachedStructuredOutput -> R.string.trace_copy_detached_structured_output
                    SectionKind.Result, SectionKind.Error -> R.string.trace_copy_result
                    SectionKind.StructuredOutput -> R.string.trace_copy_structured_output
                    SectionKind.Content -> R.string.trace_copy_content
                }
                // Its glyph lines up with the end of the details.
                CopyButton({ text.value }, stringResource(copy), Modifier.offset(x = CopyGlyphInset))
            }
        }
        when (val body = section.body) {
            is SectionBody.Value -> SelectionContainer { ValueView(body.value) }
            is SectionBody.Code -> SelectionContainer { ExcerptText(body.text, code = true, framed = true) }
            is SectionBody.Prose -> SelectionContainer { ExcerptText(body.text, code = false) }
            is SectionBody.Note -> Note(noteText(body.note))
            is SectionBody.RowSummary -> Note(
                body.row.compaction?.let { pluralStringResource(R.plurals.trace_compaction_detail, it.retainedInputs, it.lastEvent, it.retainedInputs) } ?: rowSummary(body.row),
            )
            SectionBody.None -> Unit
        }
        Gallery(section.gallery, images, MaterialTheme.shapes.large, onOpenImage)
        AudioGroup(section.audio, images)
    }
}

private val SectionKind.slot: SectionKind
    get() = when (this) {
        SectionKind.ArgumentsGenerating -> SectionKind.Arguments
        SectionKind.DetachedError -> SectionKind.Detached
        SectionKind.Error -> SectionKind.Result
        else -> this
    }

/**
 * The way to the Subagents screen of the call whose details these are: a
 * row with its [count] that leads on, as a settings row does, rather than
 * the subagents themselves, however many there are.
 */
@Composable
private fun SubagentsRow(count: Long, focus: FocusRequester, onClick: () -> Unit) {
    val label = stringResource(R.string.subagents)
    val show = pluralStringResource(R.plurals.trace_show_subagents, count.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), count)
    Row(
        Modifier
            .fillMaxWidth()
            .focusRequester(focus)
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .clickable(onClickLabel = show, role = Role.Button, onClick = onClick)
            .clearAndSetSemantics {
                contentDescription = label
                role = Role.Button
                onClick(show) { onClick(); true }
            }
            .heightIn(min = 56.dp)
            .padding(start = 16.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        val supporting = MaterialTheme.colorScheme.onSurfaceVariant
        Icon(painterResource(R.drawable.ic_account_tree), contentDescription = null, modifier = Modifier.size(24.dp), tint = supporting)
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(count.toString(), style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"), color = supporting, maxLines = 1)
        Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null, modifier = Modifier.size(20.dp), tint = supporting)
    }
}

/** The way from a message to the call that sent it, named as its Trace row names it. */
@Composable
private fun SendingCallRow(call: SendingCall, onClick: () -> Unit) {
    val label = listOfNotNull(call.name?.takeIf { it.isNotEmpty() }, call.summary.takeIf { it.isNotEmpty() })
        .joinToString(" · ")
        .ifEmpty { stringResource(R.string.trace_show_call) }
    val show = stringResource(R.string.trace_show_sending_call)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .clickable(onClickLabel = show, role = Role.Button, onClick = onClick)
            .clearAndSetSemantics {
                contentDescription = label
                role = Role.Button
                onClick(show) { onClick(); true }
            }
            .heightIn(min = 56.dp)
            .padding(start = 16.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        val supporting = MaterialTheme.colorScheme.onSurfaceVariant
        Icon(painterResource(R.drawable.ic_code), contentDescription = null, modifier = Modifier.size(24.dp), tint = supporting)
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null, modifier = Modifier.size(20.dp), tint = supporting)
    }
}

/**
 * Opening a call's Subagents screen from its details, and coming back to
 * them: focus goes back to **Subagents** rather than where details first put it.
 */
@Stable
private class SubagentsReturn(private val left: MutableState<Boolean>, private val onOpen: (call: String) -> Unit) {
    val focus = FocusRequester()

    fun open(call: String) {
        left.value = true
        onOpen(call)
    }

    /** Gives focus back to **Subagents** if the details were left for them, and says whether it did. */
    fun returned(): Boolean {
        if (!left.value) return false
        left.value = false
        return runCatching { focus.requestFocus() }.getOrDefault(false)
    }
}

@Composable
private fun rememberSubagentsReturn(onOpen: (call: String) -> Unit): SubagentsReturn {
    val left = rememberSaveable { mutableStateOf(false) }
    val currentOpen by rememberUpdatedState(onOpen)
    return remember(left) { SubagentsReturn(left) { currentOpen(it) } }
}

@Composable
private fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier = modifier.semantics { heading() },
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, fontStyle = FontStyle.Italic, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Call and model details, and **Raw events**. */
@Composable
private fun Footer(row: TraceRow, onRawEvents: (TraceRow) -> Unit) {
    val parts = buildList {
        row.call?.let {
            add(stringResource(R.string.trace_call, it.id))
            if (it.isAsync) add(stringResource(R.string.trace_async))
        }
        row.providerCall?.let { add(stringResource(R.string.trace_provider_call, it)) }
        row.sentBy?.let { add(stringResource(R.string.trace_from_call, it.id)) }
        val provenance = when (val payload = row.event?.payload) {
            is EventPayload.ModelResponse -> payload.provenance
            is EventPayload.TurnEnd -> payload.provenance
            else -> null
        }
        provenance?.modelId?.takeIf { it.isNotEmpty() }?.let(::add)
        row.rawEvents().takeIf { it.isNotEmpty() }?.let { events -> add(stringResource(R.string.trace_events, events.joinToString(", ") { it.cursor })) }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        SelectionContainer(Modifier.weight(1f)) {
            Text(parts.joinToString(" · "), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (row.rawEvents().isNotEmpty()) {
            TextButton(onClick = { onRawEvents(row) }) { Text(stringResource(R.string.trace_raw_events)) }
        } else {
            Box(Modifier.heightIn(min = 40.dp))
        }
    }
}

/** How wide an agent's screen must be for Trace and a row's details to stand side by side. */
internal val TraceBesideDetails: Dp = 720.dp
private const val PANE_SHARE = 0.42f
private val MIN_PANE: Dp = 320.dp
private val MAX_PANE: Dp = 440.dp
