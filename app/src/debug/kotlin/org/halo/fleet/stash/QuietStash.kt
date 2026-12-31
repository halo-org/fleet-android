package org.halo.fleet.stash

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.halo.fleet.R
import org.halo.fleet.ui.composer.QueuedStack
import org.halo.fleet.ui.queue.QueuedMessage

private fun Modifier.openStash(open: () -> Unit) = clickable(
    role = Role.Button, onClickLabel = "Open stashed messages", onClick = open,
).heightIn(min = 48.dp)

@Composable
private fun Bookmark() {
    Icon(painterResource(R.drawable.ic_bookmark), null, Modifier.size(18.dp), MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Count(count: Int, modifier: Modifier = Modifier) {
    Text("$count stashed", modifier, color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
internal fun LeadingCount(count: Int, open: () -> Unit) {
    Row(
        Modifier.padding(horizontal = 20.dp).clip(MaterialTheme.shapes.medium).openStash(open)
            .padding(start = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Bookmark()
        Count(count)
        HorizontalDivider(Modifier.weight(1f), thickness = 0.5.dp)
    }
}

@Composable
internal fun StashPill(count: Int, open: () -> Unit) {
    Box(Modifier.padding(start = 20.dp).clip(CircleShape).openStash(open), contentAlignment = Alignment.Center) {
        Row(
            Modifier.padding(vertical = 5.dp).background(MaterialTheme.colorScheme.surfaceContainerLow, CircleShape)
                .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                .padding(start = 14.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Bookmark()
            Count(count)
        }
    }
}

@Composable
internal fun StashHeader(count: Int, open: () -> Unit, stashDraft: (() -> Unit)?) {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.extraLarge.copy(bottomStart = CornerSize(0.dp), bottomEnd = CornerSize(0.dp))
    // Continue this surface behind the draft's rounded shoulders, without covering the field.
    Row(
        Modifier.fillMaxWidth().drawBehind {
            drawRect(colors.surfaceContainerHigh, topLeft = Offset(0f, size.height),
                size = Size(size.width, shape.topStart.toPx(size, this)))
        }.clip(shape).background(colors.surfaceContainerHigh).padding(end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).openStash(open).padding(start = 16.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Bookmark()
            Count(count, Modifier.weight(1f, fill = false))
            Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(18.dp), colors.onSurfaceVariant)
        }
        if (stashDraft != null) DraftAction(stashDraft, inHeader = true)
    }
    HorizontalDivider(Modifier.padding(horizontal = 16.dp), thickness = 0.5.dp)
}

@Composable
internal fun DraftAction(stashDraft: () -> Unit, inHeader: Boolean = false) {
    val density = LocalDensity.current
    val width = with(density) { LocalWindowInfo.current.containerSize.width.toDp() }
    when {
        width <= 360.dp || density.fontScale > 1.3f -> IconButton(stashDraft) {
            Icon(painterResource(R.drawable.ic_stash), "Stash draft", tint = MaterialTheme.colorScheme.primary)
        }
        inHeader -> TextButton(stashDraft) { Text("Stash draft") }
        else -> StashButton(stashDraft)
    }
}

@Composable
internal fun StashTab(count: Int, open: () -> Unit, queued: QueuedMessage?, openQueue: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 28.dp),
        verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
    ) {
        if (queued != null) {
            QueuedStack(listOf(queued), Modifier.weight(1f).padding(bottom = 2.dp), onOpen = openQueue)
        }
        Row(
            Modifier.clip(shape).openStash(open).padding(top = 6.dp).background(colors.surfaceContainerHigh, shape)
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Bookmark()
            Text(if (count > 99) "99+" else "$count", Modifier.clearAndSetSemantics { contentDescription = "$count stashed" },
                style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
internal fun CenteredCount(count: Int, open: () -> Unit) {
    Row(
        Modifier.padding(horizontal = 20.dp).clip(MaterialTheme.shapes.medium).openStash(open),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HorizontalDivider(Modifier.weight(1f), thickness = 0.5.dp)
        Count(count, Modifier.padding(start = 12.dp, end = 4.dp))
        Icon(painterResource(R.drawable.ic_expand_more), null, Modifier.padding(end = 12.dp).size(16.dp).rotate(180f),
            MaterialTheme.colorScheme.onSurfaceVariant)
        HorizontalDivider(Modifier.weight(1f), thickness = 0.5.dp)
    }
}
