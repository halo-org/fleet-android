package org.halo.fleet.ui.trace

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import org.halo.fleet.R
import org.halo.fleet.sync.ChildState
import org.halo.fleet.sync.ChildSummary
import org.halo.fleet.sync.deadline
import org.halo.fleet.sync.needsAttention
import org.halo.fleet.sync.roleTitle
import org.halo.fleet.ui.agents.deadlineText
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

/**
 * How a subagent's state reads, as Fleet Web's `childStatus` words it: the
 * [state], when the subagent entered it where that shows, and a stall's
 * [reason].
 */
@Immutable
class SubagentStatus(val state: String, val since: Long?, val reason: String?)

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
