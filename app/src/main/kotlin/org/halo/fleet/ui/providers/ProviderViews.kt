package org.halo.fleet.ui.providers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import org.halo.fleet.R
import org.halo.fleet.providers.AccessChanges
import org.halo.fleet.providers.AccessLine
import org.halo.fleet.providers.Attention
import org.halo.fleet.providers.Connection
import org.halo.fleet.providers.ProviderRecord
import org.halo.fleet.providers.providerStatus
import org.halo.fleet.ui.DeleteButton
import org.halo.fleet.ui.trace.monospace

/**
 * A provider in a list: its name, and in a line the [kind] of provider it
 * is and its state, led by a quiet mark of the attention it needs. Only a
 * failure is in the error color. The whole row opens its page.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ProviderRow(
    provider: ProviderRecord,
    kind: String?,
    connections: List<Connection>,
    shapes: ListItemShapes,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val status = providerStatus(provider, connections)
    val line = listOfNotNull(kind, status.text.ifEmpty { null }).joinToString(" · ")
    SegmentedListItem(
        onClick = onOpen,
        shapes = shapes,
        modifier = modifier,
        leadingContent = { StatusMark(status.attention) },
        supportingContent = line.ifEmpty { null }?.let {
            {
                Text(
                    it,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color = if (status.attention == Attention.Failed) MaterialTheme.colorScheme.error else Color.Unspecified,
                )
            }
        },
    ) {
        Text(provider.name)
    }
}

/**
 * A quiet round mark of what a provider or plugin needs: a fix, a sign-in,
 * or nothing. Only a failure takes the error color. Its line says it in
 * words.
 */
@Composable
fun StatusMark(attention: Attention?, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val (container, content, icon) = when (attention) {
        Attention.Failed -> Triple(colors.errorContainer, colors.onErrorContainer, R.drawable.ic_error)
        Attention.SignIn -> Triple(colors.secondaryContainer, colors.onSecondaryContainer, R.drawable.ic_key)
        null -> Triple(colors.surfaceContainerHighest, colors.onSurfaceVariant, R.drawable.ic_extension)
    }
    Surface(shape = CircleShape, color = container, contentColor = content, modifier = modifier.size(40.dp)) {
        Box(contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(20.dp))
        }
    }
}

/** A message above a page's content, such as a failed refresh or a change made elsewhere. */
@Composable
fun AlertCard(text: String, modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = MaterialTheme.shapes.large,
        modifier = modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Assertive },
    ) {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(painterResource(R.drawable.ic_error), contentDescription = null, modifier = Modifier.size(20.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** Why a plugin or provider failed to load. */
@Composable
fun LoadFailure(error: String?, modifier: Modifier = Modifier) {
    AlertCard(error?.ifEmpty { null }?.let { stringResource(R.string.failed_to_load_because, it) } ?: stringResource(R.string.failed_to_load), modifier)
}

/** Access in plain words, a line to each grant, with high-risk lines marked as a caution. */
@Composable
fun AccessLines(lines: List<AccessLine>, empty: String, modifier: Modifier = Modifier) {
    if (lines.isEmpty()) {
        Note(empty, modifier)
        return
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (line in lines) AccessLineView(line)
    }
}

@Composable
private fun AccessLineView(line: AccessLine) {
    val risk = stringResource(R.string.high_risk)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(
            painterResource(if (line.risk) R.drawable.ic_warning else R.drawable.ic_check),
            contentDescription = null,
            tint = if (line.risk) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(top = 1.dp).size(18.dp),
        )
        Text(
            if (line.risk) {
                buildAnnotatedString {
                    withStyle(SpanStyle(color = MaterialTheme.colorScheme.error)) { append(line.text) }
                    append(" ")
                    withStyle(SpanStyle(color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)) { append(risk) }
                }
            } else {
                buildAnnotatedString { append(line.text) }
            },
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

/** Lines added and removed under their [labels], or [empty] when nothing changed. */
@Composable
fun AccessChangeList(changes: AccessChanges, empty: String, labels: Pair<String, String>, modifier: Modifier = Modifier) {
    if (changes.none) {
        Note(empty, modifier)
        return
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (changes.added.isNotEmpty()) Labeled(labels.first) { AccessLines(changes.added, "") }
        if (changes.removed.isNotEmpty()) Labeled(labels.second) { AccessLines(changes.removed, "") }
    }
}

/** Names in code, one to a line, such as a component's imports, or [empty] when there are none. */
@Composable
fun CodeLines(names: List<String>, empty: String, modifier: Modifier = Modifier) {
    if (names.isEmpty()) {
        Note(empty, modifier)
        return
    }
    SelectionContainer(modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for (name in names) Text(name, style = MaterialTheme.typography.bodyMedium.monospace())
        }
    }
}

/** A label over its content. */
@Composable
fun Labeled(label: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        content()
    }
}

@Composable
fun Note(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)
}

/** Content in a rounded container of its own, as a section's single block. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SectionCard(
    modifier: Modifier = Modifier,
    shapes: ListItemShapes? = null,
    color: Color = MaterialTheme.colorScheme.surface,
    content: @Composable () -> Unit,
) {
    Surface(
        color = color,
        shape = shapes?.shape ?: MaterialTheme.shapes.large,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
    }
}

/** A page's last action, which deletes or removes: quiet, in the error color, and confirmed first. */
@Composable
fun QuietDeleteButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
        modifier = modifier,
    ) {
        Text(text)
    }
}

/**
 * Confirms deleting a provider or removing a plugin. It cannot be dismissed
 * while the request runs, and shows what went wrong when it fails.
 */
@Composable
fun RemovalDialog(removal: Removal, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val label = stringResource(
        when {
            removal.busy && removal.plugin -> R.string.removing
            removal.busy -> R.string.deleting
            removal.plugin -> R.string.remove_plugin
            else -> R.string.delete_provider
        },
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(dismissOnBackPress = !removal.busy, dismissOnClickOutside = !removal.busy),
        title = {
            Text(stringResource(if (removal.plugin) R.string.remove_plugin_title else R.string.delete_provider_title, removal.name))
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (removal.workspace) Text(stringResource(R.string.release_workspace))
                Text(stringResource(if (removal.plugin) R.string.remove_plugin_text else R.string.delete_provider_text))
                removal.message?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive })
                }
            }
        },
        confirmButton = {
            DeleteButton(label, onConfirm, enabled = !removal.busy)
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !removal.busy) { Text(stringResource(R.string.cancel)) } },
    )
}
