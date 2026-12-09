package org.halo.fleet.ui.subagents

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonNull
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.api.ServerSentEvent
import org.halo.fleet.api.SubscriptionStatus
import org.halo.fleet.api.SubscriptionUpdate
import org.halo.fleet.sync.AgentDetails
import org.halo.fleet.sync.AgentsPage
import org.halo.fleet.sync.AgentsUpdate
import org.halo.fleet.sync.ChildState
import org.halo.fleet.sync.ChildSummary
import org.halo.fleet.sync.FleetJson
import org.halo.fleet.sync.SubagentList
import org.halo.fleet.sync.compareDecimal
import java.net.URLEncoder
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** The two views of the Subagents screen. */
enum class SubagentView { Live, Ended }

/** What one view shows. */
@Immutable
data class SubagentRows(
    val rows: List<ChildSummary> = emptyList(),
    /** The view's first read has finished. */
    val loaded: Boolean = false,
    val loading: Boolean = false,
    /** The first read has taken long enough to say so. */
    val slow: Boolean = false,
    /** The last read failed. */
    val failed: Boolean = false,
    /** Another page follows. */
    val more: Boolean = false,
    /** How many of the view's reads have ended, however they ended, so that a view still empty after one can read on. */
    val reads: Int = 0,
)

/** How many pages of each state were read, kept across process death to read them again. */
typealias PagesRead = IntArray

/**
 * One agent's subagents for its Subagents screen, as [SubagentList] keeps
 * them: Live reads working subagents and then idle ones, and Ended reads
 * only once it is first shown, each 100 at a time, newest first, on demand.
 * With a [call], it reads and keeps only the subagents that tool call created.
 *
 * It follows the parent's subagents, or the call's, with a collection
 * stream of its own while the screen shows, as [showing] says, and
 * [foreground] says the app is in the foreground. Fleet sends this stream
 * only these subagents' changes, so an agent's subagents cost nothing
 * while no screen shows them, and a deep back stack of screens holds no
 * streams open. Shown again, the stream resumes where it was. It starts
 * from the lowest revision of the pages read, once the first is read, and
 * resumes from the last revision it reached. A page read at a lower
 * revision than the stream has every change from starts it again from
 * there, so no change between them is missed. When Fleet refuses to resume
 * a stream it had accepted, changes may have been missed, so the subagents
 * are read again, as far down each state as before, into a new list, which
 * replaces the old one once ready, and the stream starts again after them.
 * Until then, nothing more is read into the old one. Fleet would refuse
 * again a revision it refused straight after reading, so the views fail
 * and **Retry** reads again. An update that cannot be read is not passed
 * over: the stream resumes before it after [retryDelay].
 * [restore] reads as many pages as were read before the process died.
 *
 * It reads the parent without [parentKnown], and again at each of
 * [rootRestarts], when the agent list's stream starts afresh, since a
 * deletion before then would go unseen. [onParent] hears it, or null when
 * Fleet no longer has it, as when the stream reports a subagent deleted:
 * a subagent goes only with its root, so the parent's tree is gone.
 *
 * Use it from the main thread. Pages are decoded on [decoding].
 */
class SubagentsModel(
    val parent: String,
    val call: String? = null,
    private val read: suspend (path: String) -> ApiResponse,
    private val follow: (path: String, after: String?) -> Flow<SubscriptionUpdate> = { _, _ -> emptyFlow() },
    foreground: Flow<Boolean> = flowOf(true),
    rootRestarts: Flow<Unit> = emptyFlow(),
    scope: CoroutineScope,
    restore: PagesRead? = null,
    parentKnown: Boolean = true,
    private val onParent: (AgentDetails?) -> Unit = {},
    private val decoding: CoroutineDispatcher = Dispatchers.Default,
    private val slowAfter: Duration = 1.seconds,
    private val retryDelay: Duration = 5.seconds,
) : ViewModel(scope) {

    private var list = SubagentList(parent, call)

    /** A list being read again, after a fresh start of the stream or process death, which takes over once read. */
    private var fresh: SubagentList? = null

    /** How many pages a restore after process death reads, kept to read again after a failure. */
    private var restoring: PagesRead? = null

    /** Where the stream resumes: the lowest revision a page was read at, then each update's. Null before any page. */
    private var revision: String? = null

    /** Whether Fleet has accepted a stream from [revision], or one it led to, rather than only given it with a page. */
    private var accepted = false

    /** Whether Fleet refused a stream from a revision it had just given, which waits for **Retry**. */
    private var refused = false

    /** The revision after which the stream has every change, since the list was first read or read again. Null until it starts. */
    private var coveredFrom: String? = null
    private var streaming: Job? = null
    private var following = false
    private val showing = MutableStateFlow(false)

    /** The status of the stream while it runs, for the connection status of the screen showing it. */
    var streamStatus by mutableStateOf<SubscriptionStatus?>(null)
        private set
    private val loading = HashMap<SubagentView, Job>()
    private val slow = HashSet<SubagentView>()
    private val failed = HashSet<SubagentView>()
    private var shown = HashSet<SubagentView>()
    private val readsEnded = IntArray(SubagentView.entries.size)
    private var refreshing: Job? = null

    var live by mutableStateOf(SubagentRows())
        private set

    var ended by mutableStateOf(SubagentRows())
        private set

    init {
        viewModelScope.launch {
            combine(foreground, showing) { inForeground, shown -> inForeground && shown }.distinctUntilChanged().collect {
                following = it
                if (it) follow() else stopFollowing()
            }
        }
        viewModelScope.launch {
            // The agent stream starts after its first page, so a deletion of the parent before it would go unseen.
            rootRestarts.collect { readParent() }
        }
        if (!parentKnown) readParent()
        if (restore != null && restore.any { it > 0 }) restore(restore)
    }

    /** Says whether the screen shows. Until it first does, nothing is followed. */
    fun showing(shown: Boolean) {
        showing.value = shown
    }

    /** How many pages of each state have been read, or are being read again, for [restore]. */
    fun pagesRead(): PagesRead = restoring ?: IntArray(ChildState.entries.size) { list.pages(ChildState.entries[it]) }

    /**
     * Follows the stream from [revision], unless it is running or nothing
     * has been read or a list is being read again. With [restart], a running
     * stream starts again from there.
     */
    private fun follow(restart: Boolean = false) {
        val after = revision
        if (!following || after == null || fresh != null || refused || (streaming?.isActive == true && !restart)) return
        // Restarting keeps the status the screen shows until the new stream reports its own.
        streaming?.cancel()
        if (coveredFrom == null) coveredFrom = after
        val scope = call?.let { "&call=${encode(it)}" }.orEmpty()
        streaming = viewModelScope.launch {
            try {
                follow("/agents/subscription?parent=${encode(parent)}$scope", after)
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
                    .collect { item ->
                        when (item) {
                            is StreamItem.Status -> {
                                if (item.status == SubscriptionStatus.Live) accepted = true
                                streamStatus = item.status
                            }
                            // Fleet may have started again with fewer revisions, so no earlier read can be trusted.
                            StreamItem.Reset -> if (accepted) refresh() else refuse()
                            is StreamItem.Changes -> {
                                // An update without changes only moves the stream on.
                                revision = item.revision
                                accepted = true
                                if (list.update(item.update.agents, item.update.removed)) publish()
                                if (item.update.removed.isNotEmpty()) onParent(null)
                            }
                        }
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // An update that cannot be read is not passed over: the stream resumes before it after a pause.
                streamStatus = SubscriptionStatus.Offline
                delay(retryDelay)
                streaming = null
                follow()
            }
        }
    }

    private fun stopFollowing() {
        streaming?.cancel()
        streaming = null
        streamStatus = null
    }

    /** Stops at a refusal of what was just read, which the views show as a failure until **Retry**. */
    private fun refuse() {
        stopFollowing()
        refused = true
        failed += shown
        publish()
    }

    /**
     * Notes a page of [list] read at [read]. Before the stream starts, it
     * starts from the lowest such revision. Once it has, a page read at a
     * lower revision than it has every change from starts it again from
     * there, so that no change between them is missed.
     */
    private fun readAt(read: String) {
        val covered = coveredFrom
        val pending = revision
        if (covered == null) {
            if (pending == null || compareDecimal(read, pending) < 0) {
                revision = read
                accepted = false
            }
            follow()
        } else if (compareDecimal(read, covered) < 0) {
            coveredFrom = read
            revision = read
            accepted = false
            follow(restart = true)
        }
    }

    private fun readParent() {
        viewModelScope.launch {
            try {
                val response = read("/agents/${encode(parent)}")
                onParent(withContext(decoding) { FleetJson.decodeFromJsonElement(AgentDetails.serializer(), response.data ?: JsonNull) })
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiError) {
                if (e.status == 404) onParent(null)
            } catch (_: Exception) {
                // The parent stays named by its ID.
            }
        }
    }

    /** Says that [view] is showing. Showing it for the first time reads its first page. */
    fun show(view: SubagentView) {
        if (!shown.add(view) || started(view)) return
        // A refused stream waits for Retry in every view.
        if (refused) {
            failed += view
            publish()
        } else {
            load(view)
        }
    }

    /** Reads the next page of [view], or retries its last read. */
    fun load(view: SubagentView) {
        if (refreshing?.isActive == true) return
        // A replacement that failed is read again first, so that nothing is read into the list it replaces,
        // and so is a list whose stream Fleet refused.
        if (fresh != null || refused) {
            refresh()
            return
        }
        if (loading[view]?.isActive == true || (started(view) && !more(view))) return
        val reading = list
        failed -= view
        loading[view] = viewModelScope.launch {
            val slowly = launch {
                delay(slowAfter)
                slow += view
                publish()
            }
            try {
                when (view) {
                    SubagentView.Live -> readLive(reading)
                    SubagentView.Ended -> readPage(reading, ChildState.Ended)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (reading === list) failed += view
            } finally {
                slowly.cancel()
                slow -= view
                if (loading[view] === coroutineContext.job) loading.remove(view)
                readsEnded[view.ordinal]++
                publish()
            }
        }
        publish()
    }

    /** Working pages until they run out, then idle ones. The first idle page follows the last working one at once. */
    private suspend fun readLive(into: SubagentList) {
        val readWorking = !into.exhausted(ChildState.Working)
        if (readWorking) readPage(into, ChildState.Working)
        if (into.exhausted(ChildState.Working) && !into.exhausted(ChildState.Idle) && (!readWorking || !into.started(ChildState.Idle))) {
            readPage(into, ChildState.Idle)
        }
    }

    /** Reads the next page of [state] into [into]. Returns the revision it was read at. */
    private suspend fun readPage(into: SubagentList, state: ChildState): String {
        val from = into.next(state)?.let { "&from=${encode(it)}" }.orEmpty()
        val scope = call?.let { "&call=${encode(it)}" }.orEmpty()
        val response = read("/agents?parent=${encode(parent)}$scope&state=${state.query}&direction=backward&limit=$PAGE_SIZE$from")
        val page = withContext(decoding) { FleetJson.decodeFromJsonElement(AgentsPage.serializer(), response.data ?: JsonNull) }
        into.page(state, page.agents, page.next)
        val revision = response.revision ?: "0"
        if (into === list) {
            readAt(revision)
            publish()
        }
        return revision
    }

    /**
     * Reads again into a new list, which replaces the old one once read and
     * is followed from there, as far down as the old one reached, or after
     * process death as many pages as were read.
     */
    private fun refresh(slowly: Boolean = false) {
        for (job in loading.values) job.cancel()
        loading.clear()
        stopFollowing()
        coveredFrom = null
        refused = false
        val next = SubagentList(parent, call)
        val reach = Reach(like = if (restoring == null) list else null, pages = restoring)
        fresh = next
        failed.clear()
        catchUp(next, reach, slowly) { lowest ->
            list = next
            fresh = null
            restoring = null
            revision = lowest
            accepted = false
            follow()
        }
    }

    /** Reads as many pages as before, showing them together once read, so that the list opens where it was. */
    private fun restore(pages: PagesRead) {
        shown += SubagentView.entries.filter { started(it, pages) }
        restoring = pages
        refresh(slowly = true)
    }

    /**
     * Reads into [into] as far as [reach] while the views wait, then calls
     * [done] with the lowest revision read, and reads the first page of any
     * view that showed meanwhile.
     */
    private fun catchUp(into: SubagentList, reach: Reach, slowly: Boolean = false, done: (lowest: String?) -> Unit) {
        refreshing?.cancel()
        refreshing = viewModelScope.launch {
            val waiting = if (slowly) {
                launch {
                    delay(slowAfter)
                    slow += shown
                    publish()
                }
            } else {
                null
            }
            var read = false
            try {
                done(readPages(into, reach))
                read = true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed += shown
            } finally {
                waiting?.cancel()
                slow.clear()
                for (view in SubagentView.entries) readsEnded[view.ordinal]++
            }
            refreshing = null
            if (read) for (view in shown) if (!started(view)) load(view)
            publish()
        }
        publish()
    }

    /**
     * Reads each state as far as [reach], and idle pages only once the
     * working ones run out, as Live does. Returns the lowest revision read.
     */
    private suspend fun readPages(into: SubagentList, reach: Reach): String? {
        var lowest: String? = null
        for (state in ChildState.entries) {
            if (state == ChildState.Idle && !into.exhausted(ChildState.Working)) continue
            while (!into.exhausted(state) && !reach.reached(into, state)) {
                val read = readPage(into, state)
                lowest = lowest?.takeIf { compareDecimal(it, read) <= 0 } ?: read
            }
        }
        return lowest
    }

    /**
     * How far a list read again must reach in each state: as far down as
     * [like], or after process death, as many [pages] as were read.
     */
    private class Reach(private val like: SubagentList?, private val pages: PagesRead?) {
        fun reached(into: SubagentList, state: ChildState): Boolean {
            // Live reads the first idle page as soon as the working ones run out.
            if (state == ChildState.Idle && started(ChildState.Working) && !into.started(ChildState.Idle)) return false
            return like?.let { into.reaches(it, state) } ?: (into.pages(state) >= pages!![state.ordinal])
        }

        private fun started(state: ChildState): Boolean = like?.started(state) ?: (pages!![state.ordinal] > 0)
    }

    private fun started(view: SubagentView, pages: PagesRead): Boolean = when (view) {
        SubagentView.Live -> pages[ChildState.Working.ordinal] > 0
        SubagentView.Ended -> pages[ChildState.Ended.ordinal] > 0
    }

    private fun started(view: SubagentView): Boolean = when (view) {
        SubagentView.Live -> list.started(ChildState.Working)
        SubagentView.Ended -> list.started(ChildState.Ended)
    }

    private fun more(view: SubagentView): Boolean = when (view) {
        SubagentView.Live -> !list.exhausted(ChildState.Working) || !list.exhausted(ChildState.Idle)
        SubagentView.Ended -> !list.exhausted(ChildState.Ended)
    }

    private fun publish() {
        val busy = refreshing?.isActive == true
        live = rows(SubagentView.Live, list.live, busy)
        ended = rows(SubagentView.Ended, list.ended, busy)
    }

    private fun rows(view: SubagentView, rows: List<ChildSummary>, refreshing: Boolean): SubagentRows {
        val loading = refreshing || loading[view]?.isActive == true
        return SubagentRows(
            rows = rows,
            loaded = started(view),
            loading = loading,
            slow = view in slow,
            failed = view in failed && !loading,
            more = started(view) && more(view),
            reads = readsEnded[view.ordinal],
        )
    }

    private fun encode(value: String): String = URLEncoder.encode(value, Charsets.UTF_8)

    private val ChildState.query: String
        get() = when (this) {
            ChildState.Working -> "working"
            ChildState.Idle -> "idle"
            ChildState.Ended -> "ended"
        }

    private sealed interface StreamItem {
        class Status(val status: SubscriptionStatus) : StreamItem
        data object Reset : StreamItem
        class Changes(val revision: String, val update: AgentsUpdate) : StreamItem
    }

    private companion object {
        const val PAGE_SIZE = 100
    }
}
