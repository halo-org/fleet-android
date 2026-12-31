package org.halo.fleet.stash

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.halo.fleet.R
import org.halo.fleet.ui.RoleChip

private fun Modifier.control(description: String, open: () -> Unit) =
    clickable(role = Role.Button, onClick = open)
        .clearAndSetSemantics {
            contentDescription = description
            role = Role.Button
            onClick { open(); true }
        }.sizeIn(minWidth = 48.dp, minHeight = 48.dp)

private fun count(n: Int) = if (n > 99) "99+" else "$n"

@Composable
private fun Mark(icon: Int, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Icon(painterResource(icon), null, Modifier.size(18.dp))
        Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

/** I, L and M live entirely in the action strip. J and K return here when the queue drains. */
@Composable
internal fun MessageControls(
    sample: SampleChat, layout: Layout, hasDraft: Boolean, open: () -> Unit, stashDraft: () -> Unit,
    role: String = "Assistant", onRole: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val queued = sample.queue.size
    val saved = sample.stash.size
    val label = "$saved stashed"
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val compact = maxWidth < 192.dp || LocalDensity.current.fontScale > 1.3f
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.weight(1f, fill = layout != Layout.Chip)) { RoleChip(role, onRole) }
            when (layout) {
                Layout.Chip -> Box(Modifier.clip(CircleShape).control(label, open), contentAlignment = Alignment.Center) {
                    Surface(shape = CircleShape, color = colors.surfaceContainerLow, contentColor = colors.onSurfaceVariant) {
                        Box(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                            Mark(R.drawable.ic_bookmark, if (compact) count(saved) else "${count(saved)} stashed")
                        }
                    }
                }
                Layout.Tray -> Row(Modifier.clip(CircleShape).control(label, open).padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    SegmentLabel(saved, saved = true, compact)
                }
                Layout.Tail -> EndCap(saved, open)
                Layout.Library -> LibraryButton(queued, saved, compact, open)
                Layout.Shelf -> DraftShelf(sample, compact, open, if (hasDraft) stashDraft else null)
                else -> Unit
            }
        }
    }
}

@Composable
private fun LibraryButton(queued: Int, saved: Int, compact: Boolean, open: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.padding(end = 4.dp).clip(CircleShape).control("Messages, $queued queued, $saved stashed", open),
        contentAlignment = Alignment.Center) {
        Surface(shape = CircleShape, color = colors.surface, contentColor = colors.onSurfaceVariant) {
            Row(Modifier.padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (queued > 0) Mark(R.drawable.ic_schedule, count(queued))
                if (saved > 0) Mark(R.drawable.ic_bookmark, count(saved))
                if (!compact) Icon(painterResource(R.drawable.ic_expand_more), null, Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun DraftShelf(sample: SampleChat, compact: Boolean, open: () -> Unit, stashDraft: (() -> Unit)?) {
    val colors = MaterialTheme.colorScheme
    val saved = sample.stash.size
    val preview = stashDraft == null && !compact
    Row(Modifier.padding(end = 4.dp).clip(MaterialTheme.shapes.medium).background(colors.surfaceContainer),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.widthIn(max = 168.dp).control("$saved stashed", open)
            .padding(horizontal = if (preview) 12.dp else 8.dp),
            horizontalAlignment = if (preview) Alignment.Start else Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center) {
            Mark(R.drawable.ic_bookmark, if (preview) "${count(saved)} stashed" else count(saved))
            if (preview) Text(sample.stash.first().text, style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (stashDraft != null) {
            VerticalDivider(Modifier.height(22.dp))
            Row(Modifier.control("Stash current draft", stashDraft).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                Icon(painterResource(R.drawable.ic_add), null, Modifier.size(if (compact) 20.dp else 16.dp))
                if (!compact) Text("Stash", Modifier.padding(start = 3.dp), style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

/** Both treatments take the place of the existing queue, never a second row. */
@Composable
internal fun SharedQueue(sample: SampleChat, layout: Layout, openQueue: (String) -> Unit, open: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val first = sample.queue.first()
    val saved = sample.stash.size
    val queued = sample.queue.size
    val tray = layout == Layout.Tray
    val shape = RoundedCornerShape(16.dp, 16.dp, 4.dp, 4.dp)
    Row(Modifier.padding(horizontal = 20.dp).padding(bottom = 2.dp).clip(shape).background(colors.surfaceContainer),
        verticalAlignment = Alignment.CenterVertically) {
        val compact = LocalDensity.current.fontScale > 1.3f
        Row(Modifier.weight(1f).control("$queued queued, ${first.text}") { openQueue(first.id) }
            .padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (tray) Arrangement.Center else Arrangement.spacedBy(8.dp)) {
            if (tray) SegmentLabel(queued, saved = false, compact)
            else {
                Icon(painterResource(R.drawable.ic_schedule), null, Modifier.size(18.dp), colors.primary)
                Text(first.text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (queued > 1) Text("+${queued - 1}", style = MaterialTheme.typography.labelMedium)
            }
        }
        VerticalDivider(Modifier.height(22.dp))
        if (tray) {
            Row(Modifier.weight(1f).control("$saved stashed", open), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center) {
                SegmentLabel(saved, saved = true, compact)
            }
        } else EndCap(saved, open)
    }
}

@Composable
private fun SegmentLabel(n: Int, saved: Boolean, compact: Boolean) {
    val colors = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(painterResource(if (saved) R.drawable.ic_bookmark else R.drawable.ic_schedule), null,
            Modifier.size(18.dp), if (saved) colors.onSurfaceVariant else colors.primary)
        if (!compact) Text(if (saved) "Stashed" else "Queued", style = MaterialTheme.typography.labelLarge)
        Box(Modifier.background(colors.surfaceContainerHighest, CircleShape).defaultMinSize(24.dp, 24.dp)
            .padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
            Text(count(n), style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun EndCap(saved: Int, open: () -> Unit) {
    Row(Modifier.control("$saved stashed", open).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant) {
            Mark(R.drawable.ic_bookmark, count(saved))
        }
    }
}

@Composable
internal fun LibraryHeading(sample: SampleChat, openQueue: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Text("Messages", Modifier.padding(horizontal = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
    val queue = sample.queue
    if (queue.isNotEmpty()) {
        SectionLabel(R.drawable.ic_schedule, "${queue.size} queued", "Sent in order, one per turn.")
        Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
            .background(colors.surface).control("Open queue, ${queue.first().text}") { openQueue(queue.first().id) }
            .padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(queue.first().text, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (queue.size > 1) Text("+${queue.size - 1}", style = MaterialTheme.typography.labelMedium)
            Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(20.dp), colors.onSurfaceVariant)
        }
    }
    SectionLabel(R.drawable.ic_bookmark, "${sample.stash.size} stashed", "Only sent when you choose.")
}

@Composable
private fun SectionLabel(icon: Int, label: String, description: String) {
    Column(Modifier.padding(horizontal = 8.dp).padding(top = 20.dp, bottom = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(painterResource(icon), null, Modifier.size(18.dp))
            Text(label, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        }
        Text(description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
