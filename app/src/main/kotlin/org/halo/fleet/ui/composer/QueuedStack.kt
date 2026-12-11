package org.halo.fleet.ui.composer

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.ScrollState
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import org.halo.fleet.R
import org.halo.fleet.ui.queue.QueuedMessage

/**
 * Messages waiting for the next turn, one line each in the order they will
 * be sent, until their turn starts: a clock for the user's own and a dot
 * for a background task's. Beyond [VISIBLE_LINES] lines, or with less room
 * than that, they scroll, showing the newest by the composer, with half a
 * line above to show there is more. A line opens the queue with [onOpen],
 * and Alt with an arrow key moves it one place with [onStep] where the
 * queue can be changed.
 */
@Composable
fun QueuedStack(
    queued: List<QueuedMessage>,
    modifier: Modifier = Modifier,
    onOpen: ((id: String) -> Unit)? = null,
    onStep: ((id: String, by: Int) -> Unit)? = null,
) {
    if (queued.isEmpty()) return
    val label = stringResource(R.string.queued_messages)
    val density = LocalDensity.current
    val scroll = rememberScrollState()
    var lineHeight by remember { mutableIntStateOf(0) }
    val newest = queued.last().id
    // A message just queued comes into view by the composer.
    LaunchedEffect(newest) {
        withFrameNanos {}
        scroll.animateScrollTo(scroll.maxValue)
    }
    Column(
        modifier
            .fillMaxWidth()
            .animateContentSize(MaterialTheme.motionScheme.defaultSpatialSpec())
            .then(
                if (lineHeight == 0) {
                    Modifier
                } else {
                    with(density) { Modifier.heightIn(max = (lineHeight * VISIBLE_LINES).toDp() + LINE_GAP * VISIBLE_LINES.toInt()) }
                },
            )
            .clip(RoundedCornerShape(topStart = OUTER_CORNER, topEnd = OUTER_CORNER))
            .topFade(scroll, (lineHeight / 2).toFloat())
            .verticalScroll(scroll)
            .semantics { contentDescription = label },
        verticalArrangement = Arrangement.spacedBy(LINE_GAP),
    ) {
        queued.forEachIndexed { index, message ->
            key(message.id) {
                QueuedLine(message, first = index == 0, onOpen, onStep, Modifier.onSizeChanged { if (index == 0) lineHeight = it.height })
            }
        }
    }
}

/** Fades the lines scrolled under the top of the stack over [height] pixels, rather than cutting them off. */
private fun Modifier.topFade(scroll: ScrollState, height: Float): Modifier =
    graphicsLayer { compositingStrategy = if (scroll.canScrollBackward) CompositingStrategy.Offscreen else CompositingStrategy.Auto }.drawWithContent {
        drawContent()
        if (scroll.canScrollBackward && height > 0f) {
            drawRect(Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black, endY = height), blendMode = BlendMode.DstIn)
        }
    }

@Composable
private fun QueuedLine(
    message: QueuedMessage,
    first: Boolean,
    onOpen: ((id: String) -> Unit)?,
    onStep: ((id: String, by: Int) -> Unit)?,
    modifier: Modifier,
) {
    val extras = queuedExtras(message)
    val text = message.text.ifEmpty { extras }
    val description = queuedDescription(message, extras)
    val open = stringResource(R.string.queued_open)
    val removing = stringResource(R.string.queued_removing)
    // A message being removed stays until Fleet answers, dimmed and out of reach.
    val reachable = onOpen != null && !message.removing
    // A line moved from the keyboard stays in view as the stack scrolls.
    val reveal = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    // Grouped lines share rounded outer corners, and the last one meets the composer below.
    val outer = OUTER_CORNER
    val inner = 4.dp
    val shape = RoundedCornerShape(
        topStart = if (first) outer else inner,
        topEnd = if (first) outer else inner,
        bottomStart = inner,
        bottomEnd = inner,
    )
    Surface(
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (message.removing) REMOVING_ALPHA else 1f)
            .then(
                if (reachable) {
                    Modifier
                        .bringIntoViewRequester(reveal)
                        .clip(shape)
                        .clickable(onClickLabel = open, role = Role.Button) { onOpen(message.id) }
                        .onPreviewKeyEvent { event ->
                            val by = queueStep(event)
                            if (by == null || onStep == null) return@onPreviewKeyEvent false
                            onStep(message.id, by)
                            scope.launch {
                                withFrameNanos {}
                                reveal.bringIntoView()
                            }
                            true
                        }
                } else {
                    Modifier
                },
            )
            .clearAndSetSemantics {
                contentDescription = description
                if (message.removing) stateDescription = removing
                if (reachable) {
                    role = Role.Button
                    onClick(open) { onOpen(message.id); true }
                }
            },
    ) {
        Row(
            Modifier.heightIn(min = 40.dp).padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            QueuedMark(message.fromTask, Modifier.size(18.dp))
            // One line, so a long text gives way to the counts after it.
            val line = buildAnnotatedString {
                append(text)
                if (message.text.isNotEmpty() && extras.isNotEmpty()) {
                    append("  ")
                    withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = MaterialTheme.typography.labelMedium.fontSize)) {
                        append(extras)
                    }
                }
            }
            Text(line, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A clock for the user's own queued message, or a dot for one from a background task. */
@Composable
internal fun QueuedMark(fromTask: Boolean, modifier: Modifier = Modifier) {
    Icon(
        painterResource(if (fromTask) R.drawable.ic_dot else R.drawable.ic_schedule),
        contentDescription = null,
        tint = if (fromTask) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.primary,
        modifier = modifier,
    )
}

/** How many images and other attachments a queued message has, as “2 images, 1 attachment”. */
@Composable
internal fun queuedExtras(message: QueuedMessage): String = listOfNotNull(
    message.images.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.images_count, it, it) },
    message.others.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.attachments_count, it, it) },
).joinToString(", ")

/** What a screen reader says of a queued message: where it came from, its text and its attachments. */
@Composable
internal fun queuedDescription(message: QueuedMessage, extras: String): String {
    val content = listOf(message.text, extras).filter(String::isNotEmpty).joinToString(", ")
    return stringResource(if (message.fromTask) R.string.queued_task_message else R.string.queued_message, content)
}

/** Alt with the up or down arrow moves a queued message one place: -1 or 1, or null for any other key. */
internal fun queueStep(event: KeyEvent): Int? {
    if (event.type != KeyEventType.KeyDown || !event.isAltPressed || event.isCtrlPressed || event.isShiftPressed || event.isMetaPressed) return null
    return when (event.key) {
        Key.DirectionUp -> -1
        Key.DirectionDown -> 1
        else -> null
    }
}

private val OUTER_CORNER = 16.dp
private const val REMOVING_ALPHA = 0.5f
private val LINE_GAP = 2.dp

/** How many lines show before the stack scrolls; the half shows there are more. */
private const val VISIBLE_LINES = 3.5f
