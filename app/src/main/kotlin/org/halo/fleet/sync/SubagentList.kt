package org.halo.fleet.sync

import java.util.EnumMap
import java.util.TreeMap

/**
 * One agent's subagents as its Subagents screen lists them: [live], the
 * working ones and then the idle ones, and after them [ended], each newest
 * first.
 * With a [call], only the subagents that tool call created.
 *
 * Fleet lists a parent's children by state, so each state is read a page at
 * a time from its newest, and collection updates keep what is read current.
 * Summaries merge by version, so an older page cannot undo a newer update,
 * and a subagent once deleted stays deleted. A state shows its subagents
 * only as far down as its pages have reached: one that an update moves to a
 * place further down shows when the page there is read, rather than out of
 * order at the end.
 *
 * An update changes only the rows it names, and [live] or [ended] is built
 * again only when a row within its reach changes. Not thread-safe.
 */
class SubagentList(val parent: String, val call: String? = null) {

    private val byId = HashMap<String, ChildSummary>()
    private val byState = EnumMap<ChildState, TreeMap<Place, ChildSummary>>(ChildState::class.java).apply {
        for (state in ChildState.entries) put(state, TreeMap(newestFirst))
    }
    private val read = EnumMap<ChildState, Reached>(ChildState::class.java)
    private val deleted = HashSet<String>()
    private var shownLive: List<ChildSummary>? = emptyList()
    private var shownEnded: List<ChildSummary>? = emptyList()

    /**
     * Working subagents and then idle ones, newest first, as far as their
     * pages have been read. Idle ones follow only once every working page
     * has been read, so that an idle row never shows above a working one.
     */
    val live: List<ChildSummary>
        get() = shownLive ?: (shown(ChildState.Working) + if (exhausted(ChildState.Working)) shown(ChildState.Idle) else emptyList())
            .also { shownLive = it }

    /**
     * Ended subagents, most recently ended first, as far as their pages
     * have been read. They follow only once every live page has been read,
     * so that an ended row never shows above a live one.
     */
    val ended: List<ChildSummary>
        get() = shownEnded ?: (if (liveRead()) shown(ChildState.Ended) else emptyList()).also { shownEnded = it }

    /** Whether the first page of [state] has been read. */
    fun started(state: ChildState): Boolean = state in read

    /** Whether every page of [state] has been read. */
    fun exhausted(state: ChildState): Boolean = read[state]?.let { it.next == null } == true

    /** Where the next page of [state] starts, or null before the first page and after the last. */
    fun next(state: ChildState): String? = read[state]?.next

    /** How many pages of [state] have been read. */
    fun pages(state: ChildState): Int = read[state]?.pages ?: 0

    /** Whether the pages of [state] read here reach at least as far down as those of [other]. */
    fun reaches(other: SubagentList, state: ChildState): Boolean {
        val theirs = other.read[state] ?: return true
        val mine = read[state] ?: return false
        val place = mine.place ?: return true
        return theirs.place != null && newestFirst.compare(place, theirs.place) >= 0
    }

    /**
     * Merges the next page of [state] and moves the state's reach down to
     * the page's end, where [nextPage] says the following page starts.
     */
    fun page(state: ChildState, agents: List<AgentSummary>, nextPage: String?) {
        val endedWaiting = !liveRead()
        for (agent in agents) merge(agent)
        read[state] = Reached(nextPage, nextPage?.let(::placeOf), pages(state) + 1)
        if (state.live) shownLive = null else shownEnded = null
        // The last live page lets the ended rows show.
        if (endedWaiting && liveRead()) shownEnded = null
    }

    private fun liveRead(): Boolean = exhausted(ChildState.Working) && exhausted(ChildState.Idle)

    /** Merges a collection update. Returns whether a row of this parent changed. */
    fun update(agents: List<AgentSummary>, removed: Collection<String>): Boolean {
        var changed = false
        for (id in removed) {
            deleted += id
            val known = byId.remove(id) ?: continue
            val place = placeOf(known)
            byState.getValue(known.state).remove(place)
            changed(known.state, place)
            changed = true
        }
        for (agent in agents) if (merge(agent)) changed = true
        return changed
    }

    /** Stores [agent] if this list holds it, by its parent and call, and it is newer than what is known of it. Returns whether it was stored. */
    private fun merge(agent: AgentSummary): Boolean {
        if (agent !is ChildSummary || agent.parent.agent != parent || agent.id in deleted) return false
        if (call != null && agent.parent.call != call) return false
        val known = byId[agent.id]
        if (known != null && compareDecimal(agent.version, known.version) <= 0) return false
        if (known != null) {
            val place = placeOf(known)
            byState.getValue(known.state).remove(place)
            changed(known.state, place)
        }
        val place = placeOf(agent)
        byId[agent.id] = agent
        byState.getValue(agent.state)[place] = agent
        changed(agent.state, place)
        return true
    }

    /** Builds the rows of [state] again if [place] is within its reach, where the change shows. */
    private fun changed(state: ChildState, place: Place) {
        val reached = read[state] ?: return
        if (reached.place != null && newestFirst.compare(place, reached.place) > 0) return
        if (state.live) shownLive = null else shownEnded = null
    }

    private fun shown(state: ChildState): List<ChildSummary> {
        val reached = read[state] ?: return emptyList()
        val rows = byState.getValue(state)
        val place = reached.place ?: return ArrayList(rows.values)
        return ArrayList(rows.headMap(place, true).values)
    }

    /** How far a state's pages have reached: down to and including [place], or all of it while that is null. */
    private class Reached(val next: String?, val place: Place?, val pages: Int)
}

/** A subagent's place in its state: when it entered it, then its ID. */
private class Place(val order: String, val id: String)

/** Newest first, as `direction=backward` lists them. */
private val newestFirst: Comparator<Place> = Comparator { a, b ->
    val order = compareDecimal(b.order, a.order)
    if (order != 0) order else compareDecimal(b.id, a.id)
}

private fun placeOf(agent: ChildSummary): Place =
    placeOf(agent.position)?.takeIf { it.id == agent.id } ?: Place(agent.since.toString(), agent.id)

/** Reads `<state>:<order>:<id>`. */
private fun placeOf(position: String): Place? {
    val first = position.indexOf(':')
    val second = position.indexOf(':', first + 1)
    if (first < 0 || second < 0) return null
    return Place(position.substring(first + 1, second), position.substring(second + 1))
}
