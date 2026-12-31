package org.halo.fleet.ui.conversation

import org.halo.fleet.ui.queue.MessagesRead
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import org.halo.fleet.api.ServerSentEvent
import org.halo.fleet.api.SubscriptionStatus
import org.halo.fleet.api.SubscriptionUpdate
import org.halo.fleet.sync.AgentCollection
import org.halo.fleet.sync.AgentUpdate
import org.halo.fleet.sync.Conversation
import org.halo.fleet.sync.ConversationState
import org.halo.fleet.sync.FleetJson
import org.halo.fleet.sync.compareDecimal
import org.halo.fleet.ui.trace.RenderedTrace

/**
 * One agent's conversation as this session last held it, with the revision
 * its update stream resumes after, so that opening the agent again shows it
 * at once and catches up from there.
 */
class CachedConversation internal constructor(val agent: String) {
    var conversation = Conversation()
        internal set

    /**
     * The revision to resume the update stream after: the smallest read
     * revision once loaded, then each update's as it is applied. Null until
     * the conversation loads, and after a reset until it loads again.
     */
    var revision: String? = null
        internal set

    var oldest: String? = null
        internal set
    var hasOlder = false
        internal set

    /** Whether [conversation] has loaded, even if a reset since means it must be read again. */
    var loaded = false
        internal set

    /** How far back a conversation reloaded after a reset loads, to keep the history the reader had. */
    internal var reloadTo: String? = null

    /** The chat as last drawn, and the snapshot it was drawn from, to show at once on return. */
    internal var chat: Pair<ConversationState, RenderedChat>? = null

    /** Older history around the saved reading position. */
    internal var earlier: HistorySpan? = null

    /** Retained screens may have been stopped when the cache saw a deletion or reset. */
    internal var historyGeneration = 0
        private set

    internal fun discardEarlier() {
        earlier = null
        historyGeneration++
    }

    /** Trace as last drawn. */
    internal var trace: RenderedTrace? = null

    /**
     * The newest read of the pending messages after changes to them, which
     * a conversation read again takes too, since its own read may be older
     * and the changes it confirmed no longer show.
     */
    internal var messagesRead: MessagesRead? = null

    /** Whether the agent was found to have a subagent, which stays true, so that opening it again need not ask. */
    internal var hasSubagents = false

    /** Open screens holding this conversation, which keep it cached. */
    internal var holders = 0

    /** Started screens following this conversation themselves. */
    internal var viewers = 0

    /** The update stream followed while no screen shows the agent. */
    internal var following: Job? = null

    internal var deleted = false

    internal val events: Int get() = conversation.state.value.events.size + (earlier?.entries?.size ?: 0)

    /**
     * Applies the agent's update stream after [revision] to [conversation]
     * until it ends, which it does only when Fleet refused the token.
     * Throws [StreamReset] when Fleet cannot resume it.
     */
    internal suspend fun followUpdates(
        follow: (path: String, after: String?) -> Flow<SubscriptionUpdate>,
        decoding: CoroutineDispatcher,
        onHistoryRemoved: () -> Unit = {},
        onStatus: (SubscriptionStatus) -> Unit,
    ) {
        val log = conversation
        follow("/agents/$agent/subscription", revision)
            .mapNotNull { update ->
                when (update) {
                    is SubscriptionUpdate.Status, is SubscriptionUpdate.Reset -> update
                    is ServerSentEvent ->
                        if (update.type != "update" || update.id == null) {
                            null
                        } else {
                            Revised(update.id, FleetJson.decodeFromString(AgentUpdate.serializer(), update.data))
                        }
                }
            }
            .flowOn(decoding)
            .collect { update ->
                when (update) {
                    is SubscriptionUpdate.Status -> onStatus(update.status)
                    is SubscriptionUpdate.Reset -> throw StreamReset(update.status)
                    is Revised -> {
                        log.update(update.update, update.revision)
                        if (update.update.events.any { it.isDeleted }) {
                            discardEarlier()
                            onHistoryRemoved()
                        }
                        val current = revision
                        if (log === conversation && (current == null || compareDecimal(update.revision, current) > 0)) {
                            revision = update.revision
                        }
                    }
                }
            }
    }

    /** Keeps what was loaded in view, but reads it again before following, as after a reset. */
    internal fun mustReload() {
        discardEarlier()
        reloadTo = if (hasOlder) oldest else "0"
        revision = null
    }

    private class Revised(val revision: String, val update: AgentUpdate)
}

/** Fleet cannot resume the stream, with this status. */
internal class StreamReset(val status: Int) : Exception()

/**
 * Conversations kept for the session, most recently viewed last, so that
 * moving between agents shows each at once and resumes its update stream
 * from the revision it held rather than reading it again.
 *
 * It keeps at most [maxAgents] conversations and [maxEvents] loaded events
 * in all, forgetting the least recently viewed first, but never one an open
 * screen holds or one kept live. While the app is in the foreground, between
 * [start] and [stop], the update streams of the [liveAgents] most recently
 * viewed agents that no screen shows keep running, so they are current on
 * return. A screen showing an agent follows it itself. Deleted agents are
 * forgotten.
 *
 * Use it from the main thread. [scope] should dispatch rather than run at
 * once, so that a stream handed over within one frame, as when the app
 * stops, never connects.
 */
class ConversationCache(
    private val scope: CoroutineScope,
    private val follow: (path: String, after: String?) -> Flow<SubscriptionUpdate>,
    private val agents: AgentCollection,
    private val positions: ReadingPositions,
    private val decoding: CoroutineDispatcher = Dispatchers.Default,
    private val maxAgents: Int = MAX_AGENTS,
    private val maxEvents: Int = MAX_EVENTS,
    private val liveAgents: Int = LIVE_AGENTS,
) {
    /** By recency of viewing, least recent first. */
    private val entries = LinkedHashMap<String, CachedConversation>()
    private var foreground = false

    init {
        scope.launch { agents.removals.collect(::forget) }
    }

    /** The agents cached, least recently viewed first. */
    val cached: List<String> get() = entries.keys.toList()

    /** Trace of [agent] as this session last drew it, or null. */
    fun trace(agent: String): RenderedTrace? = entries[agent]?.trace

    /** The agents whose update streams run with no screen showing them. */
    val live: List<String> get() = entries.values.filter { it.following?.isActive == true }.map { it.agent }

    /** The conversation of [agent] for a screen to hold until it [release]s it. */
    fun take(agent: String): CachedConversation {
        val entry = entries[agent] ?: CachedConversation(agent)
        entry.holders++
        if (!entry.deleted && !agents.isDeleted(agent)) entries[agent] = entry
        return entry
    }

    fun release(entry: CachedConversation) {
        entry.holders--
        update()
    }

    /** Says that a screen shows the agent and follows it itself, which makes it the most recently viewed. */
    fun attach(entry: CachedConversation) {
        entry.viewers++
        entry.following?.cancel()
        entry.following = null
        if (!entry.deleted && !agents.isDeleted(entry.agent)) {
            entries.remove(entry.agent)
            entries[entry.agent] = entry
        }
        update()
    }

    fun detach(entry: CachedConversation) {
        entry.viewers--
        update()
    }

    /** Keeps the most recently viewed agents live, as the app comes to the foreground. */
    fun start() {
        foreground = true
        update()
    }

    /** Stops every stream it runs, as the app leaves the foreground. */
    fun stop() {
        foreground = false
        update()
    }

    fun stashUnsupported(agent: String) {
        entries[agent]?.conversation?.stashUnsupported()
    }

    /** Merges a read of [agent]'s pending messages into its conversation, if this session holds it. */
    fun readMessages(agent: String, read: MessagesRead) {
        val entry = entries[agent] ?: return
        if (read.stashed) {
            entry.conversation.readStash(read.records, read.revision)
            return
        }
        entry.conversation.readMessages(read.records, read.revision)
        val held = entry.messagesRead
        if (held == null || compareDecimal(read.revision, held.revision) > 0) entry.messagesRead = read
    }

    /** Forgets deleted agents. */
    fun forget(removed: Collection<String>) {
        for (id in removed) {
            val entry = entries.remove(id) ?: continue
            entry.discardEarlier()
            entry.deleted = true
            entry.following?.cancel()
            entry.following = null
        }
    }

    /** Follows the live agents and stops the rest, then forgets what is over the limits. */
    private fun update() {
        val live = if (foreground) {
            entries.values.reversed().asSequence().filter { it.viewers == 0 }.take(liveAgents).toSet()
        } else {
            emptySet()
        }
        for (entry in entries.values) {
            if (entry in live && entry.revision != null) {
                if (entry.following?.isActive != true) entry.following = followInBackground(entry)
            } else {
                entry.following?.cancel()
                entry.following = null
            }
        }
        var events = entries.values.sumOf { it.events }
        val iterator = entries.values.iterator()
        while (iterator.hasNext() && (entries.size > maxAgents || events > maxEvents)) {
            val entry = iterator.next()
            if (entry.holders > 0 || entry.viewers > 0 || entry in live) continue
            iterator.remove()
            events -= entry.events
        }
    }

    private fun followInBackground(entry: CachedConversation): Job = scope.launch {
        try {
            entry.followUpdates(follow, decoding) {}
        } catch (e: CancellationException) {
            throw e
        } catch (reset: StreamReset) {
            // As when a screen follows it: gone at 404, and otherwise read again when next shown.
            if (reset.status == 404) {
                val removed = agents.deleteTree(entry.agent, entry.conversation.metadata?.parent?.agent)
                positions.forget(removed + entry.agent)
                forget(removed + entry.agent)
            } else {
                entry.mustReload()
            }
        }
    }

    companion object {
        const val MAX_AGENTS = 8
        const val MAX_EVENTS = 20_000
        const val LIVE_AGENTS = 2
    }
}
