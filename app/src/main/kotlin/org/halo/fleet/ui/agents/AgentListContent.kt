package org.halo.fleet.ui.agents

import androidx.compose.runtime.Immutable
import org.halo.fleet.sync.AgentListState
import org.halo.fleet.sync.AgentSummary
import org.halo.fleet.sync.Inbox
import org.halo.fleet.sync.agentTitle
import org.halo.fleet.sync.deadline
import org.halo.fleet.sync.roleTitle
import org.halo.fleet.sync.stalledRoots

/** What the list shows: the agents that are ready, or one of the sections at its foot in their place. */
enum class Section(val inbox: String) {
    Ready(Inbox.PENDING),
    Working(Inbox.BUSY),
    Snoozed(Inbox.SNOOZED),
    Settled(Inbox.SETTLED);

    companion object {
        fun of(inbox: String): Section = entries.find { it.inbox == inbox } ?: Ready
    }
}

/** One agent's row. [time] is when it entered its state, or when it wakes if snoozed. */
@Immutable
data class AgentRowModel(
    val id: String,
    val title: String,
    val roleTitle: String,
    val inbox: String,
    val time: Long,
    val stalled: Boolean = false,
    /** When the agent's own stall ends by itself, if it does. */
    val waitingUntil: Long? = null,
    val interrupting: Boolean = false,
    /** Whether its state differs from the section it is listed in, or it is stalled, so its dot is worth showing. */
    val marked: Boolean = true,
    val pinned: Boolean = false,
)

/** What an empty list says. */
enum class EmptyText { NothingWaiting, NoAgents, NoWorking, NoSnoozed, NoSettled, Loading }

@Immutable
data class AgentListContent(
    /** Pinned agents, shown above the ready ones only. */
    val pinned: List<AgentRowModel>,
    val agents: List<AgentRowModel>,
    val empty: EmptyText?,
    val working: Int,
    val snoozed: Int,
    /** How many root agents are marked stalled. */
    val stalled: Int,
    /** Whether **Load more** shows, and whether it can be pressed. */
    val loadMore: Boolean,
    val loadingMore: Boolean,
    /** Whether to say that settled agents could not be loaded. */
    val settledFailed: Boolean,
    /** The section that lists each root agent: Ready for pins and agents marked stalled. */
    val sections: Map<String, Section> = emptyMap(),
)

/**
 * Chooses the rows for [section], as Fleet Web's sidebar does. [held] is the
 * open agent's root while its stall notice shows.
 */
fun agentListContent(
    state: AgentListState,
    section: Section,
    roleTitles: Map<String, String>,
    held: String? = null,
): AgentListContent {
    val agents = state.agents
    val stalled = stalledRoots(agents.all, held)
    val none = agents.all.none { it.parent == null }
    val pinned = agents.pinned()
    val listed = agents.section(section.inbox, stalled)
    fun row(agent: AgentSummary, pinned: Boolean = false) = AgentRowModel(
        id = agent.id,
        title = agentTitle(agent, roleTitles.roleTitle(agent.role)),
        roleTitle = roleTitles.roleTitle(agent.role),
        inbox = agent.inbox,
        time = if (agent.inbox == Inbox.SNOOZED) agent.until ?: agent.since else agent.since,
        stalled = agent.id in stalled,
        waitingUntil = agent.deadline,
        interrupting = agent.interruptPending,
        marked = agent.id in stalled || agent.inbox != section.inbox,
        pinned = pinned,
    )
    val empty = when (section) {
        // Nothing is said beside pins, or until it is known which agents there are,
        // so that the list never reads as all clear while something may be missing.
        Section.Ready -> when {
            pinned.isNotEmpty() || !state.complete || (none && !state.settled.loaded) -> null
            none -> EmptyText.NoAgents
            else -> EmptyText.NothingWaiting
        }
        Section.Working -> EmptyText.NoWorking
        Section.Snoozed -> EmptyText.NoSnoozed
        Section.Settled -> when {
            state.settled.loading -> EmptyText.Loading
            // Saying there are none would be a guess.
            !state.settled.loaded -> null
            else -> EmptyText.NoSettled
        }
    }
    val settledWanted = section == Section.Settled ||
        (section == Section.Ready && state.complete && none && !state.settled.loaded)
    return AgentListContent(
        pinned = if (section == Section.Ready) pinned.map { row(it, pinned = true) } else emptyList(),
        agents = listed.map(::row),
        empty = empty.takeIf { listed.isEmpty() },
        working = if (section == Section.Working) listed.size else agents.section(Inbox.BUSY, stalled).size,
        snoozed = if (section == Section.Snoozed) listed.size else agents.section(Inbox.SNOOZED, stalled).size,
        stalled = stalled.size,
        loadMore = section == Section.Settled && state.settled.more,
        loadingMore = state.settled.loading,
        settledFailed = settledWanted && state.settled.failed && !state.settled.loading,
        sections = pinned.mapTo(HashSet()) { it.id }.let { pins ->
            agents.all.filter { it.parent == null }.associate { agent ->
                agent.id to if (agent.id in pins || agent.id in stalled) Section.Ready else Section.of(agent.inbox)
            }
        },
    )
}
