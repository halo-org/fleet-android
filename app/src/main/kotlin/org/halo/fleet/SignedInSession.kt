package org.halo.fleet

import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.halo.fleet.api.ConnectionStatus
import org.halo.fleet.api.Connectivity
import org.halo.fleet.api.DefaultNetwork
import org.halo.fleet.api.FleetApi
import org.halo.fleet.api.SubscriptionStatus
import org.halo.fleet.session.Session
import org.halo.fleet.sync.AgentCollection
import org.halo.fleet.sync.Roles

/**
 * What lives as long as one signed-in session. It follows Fleet between
 * [start] and [stop], which the app calls as it enters and leaves the
 * foreground. Use it from the main thread, and [close] it when the session
 * ends.
 */
class SignedInSession(val session: Session, api: FleetApi, network: DefaultNetwork) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var started = false

    val roles = Roles(read = { api.request(session, it) })

    val agents = AgentCollection(
        scope,
        read = { api.request(session, it) },
        follow = { path, after -> api.subscribe(session, path, after) },
    )

    val connection = ConnectionStatus(
        scope,
        Connectivity(now = SystemClock::elapsedRealtime, online = { network.online.value }),
        network.online,
    )

    init {
        scope.launch {
            agents.state.map { it.status == SubscriptionStatus.Live }.distinctUntilChanged().collect(connection::set)
        }
        scope.launch {
            network.regained.collect {
                if (!started) return@collect
                connection.restart()
                agents.reconnect()
            }
        }
    }

    fun start() {
        started = true
        // Returning gets a fresh chance to reconnect before a problem is reported.
        connection.restart()
        agents.start()
        scope.launch { roles.load() }
    }

    fun stop() {
        started = false
        agents.stop()
    }

    /** Reconnects at once, for **Retry now**. */
    fun retryNow() = agents.reconnect()

    fun close() = scope.cancel()
}
