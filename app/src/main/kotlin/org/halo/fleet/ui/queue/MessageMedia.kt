package org.halo.fleet.ui.queue

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.CancellationException
import org.halo.fleet.R
import org.halo.fleet.api.isBlobId
import org.halo.fleet.sync.ContentBlock
import org.halo.fleet.ui.conversation.AudioCard
import org.halo.fleet.ui.conversation.BlobImages
import org.halo.fleet.ui.conversation.GalleryItem
import org.halo.fleet.ui.conversation.GalleryViewer
import org.halo.fleet.ui.conversation.OpenedGallery
import org.halo.fleet.ui.conversation.VideoThumbnail
import org.halo.fleet.ui.conversation.isMedia
import org.halo.fleet.ui.conversation.videoFrame

/** Preserve the order of mixed attachments. Like chat, preview each blob once. */
internal class MessageMedia(val id: String, private val file: ContentBlock.Attachment?) {
    val video = file?.mediaType == "video/mp4"
    val audio = file?.takeIf { it.mediaType.startsWith("audio/") }
    val galleryItem = if (audio == null) GalleryItem(id, file.takeIf { video }) else null
    val label = when {
        video -> R.string.video_file
        audio != null -> R.string.audio_file
        else -> R.string.image_label
    }
    val name get() = file?.name
}

internal fun messageMedia(content: List<ContentBlock>) = content.mapNotNull { block ->
    when {
        block is ContentBlock.Image -> MessageMedia(block.blobId, null)
        block is ContentBlock.Attachment && block.isMedia -> MessageMedia(block.blobId, block)
        else -> null
    }
}.filter { isBlobId(it.id) }.distinctBy { it.id }

@Composable
internal fun Previews(files: List<MessageMedia>, images: BlobImages) {
    var opened by remember(files) { mutableStateOf<MessageMedia?>(null) }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
        items(files, key = { it.id }, contentType = { "preview" }) { file ->
            val description = stringResource(R.string.preview_attachment, file.name ?: stringResource(file.label))
            Thumbnail(file, images, Modifier.size(128.dp, 88.dp).clip(MaterialTheme.shapes.medium)
                .clickable(role = Role.Button) { opened = file }.semantics { contentDescription = description })
        }
    }
    val file = opened ?: return
    if (file.audio != null) {
        Dialog({ opened = null }) { AudioCard(file.audio, images, preview = true) }
    } else {
        val gallery = remember(files, file) {
            val entries = files.mapNotNull { it.galleryItem }
            OpenedGallery(entries, entries.indexOfFirst { it.id == file.id }, preview = true)
        }
        GalleryViewer(gallery, images) { opened = null }
    }
}

@Composable
internal fun Thumbnail(file: MessageMedia, images: BlobImages, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Box(modifier.clip(MaterialTheme.shapes.medium).background(colors.surfaceContainerHighest), contentAlignment = Alignment.Center) {
        when {
            file.audio != null -> Icon(painterResource(R.drawable.ic_audio), null, tint = colors.onSurfaceVariant)
            file.video -> VideoThumbnail(videoFrame(file.id, images), Modifier.matchParentSize(), small = true)
            else -> {
                var bitmap by remember(file.id, images) { mutableStateOf<ImageBitmap?>(images.cached(file.id, 400, 400)) }
                LaunchedEffect(file.id, images) {
                    if (bitmap == null) {
                        try {
                            bitmap = images.load(file.id, 400, 400)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            // Keep the placeholder and allow opening the viewer to retry.
                        }
                    }
                }
                val loaded = bitmap
                if (loaded == null) Icon(painterResource(R.drawable.ic_add_photo), null, tint = colors.onSurfaceVariant)
                else Image(loaded, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
            }
        }
    }
}
