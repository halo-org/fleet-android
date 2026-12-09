package org.halo.fleet.sync

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The agent collection: root agents merged from list pages and collection
 * updates, and the few subagents read elsewhere, such as one about to open.
 *
 * Fleet never reuses a deleted agent's ID, so deleted IDs are kept for the
 * session and no later read brings them back. [rebuild] starts a fresh list
 * that keeps them. A subagent is only deleted with its root, and Fleet
 * reports only the root's deletion here, so deleting an agent deletes the
 * subagents known below it too: those in the list, and those in the
 * metadata passed as `known`, such as agents opened this session.
 *
 * Mutate it from one thread, the main thread in the app. Readers collect
 * [state], whose snapshots are immutable.
 */
class AgentList private constructor(private val deleted: MutableSet<String>) {

    constructor() : this(LinkedHashSet())

    private val agents = VersionedMap<AgentSummary>()
    private val mutableState = MutableStateFlow(Agents(emptyList(), emptySet()))

    val state: StateFlow<Agents> = mutableState.asStateFlow()

    /** The latest snapshot. */
    val snapshot: Agents get() = state.value

    /** A new, empty list that keeps this one's deleted IDs. */
    fun rebuild(): AgentList = AgentList(deleted)

    fun isDeleted(id: String): Boolean = id in deleted

    /** Merges summaries from a page by their version. */
    fun page(page: List<AgentSummary>) {
        merge(page)
        publish()
    }

    /**
     * Merges a collection update. Returns the agents it newly reports
     * deleted, with the subagents known below them.
     */
    fun update(update: AgentsUpdate, revision: String, known: Collection<AgentMetadata> = emptyList()): List<String> {
        merge(update.agents)
        val children = if (update.removed.isEmpty()) emptyMap() else childrenOf(known)
        val removed = update.removed.flatMap { deleteKnown(it, children) }
        for (id in update.removed) agents.set(id, null, revision)
        publish()
        return removed
    }

    /** Removes a deleted agent and the subagents known below it. Returns the newly removed ones. */
    fun delete(id: String, known: Collection<AgentMetadata> = emptyList()): List<String> {
        val removed = deleteKnown(id, childrenOf(known))
        if (removed.isNotEmpty()) publish()
        return removed
    }

    /**
     * Removes the whole tree of an agent that Fleet no longer has. A subagent
     * is only deleted with its root, so a missing subagent means its root is
     * gone too. [parent] is the agent's parent from its own metadata, if any.
     */
    fun deleteTree(id: String, parent: String?, known: Collection<AgentMetadata> = emptyList()): List<String> {
        val parents = known.associate { it.id to it.parent?.agent }
        var root = id
        var above = parent
        val seen = mutableSetOf(id)
        while (above != null && seen.add(above)) {
            root = above
            above = agents[root]?.parent?.agent ?: parents[root]
        }
        val children = childrenOf(known)
        val removed = deleteKnown(root, children) + deleteKnown(id, children)
        if (removed.isNotEmpty()) publish()
        return removed
    }

    private fun merge(summaries: List<AgentSummary>) {
        for (agent in summaries) {
            // Subagents go with their root, so a late summary under a deleted parent is gone too.
            if (agent.parent?.agent in deleted) deleted += agent.id
            if (agent.id !in deleted) agents.set(agent.id, agent, agent.version)
        }
    }

    /** Each agent's subagents known here or in [known], by ID. */
    private fun childrenOf(known: Collection<AgentMetadata>): Map<String, List<String>> {
        val children = HashMap<String, MutableSet<String>>()
        for (agent in agents.values().asSequence() + known) {
            val parent = agent.parent?.agent ?: continue
            children.getOrPut(parent, ::LinkedHashSet) += agent.id
        }
        return children.mapValues { (_, ids) -> ids.sortedWith { a, b -> compareDecimal(a, b) } }
    }

    private fun deleteKnown(id: String, children: Map<String, List<String>>): List<String> {
        if (id in deleted) return emptyList()
        deleted += id
        agents.remove(id)
        return listOf(id) + children[id].orEmpty().flatMap { deleteKnown(it, children) }
    }

    private fun publish() {
        mutableState.value = Agents(agents.values(), deleted.toSet())
    }
}

/** An immutable snapshot of the agent collection. */
class Agents(
    /** Every known agent, in the order first seen. */
    val all: List<AgentSummary>,
    /** IDs deleted during this session. */
    val deleted: Set<String>,
) {
    private val byIdMap: Map<String, AgentSummary> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        all.associateBy { it.id }
    }

    operator fun get(id: String): AgentSummary? = byIdMap[id]

    /** Root agents, in the order first seen. */
    val roots: List<RootSummary> by lazy(LazyThreadSafetyMode.PUBLICATION) { all.filterIsInstance<RootSummary>() }

    /** Pinned root agents that need attention, by when they were pinned and then by ID. */
    fun pinned(): List<RootSummary> =
        roots.filter { it.isPinned }
            .sortedWith(compareBy<RootSummary> { it.pinned }.then(byId))

    /** An agent's direct subagents, by ID. */
    fun children(parent: String): List<ChildSummary> =
        all.filterIsInstance<ChildSummary>().filter { it.parent.agent == parent }.sortedWith(byId)

    /**
     * Root agents in an inbox section, apart from pins. Agents in [stalled]
     * lead the pending section instead, newest first, whatever their inbox.
     * Snoozed agents are ordered soonest first and the others newest first.
     */
    fun section(inbox: String, stalled: Set<String> = emptySet()): List<RootSummary> {
        val unpinned = roots.filter { !it.isPinned }
        val listed = unpinned.filter { it.inbox == inbox && it.id !in stalled }.sortedWith(
            if (inbox == Inbox.SNOOZED) byPosition else byPosition.reversed(),
        )
        if (inbox != Inbox.PENDING) return listed
        val lifted = unpinned.filter { it.id in stalled }
            .sortedWith(compareByDescending<RootSummary> { it.since }.then(byId.reversed()))
        return lifted + listed
    }
}

private val RootSummary.isPinned: Boolean
    get() = pinned != null && (inbox == Inbox.PENDING || inbox == Inbox.BUSY)

private val byId: Comparator<AgentSummary> = Comparator { a, b -> compareDecimal(a.id, b.id) }

/** By the order part of `<inbox>:<order>:<id>`, then by ID. */
private val byPosition: Comparator<AgentSummary> = Comparator { a, b ->
    val first = a.position.indexOf(':') + 1
    val second = b.position.indexOf(':') + 1
    val order = compareDecimal(
        a.position, first, a.position.orderEnd(first),
        b.position, second, b.position.orderEnd(second),
    )
    if (order != 0) order else compareDecimal(a.id, b.id)
}

private fun String.orderEnd(start: Int): Int = indexOf(':', start).let { if (it < 0) length else it }
