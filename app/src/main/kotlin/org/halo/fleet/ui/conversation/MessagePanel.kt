package org.halo.fleet.ui.conversation

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.halo.fleet.R

@Composable
internal fun MessagePanel(
    panel: MessageSelection,
    height: Dp,
    width: Dp,
    dismiss: () -> Unit,
    onScope: (MessageScope) -> Unit,
    loadOlder: (() -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    val focus = remember { FocusRequester() }
    val older = remember { FocusRequester() }
    var typing by remember { mutableStateOf(false) }
    val field = remember(panel.session) { TextFieldState(panel.query) }
    LaunchedEffect(field, panel) { snapshotFlow { field.text.toString() }.collect(panel::edit) }
    val search = panel.query.isNotEmpty()
    val density = LocalDensity.current
    val compact = density.fontScale > 1.25f
    val largeCount = compact && panel.hits.size >= 1000
    // Never take space from the match arrows. On narrow screens the filter sits beside the field.
    val narrow = width < 332.dp || compact && width < 364.dp
    val tight = search && (width < 362.dp || compact || panel.hits.size >= 1000 && width < 402.dp)
    // Keep all three touch rows. Give up a line at a time rather than
    // collapsing the entire preview when the keyboard costs a few dp.
    val line = with(density) { MaterialTheme.typography.bodyLarge.lineHeight.toDp() }
    val available = height - 48.dp * 3 - if (panel.limited) 48.dp else 0.dp
    val byline = with(density) { MaterialTheme.typography.labelLarge.lineHeight.toDp() } + 4.dp
    val separate = available >= byline + line * 2 + 20.dp
    val room = if (separate) available - byline else available
    val lines = ((room - 20.dp) / line).toInt().coerceIn(1, 3)
    val spacing = ((room - line * lines) / (if (panel.limited) 31.dp else 43.dp)).coerceIn(0.1f, 1f)
    val displayed = panel.preview
    val mayJump = !panel.jumping && !panel.searching && displayed != null && field.text.toString() == panel.query
    fun jump() { if (mayJump) panel.jump(field.text.toString(), displayed) }
    LaunchedEffect(panel.session) { if (panel.focusSearch) focus.requestFocus() else older.requestFocus() }
    Column(
        Modifier.fillMaxWidth().onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (event.key) {
                Key.Escape -> dismiss()
                Key.Enter, Key.NumPadEnter -> if (typing) jump() else return@onPreviewKeyEvent false
                Key.DirectionUp -> panel.step(-1)
                Key.DirectionDown -> panel.step(1)
                Key.DirectionLeft, Key.DirectionRight -> {
                    if (typing) return@onPreviewKeyEvent false
                    panel.select(panel.position + if (event.key == Key.DirectionLeft) -1 else 1)
                }
                else -> return@onPreviewKeyEvent false
            }
            true
        }.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp * spacing),
    ) {
        val label = stringResource(R.string.message_search)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).heightIn(min = 48.dp).background(colors.surfaceContainerHighest, CircleShape).padding(start = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(R.drawable.ic_search), null, tint = colors.onSurfaceVariant)
                BasicTextField(
                    state = field,
                    inputTransformation = InputTransformation.maxLengthTrim(256),
                    modifier = Modifier.weight(1f).padding(start = 10.dp).focusRequester(focus).onFocusChanged { typing = it.isFocused }
                        .semantics { contentDescription = label },
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
                    lineLimits = TextFieldLineLimits.SingleLine,
                    enabled = !panel.jumping,
                    cursorBrush = SolidColor(colors.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    decorator = { input ->
                        Box(Modifier.fillMaxWidth().heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
                            if (field.text.isEmpty()) Text(label, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            input()
                        }
                    },
                )
                IconButton({ if (search && !panel.jumping) field.clearText() else dismiss() }) {
                    Icon(painterResource(R.drawable.ic_close), stringResource(if (search && !panel.jumping) R.string.message_clear else R.string.close))
                }
            }
            if (narrow) {
                Spacer(Modifier.size(6.dp))
                AuthorMenu(panel, compact = true, onScope)
            }
        }
        if (panel.limited) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.message_loaded_only), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                if (loadOlder != null) TextButton(loadOlder) { Text(stringResource(R.string.message_load_earlier)) }
            }
        } else Spacer(Modifier.height(12.dp * spacing))
        if (panel.searchFailed || panel.previewFailed || panel.jumpFailed) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.message_failed), Modifier.weight(1f))
                TextButton({ if (panel.jumpFailed) jump() else panel.retryRead() }) { Text(stringResource(R.string.retry)) }
            }
        } else {
            Preview(panel, lines, separate)
        }
        Spacer(Modifier.height(7.dp * spacing))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).padding(end = if (tight) 2.dp else 8.dp)) {
                if (search && !panel.opening && !panel.searching && !panel.searchFailed) MatchCounter(panel, compact || tight)
            }
            if (!narrow) AuthorMenu(panel, tight, onScope)
            Button(
                ::jump, enabled = mayJump, modifier = Modifier.padding(start = if (tight) 4.dp else 8.dp),
                contentPadding = PaddingValues(horizontal = if (tight) 8.dp else 18.dp),
            ) {
                Text(stringResource(R.string.message_jump), maxLines = 1, style = if (largeCount) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge)
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            MessageStep(panel, -1, Modifier.focusRequester(older))
            key(panel) { MessageRuler(panel, Modifier.weight(1f).padding(horizontal = 4.dp)) }
            MessageStep(panel, 1)
        }
    }
}

@Composable
private fun MatchCounter(panel: MessageSelection, compact: Boolean) {
    val colors = MaterialTheme.colorScheme
    val haptics = LocalHapticFeedback.current
    fun match(by: Int) {
        val position = panel.position
        panel.step(by)
        if (position != panel.position) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
    }
    val index = panel.hits.binarySearch(panel.position)
    val size = panel.hits.size
    val count = when {
        index >= 0 -> stringResource(if (compact || size > 99) R.string.message_matches_short else R.string.message_match_number, index + 1, size)
        size == 0 -> stringResource(R.string.message_no_match)
        else -> pluralStringResource(R.plurals.message_match_count, size, size)
    }
    val style = MaterialTheme.typography.labelLarge
    if (size == 0 || size == 1 && index == 0) {
        Text(count, Modifier.padding(start = 4.dp), style = style, color = colors.onSurfaceVariant)
        return
    }
    Box {
        Box(Modifier.matchParentSize().padding(vertical = 4.dp).background(colors.tertiaryContainer, CircleShape))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton({ match(-1) }, enabled = !panel.jumping) {
                Icon(painterResource(R.drawable.ic_chevron_right), stringResource(R.string.match_earlier), Modifier.size(20.dp).rotate(180f), tint = colors.onTertiaryContainer)
            }
            Box(Modifier.weight(1f, fill = false).widthIn(min = 50.dp), contentAlignment = Alignment.Center) {
                val label = if (size >= 1000) MaterialTheme.typography.labelMedium.copy(letterSpacing = 0.sp) else style
                Text(
                    count, maxLines = 1, textAlign = TextAlign.Center, style = label,
                    autoSize = TextAutoSize.StepBased(minFontSize = 6.sp, maxFontSize = label.fontSize),
                    color = colors.onTertiaryContainer, overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton({ match(1) }, enabled = !panel.jumping) {
                Icon(painterResource(R.drawable.ic_chevron_right), stringResource(R.string.match_later), Modifier.size(20.dp), tint = colors.onTertiaryContainer)
            }
        }
    }
}

/** A tap steps once. A held arrow repeats without adding a final step on release. */
@Composable
private fun MessageStep(panel: MessageSelection, by: Int, modifier: Modifier = Modifier) {
    val interactions = remember { MutableInteractionSource() }
    val haptics = LocalHapticFeedback.current
    val pressed by interactions.collectIsPressedAsState()
    val enabled = !panel.opening && !panel.jumping && panel.position + by in 1..panel.total
    var repeating by remember { mutableStateOf(false) }
    LaunchedEffect(pressed, enabled) {
        repeating = false
        if (!pressed || !enabled) return@LaunchedEffect
        delay(400)
        repeating = true
        while (panel.position + by in 1..panel.total) {
            panel.select(panel.position + by)
            haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
            delay(140)
        }
    }
    IconButton(
        onClick = {
            if (!repeating) {
                panel.select(panel.position + by)
                haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
            }
        },
        modifier = modifier,
        enabled = enabled,
        interactionSource = interactions,
    ) {
        Icon(
            painterResource(R.drawable.ic_chevron_right),
            stringResource(if (by < 0) R.string.message_earlier else R.string.message_later),
            Modifier.rotate(if (by < 0) 180f else 0f),
        )
    }
}

@Composable
private fun Preview(panel: MessageSelection, lines: Int, separate: Boolean) {
    val colors = MaterialTheme.colorScheme
    val preview = panel.preview
    val text = when {
        preview != null -> preview.preview.ifBlank { stringResource(R.string.message_attachment) }
        !panel.opening && panel.total == 0 -> stringResource(R.string.message_no_inputs)
        else -> {
            var slow by remember { mutableStateOf(false) }
            LaunchedEffect(panel) { delay(180); slow = true }
            if (slow) stringResource(R.string.loading) else ""
        }
    }
    val author = preview?.author?.label().orEmpty()
    val style = MaterialTheme.typography.labelLarge
    if (separate) Text(author, Modifier.padding(horizontal = 4.dp, vertical = 2.dp), color = colors.primary, style = style, maxLines = 1)
    val excerpt = buildAnnotatedString {
        if (!separate && author.isNotEmpty()) {
            append("$author  ")
            addStyle(SpanStyle(color = colors.primary, fontWeight = FontWeight.Medium), 0, length)
        }
        val match = text.indexOf(panel.query, ignoreCase = true)
        // On a one-line preview, spend the available characters on the match.
        val start = if (lines == 1 && match > 10) match else 0
        if (start > 0) append("… ")
        val at = length + match - start
        append(text, start, text.length)
        if (match >= 0 && panel.query.isNotEmpty() && preview != null) {
            addStyle(
                SpanStyle(fontWeight = FontWeight.Bold, background = colors.tertiaryContainer, color = colors.onTertiaryContainer),
                at, at + panel.query.length,
            )
        }
    }
    Text(
        excerpt, Modifier.fillMaxWidth().padding(horizontal = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.bodyLarge, maxLines = lines, minLines = lines, overflow = TextOverflow.Ellipsis,
    )
}
