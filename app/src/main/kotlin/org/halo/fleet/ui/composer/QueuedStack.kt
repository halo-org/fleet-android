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
import androidx.compose.ui.draw.clip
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
import org.halo.fleet.ui.conversation.QueuedMessage

/**
 * Messages waiting for the next turn, one line each, until their turn
 * starts: a clock for the user's own and a dot for a background task's.
 * Beyond [VISIBLE_LINES] lines, or with less room than that, they scroll,
 * showing the newest by the composer, with half a line above to show there
 * is more.
 */
@Composable
fun QueuedStack(queued: List<QueuedMessage>, modifier: Modifier = Modifier) {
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
                QueuedLine(message, first = index == 0, Modifier.onSizeChanged { if (index == 0) lineHeight = it.height })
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
private fun QueuedLine(message: QueuedMessage, first: Boolean, modifier: Modifier) {
    val extras = listOfNotNull(
        message.images.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.images_count, it, it) },
        message.others.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.attachments_count, it, it) },
    ).joinToString(", ")
    val text = message.text.ifEmpty { extras }
    val content = listOf(message.text, extras).filter(String::isNotEmpty).joinToString(", ")
    val description = stringResource(if (message.fromTask) R.string.queued_task_message else R.string.queued_message, content)
    // Grouped lines share rounded outer corners, and the last one meets the composer below.
    val outer = OUTER_CORNER
    val inner = 4.dp
    Surface(
        shape = RoundedCornerShape(
            topStart = if (first) outer else inner,
            topEnd = if (first) outer else inner,
            bottomStart = inner,
            bottomEnd = inner,
        ),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = description },
    ) {
        Row(
            Modifier.heightIn(min = 36.dp).padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                painterResource(if (message.fromTask) R.drawable.ic_dot else R.drawable.ic_schedule),
                contentDescription = null,
                tint = if (message.fromTask) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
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

private val OUTER_CORNER = 16.dp
private val LINE_GAP = 2.dp

/** How many lines show before the stack scrolls; the half shows there are more. */
private const val VISIBLE_LINES = 3.5f
