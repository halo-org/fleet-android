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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import org.halo.fleet.R

/**
 * The images the viewer pages through, by blob ID, opened at [start].
 * Each tap opens them anew, so it is not a data class: a viewer still
 * closing is not taken for it and reopened at the page it was left on.
 */
@Immutable
class OpenedImages(val ids: List<String>, val start: Int, val link: Boolean = false)

/**
 * Images that came together, as in one message: a lone image in its own
 * proportions, or several as one collage, cut to [shape]. Tapping one
 * opens them all with [onOpen], at the one tapped.
 */
@Composable
fun ImageGroup(ids: List<String>, images: BlobImages, shape: Shape, onOpen: (OpenedImages) -> Unit, modifier: Modifier = Modifier) {
    when (ids.size) {
        0 -> Unit
        1 -> LoneImage(ids[0], images, shape, onClick = { onOpen(OpenedImages(ids, 0)) }, modifier)
        else -> Collage(ids, images, shape, onOpen, modifier)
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
 * Two images side by side, three as one large beside two small, and four
 * or more in a grid of four whose last counts the images it leaves out.
 * Each tile is cropped to fill its place.
 */
@Composable
private fun Collage(ids: List<String>, images: BlobImages, shape: Shape, onOpen: (OpenedImages) -> Unit, modifier: Modifier) {
    val open = { index: Int -> onOpen(OpenedImages(ids, index)) }
    val half = (COLLAGE_WIDTH - GAP) / 2
    Column(
        modifier.widthIn(max = COLLAGE_WIDTH).fillMaxWidth().clip(shape),
        verticalArrangement = Arrangement.spacedBy(GAP),
    ) {
        when (ids.size) {
            2 -> Row(horizontalArrangement = Arrangement.spacedBy(GAP)) {
                for (index in 0..1) CollageTile(ids, index, images, half, PAIR_HEIGHT, open, Modifier.weight(1f))
            }
            3 -> Row(Modifier.height(TRIO_HEIGHT), horizontalArrangement = Arrangement.spacedBy(GAP)) {
                val wide = (COLLAGE_WIDTH - GAP) * 3 / 5
                CollageTile(ids, 0, images, wide, TRIO_HEIGHT, open, Modifier.weight(3f))
                Column(Modifier.weight(2f), verticalArrangement = Arrangement.spacedBy(GAP)) {
                    val small = (TRIO_HEIGHT - GAP) / 2
                    for (index in 1..2) CollageTile(ids, index, images, COLLAGE_WIDTH - GAP - wide, small, open)
                }
            }
            else -> for (row in 0..1) {
                Row(horizontalArrangement = Arrangement.spacedBy(GAP)) {
                    for (index in row * 2..row * 2 + 1) CollageTile(ids, index, images, half, half, open, Modifier.weight(1f))
                }
            }
        }
    }
}

/**
 * Image [index] of [ids] in a collage, about [width] by [height], with the
 * inner corners of a tile among others. The last of a full grid covers the
 * images that do not fit with how many there are.
 */
@Composable
private fun CollageTile(
    ids: List<String>,
    index: Int,
    images: BlobImages,
    width: Dp,
    height: Dp,
    onOpen: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val image = loadedImage(ids[index], images, with(density) { width.roundToPx() }, with(density) { height.roundToPx() }, Fit.Cover)
    val more = if (index == GRID_TILES - 1) ids.size - GRID_TILES else 0
    val label = if (more > 0) {
        pluralStringResource(R.plurals.image_position_more, more, index + 1, ids.size, more)
    } else {
        stringResource(R.string.image_position, index + 1, ids.size)
    }
    val unavailable = stringResource(R.string.image_unavailable)
    Box(
        modifier
            .height(height)
            .fillMaxWidth()
            .clip(TileShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(onClickLabel = stringResource(R.string.open_image), role = Role.Image) { onOpen(index) }
            .semantics {
                contentDescription = label
                if (image == Loaded.Failed) stateDescription = unavailable
            },
        contentAlignment = Alignment.Center,
    ) {
        when (image) {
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
            Box(Modifier.matchParentSize().background(MORE_SCRIM), contentAlignment = Alignment.Center) {
                Text("+$more", color = Color.White, style = MaterialTheme.typography.headlineSmall)
            }
        }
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
