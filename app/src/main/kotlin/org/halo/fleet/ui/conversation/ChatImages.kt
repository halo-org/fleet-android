package org.halo.fleet.ui.conversation

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSerializable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import org.halo.fleet.R
import java.util.UUID

/** A fresh key per tap, stable across rotation, so a closing viewer cannot reclaim a new tap. */
@Immutable
@Serializable
class OpenedGallery(val items: List<GalleryItem>, val start: Int, val link: Boolean = false, val preview: Boolean = false) {
    val key: String = UUID.randomUUID().toString()
}

@Composable
internal fun rememberGallery() = rememberSerializable { mutableStateOf<OpenedGallery?>(null) }

/** One image or video, or a collage opening at the tile tapped. */
@Composable
internal fun Gallery(items: List<GalleryItem>, images: BlobImages, shape: Shape, onOpen: (OpenedGallery) -> Unit) {
    when (items.size) {
        0 -> Unit
        1 -> {
            val item = items.single()
            val open = { onOpen(OpenedGallery(items, 0)) }
            if (item.video != null) LoneVideo(item.video, images, shape, open)
            else LoneImage(item.id, images, shape, onClick = open)
        }
        else -> Collage(items, images, shape, onOpen)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun LoneImage(
    id: String,
    images: BlobImages,
    shape: Shape,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    alt: String? = null,
    maxWidth: Dp = LONE_WIDTH,
    maxHeight: Dp = LONE_HEIGHT,
) {
    val density = LocalDensity.current
    val width = with(density) { maxWidth.roundToPx() }
    val height = with(density) { maxHeight.roundToPx() }
    val description = alt ?: stringResource(R.string.attached_image)
    when (val image = loadedImage(id, images, width, height, Fit.Within)) {
        is Loaded.Image -> Image(
            rememberShownPainter(image.image),
            contentDescription = description,
            modifier = modifier
                .sizeIn(maxWidth = maxWidth, maxHeight = maxHeight)
                .clip(shape)
                .clickable(onClickLabel = stringResource(R.string.open_image), role = Role.Image, onClick = onClick),
            contentScale = ContentScale.Inside,
        )
        // The placeholder holds room for the image while it loads.
        Loaded.Waiting -> Box(
            modifier
                .size(PLACEHOLDER_WIDTH, PLACEHOLDER_HEIGHT)
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            LoadingIndicator(Modifier.size(40.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Loaded.Failed -> if (alt != null) {
            Text(
                "$alt (${stringResource(R.string.image_unavailable)})",
                modifier = modifier,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else Column(
            modifier
                .size(PLACEHOLDER_WIDTH, PLACEHOLDER_HEIGHT)
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                painterResource(R.drawable.ic_error),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(24.dp),
            )
            Text(
                stringResource(R.string.image_unavailable),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/**
 * Two tiles side by side, three as one large beside two small, and four
 * or more in a grid of four whose last counts the items it leaves out.
 * Each tile is cropped to fill its place.
 */
@Composable
private fun Collage(items: List<GalleryItem>, images: BlobImages, shape: Shape, onOpen: (OpenedGallery) -> Unit) {
    val open = { index: Int -> onOpen(OpenedGallery(items, index)) }
    val half = (COLLAGE_WIDTH - GAP) / 2
    Column(
        Modifier.widthIn(max = COLLAGE_WIDTH).fillMaxWidth().clip(shape),
        verticalArrangement = Arrangement.spacedBy(GAP),
    ) {
        when (items.size) {
            2 -> Row(horizontalArrangement = Arrangement.spacedBy(GAP)) {
                for (index in 0..1) CollageTile(items, index, images, half, PAIR_HEIGHT, open, Modifier.weight(1f))
            }
            3 -> Row(Modifier.height(TRIO_HEIGHT), horizontalArrangement = Arrangement.spacedBy(GAP)) {
                val wide = (COLLAGE_WIDTH - GAP) * 3 / 5
                CollageTile(items, 0, images, wide, TRIO_HEIGHT, open, Modifier.weight(3f))
                Column(Modifier.weight(2f), verticalArrangement = Arrangement.spacedBy(GAP)) {
                    val small = (TRIO_HEIGHT - GAP) / 2
                    for (index in 1..2) CollageTile(items, index, images, COLLAGE_WIDTH - GAP - wide, small, open)
                }
            }
            else -> for (row in 0..1) {
                Row(horizontalArrangement = Arrangement.spacedBy(GAP)) {
                    for (index in row * 2..row * 2 + 1) CollageTile(items, index, images, half, half, open, Modifier.weight(1f))
                }
            }
        }
    }
}

/** Tile [index] cropped to [width] by [height]. The fourth tile counts any items beyond the grid. */
@Composable
private fun CollageTile(
    items: List<GalleryItem>,
    index: Int,
    images: BlobImages,
    width: Dp,
    height: Dp,
    onOpen: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val item = items[index]
    val video = item.video
    val density = LocalDensity.current
    val image = if (video == null) {
        loadedImage(item.id, images, with(density) { width.roundToPx() }, with(density) { height.roundToPx() }, Fit.Cover)
    } else null
    val more = if (index == GRID_TILES - 1) items.size - GRID_TILES else 0
    val position = stringResource(if (video == null) R.string.image_position else R.string.video_position, index + 1, items.size)
    val label = if (more > 0) pluralStringResource(R.plurals.gallery_more, more, position, more) else position
    val unavailable = stringResource(R.string.image_unavailable)
    val action = if (video == null) stringResource(R.string.open_image)
    else stringResource(R.string.play_media, video.name ?: stringResource(R.string.video_file))
    Box(
        modifier
            .height(height)
            .fillMaxWidth()
            .clip(TileShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(onClickLabel = action, role = if (video == null) Role.Image else Role.Button) { onOpen(index) }
            .semantics {
                contentDescription = label
                if (image == Loaded.Failed) stateDescription = unavailable
            },
        contentAlignment = Alignment.Center,
    ) {
        when (image) {
            null -> VideoThumbnail(videoFrame(item.id, images), Modifier.matchParentSize(), small = height < 120.dp)
            is Loaded.Image -> Image(
                rememberShownPainter(image.image),
                contentDescription = null,
                modifier = Modifier.matchParentSize(),
                contentScale = ContentScale.Crop,
            )
            Loaded.Waiting -> Unit
            Loaded.Failed -> Icon(
                painterResource(R.drawable.ic_error),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(24.dp),
            )
        }
        if (more > 0) {
            // Leave a video's play button visible and centered.
            if (video != null) {
                Text(
                    "+$more", color = Color.White, style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).background(MORE_SCRIM, CircleShape).padding(horizontal = 8.dp),
                )
            } else Box(Modifier.matchParentSize().background(MORE_SCRIM), contentAlignment = Alignment.Center) {
                Text("+$more", color = Color.White, style = MaterialTheme.typography.headlineSmall)
            }
        }
    }
}

/** A missing or unsupported frame must not prevent playback. */
@Composable
internal fun videoFrame(id: String, images: BlobImages): ImageBitmap? {
    val frame = remember(images, id) { mutableStateOf(images.cachedVideoFrame(id)) }
    LaunchedEffect(frame) {
        if (frame.value != null) return@LaunchedEffect
        frame.value = images.videoFrame(id)
    }
    return frame.value
}

@Composable
internal fun VideoThumbnail(
    frame: ImageBitmap?,
    modifier: Modifier,
    small: Boolean = false,
    showPlay: Boolean = true,
    scale: ContentScale = ContentScale.Crop,
) {
    Box(modifier, contentAlignment = Alignment.Center) {
        if (frame != null) Image(frame, null, Modifier.matchParentSize(), contentScale = scale)
        if (showPlay) Icon(
            painterResource(R.drawable.ic_play), contentDescription = null, tint = Color.White,
            modifier = Modifier.size(if (small) 34.dp else 48.dp).background(Color.Black.copy(alpha = 0.60f), CircleShape)
                .padding(if (small) 6.dp else 9.dp),
        )
    }
}

internal sealed interface Loaded {
    data object Waiting : Loaded
    data object Failed : Loaded
    class Image(val image: ShownImage) : Loaded
}

/** Image [id] decoded for [width] by [height] pixels with [fit], loaded when first shown. */
@Composable
internal fun loadedImage(id: String, images: BlobImages, width: Int, height: Int, fit: Fit): Loaded {
    // Keyed as a whole, so that another image in the same place never shows this one's.
    val state = remember(images, id, width, height, fit) {
        mutableStateOf(images.cached(id, width, height, fit)?.let { Loaded.Image(ShownImage.Still(it)) } ?: Loaded.Waiting)
    }
    LaunchedEffect(state) {
        if (state.value is Loaded.Image) return@LaunchedEffect
        state.value = try {
            Loaded.Image(images.loadShown(id, width, height, fit))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            Loaded.Failed
        }
    }
    return state.value
}

private val LONE_WIDTH = 220.dp
private val LONE_HEIGHT = 260.dp
private val PLACEHOLDER_WIDTH = 160.dp
private val PLACEHOLDER_HEIGHT = 120.dp
private val COLLAGE_WIDTH = 264.dp
private val GAP = 2.dp
private val PAIR_HEIGHT = 176.dp
private val TRIO_HEIGHT = 200.dp
private const val GRID_TILES = 4
private val TileShape = RoundedCornerShape(4.dp)
private val MORE_SCRIM = Color.Black.copy(alpha = 0.5f)
