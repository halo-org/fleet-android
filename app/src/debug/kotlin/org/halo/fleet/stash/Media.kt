package org.halo.fleet.stash

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import org.halo.fleet.R
import org.halo.fleet.sync.ContentBlock
import org.halo.fleet.ui.conversation.*
import org.halo.fleet.ui.queue.QueuedMessage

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
internal fun Previews(files: List<String>, item: QueuedMessage, images: BlobImages) {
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
internal fun Thumbnail(id: String, images: BlobImages, modifier: Modifier) {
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
