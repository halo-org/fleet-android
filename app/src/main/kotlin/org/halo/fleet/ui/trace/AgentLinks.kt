package org.halo.fleet.ui.trace

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.halo.fleet.R
import org.halo.fleet.sync.ChildState
import org.halo.fleet.sync.ChildSummary
import org.halo.fleet.sync.deadline
import org.halo.fleet.sync.needsAttention
import org.halo.fleet.sync.roleTitle
import org.halo.fleet.sync.agentTitle
import org.halo.fleet.ui.agents.deadlineText
import org.halo.fleet.ui.agents.relativeTimeText
import org.halo.fleet.ui.stallReason

/** What an agent link says about its agent, as Fleet Web's `stallStatus` and link status decide. */
@Immutable
sealed interface AgentLinkStatus {
    /** Its own stall ends at [until], with [below] stalled agents under it. */
    data class Waiting(val until: Long, val below: Long) : AgentLinkStatus

    data object Stalled : AgentLinkStatus

    data class StalledBelow(val count: Long) : AgentLinkStatus

    data object Interrupting : AgentLinkStatus

    data object Working : AgentLinkStatus

    data object Idle : AgentLinkStatus

    data object Ended : AgentLinkStatus
}

fun agentLinkStatus(agent: ChildSummary): AgentLinkStatus {
    val below = agent.stalledDescendants.coerceAtLeast(0)
    agent.deadline?.let { return AgentLinkStatus.Waiting(it, below) }
    return when {
        agent.stalled != null -> AgentLinkStatus.Stalled
        below > 0 -> AgentLinkStatus.StalledBelow(below)
        // A closing scope interrupts its children, and an ended child can keep the intent.
        agent.interruptPending && agent.state != ChildState.Ended -> AgentLinkStatus.Interrupting
        else -> when (agent.state) {
            ChildState.Working -> AgentLinkStatus.Working
            ChildState.Idle -> AgentLinkStatus.Idle
            ChildState.Ended -> AgentLinkStatus.Ended
        }
    }
}

/** The dot beside an agent link. */
enum class AgentDot { Stalled, Busy, Pending, Ended }

fun agentDot(agent: ChildSummary): AgentDot = when {
    agent.needsAttention -> AgentDot.Stalled
    else -> when (agent.state) {
        ChildState.Working -> AgentDot.Busy
        ChildState.Idle -> AgentDot.Pending
        ChildState.Ended -> AgentDot.Ended
    }
}

/** The role an agent link names beside its title. An untitled agent is already named after its role. */
fun linkRole(agent: ChildSummary, roleTitles: Map<String, String>): String? =
    if (agent.title.isNullOrEmpty()) null else roleTitles.roleTitle(agent.role).ifEmpty { null }

/** Links to agents a call created, each with its role, its state, how long it has been in it, and any stall reason. */
@Composable
fun AgentLinks(
    agents: List<ChildSummary>,
    roleTitles: Map<String, String>,
    onOpenAgent: (String) -> Unit,
    modifier: Modifier = Modifier,
    running: Boolean = false,
) {
    Column(modifier.fillMaxWidth()) {
        for (agent in agents) key(agent.id) { AgentLink(agent, roleTitles, onOpenAgent, running) }
    }
}

/**
 * How a subagent's state reads, as Fleet Web's `childStatus` words it: the
 * [state], when the subagent entered it where that shows, and a stall's
 * [reason]. [alert] says that the state is a stall here or below.
 */
@Immutable
class SubagentStatus(val state: String, val since: Long?, val reason: String?, val alert: Boolean)

@Composable
fun subagentStatus(agent: ChildSummary): SubagentStatus {
    val linkStatus = agentLinkStatus(agent)
    val state = when (linkStatus) {
        is AgentLinkStatus.Waiting -> {
            val waiting = stringResource(R.string.agent_waiting_until, deadlineText(linkStatus.until))
            val below = linkStatus.below.toInt()
            if (below > 0) pluralStringResource(R.plurals.agent_stalled_below, below, waiting, below) else waiting
        }
        AgentLinkStatus.Stalled -> stringResource(R.string.agent_stalled)
        is AgentLinkStatus.StalledBelow -> pluralStringResource(R.plurals.subagents_stalled, linkStatus.count.toInt(), linkStatus.count.toInt())
        AgentLinkStatus.Interrupting -> stringResource(R.string.agent_interrupting)
        AgentLinkStatus.Working -> stringResource(R.string.agent_working)
        AgentLinkStatus.Idle -> stringResource(R.string.agent_idle)
        AgentLinkStatus.Ended -> stringResource(R.string.agent_ended)
    }
    // The time is how long the agent has been in its state, not since it stalled.
    val timed = linkStatus is AgentLinkStatus.Interrupting || linkStatus is AgentLinkStatus.Working ||
        linkStatus is AgentLinkStatus.Idle || linkStatus is AgentLinkStatus.Ended
    val resources = LocalResources.current
    val stalled = agent.stalled
    val reason = when {
        stalled == null -> null
        linkStatus is AgentLinkStatus.Waiting -> stallReason(resources, stalled, stringResource(R.string.stall_then))
        linkStatus is AgentLinkStatus.Stalled -> stallReason(resources, stalled)
        else -> null
    }
    return SubagentStatus(
        state = state,
        since = agent.since.takeIf { timed && it != 0L },
        reason = reason,
        alert = linkStatus is AgentLinkStatus.Stalled || linkStatus is AgentLinkStatus.StalledBelow,
    )
}

/** The color of an agent link's dot. */
@Composable
fun AgentDot.color(): Color {
    val colors = MaterialTheme.colorScheme
    return when (this) {
        AgentDot.Stalled -> colors.error
        AgentDot.Busy -> colors.tertiary
        AgentDot.Pending -> colors.primary
        AgentDot.Ended -> colors.outlineVariant
    }
}

@Composable
private fun AgentLink(agent: ChildSummary, roleTitles: Map<String, String>, onOpenAgent: (String) -> Unit, running: Boolean) {
    val focus = LocalTraceFocus.current
    val link = TraceTarget.Link(agent.id, running)
    val name = agentTitle(agent, roleTitles.roleTitle(agent.role))
    val roleName = linkRole(agent, roleTitles)
    val linkStatus = subagentStatus(agent)
    val status = linkStatus.since?.let { stringResource(R.string.agent_status_since, linkStatus.state, relativeTimeText(it)) } ?: linkStatus.state
    val reason = linkStatus.reason
    val open = stringResource(R.string.open_agent, name)
    val description = listOfNotNull(name, roleName, status, reason).joinToString(" · ")
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .traceFocus(link) { focus?.linkFocused(link, it) }
            .clickable(onClickLabel = open, role = Role.Button) { onOpenAgent(agent.id) }
            .clearAndSetSemantics {
                contentDescription = description
                role = Role.Button
                onClick(open) { onOpenAgent(agent.id); true }
            }
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Dot(agentDot(agent))
        Column(Modifier.weight(1f)) {
            TitleAndRole(
                title = { Text(name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                role = roleName?.let {
                    {
                        Text(
                            it,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
            )
            Text(
                status,
                style = MaterialTheme.typography.labelMedium,
                color = if (linkStatus.alert) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (reason != null) {
                Text(reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Icon(
            painterResource(R.drawable.ic_chevron_right),
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun Dot(dot: AgentDot) {
    Box(Modifier.padding(horizontal = 2.dp).size(8.dp).background(dot.color(), CircleShape))
}

/**
 * An agent's title with its role after it, on their first baselines. Each
 * keeps its full width while the other has room to give, and otherwise they
 * share the line.
 */
@Composable
private fun TitleAndRole(title: @Composable () -> Unit, role: (@Composable () -> Unit)?) {
    if (role == null) return title()
    val gap = with(LocalDensity.current) { ROLE_GAP.roundToPx() }
    Layout(contents = listOf(title, role)) { (titles, roles), constraints ->
        val width = constraints.maxWidth
        val room = (width - gap).coerceAtLeast(0)
        val titleWidth = titles.single().maxIntrinsicWidth(constraints.maxHeight)
        val roleWidth = roles.single().maxIntrinsicWidth(constraints.maxHeight)
        val half = room / 2
        val (titleRoom, roleRoom) = when {
            titleWidth + roleWidth <= room -> titleWidth to roleWidth
            titleWidth <= half -> titleWidth to room - titleWidth
            roleWidth <= half -> room - roleWidth to roleWidth
            else -> half to room - half
        }
        val titlePlaced = titles.single().measure(Constraints(maxWidth = titleRoom))
        val rolePlaced = roles.single().measure(Constraints(maxWidth = roleRoom))
        val titleBaseline = titlePlaced[FirstBaseline].takeIf { it != AlignmentLine.Unspecified } ?: titlePlaced.height
        val roleBaseline = rolePlaced[FirstBaseline].takeIf { it != AlignmentLine.Unspecified } ?: rolePlaced.height
        val top = maxOf(titleBaseline, roleBaseline)
        val height = maxOf(top - titleBaseline + titlePlaced.height, top - roleBaseline + rolePlaced.height)
        layout(width, height) {
            titlePlaced.place(0, top - titleBaseline)
            rolePlaced.place(titlePlaced.width + gap, top - roleBaseline)
        }
    }
}

private val ROLE_GAP = 8.dp
