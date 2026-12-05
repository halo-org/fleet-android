package org.halo.fleet.ui.conversation

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import org.halo.fleet.R

/** An image in a message, loaded when it is first shown. Tapping it opens [onOpen]. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun BlobImage(id: String, images: BlobImages, onOpen: (String) -> Unit, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val width = with(density) { MAX_WIDTH.roundToPx() }
    val height = with(density) { MAX_HEIGHT.roundToPx() }
    val image = loadedImage(id, images, width, height)
    val description = stringResource(R.string.attached_image)
    val shape = MaterialTheme.shapes.large
    when (image) {
        is Loaded.Image -> Image(
            rememberShownPainter(image.image),
            contentDescription = description,
            modifier = modifier
                .sizeIn(maxWidth = MAX_WIDTH, maxHeight = MAX_HEIGHT)
                .clip(shape)
                .clickable(role = Role.Image) { onOpen(id) },
            contentScale = ContentScale.Fit,
        )
        // The placeholder holds the image's room while it loads, so nothing jumps.
        Loaded.Waiting -> Box(
            modifier
                .size(PLACEHOLDER_WIDTH, PLACEHOLDER_HEIGHT)
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            LoadingIndicator(Modifier.size(40.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Loaded.Failed -> Column(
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
 * An image full screen, over everything else. It zooms with a pinch or a
 * double tap, and back closes it, following the predictive back gesture.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ImageViewer(id: String, images: BlobImages, onClose: () -> Unit) {
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        var back by remember { mutableFloatStateOf(0f) }
        PredictiveBackHandler { progress ->
            try {
                progress.collect { back = it.progress }
                onClose()
            } catch (e: CancellationException) {
                back = 0f
                throw e
            }
        }
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val scale = 1f - back * 0.1f
                    scaleX = scale
                    scaleY = scale
                    alpha = 1f - back * 0.4f
                }
                .background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            // Twice the screen keeps detail when zoomed in, within what one bitmap should hold.
            val width = (constraints.maxWidth * 2).coerceAtMost(MAX_VIEWER_PIXELS)
            val height = (constraints.maxHeight * 2).coerceAtMost(MAX_VIEWER_PIXELS)
            when (val image = loadedImage(id, images, width, height)) {
                is Loaded.Image -> ZoomableImage(rememberShownPainter(image.image), stringResource(R.string.attached_image))
                Loaded.Waiting -> LoadingIndicator(color = Color.White)
                Loaded.Failed -> Text(stringResource(R.string.image_unavailable), color = Color.White)
            }
            IconButton(
                onClick = onClose,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(8.dp),
                colors = IconButtonDefaults.iconButtonColors(contentColor = Color.White),
            ) {
                Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.close_image))
            }
        }
    }
}

/**
 * An image that zooms around the fingers that pinch it, or around a double
 * tap, and pans while zoomed without leaving its edges behind.
 */
@Composable
private fun ZoomableImage(painter: Painter, description: String) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    Image(
        painter,
        contentDescription = description,
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures(
                    onDoubleTap = { tap ->
                        if (scale > 1f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            val center = Offset(size.width / 2f, size.height / 2f)
                            scale = DOUBLE_TAP_ZOOM
                            offset = zoomedOffset(Offset.Zero, 1f, DOUBLE_TAP_ZOOM, tap - center, Offset.Zero, size.width, size.height)
                        }
                    },
                )
            }
            .pointerInput(Unit) {
                detectTransformGestures { centroid, pan, zoom, _ ->
                    val zoomed = (scale * zoom).coerceIn(1f, MAX_ZOOM)
                    val center = Offset(size.width / 2f, size.height / 2f)
                    offset = zoomedOffset(offset, scale, zoomed, centroid - center, pan, size.width, size.height)
                    scale = zoomed
                }
            }
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y
            },
        contentScale = ContentScale.Fit,
    )
}

/**
 * Where a view [width] by [height] pixels, scaled about its center, moves
 * when its scale goes from [before] to [after] and the fingers' centroid
 * [focus], measured from the center, moves by [pan]: the point under the
 * fingers stays under them, and the view still covers its own bounds.
 */
internal fun zoomedOffset(offset: Offset, before: Float, after: Float, focus: Offset, pan: Offset, width: Int, height: Int): Offset {
    if (after <= 1f) return Offset.Zero
    val moved = focus + pan - (focus - offset) * (after / before)
    val maxX = width * (after - 1f) / 2f
    val maxY = height * (after - 1f) / 2f
    return Offset(moved.x.coerceIn(-maxX, maxX), moved.y.coerceIn(-maxY, maxY))
}

private sealed interface Loaded {
    data object Waiting : Loaded
    data object Failed : Loaded
    class Image(val image: ShownImage) : Loaded
}

@Composable
private fun loadedImage(id: String, images: BlobImages, width: Int, height: Int): Loaded {
    val initial = images.cached(id, width, height)?.let { Loaded.Image(ShownImage.Still(it)) } ?: Loaded.Waiting
    val state by produceState(initial, id, images, width, height) {
        if (value is Loaded.Image) return@produceState
        value = try {
            Loaded.Image(images.loadShown(id, width, height))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            Loaded.Failed
        }
    }
    return state
}

private val MAX_WIDTH = 240.dp
private val MAX_HEIGHT = 320.dp
private val PLACEHOLDER_WIDTH = 160.dp
private val PLACEHOLDER_HEIGHT = 120.dp
private const val MAX_VIEWER_PIXELS = 4096
private const val MAX_ZOOM = 5f
private const val DOUBLE_TAP_ZOOM = 2.5f
