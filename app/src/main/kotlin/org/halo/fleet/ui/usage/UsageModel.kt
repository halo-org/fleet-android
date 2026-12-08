package org.halo.fleet.ui.usage

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.halo.fleet.api.failureMessage
import org.halo.fleet.usage.Dimension
import org.halo.fleet.usage.Period
import org.halo.fleet.usage.UsageData
import org.halo.fleet.usage.UsageFilter
import org.halo.fleet.usage.UsageReader
import org.halo.fleet.usage.UsageView
import org.halo.fleet.usage.presentUsage
import java.time.ZoneId

/**
 * What Usage shows, kept while the app is open so that it returns as it
 * was left: the period, the dimension, the model or role chosen, whether
 * figures are exact, the palette slot of each model and role, and the
 * usage last read and how it was shown.
 */
@Stable
class UsageChoices {
    var period by mutableStateOf(Period.Week)
    var by by mutableStateOf(Dimension.Model)
    var filter by mutableStateOf<UsageFilter?>(null)
    var showAll by mutableStateOf(false)
    var exact by mutableStateOf(false)
    internal var slots: Map<Dimension, Map<String, Int>> = mapOf(Dimension.Model to emptyMap(), Dimension.Role to emptyMap())
    internal var last: UsageView? = null
}

/**
 * Usage's state: the [view] of the period read last, or why it could not
 * be read. A read in progress leaves what was shown in place, and is
 * [slow] once it has taken long enough to say so. Only the latest read
 * changes what is shown. Usage is totalled on [work], since a year can
 * hold many totals.
 */
class UsageScreenModel(
    private val reader: UsageReader,
    val choices: UsageChoices,
    private val now: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val work: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    var view: UsageView? by mutableStateOf(choices.last)
        private set

    /** Fleet's message when the last read failed. */
    var failure: String? by mutableStateOf(null)
        private set

    var slow by mutableStateOf(false)
        private set

    /** The usage shown, as read; null while a failure shows. */
    private var data: UsageData? = choices.last?.data
    private var reading: Job? = null
    private var presenting: Job? = null

    /** Counts changes to what the page shows, so a presentation begun before one is made again. */
    private var changes = 0

    /** Whether a pull started the read in progress, which the pull's indicator shows until it ends. */
    var refreshing by mutableStateOf(false)
        private set

    /**
     * Reads the period as the page opens. What an earlier visit read shows
     * meanwhile and gives way quietly, as role and skill pages do, and
     * stays if the read fails.
     */
    fun open() {
        val cached = view
        if (cached == null || cached.period != choices.period) {
            // What shows must be the period chosen, which a failed read of it left unshown.
            view = null
            data = null
            read(Read.Shown)
            return
        }
        val filter = choices.filter
        if (cached.filter != filter || cached.by != (filter?.dimension?.other ?: choices.by)) represent()
        read(Read.Behind)
    }

    /** Reads the chosen period anew, dimming what shows once that is slow. */
    fun load() = read(Read.Shown)

    /** Reads the chosen period anew for a pull, whose indicator says so. */
    fun pull() = read(Read.Pulled)

    private enum class Read { Shown, Behind, Pulled }

    private fun read(how: Read) {
        reading?.cancel()
        val period = choices.period
        // Retrying shows the page loading rather than the failure.
        failure = null
        slow = false
        refreshing = how == Read.Pulled
        reading = viewModelScope.launch {
            val waiting = if (how == Read.Shown) launch {
                delay(SLOW_MILLIS)
                slow = true
            } else null
            val read = try {
                reader.read(period, now(), zone())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                waiting?.cancel()
                slow = false
                refreshing = false
                if (how == Read.Behind) return@launch
                presenting?.cancel()
                data = null
                view = null
                failure = failureMessage(e)
                return@launch
            }
            val shown = present(read)
            ensureActive()
            waiting?.cancel()
            presenting?.cancel()
            data = read
            view = shown
            failure = null
            slow = false
            refreshing = false
        }
    }

    fun choosePeriod(period: Period) {
        if (period == choices.period) return
        choices.period = period
        choices.showAll = false
        load()
    }

    fun chooseDimension(by: Dimension) {
        if (by == choices.by && choices.filter == null) return
        choices.by = by
        choices.showAll = false
        represent()
    }

    /** Shows only the usage of [key], a model or role of the dimension shown. */
    fun choose(key: String) {
        val view = view ?: return
        choices.filter = UsageFilter(view.by, key)
        choices.showAll = false
        represent()
    }

    /** Shows all usage again, by the dimension that was chosen from. */
    fun clearFilter() {
        val filter = choices.filter ?: return
        choices.by = filter.dimension
        choices.filter = null
        choices.showAll = false
        represent()
    }

    fun showAll() {
        choices.showAll = true
    }

    fun toggleExact() {
        choices.exact = !choices.exact
    }

    /** Shows the usage read with the choices as they are now. A read that finishes later shows them too. */
    private fun represent() {
        changes++
        val data = data ?: return
        presenting?.cancel()
        presenting = viewModelScope.launch {
            val shown = present(data)
            ensureActive()
            view = shown
        }
    }

    /**
     * [data] as the choices show it, totalled on [work], and totalled again
     * if they change meanwhile. Palette slots are taken from a copy and kept
     * only by the presentation that is shown.
     */
    private suspend fun present(data: UsageData): UsageView {
        while (true) {
            val asked = changes
            val by = choices.by
            val filter = choices.filter
            val memory = choices.slots.mapValues { HashMap(it.value) }
            val view = withContext(work) { presentUsage(data, by, filter, memory) }
            currentCoroutineContext().ensureActive()
            if (asked != changes) continue
            choices.slots = memory
            choices.last = view
            return view
        }
    }

    companion object {
        const val SLOW_MILLIS = 500L
    }
}
