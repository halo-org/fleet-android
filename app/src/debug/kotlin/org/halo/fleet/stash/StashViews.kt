package org.halo.fleet.stash

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.halo.fleet.R
import org.halo.fleet.ui.composer.Delivery
import org.halo.fleet.ui.queue.QueuedMessage
import org.halo.fleet.ui.queue.messageText

@Composable
internal fun StashMarker(count: Int) {
    if (count == 0) return
    Row(
        Modifier.clearAndSetSemantics { contentDescription = "$count stashed" },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Icon(painterResource(R.drawable.ic_bookmark), null, Modifier.size(15.dp), MaterialTheme.colorScheme.tertiary)
        Text("$count", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun StashBadge(count: Int, open: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val large = LocalDensity.current.fontScale > 1.3f
    val countLabel = if (count > 99) "99+" else count.toString()
    // Keep the number outside the button's clip. Large numerals sit beside the icon.
    if (large) {
        TextButton(open, Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp), contentPadding = PaddingValues(4.dp)) {
            Icon(painterResource(R.drawable.ic_bookmark), "$count stashed", tint = colors.onSurfaceVariant)
            Text(countLabel, Modifier.clearAndSetSemantics {}, color = colors.tertiary,
                style = MaterialTheme.typography.labelSmall, maxLines = 1)
        }
    } else {
        BadgedBox(badge = {
            Badge(Modifier.offset(x = (-7).dp, y = 6.dp).clearAndSetSemantics {},
                containerColor = colors.tertiary, contentColor = colors.onTertiary) { Text(countLabel) }
        }) {
            IconButton(onClick = open) {
                Icon(painterResource(R.drawable.ic_bookmark), "$count stashed", tint = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun StashRow(
    stash: List<QueuedMessage>, inline: Boolean, showing: Boolean, belowQueue: Boolean,
    onToggle: () -> Unit, panel: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val expanded = showing && inline
    val count = "${stash.size} stashed"
    Surface(
        Modifier.padding(horizontal = if (inline) 0.dp else 20.dp, vertical = if (inline) 4.dp else 0.dp)
            .padding(bottom = 2.dp),
        shape = when {
            inline -> MaterialTheme.shapes.large
            belowQueue -> RoundedCornerShape(6.dp)
            else -> RoundedCornerShape(16.dp, 16.dp, 6.dp, 6.dp)
        },
        color = if (inline) colors.surfaceContainer else colors.tertiaryContainer,
    ) {
        Column {
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onToggle)
                    .semantics { if (inline) stateDescription = if (expanded) "Expanded" else "Collapsed" }
                    .heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(painterResource(R.drawable.ic_bookmark), null, Modifier.size(18.dp),
                    if (inline) colors.tertiary else colors.onTertiaryContainer)
                Column(Modifier.weight(1f)) {
                    Text(count, style = MaterialTheme.typography.labelLarge,
                        color = if (inline) colors.tertiary else colors.onTertiaryContainer)
                    if (inline && !expanded) {
                        Text(stash.first().text, style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Icon(painterResource(if (inline) R.drawable.ic_expand_more else R.drawable.ic_chevron_right),
                    null, Modifier.size(20.dp).rotate(if (expanded) 180f else 0f))
            }
            if (expanded) panel()
        }
    }
}

@Composable
internal fun StashHeading() {
    Text("Stashed messages", style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.padding(horizontal = 24.dp).semantics { heading() })
    Text("Only sent when you choose.", style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 4.dp, bottom = 12.dp))
}

@Composable
internal fun SaveDraftButton(stashDraft: () -> Unit, modifier: Modifier) {
    FilledTonalButton(stashDraft, modifier) {
        Icon(painterResource(R.drawable.ic_stash), null, Modifier.size(18.dp))
        Text("Stash current draft", Modifier.padding(start = 8.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StashSheet(wide: Boolean, dismiss: () -> Unit, content: @Composable () -> Unit) {
    if (wide) {
        BasicAlertDialog(onDismissRequest = dismiss) {
            Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Column(Modifier.padding(top = 24.dp)) { content() }
            }
        }
    } else {
        ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Column { content() }
        }
    }
}

@Composable
internal fun StashList(
    sample: SampleChat, inline: Boolean, onEdit: (QueuedMessage) -> Unit, onClose: () -> Unit,
    header: (@Composable () -> Unit)? = null,
) {
    var deleting by remember { mutableStateOf<QueuedMessage?>(null) }
    val colors = MaterialTheme.colorScheme
    LazyColumn(
        Modifier.heightIn(max = when {
            inline -> 248.dp
            header != null -> 680.dp
            else -> 480.dp
        }),
        contentPadding = PaddingValues(horizontal = if (inline) 8.dp else 16.dp, vertical = if (inline) 6.dp else 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (header != null) item(key = "library", contentType = "library") { Column { header() } }
        items(sample.stash, key = { it.id }, contentType = { "stashed" }) { item ->
            Surface(shape = MaterialTheme.shapes.medium, color = colors.surface) {
                Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp, top = 12.dp, bottom = 4.dp)) {
                    Text(messageText(item.content), Modifier.padding(start = 4.dp, end = 8.dp, bottom = 4.dp),
                        style = if (inline) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge)
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                        itemVerticalAlignment = Alignment.CenterVertically) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (sample.busy) {
                                FilledTonalButton({ sample.release(item, Delivery.Queue); onClose() },
                                    contentPadding = PaddingValues(horizontal = 16.dp)) {
                                    Icon(painterResource(R.drawable.ic_schedule), null, Modifier.size(18.dp))
                                    Text("Queue", Modifier.padding(start = 6.dp))
                                }
                            }
                            TextButton({ sample.release(item, Delivery.Steer); onClose() }) {
                                Icon(painterResource(R.drawable.ic_arrow_upward), null, Modifier.size(18.dp))
                                Text(if (sample.busy) "Steer" else "Send now", Modifier.padding(start = 4.dp))
                            }
                        }
                        Row {
                            IconButton({ onEdit(item) }) {
                                Icon(painterResource(R.drawable.ic_edit), "Edit stashed message", Modifier.size(20.dp), colors.onSurfaceVariant)
                            }
                            IconButton({ deleting = item }) {
                                Icon(painterResource(R.drawable.ic_delete), "Delete stashed message", Modifier.size(20.dp), colors.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
    deleting?.let { item ->
        AlertDialog(
            onDismissRequest = { deleting = null }, title = { Text("Delete stashed message?") },
            text = { Text(item.text, maxLines = 4, overflow = TextOverflow.Ellipsis) },
            confirmButton = {
                TextButton({
                    sample.delete(item)
                    deleting = null
                    if (sample.stash.isEmpty()) onClose()
                }) { Text("Delete", color = colors.error) }
            },
            dismissButton = { TextButton({ deleting = null }) { Text("Cancel") } },
        )
    }
}

@Composable
internal fun EditDialog(item: QueuedMessage, stashed: Boolean, save: (String) -> Unit, dismiss: () -> Unit) {
    var text by remember(item) { mutableStateOf(messageText(item.content)) }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(if (stashed) "Edit stashed message" else "Edit queued message") },
        text = { OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), minLines = 3, maxLines = 6) },
        confirmButton = { Button({ save(text); dismiss() }, enabled = text.isNotBlank()) { Text("Save") } },
        dismissButton = { TextButton(dismiss) { Text("Cancel") } },
    )
}
