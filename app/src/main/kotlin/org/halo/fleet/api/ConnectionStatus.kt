package org.halo.fleet.api

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/** The connection as the user sees it: its [stage], and what to say about it, if anything. */
data class ConnectionState(val stage: Connectivity.Stage, val problem: Connectivity.Problem?)

/**
 * Follows [connectivity] over time, updating [state] whenever the stage
 * changes, whether because the streams changed, the device's network did, or
 * enough time passed. Use it from the main thread.
 */
class ConnectionStatus(
    private val scope: CoroutineScope,
    private val connectivity: Connectivity,
    online: StateFlow<Boolean>,
) {
    private val mutableState = MutableStateFlow(current())
    private var live = false
    private var timer: Job? = null

    val state: StateFlow<ConnectionState> = mutableState.asStateFlow()

    init {
        // Being offline changes the stage even while nothing else does.
        scope.launch {
            online.drop(1).collect {
                connectivity.set(live)
                refresh()
            }
        }
        schedule()
    }

    /** Records whether every stream that matters is live. */
    fun set(live: Boolean) {
        this.live = live
        if (connectivity.set(live)) refresh()
    }

    /** Starts a new grace period, for a reconnect the app started itself. */
    fun restart() {
        if (connectivity.restart()) refresh()
    }

    private fun refresh() {
        mutableState.value = current()
        schedule()
    }

    private fun schedule() {
        timer?.cancel()
        val wait = connectivity.untilNextStage() ?: return
        timer = scope.launch {
            delay(wait)
            refresh()
        }
    }

    private fun current() = ConnectionState(connectivity.stage, connectivity.problem)
}
