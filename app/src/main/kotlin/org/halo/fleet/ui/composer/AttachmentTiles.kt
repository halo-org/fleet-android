package org.halo.fleet.ui.composer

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
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import androidx.core.net.toUri
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.halo.fleet.R
import org.halo.fleet.ui.itemMotion
import org.halo.fleet.ui.conversation.BlobImages

/**
 * A draft's images as a row of rounded thumbnails, each with a remove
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
    // The corner's remove button reaches past the thumbnail, into the room kept above and beside it.
    Box(modifier.padding(top = CORNER_ROOM, end = CORNER_ROOM)) {
        Box(
            Modifier
                .size(TILE_SIZE)
                .clip(shape)
                .background(colors.surfaceContainerHighest)
                .semantics(mergeDescendants = true) { if (state != null) stateDescription = state },
            contentAlignment = Alignment.Center,
        ) {
            Preview(attachment, images)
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
