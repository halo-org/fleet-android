package org.halo.fleet.ui.composer

import android.media.MediaMetadataRetriever
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSerializable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.net.toUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.halo.fleet.R
import org.halo.fleet.api.AttachmentLimits
import org.halo.fleet.sync.ContentBlock
import org.halo.fleet.ui.conversation.AudioCard
import org.halo.fleet.ui.conversation.BlobImages
import org.halo.fleet.ui.conversation.GalleryItem
import org.halo.fleet.ui.conversation.GalleryViewer
import org.halo.fleet.ui.conversation.OpenedGallery
import org.halo.fleet.ui.conversation.VideoThumbnail
import org.halo.fleet.ui.conversation.mediaTime
import org.halo.fleet.ui.conversation.videoFrame
import org.halo.fleet.ui.itemMotion
import kotlin.math.roundToInt

/**
 * A draft's attachments as a row of rounded thumbnails, each with a remove
 * button on its corner. An upload shows its progress over the thumbnail,
 * and a failed one an error mark that retries it, with the error in words
 * below the row. While sending, the tiles cannot be used.
 */
@Composable
fun AttachmentTiles(
    attachments: List<Attachment>,
    images: BlobImages,
    enabled: Boolean,
    onRetry: (Attachment) -> Unit,
    onRemove: (Attachment) -> Unit,
    modifier: Modifier = Modifier,
) {
    val failures = attachments.mapNotNull { (it.status as? AttachmentStatus.Failed)?.message }.distinct()
    Column(modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
        LazyRow(contentPadding = PaddingValues(start = 12.dp, end = 4.dp)) {
            items(attachments, key = { it.key }, contentType = { "attachment" }) { attachment ->
                AttachmentTile(attachment, images, enabled, onRetry, onRemove, Modifier.itemMotion(this))
            }
        }
        if (failures.isNotEmpty()) {
            Text(
                failures.joinToString(" "),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.error,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AttachmentTile(
    attachment: Attachment,
    images: BlobImages,
    enabled: Boolean,
    onRetry: (Attachment) -> Unit,
    onRemove: (Attachment) -> Unit,
    modifier: Modifier,
) {
    val status = attachment.status
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.large
    val retry = stringResource(R.string.retry)
    val progress = (status as? AttachmentStatus.Uploading)?.progress ?: 0f
    val state = when (status) {
        AttachmentStatus.Queued, is AttachmentStatus.Uploading -> stringResource(R.string.uploading_percent, (progress * 100).roundToInt())
        is AttachmentStatus.Failed -> status.message
        is AttachmentStatus.Ready -> null
    }
    val type = attachment.mediaType
    val media = type in AttachmentLimits.media
    val video = type == "video/mp4"
    var open by rememberSaveable { mutableStateOf(false) }
    if (open && status is AttachmentStatus.Ready) {
        if (media && !video) {
            Dialog(onDismissRequest = { open = false }) {
                AudioCard(ContentBlock.Attachment(status.blobId, checkNotNull(type), attachment.name), images, preview = true)
            }
        } else {
            val gallery = rememberSerializable(status.blobId, serializer = OpenedGallery.serializer()) {
                val clip = if (video) ContentBlock.Attachment(status.blobId, type, attachment.name) else null
                OpenedGallery(listOf(GalleryItem(status.blobId, clip)), 0, preview = true)
            }
            GalleryViewer(gallery, images) { open = false }
        }
    }
    // The corner's remove button reaches past the thumbnail, into the room kept above and beside it.
    Box(modifier.padding(top = CORNER_ROOM, end = CORNER_ROOM)) {
        Box(
            Modifier
                .size(width = if (media) 132.dp else TILE_SIZE, height = TILE_SIZE)
                .clip(shape)
                .then(if (status is AttachmentStatus.Ready) Modifier.clickable(enabled = enabled, role = Role.Button) { open = true } else Modifier)
                .background(colors.surfaceContainerHighest)
                .semantics(mergeDescendants = true) { if (state != null) stateDescription = state },
            contentAlignment = Alignment.Center,
        ) {
            if (media) MediaPreview(attachment, images) else Preview(attachment, images)
            when (status) {
                AttachmentStatus.Queued, is AttachmentStatus.Uploading -> Box(
                    Modifier.matchParentSize().background(colors.surfaceContainerHighest.copy(alpha = SCRIM)),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.size(40.dp),
                        trackColor = colors.surfaceContainerLowest,
                        strokeWidth = 4.dp,
                    )
                    Text(
                        "${(progress * 100).roundToInt()}%",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurface,
                        modifier = Modifier.clearAndSetSemantics {},
                    )
                }
                is AttachmentStatus.Failed -> Box(
                    Modifier
                        .matchParentSize()
                        .background(colors.errorContainer.copy(alpha = SCRIM))
                        .clickable(enabled = enabled, role = Role.Button, onClickLabel = retry) { onRetry(attachment) }
                        .semantics { contentDescription = retry },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.size(36.dp).background(colors.error, CircleShape), contentAlignment = Alignment.Center) {
                        Icon(painterResource(R.drawable.ic_refresh), contentDescription = null, tint = colors.onError, modifier = Modifier.size(20.dp))
                    }
                }
                is AttachmentStatus.Ready -> Unit
            }
        }
        val removeLabel = stringResource(R.string.remove_attachment, attachment.name)
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .offset(x = CORNER_ROOM, y = -CORNER_ROOM)
                .size(REMOVE_TARGET)
                .clip(CircleShape)
                .clickable(enabled = enabled, role = Role.Button) { onRemove(attachment) }
                .semantics { contentDescription = removeLabel },
            contentAlignment = Alignment.TopEnd,
        ) {
            // A ring of the composer's own color sets it apart from the thumbnail under it.
            Box(
                Modifier
                    .padding(4.dp)
                    .size(22.dp)
                    .background(colors.surfaceContainerHighest, CircleShape)
                    .border(2.dp, colors.surfaceContainerHigh, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_close),
                    contentDescription = null,
                    tint = if (enabled) colors.onSurface else colors.onSurface.copy(alpha = 0.38f),
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

/** Prefer the picked file. A restored draft can use the same bounded poster read as chat. */
@Composable
private fun MediaPreview(attachment: Attachment, images: BlobImages) {
    val context = LocalContext.current
    val video = attachment.mediaType == "video/mp4"
    val uri = attachment.source?.toUri()
    val pixels = with(LocalDensity.current) { 132.dp.roundToPx() }
    var local by remember(uri, pixels) { mutableStateOf<ImageBitmap?>(null) }
    var duration by remember(uri) { mutableStateOf<String?>(null) }
    var checked by remember(uri, pixels) { mutableStateOf(uri == null) }
    LaunchedEffect(uri, pixels) {
        if (uri != null) {
            withContext(Dispatchers.IO) {
                runCatching {
                    MediaMetadataRetriever().use { reader ->
                        reader.setDataSource(context, uri)
                        duration = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.let(::mediaTime)
                        if (video) {
                            local = reader.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, pixels, pixels)?.asImageBitmap()
                        }
                    }
                }
            }
            checked = true
        }
    }
    if (video) {
        val frame = local ?: if (checked) attachment.blobId?.let { videoFrame(it, images) } else null
        val ready = attachment.status is AttachmentStatus.Ready
        val label = if (ready) stringResource(R.string.play_media, attachment.name) else attachment.name
        val description = duration?.let { "$label, $it" } ?: label
        Box(Modifier.size(132.dp, TILE_SIZE).semantics { contentDescription = description }) {
            VideoThumbnail(frame, Modifier.matchParentSize(), small = true, showPlay = ready)
            if (ready && frame == null) {
                Text(
                    attachment.name, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(horizontal = 8.dp).clearAndSetSemantics {},
                )
            } else if (ready && LocalDensity.current.fontScale <= 1.3f) duration?.let {
                Text(
                    it, style = MaterialTheme.typography.labelSmall, color = Color.White, maxLines = 1,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(5.dp).clearAndSetSemantics {}
                        .background(Color.Black.copy(alpha = 0.6f), CircleShape).padding(horizontal = 6.dp),
                )
            }
        }
        return
    }
    val background = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.9f)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(
            painterResource(R.drawable.ic_audio),
            contentDescription = stringResource(R.string.audio_file),
            modifier = Modifier.background(background, CircleShape).padding(4.dp).size(20.dp),
        )
        Text(
            if (duration == null) attachment.name else "$duration · ${attachment.name}",
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.background(background, CircleShape).padding(horizontal = 8.dp),
        )
    }
}

/** The picked file's thumbnail, or Fleet's copy for an image restored from a draft. */
@Composable
private fun Preview(attachment: Attachment, images: BlobImages) {
    val context = LocalContext.current
    val pixels = with(LocalDensity.current) { TILE_SIZE.roundToPx() }
    val source = attachment.source
    val blob = attachment.blobId
    val bitmap = produceState<ImageBitmap?>(null, source, blob) {
        value = try {
            when {
                source != null -> withContext(Dispatchers.IO) {
                    context.contentResolver.loadThumbnail(source.toUri(), Size(pixels, pixels), null).asImageBitmap()
                }
                blob != null -> images.load(blob, pixels, pixels)
                else -> null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }.value
    if (bitmap != null) {
        Image(
            bitmap,
            contentDescription = attachment.name,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(TILE_SIZE),
        )
    } else {
        Icon(
            painterResource(R.drawable.ic_add_photo),
            contentDescription = attachment.name,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(24.dp),
        )
    }
}

private val TILE_SIZE = 72.dp
private val REMOVE_TARGET = 48.dp
/** How far the remove button's touch target reaches past the thumbnail's corner. */
private val CORNER_ROOM = 12.dp
private const val SCRIM = 0.72f
