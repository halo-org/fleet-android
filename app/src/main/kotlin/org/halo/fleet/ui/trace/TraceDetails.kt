package org.halo.fleet.ui.trace

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.paneTitle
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
import org.halo.fleet.ui.conversation.BlobImage
import org.halo.fleet.ui.conversation.BlobImages
import org.halo.fleet.ui.conversation.CopyButton
import org.halo.fleet.ui.conversation.CopyGlyphInset
import org.halo.fleet.ui.conversation.ImageViewer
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
 * while the screen is [onTop].
 */
@Composable
fun WithTraceDetails(
    trace: TraceState,
    images: BlobImages,
    roleTitles: Map<String, String>,
    onOpenAgent: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    onTop: Boolean = true,
    listMakesRoom: Boolean = false,
    onBeside: (Boolean) -> Unit = {},
    content: @Composable () -> Unit,
) {
    // Only which row's details are open is read here, so a streamed token recomposes the details alone.
    val openRow by remember(trace) { derivedStateOf { trace.selected?.let(trace::row)?.identity?.takeIf { trace.showing } } }
    val open = openRow != null
    // The sheet's place, kept while it hides under another screen and dropped when its details close.
    val sheetPlaces = rememberSaveableStateHolder()
    var placedSheet by rememberSaveable { mutableStateOf<String?>(null) }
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
                        roleTitles,
                        onOpenAgent,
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
                trace.selected?.let { key -> DetailsSheet(trace, key, images, roleTitles, onOpenAgent, onClose, onTop) }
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
    roleTitles: Map<String, String>,
    onOpenAgent: (String) -> Unit,
    onClose: () -> Unit,
    onTop: Boolean,
    modifier: Modifier,
) {
    val row = trace.row(key) ?: return
    val title = detailsTitle(row)
    val close = remember { FocusRequester() }
    // Opening details from the keyboard moves focus into them, once their screen is on top. A preview row committing keeps them as they are.
    LaunchedEffect(row.identity, onTop) { if (onTop) runCatching { close.requestFocus() } }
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
            DetailsBody(row, key(row.identity) { rememberScrollState() }, images, roleTitles, onOpenAgent)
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
    roleTitles: Map<String, String>,
    onOpenAgent: (String) -> Unit,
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
            // Focus enters the sheet once it is laid out, as it would enter a window.
            withFrameNanos {}
            runCatching { focus.requestFocus() }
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
            DetailsBody(row, scroll, images, roleTitles, onOpenAgent)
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
private fun detailsTitle(row: TraceRow): String = row.name?.takeIf { it.isNotEmpty() } ?: kindLabel(row.kind)

/** The row's icon and title, with its kind and status below when the title is a name. */
@Composable
private fun DetailsTitle(row: TraceRow, title: String, modifier: Modifier = Modifier) {
    val kind = kindLabel(row.kind)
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
 * The row's details, scrolling on their own with [scroll]: the agents a
 * call created, its sections and **Raw events**. Its caller gives another
 * row a fresh [scroll], so it starts at the top, and keeps a preview row's
 * when it commits.
 */
@Composable
private fun DetailsBody(row: TraceRow, scroll: ScrollState, images: BlobImages, roleTitles: Map<String, String>, onOpenAgent: (String) -> Unit) {
    var viewing by remember { mutableStateOf<String?>(null) }
    var raw by remember { mutableStateOf<TraceRow?>(null) }
    Column(Modifier.fillMaxWidth().sheetCatchPoint(scroll).verticalScroll(scroll)) {
        RowDetails(row, images, roleTitles, onOpenAgent, { viewing = it }, { raw = it })
    }
    viewing?.let { ImageViewer(it, images, onClose = { viewing = null }) }
    raw?.let { shown -> RawEventsDialog(shown.rawEvents(), onClose = { raw = null }) }
}

@Composable
private fun RowDetails(
    row: TraceRow,
    images: BlobImages,
    roleTitles: Map<String, String>,
    onOpenAgent: (String) -> Unit,
    onOpenImage: (String) -> Unit,
    onRawEvents: (TraceRow) -> Unit,
) {
    val sections = remember(row) { detailSections(row) }
    Column(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (row.children.isNotEmpty()) {
            Column {
                SectionLabel(stringResource(R.string.trace_agents_created))
                AgentLinks(row.children, roleTitles, onOpenAgent)
            }
        }
        // Keyed by what they hold, so output arriving before a section keeps that section's state.
        for (section in sections) key(section.kind.slot) { Section(row, section, images, onOpenImage) }
        Footer(row, onRawEvents)
    }
}

@Composable
private fun Section(row: TraceRow, section: DetailSection, images: BlobImages, onOpenImage: (String) -> Unit) {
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
        SectionKind.Content -> kindLabel(row.kind)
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
        if (section.images.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (id in section.images) BlobImage(id, images, onOpenImage)
            }
        }
    }
}

private val SectionKind.slot: SectionKind
    get() = when (this) {
        SectionKind.ArgumentsGenerating -> SectionKind.Arguments
        SectionKind.DetachedError -> SectionKind.Detached
        SectionKind.Error -> SectionKind.Result
        else -> this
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
        (row.event?.payload as? EventPayload.ModelResponse)?.provenance?.modelId?.takeIf { it.isNotEmpty() }?.let(::add)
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
