package org.halo.fleet.ui.composer

import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.halo.fleet.R
import org.halo.fleet.ui.conversation.BlobImages
import kotlin.math.roundToInt

/**
 * A draft's images as a row of tiles: a preview, then “Uploading N%”, the
 * error with **Retry**, or the image's name, and a remove button. While
 * sending, the tiles cannot be used.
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
    LazyRow(
        modifier.semantics { liveRegion = LiveRegionMode.Polite },
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(attachments, key = { it.key }) { attachment ->
            AttachmentTile(attachment, images, enabled, onRetry, onRemove, Modifier.animateItem())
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
    Surface(
        modifier = modifier.width(TILE_WIDTH).height(TILE_HEIGHT),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
    ) {
        Row(Modifier.padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Preview(attachment, images)
            Column(Modifier.weight(1f).padding(start = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                when (status) {
                    AttachmentStatus.Queued, is AttachmentStatus.Uploading -> {
                        val progress = (status as? AttachmentStatus.Uploading)?.progress ?: 0f
                        StatusText(stringResource(R.string.uploading_percent, (progress * 100).roundToInt()))
                        LinearWavyProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                    }
                    is AttachmentStatus.Failed -> StatusText(status.message, error = true)
                    is AttachmentStatus.Ready -> StatusText(attachment.name)
                }
            }
            if (status is AttachmentStatus.Failed) {
                IconButton(onClick = { onRetry(attachment) }, enabled = enabled) {
                    Icon(painterResource(R.drawable.ic_refresh), contentDescription = stringResource(R.string.retry), modifier = Modifier.size(20.dp))
                }
            }
            IconButton(onClick = { onRemove(attachment) }, enabled = enabled) {
                Icon(
                    painterResource(R.drawable.ic_close),
                    contentDescription = stringResource(R.string.remove_attachment, attachment.name),
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun StatusText(text: String, error: Boolean = false) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

/** The picked file's thumbnail, or Fleet's copy for an image restored from a draft. */
@Composable
private fun Preview(attachment: Attachment, images: BlobImages) {
    val context = LocalContext.current
    val pixels = with(LocalDensity.current) { PREVIEW_SIZE.roundToPx() }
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
    val shape = RoundedCornerShape(12.dp)
    if (bitmap != null) {
        Image(
            bitmap,
            contentDescription = attachment.name,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(PREVIEW_SIZE).clip(shape),
        )
    } else {
        Box(
            Modifier.size(PREVIEW_SIZE).clip(shape).background(MaterialTheme.colorScheme.surfaceContainerLow),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(if (attachment.status is AttachmentStatus.Failed) R.drawable.ic_error else R.drawable.ic_add_photo),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

private val TILE_WIDTH = 224.dp
private val TILE_HEIGHT = 64.dp
private val PREVIEW_SIZE = 52.dp
