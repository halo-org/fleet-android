package org.halo.fleet.sync

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonNull
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.api.ServerSentEvent
import org.halo.fleet.api.SubscriptionStatus
import org.halo.fleet.api.SubscriptionUpdate
import java.net.URLEncoder
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** The agent list as the app shows it. */
data class AgentListState(
    val agents: Agents,
    /** Every unsettled page has loaded, so the list is not missing any agent that needs attention. */
    val complete: Boolean = false,
    val settled: SettledPages = SettledPages(),
    /** The collection stream's status. */
    val status: SubscriptionStatus = SubscriptionStatus.Connecting,
    /** Counts rebuilds of the list. Children read before a rebuild need reading again. */
    val generation: Int = 0,
)

/** Settled agents load a page at a time, on demand. */
data class SettledPages(
    val loaded: Boolean = false,
    val loading: Boolean = false,
    /** Another page follows. */
    val more: Boolean = false,
    /** The last read failed. */
    val failed: Boolean = false,
)

/** A change to the collection, for views that keep their own part of it, such as one agent's subagents. */
sealed interface CollectionChange {
    /** A stream update, applied to the list at [revision]. */
    class Update(val update: AgentsUpdate, val revision: String) : CollectionChange

    /**
     * The stream starts afresh after [revision], read with the list's first
     * page. Changes up to it may have been missed, so reads older than it
     * need reading again. After a [reset], Fleet refused to resume, so no
     * earlier read can be trusted, whatever its revision: Fleet may have
     * started again with fewer revisions.
     */
    class Restart(val revision: String, val reset: Boolean) : CollectionChange
}

/**
 * Keeps the agent collection in step with Fleet for the signed-in session, as
 * Fleet Web's list does: the unsettled agents page by page, the collection
 * stream after the first page's revision, and settled agents on demand.
 *
 * It follows Fleet between [start] and [stop], which the app ties to being in
 * the foreground. Each start, [reconnect] or failure rebuilds the list from
 * the first page and resumes the stream from the last revision applied, so
 * nothing is missed and deleted agents stay deleted. A reset of the stream
 * starts over from a fresh revision. A failure retries after 5 s.
 *
 * Use it from the main thread, where [scope] runs. Responses are decoded on
 * [decoding].
 */
class AgentCollection(
    private val scope: CoroutineScope,
    private val read: suspend (path: String) -> ApiResponse,
    private val follow: (path: String, after: String?) -> Flow<SubscriptionUpdate>,
    private val decoding: CoroutineDispatcher = Dispatchers.Default,
    private val retryDelay: Duration = 5.seconds,
) {
    private var list = AgentList()
    private var generation = 0
    private var revision: String? = null
    private var complete = false
    private var status = SubscriptionStatus.Connecting
    private var settledNext: String? = null
    private var settledLoaded = false
    private var settledLoading = false
    private var settledFailed = false
    private var showingSettled = false
    private var running: Job? = null
    private var connection: CoroutineScope? = null

    private val mutableState = MutableStateFlow(AgentListState(list.snapshot))
    // Unbounded, so that applying an update and telling of it happen together, and stopping cannot fall between them.
    private val mutableRemovals = MutableSharedFlow<List<String>>(extraBufferCapacity = Int.MAX_VALUE)
    private val mutableChanges = MutableSharedFlow<CollectionChange>(extraBufferCapacity = Int.MAX_VALUE)

    val state: StateFlow<AgentListState> = mutableState.asStateFlow()

    /** Agents that Fleet reports deleted, as each update arrives. */
    val removals: SharedFlow<List<String>> = mutableRemovals.asSharedFlow()

    /** Each update as it is applied, and each fresh start of the stream. */
    val changes: SharedFlow<CollectionChange> = mutableChanges.asSharedFlow()

    /** Starts following Fleet, unless it already is. */
    fun start() {
        if (running == null) running = scope.launch { run() }
    }

    /** Stops following Fleet. The list keeps what it has. */
    fun stop() {
        running?.cancel()
        running = null
        connection = null
    }

    /** Connects again at once, as for **Retry now** or a new network. Does nothing while stopped. */
    fun reconnect() {
        if (running == null) return
        stop()
        start()
    }

    /** Says whether the Settled section is showing. Showing it loads its first page. */
    fun showSettled(showing: Boolean) {
        showingSettled = showing
        if (showing && !settledLoaded) loadSettled()
    }

    /** Whether the agent was deleted during this session. */
    fun isDeleted(id: String): Boolean = list.isDeleted(id)

    /**
     * Removes an agent that Fleet no longer has, with its whole tree, as when
     * its own stream finds it gone. [parent] comes from the agent's metadata.
     * Returns the newly removed agents, which [removals] reports too.
     */
    fun deleteTree(id: String, parent: String?): List<String> {
        val removed = list.deleteTree(id, parent)
        if (removed.isNotEmpty()) {
            publish()
            mutableRemovals.tryEmit(removed)
        }
        return removed
    }

    /** Merges a summary read elsewhere by its version, such as a subagent's from its parent's list as it opens. */
    fun merge(agent: AgentSummary) {
        list.page(listOf(agent))
        publish()
    }

    /** Loads the next settled page, or retries a failed one. */
    fun loadSettled() {
        connection?.launch { readSettled() }
    }

    /**
     * Reads every page of [parent]'s children into the list. Returns false
     * when the list was rebuilt meanwhile, which drops them, so they need
     * reading again.
     */
    suspend fun loadChildren(parent: String): Boolean {
        val reading = list
        var next: String? = null
        do {
            val from = next?.let { "&from=${encode(it)}" }.orEmpty()
            val page = readPage("/agents?parent=${encode(parent)}&limit=100$from").page
            if (list !== reading) return false
            list.page(page.agents)
            publish()
            next = page.next
        } while (next != null)
        return true
    }

    private suspend fun run() {
        var resume = true
        while (true) {
            resume = try {
                connect(resume)
            } catch (_: StreamReset) {
                false
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                status = SubscriptionStatus.Offline
                publish()
                delay(retryDelay)
                true
            }
        }
    }

    private suspend fun connect(resume: Boolean): Nothing = coroutineScope {
        connection = this
        try {
            status = SubscriptionStatus.Connecting
            publish()
            val first = readPage(UNSETTLED)
            list = list.rebuild()
            generation++
            complete = false
            settledLoaded = false
            settledNext = null
            settledFailed = false
            list.page(first.page.agents)
            publish()
            if (!resume || revision == null) {
                revision = first.revision
                mutableChanges.tryEmit(CollectionChange.Restart(first.revision ?: "0", reset = !resume))
            }
            launch { subscribe(revision) }
            var next = first.page.next
            while (next != null) {
                val page = readPage("$UNSETTLED&from=${encode(next)}").page
                list.page(page.agents)
                publish()
                next = page.next
            }
            complete = true
            publish()
            // With no agent out of Settled, its first page says whether there are any agents at all.
            if (showingSettled || list.snapshot.roots.isEmpty()) launch { readSettled() }
            awaitCancellation()
        } finally {
            if (connection === this) connection = null
        }
    }

    private suspend fun subscribe(after: String?) {
        follow("/agents/subscription", after)
            .mapNotNull { update ->
                when (update) {
                    is SubscriptionUpdate.Status -> StreamItem.Status(update.status)
                    is SubscriptionUpdate.Reset -> StreamItem.Reset
                    is ServerSentEvent ->
                        if (update.type != "update" || update.id == null) {
                            null
                        } else {
                            StreamItem.Changes(update.id, FleetJson.decodeFromString(AgentsUpdate.serializer(), update.data))
                        }
                }
            }
            .flowOn(decoding)
            .collect { update ->
                when (update) {
                    is StreamItem.Status -> {
                        status = update.status
                        publish()
                    }
                    StreamItem.Reset -> throw StreamReset()
                    is StreamItem.Changes -> {
                        revision = update.revision
                        val removed = list.update(update.update, update.revision)
                        publish()
                        mutableChanges.tryEmit(CollectionChange.Update(update.update, update.revision))
                        if (removed.isNotEmpty()) mutableRemovals.tryEmit(removed)
                    }
                }
            }
        // The stream ends without a reset only when Fleet refused the token, which ends the session.
    }

    private suspend fun readSettled() {
        if (settledLoading || (settledLoaded && settledNext == null)) return
        settledLoading = true
        settledFailed = false
        publish()
        try {
            val from = settledNext?.let { "&from=${encode(it)}" }.orEmpty()
            val page = readPage("$SETTLED$from").page
            list.page(page.agents)
            settledNext = page.next
            settledLoaded = true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            settledFailed = true
        } finally {
            settledLoading = false
            publish()
        }
    }

    private suspend fun readPage(path: String): Read {
        val response = read(path)
        val page = withContext(decoding) {
            FleetJson.decodeFromJsonElement(AgentsPage.serializer(), response.data ?: JsonNull)
        }
        return Read(page, response.revision)
    }

    private fun publish() {
        mutableState.value = AgentListState(
            agents = list.snapshot,
            complete = complete,
            settled = SettledPages(settledLoaded, settledLoading, settledNext != null, settledFailed),
            status = status,
            generation = generation,
        )
    }

    private fun encode(position: String): String = URLEncoder.encode(position, Charsets.UTF_8)

    private class Read(val page: AgentsPage, val revision: String?)

    private sealed interface StreamItem {
        class Status(val status: SubscriptionStatus) : StreamItem
        data object Reset : StreamItem
        class Changes(val revision: String, val update: AgentsUpdate) : StreamItem
    }

    private class StreamReset : Exception()

    private companion object {
        const val UNSETTLED = "/agents?inbox=unsettled&direction=backward&limit=100"
        const val SETTLED = "/agents?inbox=settled&direction=backward&limit=100"
    }
}
