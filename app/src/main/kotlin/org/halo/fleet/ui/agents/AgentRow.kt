package org.halo.fleet.ui.agents

import androidx.compose.ui.platform.LocalDensity
import androidx.compose.animation.core.InfiniteRepeatableSpec
import androidx.compose.animation.core.EaseInOut
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.halo.fleet.R
import org.halo.fleet.sync.Inbox

internal val LocalAgentMarker = staticCompositionLocalOf<@Composable (String) -> Unit> { {} }

/**
 * An agent's title and how long it has been in its state, over its role, or
 * what needs noticing in the role's place. A dot marks a state that differs
 * from the section's, such as a pinned agent at work or a stalled one, and a
 * pin before the time marks a pinned agent. A long-press opens the agent's
 * actions.
 */
@Composable
fun AgentRow(
    row: AgentRowModel,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
) {
    val inboxState = stringResource(
        when {
            row.stalled -> R.string.agent_stalled
            row.inbox == Inbox.BUSY -> R.string.section_working
            row.inbox == Inbox.SNOOZED -> R.string.section_snoozed
            row.inbox == Inbox.SETTLED -> R.string.section_settled
            else -> R.string.section_ready
        },
    )
    val state = if (row.pinned) stringResource(R.string.inbox_status_pinned, inboxState) else inboxState
    Column(
        modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.extraLarge)
            .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
                onLongClickLabel = stringResource(R.string.agent_actions),
            )
            .semantics {
                this.selected = selected
                stateDescription = state
            }
            .heightIn(min = 72.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        val supporting = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
        // Large text wraps the title once rather than cutting most of it off.
        val titleLines = if (LocalDensity.current.fontScale > WRAPPED_TITLE_SCALE) 2 else 1
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                row.title,
                modifier = Modifier.weight(1f).alignByBaseline(),
                style = MaterialTheme.typography.titleMedium,
                maxLines = titleLines,
                overflow = TextOverflow.Ellipsis,
            )
            val full = fullDateTime(row.time)
            Row(
                Modifier.alignByBaseline().clearAndSetSemantics { contentDescription = full },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (row.pinned) {
                    Icon(painterResource(R.drawable.ic_push_pin_filled), contentDescription = null, modifier = Modifier.size(14.dp), tint = supporting)
                }
                Text(
                    relativeTimeText(row.time),
                    style = MaterialTheme.typography.labelMedium,
                    color = supporting,
                    maxLines = 1,
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (row.marked) StateDot(row)
            Text(
                when {
                    row.stalled -> stringResource(R.string.agent_stalled)
                    row.waitingUntil != null -> stringResource(R.string.agent_waiting_until, deadlineText(row.waitingUntil))
                    row.interrupting -> stringResource(R.string.agent_interrupting)
                    else -> row.roleTitle
                },
                style = MaterialTheme.typography.bodyMedium,
                color = supporting,
                modifier = Modifier.weight(1f, fill = false),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            LocalAgentMarker.current(row.id)
        }
    }
}

/** The agent's state as a color: ready, working (pulsing), snoozed, settled or stalled. */
@Composable
private fun StateDot(row: AgentRowModel) {
    val colors = MaterialTheme.colorScheme
    val color = when {
        row.stalled -> colors.error
        row.inbox == Inbox.BUSY -> colors.tertiary
        row.inbox == Inbox.SNOOZED -> colors.outline
        row.inbox == Inbox.SETTLED -> colors.secondary
        else -> colors.primary
    }
    StatusDot(color, pulsing = row.inbox == Inbox.BUSY && !row.stalled)
}

/** A small dot in a state's [color], which pulses while an agent works. */
@Composable
fun StatusDot(color: Color, pulsing: Boolean) {
    val dot = Modifier.size(8.dp)
    if (pulsing) {
        // Animator duration scale 0, the system's remove-animations setting, holds it still.
        val alpha = rememberInfiniteTransition(label = "pulse").animateFloat(
            initialValue = 1f,
            targetValue = 1f,
            animationSpec = InfiniteRepeatableSpec(
                keyframes {
                    durationMillis = PULSE_MILLIS
                    1f at 0 using EaseInOut
                    0.4f at PULSE_MILLIS / 2 using EaseInOut
                },
                RepeatMode.Restart,
            ),
            label = "pulse",
        )
        Box(dot.graphicsLayer { this.alpha = alpha.value }.background(color, CircleShape))
    } else {
        Box(dot.background(color, CircleShape))
    }
}

private const val PULSE_MILLIS = 1600
/** The font scale above which a row's title wraps once rather than being cut short. */
internal const val WRAPPED_TITLE_SCALE = 1.3f
