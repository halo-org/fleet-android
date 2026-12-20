package org.halo.fleet.ui.conversation

import android.view.WindowInsetsController
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animate
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.geometry.isUnspecified
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.util.lerp
import androidx.compose.ui.window.DialogWindowProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.halo.fleet.R
import org.halo.fleet.api.AttachmentLimits
import org.halo.fleet.sync.ContentBlock
import org.halo.fleet.ui.back.WindowPage
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The [opened] images and videos over the whole window, on black under a bar with
 * back and where the reader is among them, never under the status bar.
 * A swipe moves between them; each image zooms with a pinch or a double tap.
 * Back closes the viewer, following the predictive back gesture.
 */
@Composable
fun GalleryViewer(opened: OpenedGallery, images: BlobImages, onClose: () -> Unit) {
    key(opened.key) { GalleryWindow(opened, images, onClose) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GalleryWindow(opened: OpenedGallery, images: BlobImages, onClose: () -> Unit) {
    val host = opened.key
    PlaybackHost(images, host)
    val count = opened.items.size
    val pager = rememberPagerState(initialPage = opened.start) { count }
    val context = LocalContext.current.applicationContext
    val initial = opened.items[opened.start].video
    var firstOpen by rememberSaveable { mutableStateOf(true) }
    LaunchedEffect(pager.settledPage) {
        val visible = opened.items[pager.settledPage]
        val owner = images.playback?.owner
        if (owner?.host == host && owner.blobId != visible.id) images.play(null)
        if (firstOpen && initial != null && pager.settledPage == opened.start) {
            startPlayback(context, images, PlaybackKey(host, "", initial.blobId))
        }
        firstOpen = false
    }
    WindowPage(key = host, onBack = onClose) {
        LightSystemBarIcons()
        // A Markdown blob link carries no type. Resolve it only once the reader opens it.
        val linkType = if (opened.link) linkedType(opened.items[opened.start].id, images) else ""
        Scaffold(
            containerColor = Color.Black,
            contentColor = Color.White,
            topBar = {
                TopAppBar(
                    title = { if (count > 1) Text(stringResource(R.string.image_position_title, pager.currentPage + 1, count)) },
                    navigationIcon = {
                        IconButton(onClick = onClose) {
                            val video = opened.items[pager.currentPage].video != null || linkType == "video/mp4"
                            Icon(painterResource(R.drawable.ic_arrow_back), stringResource(if (video) R.string.media_close else R.string.close_image))
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Black,
                        navigationIconContentColor = Color.White,
                        titleContentColor = Color.White,
                    ),
                )
            },
        ) { padding ->
            HorizontalPager(
                pager,
                Modifier.padding(padding).fillMaxSize(),
                pageSpacing = PAGE_GAP,
            ) { page ->
                val item = opened.items[page]
                val video = item.video ?: if (linkType == "video/mp4") ContentBlock.Attachment(item.id, linkType) else null
                if (video != null) GalleryVideo(video, images, host, opened.preview)
                else ViewerPage(item.id, images, linkType, resting = pager.settledPage == page)
            }
        }
    }
}

/** Light icons on the system bars over the viewer's black, in either theme. */
@Composable
private fun LightSystemBarIcons() {
    val view = LocalView.current
    DisposableEffect(view) {
        val light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        (view.parent as? DialogWindowProvider)?.window?.insetsController?.setSystemBarsAppearance(0, light)
        onDispose {}
    }
}

@Composable
private fun linkedType(id: String, images: BlobImages): String? = produceState<String?>(null, id) {
    value = try {
        images.mediaType(id).orEmpty()
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        ""
    }
}.value

/** One image, fitted to its page. It goes back to fit once another page has [resting] in its place. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ViewerPage(id: String, images: BlobImages, linkType: String?, resting: Boolean) {
    val zoom = remember { Zoom() }
    LaunchedEffect(resting) { if (!resting) zoom.reset() }
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds(), contentAlignment = Alignment.Center) {
        if (linkType == null) {
            LoadingIndicator(color = Color.White)
            return@BoxWithConstraints
        }
        if (linkType in AttachmentLimits.media) {
            AudioCard(ContentBlock.Attachment(id, linkType), images)
            return@BoxWithConstraints
        }
        // Twice the page keeps detail when zoomed in, within what one bitmap should hold.
        val width = (constraints.maxWidth * 2).coerceAtMost(MAX_VIEWER_PIXELS)
        val height = (constraints.maxHeight * 2).coerceAtMost(MAX_VIEWER_PIXELS)
        when (val image = loadedImage(id, images, width, height, Fit.Within)) {
            is Loaded.Image -> ZoomableImage(rememberShownPainter(image.image), stringResource(R.string.attached_image), zoom)
            Loaded.Waiting -> LoadingIndicator(color = Color.White)
            Loaded.Failed -> {
                val file = remember(images, id) { images.cachedFile(id) }
                if (file == null) Text(stringResource(R.string.image_unavailable), color = Color.White)
                else SaveBlob(id, file)
            }
        }
    }
}

/** A link can name a non-image. Save only to a destination the reader chooses. */
@Composable
private fun SaveBlob(id: String, bytes: ByteArray) {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    var failed by remember { mutableStateOf(false) }
    val save = rememberLauncherForActivityResult(CreateDocument("application/octet-stream")) { destination ->
        if (destination != null) scope.launch {
            failed = try {
                withContext(Dispatchers.IO) {
                    checkNotNull(resolver.openOutputStream(destination)).use { it.write(bytes) }
                }
                false
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                true
            }
        }
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        if (failed) Text(stringResource(R.string.blob_save_failed), color = Color.White)
        Button(onClick = { save.launch("blob-$id") }) { Text(stringResource(R.string.blob_save)) }
    }
}

/** How far an image is zoomed in, and where to, measured from its center. */
@Stable
private class Zoom {
    var scale by mutableFloatStateOf(1f)
        private set
    var offset by mutableStateOf(Offset.Zero)
        private set
    private var motion: Job? = null

    /**
     * Pinches by [factor] around [focus], where the fingers were, and pans
     * by [pan], for an image fitted to [content] on a page [viewport] in
     * size. It stops the motion of a double tap.
     */
    fun transform(focus: Offset, pan: Offset, factor: Float, content: Size, viewport: Size) {
        motion?.cancel()
        val after = (scale * factor).coerceIn(1f, MAX_ZOOM)
        offset = zoomedOffset(offset, scale, after, focus, pan, content, viewport)
        scale = after
    }

    /** Whether a drag across by [dx] would move the image, rather than find it at its edge. */
    fun pansAcross(dx: Float, content: Size, viewport: Size): Boolean {
        val reach = panReach(content.width, scale, viewport.width)
        return if (dx > 0) offset.x < reach - EDGE_SLACK else offset.x > -reach + EDGE_SLACK
    }

    /** Zooms in around [focus], or back to fit when zoomed in already, in [scope] until a gesture takes over. */
    fun toggle(scope: CoroutineScope, focus: Offset, content: Size, viewport: Size, spec: AnimationSpec<Float>) {
        motion?.cancel()
        val fromScale = scale
        val fromOffset = offset
        val toScale = if (scale > 1f) 1f else DOUBLE_TAP_ZOOM
        val toOffset = zoomedOffset(Offset.Zero, 1f, toScale, focus, Offset.Zero, content, viewport)
        motion = scope.launch {
            animate(0f, 1f, animationSpec = spec) { fraction, _ ->
                scale = lerp(fromScale, toScale, fraction)
                offset = lerp(fromOffset, toOffset, fraction)
            }
        }
    }

    fun reset() {
        motion?.cancel()
        scale = 1f
        offset = Offset.Zero
    }
}

/**
 * An image that zooms around the fingers that pinch it, or around a double
 * tap, and pans while zoomed without leaving its edges behind. A drag
 * belongs to the pages unless the image is zoomed in, and then to the image
 * unless it starts at the image's edge toward the drag. Either keeps it to
 * the end, so the pages never jump.
 */
@Composable
private fun ZoomableImage(painter: Painter, description: String, zoom: Zoom) {
    val scope = rememberCoroutineScope()
    val spec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    Image(
        painter,
        contentDescription = description,
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(zoom, painter) {
                detectTapGestures(
                    onDoubleTap = { tap ->
                        val viewport = size.toSize()
                        zoom.toggle(scope, tap - viewport.center, fitted(painter.intrinsicSize, viewport), viewport, spec)
                    },
                )
            }
            .pointerInput(zoom, painter) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var owned = false
                    var passed = false
                    var travel = Offset.Zero
                    do {
                        val event = awaitPointerEvent()
                        val fingers = event.changes.count { it.pressed }
                        val focus = event.calculateCentroid(useCurrent = false)
                        // Lifting the last finger leaves nothing to follow.
                        if (passed || fingers == 0 || focus.isUnspecified) continue
                        val viewport = size.toSize()
                        val content = fitted(painter.intrinsicSize, viewport)
                        if (!owned && fingers == 1) {
                            // Until it passes the touch slop a drag may still be a tap.
                            if (zoom.scale <= 1f) continue
                            travel += event.calculatePan()
                            if (travel.getDistance() < viewConfiguration.touchSlop) continue
                            if (abs(travel.x) > abs(travel.y) && !zoom.pansAcross(travel.x, content, viewport)) {
                                passed = true
                                continue
                            }
                        }
                        owned = true
                        zoom.transform(focus - viewport.center, event.calculatePan(), event.calculateZoom(), content, viewport)
                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                    } while (event.changes.any { it.pressed })
                }
            }
            .graphicsLayer {
                scaleX = zoom.scale
                scaleY = zoom.scale
                translationX = zoom.offset.x
                translationY = zoom.offset.y
            },
        contentScale = ContentScale.Fit,
    )
}

/** The size an image [intrinsic] in size takes fitted to [viewport], or the viewport where it has no size of its own. */
private fun fitted(intrinsic: Size, viewport: Size): Size {
    if (intrinsic.isUnspecified || intrinsic.width <= 0f || intrinsic.height <= 0f) return viewport
    val ratio = min(viewport.width / intrinsic.width, viewport.height / intrinsic.height)
    return Size(intrinsic.width * ratio, intrinsic.height * ratio)
}

/** How far an image [extent] across, scaled by [scale] about the middle of a page [viewport] across, may move from the middle. */
private fun panReach(extent: Float, scale: Float, viewport: Float): Float = max(0f, (extent * scale - viewport) / 2f)

/**
 * Where an image fitted to [content] on a page [viewport] in size, scaled
 * about the page's center, moves when its scale goes from [before] to
 * [after] and the fingers' centroid [focus], measured from the center,
 * moves by [pan]: the point under the fingers stays under them, and the
 * image does not leave a gap at an edge it covers.
 */
internal fun zoomedOffset(offset: Offset, before: Float, after: Float, focus: Offset, pan: Offset, content: Size, viewport: Size): Offset {
    if (after <= 1f) return Offset.Zero
    val moved = focus + pan - (focus - offset) * (after / before)
    val reachX = panReach(content.width, after, viewport.width)
    val reachY = panReach(content.height, after, viewport.height)
    return Offset(moved.x.coerceIn(-reachX, reachX), moved.y.coerceIn(-reachY, reachY))
}

private val PAGE_GAP = 16.dp
private const val MAX_VIEWER_PIXELS = 4096
private const val MAX_ZOOM = 5f
private const val DOUBLE_TAP_ZOOM = 2.5f
private const val EDGE_SLACK = 0.5f
