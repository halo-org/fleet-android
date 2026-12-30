package org.halo.fleet.ui.conversation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import org.halo.fleet.R

@Composable
internal fun MessagePanel(panel: MessageSelection, modifier: Modifier, dismiss: () -> Unit, loadOlder: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val focus = remember { FocusRequester() }
    val older = remember { FocusRequester() }
    var typing by remember { mutableStateOf(false) }
    val field = remember(panel) { TextFieldState(panel.query) }
    LaunchedEffect(field) { snapshotFlow { field.text.toString() }.collect(panel::edit) }
    val search = panel.query.isNotEmpty()
    val compact = LocalDensity.current.fontScale > 1.25f
    val mayJump = !panel.jumping && panel.preview != null && field.text.toString() == panel.query
    fun jump() { if (mayJump) panel.jumping = true }
    LaunchedEffect(panel) { if (panel.focusSearch) focus.requestFocus() else older.requestFocus() }
    Surface(
        modifier.widthIn(max = 632.dp).padding(horizontal = 12.dp).fillMaxWidth().onPreviewKeyEvent { event ->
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
        },
        shape = RoundedCornerShape(26.dp), color = colors.surfaceContainer, shadowElevation = 7.dp,
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp)) {
            val label = stringResource(R.string.message_search)
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).background(colors.surfaceContainerHighest, CircleShape).padding(start = 14.dp),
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
                            if (!search) Text(label, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            input()
                        }
                    },
                )
                IconButton({ if (search && !panel.jumping) field.clearText() else dismiss() }) {
                    Icon(painterResource(R.drawable.ic_close), stringResource(if (search && !panel.jumping) R.string.message_clear else R.string.close))
                }
            }
            if (panel.limited) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.message_loaded_only), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                    TextButton(loadOlder) { Text(stringResource(R.string.message_load_earlier)) }
                }
            } else Spacer(Modifier.height(12.dp))
            if (panel.searchFailed || panel.previewFailed || panel.jumpFailed) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.message_failed), Modifier.weight(1f))
                    TextButton({ if (panel.jumpFailed) jump() else panel.retry++ }) { Text(stringResource(R.string.retry)) }
                }
            } else {
                Preview(panel)
            }
            Spacer(Modifier.height(7.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                val step = !panel.opening && !panel.searching && !panel.jumping && (!search || panel.hits.isNotEmpty())
                IconButton({ panel.step(-1) }, Modifier.focusRequester(older), enabled = step && (search || panel.position > 1)) {
                    Icon(painterResource(R.drawable.ic_chevron_right), stringResource(if (search) R.string.match_earlier else R.string.message_earlier), Modifier.rotate(180f))
                }
                if (search && !panel.searching && !panel.searchFailed) {
                    val index = panel.hits.binarySearch(panel.position)
                    val size = panel.hits.size
                    val count = when {
                        index >= 0 -> stringResource(if (compact || size > 99) R.string.message_matches_short else R.string.message_match_number, index + 1, size)
                        compact || size > 99 -> messageNumber(size)
                        size == 0 -> stringResource(R.string.message_no_match)
                        else -> pluralStringResource(R.plurals.message_match_count, size, size)
                    }
                    // An accent that works for ticks can have too little contrast for small text.
                    val countColor = remember(colors) {
                        val contrast = ColorUtils.calculateContrast(colors.tertiary.toArgb(), colors.surfaceContainer.toArgb())
                        if (contrast >= 4.5) colors.tertiary else colors.onSurface
                    }
                    Text(count, Modifier.weight(1f, fill = false), maxLines = 1, style = MaterialTheme.typography.labelLarge, color = countColor)
                }
                IconButton({ panel.step(1) }, enabled = step && (search || panel.position < panel.total)) {
                    Icon(painterResource(R.drawable.ic_chevron_right), stringResource(if (search) R.string.match_later else R.string.message_later))
                }
                if (!search) Spacer(Modifier.weight(1f))
                val number = messageNumber(panel.position)
                val go = stringResource(R.string.message_go, number)
                Button(::jump, modifier = Modifier.semantics { if (compact && panel.position > 0) contentDescription = go }, enabled = mayJump, contentPadding = PaddingValues(horizontal = if (compact) 12.dp else 18.dp)) {
                    Text(when {
                        panel.position == 0 -> stringResource(R.string.message_jump)
                        compact -> number
                        else -> go
                    }, maxLines = 1)
                }
            }
            Spacer(Modifier.height(4.dp))
            MessageRuler(panel.total, panel.position, Modifier.padding(horizontal = 7.dp), panel) { panel }
        }
    }
}

@Composable
private fun Preview(panel: MessageSelection) {
    val colors = MaterialTheme.colorScheme
    val text = when {
        panel.opening || panel.searching || panel.jumping -> stringResource(R.string.loading)
        panel.total == 0 -> stringResource(R.string.message_no_inputs)
        else -> panel.preview?.preview?.ifBlank { stringResource(R.string.message_attachment) } ?: stringResource(R.string.loading)
    }
    val excerpt = buildAnnotatedString {
        append(text)
        val at = text.indexOf(panel.query, ignoreCase = true)
        if (at >= 0 && panel.query.isNotEmpty() && panel.preview != null) {
            addStyle(
                SpanStyle(fontWeight = FontWeight.Bold, background = colors.tertiaryContainer, color = colors.onTertiaryContainer),
                at, at + panel.query.length,
            )
        }
    }
    Text(
        excerpt, Modifier.fillMaxWidth().padding(horizontal = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.bodyLarge, maxLines = 3, minLines = 3, overflow = TextOverflow.Ellipsis,
    )
}
