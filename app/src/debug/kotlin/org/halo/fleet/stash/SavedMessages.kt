package org.halo.fleet.stash

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import org.halo.fleet.R
import org.halo.fleet.sync.ContentBlock
import org.halo.fleet.ui.composer.AttachmentStatus
import org.halo.fleet.ui.composer.Delivery
import org.halo.fleet.ui.conversation.*
import org.halo.fleet.ui.queue.QueuedMessage
import org.halo.fleet.ui.sheetCatchPoint
import org.halo.fleet.ui.queue.messageText

@Composable
internal fun FixturePicker(flow: StashFlow, images: BlobImages) {
    var fail by remember { mutableStateOf(false) }
    LazyColumn(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)) {
        item {
            Text("Attach media", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            Text("Sample files · simulated uploads", style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
        }
        items(Fixture.entries, key = { it.id }) { file ->
            Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
                .clickable(role = Role.Button) { flow.attach(file, fail) }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Thumbnail(file.id, images, Modifier.size(76.dp, 56.dp))
                Column {
                    Text(file.filename, style = MaterialTheme.typography.titleMedium)
                    Text(file.detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        item {
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(fail, role = Role.Switch) { fail = it },
                verticalAlignment = Alignment.CenterVertically) {
                Text("Fail this upload once", Modifier.weight(1f))
                Switch(fail, null)
            }
        }
    }
}

@Composable
internal fun SavedMessages(flow: StashFlow, images: BlobImages) {
    val saved = flow.sample.stash
    val state = rememberLazyListState()
    val density = LocalDensity.current
    LaunchedEffect(flow.expanded) {
        val index = saved.indexOfFirst { it.id == flow.expanded }
        if (index >= 0) state.scrollToItem(index + 1, -with(density) { 8.dp.roundToPx() })
    }
    LazyColumn(
        Modifier.heightIn(max = 720.dp).sheetCatchPoint(state), state = state,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        item(key = "title", contentType = "title") {
            Column(Modifier.padding(horizontal = 6.dp).padding(bottom = 12.dp)) {
                Text("Stashed messages", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                Text("Only sent when you choose.", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                if (flow.hasDraft) DraftAction(flow, images)
            }
        }
        items(saved, key = { it.id }, contentType = { "saved" }) { item -> SavedMessage(item, flow, images) }
    }
}

/** The sheet covers the field. Show which draft the action will put away. */
@Composable
private fun DraftAction(flow: StashFlow, images: BlobImages) {
    val draft = flow.draft
    val files = draft.images
    val preview = draft.text.text.toString().trim().ifEmpty { files.firstOrNull()?.name.orEmpty() }
    FilledTonalButton(
        onClick = { flow.submit(null) }, enabled = flow.ready, shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth().padding(top = 14.dp).heightIn(min = 48.dp),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Icon(painterResource(R.drawable.ic_stash), null, Modifier.size(22.dp))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            val label = when {
                flow.pending == Write.Stash -> "Stashing…"
                flow.failed == Write.Stash -> "Retry stash"
                else -> "Stash current draft"
            }
            Text(label, style = MaterialTheme.typography.titleSmall)
            Text(preview, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall, color = LocalContentColor.current.copy(alpha = 0.8f))
        }
        if (files.size > 1) Text("${files.size} files")
        else files.firstOrNull()?.blobId?.let { Thumbnail(it, images, Modifier.size(44.dp)) }
    }
    if (flow.failed == Write.Stash) ErrorLabel(checkNotNull(flow.error), Modifier.padding(top = 6.dp))
    if (flow.uploads.pending(flow.sample.id)) {
        val failed = files.any { it.status is AttachmentStatus.Failed }
        TextButton(flow::dismiss) { Text(if (failed) "Return to retry upload" else "Uploading… View draft") }
    }
}

private val ContentBlock.fileId get() = when (this) {
    is ContentBlock.Image -> blobId
    is ContentBlock.Attachment -> blobId
    else -> null
}

@Composable
private fun SavedMessage(item: QueuedMessage, flow: StashFlow, images: BlobImages) {
    val open = item.id == flow.expanded
    val colors = MaterialTheme.colorScheme
    val files = remember(item) { item.content.mapNotNull { it.fileId } }
    val first = files.firstOrNull()?.let { Fixture.of(it) }
    val summary = when (files.size) {
        0 -> ""
        1 -> if (first == Fixture.Audio || first == Fixture.Video) first.detail else "1 image"
        else -> "${files.size} files"
    }
    Surface(shape = MaterialTheme.shapes.large, color = colors.surface) {
        Column {
            Row(Modifier.fillMaxWidth().clickable(enabled = !flow.locked, role = Role.Button,
                onClickLabel = if (open) "Collapse" else "Expand") { flow.open(Panel.Stash, if (open) null else item.id) }
                .semantics { stateDescription = if (open) "Expanded" else "Collapsed" }
                .heightIn(min = 60.dp).padding(start = 14.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!open && first != null) Thumbnail(files.first(), images, Modifier.size(56.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val text = if (open) messageText(item.content) else item.text
                    Text(text.ifBlank { first?.filename.orEmpty() }, style = MaterialTheme.typography.bodyLarge,
                        maxLines = if (open) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
                    if (!open && summary.isNotEmpty()) Text(summary, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                }
                Icon(painterResource(R.drawable.ic_expand_more), null, Modifier.size(20.dp).rotate(if (open) 180f else 0f), colors.onSurfaceVariant)
            }
            if (open) {
                if (files.isNotEmpty()) Previews(files, item, images)
                if (flow.failed == Write.Release || flow.failed == Write.Delete) {
                    Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        ErrorLabel(checkNotNull(flow.error), Modifier.weight(1f))
                        if (flow.failed == Write.Release) TextButton({ flow.release(item, flow.releaseMode) }) { Text("Retry") }
                    }
                }
                SavedActions(item, flow)
            }
        }
    }
}

@Composable
private fun SavedActions(item: QueuedMessage, flow: StashFlow) {
    var confirm by remember { mutableStateOf(false) }
    val enabled = !flow.locked
    val busy = flow.sample.busy
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 8.dp).padding(bottom = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
        Row {
            IconButton({ flow.startEdit(item) }, enabled = enabled) {
                Icon(painterResource(R.drawable.ic_edit), "Edit stashed message")
            }
            IconButton({ confirm = true }, enabled = enabled) {
                Icon(painterResource(R.drawable.ic_delete), "Delete stashed message", tint = if (enabled) MaterialTheme.colorScheme.error else LocalContentColor.current)
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (busy) FilledTonalButton({ flow.release(item, Delivery.Queue) }, enabled = enabled, contentPadding = PaddingValues(12.dp)) {
                Icon(painterResource(R.drawable.ic_schedule), null, Modifier.size(18.dp))
                val pending = flow.pending == Write.Release && flow.releaseMode == Delivery.Queue
                Text(if (pending) "Queueing…" else "Queue", Modifier.padding(start = 6.dp))
            }
            Button({ flow.release(item, Delivery.Steer) }, enabled = enabled, contentPadding = PaddingValues(12.dp)) {
                Icon(painterResource(R.drawable.ic_arrow_upward), null, Modifier.size(18.dp))
                val pending = flow.pending == Write.Release && flow.releaseMode == Delivery.Steer
                Text(if (pending) "Sending…" else if (busy) "Steer" else "Send now", Modifier.padding(start = 6.dp))
            }
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Delete stashed message?") },
        text = { Text("This removes the message and its attachments from the stash.") },
        confirmButton = { TextButton({ confirm = false; flow.delete(item) }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton({ confirm = false }) { Text("Cancel") } },
    )
}

@Composable
private fun Previews(files: List<String>, item: QueuedMessage, images: BlobImages) {
    var audio by remember { mutableStateOf<ContentBlock.Attachment?>(null) }
    var gallery by remember { mutableStateOf<OpenedGallery?>(null) }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
        items(files, key = { it }, contentType = { "preview" }) { id ->
            val file = Fixture.of(id)
            Box(Modifier.clip(MaterialTheme.shapes.medium).clickable(role = Role.Button) {
                if (file == Fixture.Audio) audio = audioFiles(item.content).first { it.blobId == id }
                else {
                    val entries = galleryItems(item.content)
                    gallery = OpenedGallery(entries, entries.indexOfFirst { it.id == id }, preview = true)
                }
            }.semantics { contentDescription = "Preview ${file.filename}" }) {
                Thumbnail(id, images, Modifier.size(128.dp, 88.dp))
                if (file == Fixture.Audio) Text("0:08", Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp),
                    style = MaterialTheme.typography.labelSmall)
            }
        }
    }
    audio?.let { Dialog({ audio = null }) { AudioCard(it, images, preview = true) } }
    gallery?.let { GalleryViewer(it, images) { gallery = null } }
}

@Composable
private fun Thumbnail(id: String, images: BlobImages, modifier: Modifier) {
    Box(modifier.clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center) {
        when (Fixture.of(id)) {
            Fixture.Audio -> Icon(painterResource(R.drawable.ic_audio), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Fixture.Video -> VideoThumbnail(videoFrame(id, images), Modifier.matchParentSize(), small = true)
            else -> {
                val bitmap by produceState<ImageBitmap?>(null, id) { value = images.load(id, 400, 400) }
                bitmap?.let { Image(it, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop) }
            }
        }
    }
}
