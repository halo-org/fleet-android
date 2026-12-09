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
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonNull
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.sync.AgentDetails
import org.halo.fleet.sync.AgentsPage
import org.halo.fleet.sync.ChildState
import org.halo.fleet.sync.ChildSummary
import org.halo.fleet.sync.CollectionChange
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
 * Collection updates for these subagents apply as they arrive. When the
 * collection stream starts afresh after a revision newer than a page read
 * here, or while a page is on its way, or after Fleet refused to resume,
 * changes may have been missed, so the subagents are read again, as far
 * down each state as before, into a new list, which replaces the old one
 * once ready. Until it does, nothing more is read into the old one.
 * [restore] reads as many pages as were read before the process died.
 *
 * It reads the parent without [parentKnown], and again whenever the
 * collection stream starts afresh, since a deletion before then would go
 * unseen. [onParent] hears it, or null when Fleet no longer has it.
 *
 * Use it from the main thread. Pages are decoded on [decoding].
 */
class SubagentsModel(
    val parent: String,
    val call: String? = null,
    private val read: suspend (path: String) -> ApiResponse,
    changes: Flow<CollectionChange> = emptyFlow(),
    scope: CoroutineScope,
    restore: PagesRead? = null,
    parentKnown: Boolean = true,
    private val onParent: (AgentDetails?) -> Unit = {},
    private val decoding: CoroutineDispatcher = Dispatchers.Default,
    private val slowAfter: Duration = 1.seconds,
) : ViewModel(scope) {

    private var list = SubagentList(parent, call)

    /** A list being read again, after a fresh start of the stream or process death, which takes over once read. */
    private var fresh: SubagentList? = null

    /** How many pages a restore after process death reads, kept to read again after a failure. */
    private var restoring: PagesRead? = null

    /** The oldest revision a page was read at, or null before any. */
    private var oldestRead: String? = null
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
            changes.collect { change ->
                when (change) {
                    is CollectionChange.Update -> {
                        fresh?.update(change.update.agents, change.update.removed)
                        if (list.update(change.update.agents, change.update.removed)) publish()
                    }
                    is CollectionChange.Restart -> {
                        if (missed(change)) refresh()
                        // The stream starts after this revision, so a deletion of the parent before it would go unseen.
                        readParent()
                    }
                }
            }
        }
        if (!parentKnown) readParent()
        if (restore != null && restore.any { it > 0 }) restore(restore)
    }

    /** How many pages of each state have been read, or are being read again, for [restore]. */
    fun pagesRead(): PagesRead = restoring ?: IntArray(ChildState.entries.size) { list.pages(ChildState.entries[it]) }

    /** Whether what was read, or is on its way, may lack changes from before [restart]. */
    private fun missed(restart: CollectionChange.Restart): Boolean {
        if (loading.values.any { it.isActive } || refreshing?.isActive == true) return true
        val oldest = oldestRead ?: return fresh != null
        return restart.reset || compareDecimal(oldest, restart.revision) < 0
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
        if (shown.add(view) && !started(view)) load(view)
    }

    /** Reads the next page of [view], or retries its last read. */
    fun load(view: SubagentView) {
        if (refreshing?.isActive == true) return
        // A replacement that failed is read again first, so that nothing is read into the list it replaces.
        if (fresh != null) {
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

    private suspend fun readPage(into: SubagentList, state: ChildState) {
        val from = into.next(state)?.let { "&from=${encode(it)}" }.orEmpty()
        val scope = call?.let { "&call=${encode(it)}" }.orEmpty()
        val response = read("/agents?parent=${encode(parent)}$scope&state=${state.query}&direction=backward&limit=$PAGE_SIZE$from")
        val page = withContext(decoding) { FleetJson.decodeFromJsonElement(AgentsPage.serializer(), response.data ?: JsonNull) }
        into.page(state, page.agents, page.next)
        val revision = response.revision ?: "0"
        oldestRead = oldestRead?.takeIf { compareDecimal(it, revision) <= 0 } ?: revision
        if (into === list) publish()
    }

    /**
     * Reads again into a new list, which replaces the old one once read, as
     * far down as the old one reached, or after process death as many pages
     * as were read.
     */
    private fun refresh(slowly: Boolean = false) {
        for (job in loading.values) job.cancel()
        loading.clear()
        val next = SubagentList(parent, call)
        val reach = Reach(like = if (restoring == null) list else null, pages = restoring)
        fresh = next
        oldestRead = null
        failed.clear()
        catchUp(next, reach, slowly) {
            list = next
            fresh = null
            restoring = null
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
     * [done] and reads the first page of any view that showed meanwhile.
     */
    private fun catchUp(into: SubagentList, reach: Reach, slowly: Boolean = false, done: () -> Unit) {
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
                readPages(into, reach)
                done()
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

    /** Reads each state as far as [reach], and idle pages only once the working ones run out, as Live does. */
    private suspend fun readPages(into: SubagentList, reach: Reach) {
        for (state in ChildState.entries) {
            if (state == ChildState.Idle && !into.exhausted(ChildState.Working)) continue
            while (!into.exhausted(state) && !reach.reached(into, state)) readPage(into, state)
        }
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

    private companion object {
        const val PAGE_SIZE = 100
    }
}
