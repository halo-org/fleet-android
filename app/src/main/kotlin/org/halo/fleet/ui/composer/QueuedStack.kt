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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
 * Messages waiting for the next turn, one line each with a clock, until
 * their turn starts. Given less room than they need, they scroll, the next
 * to go first.
 */
@Composable
fun QueuedStack(queued: List<QueuedMessage>, modifier: Modifier = Modifier) {
    if (queued.isEmpty()) return
    val label = stringResource(R.string.queued_messages)
    Column(
        modifier
            .fillMaxWidth()
            .animateContentSize(MaterialTheme.motionScheme.defaultSpatialSpec())
            .clip(RoundedCornerShape(topStart = OUTER_CORNER, topEnd = OUTER_CORNER))
            .verticalScroll(rememberScrollState())
            .semantics { contentDescription = label },
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        queued.forEachIndexed { index, message ->
            key(message.id) { QueuedLine(message, first = index == 0) }
        }
    }
}

@Composable
private fun QueuedLine(message: QueuedMessage, first: Boolean) {
    val extras = listOfNotNull(
        message.images.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.images_count, it, it) },
        message.others.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.attachments_count, it, it) },
    ).joinToString(", ")
    val text = message.text.ifEmpty { extras }
    val description = stringResource(R.string.queued_message, listOf(message.text, extras).filter(String::isNotEmpty).joinToString(", "))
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
        modifier = Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = description },
    ) {
        Row(
            Modifier.heightIn(min = 36.dp).padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                painterResource(R.drawable.ic_schedule),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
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
