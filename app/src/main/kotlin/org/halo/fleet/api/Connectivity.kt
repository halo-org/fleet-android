package org.halo.fleet.api

import androidx.annotation.StringRes
import org.halo.fleet.R
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Says how long the connection to Fleet has been down, so that brief
 * interruptions stay quiet. A device without network counts as down even
 * while streams look open. [now] reads a clock in milliseconds.
 */
class Connectivity(private val now: () -> Long, private val online: () -> Boolean) {

    enum class Stage {
        Live,

        /** A problem that may still resolve by itself. */
        Grace,

        /** Worth mentioning. */
        Slow,

        Lost,
        Offline,
    }

    enum class Problem(@param:StringRes val message: Int) {
        Connecting(R.string.connection_connecting),
        Reconnecting(R.string.connection_reconnecting),
        Lost(R.string.connection_lost),
        Offline(R.string.connection_offline),
    }

    var live = false
        private set

    /** Whether the connection has ever been live. */
    var connected = false
        private set

    private var since = now()

    val stage: Stage
        get() {
            if (live) return Stage.Live
            val elapsed = elapsed()
            return when {
                elapsed < SLOW_AFTER -> Stage.Grace
                !online() -> Stage.Offline
                elapsed < LOST_AFTER -> Stage.Slow
                else -> Stage.Lost
            }
        }

    /** What to tell the user, or null while the connection is fine or may still recover. */
    val problem: Problem?
        get() = when (stage) {
            Stage.Offline -> Problem.Offline
            Stage.Lost -> Problem.Lost
            Stage.Slow -> if (connected) Problem.Reconnecting else Problem.Connecting
            Stage.Live, Stage.Grace -> null
        }

    /** Records whether every stream that matters is live, and returns whether that changed. */
    fun set(live: Boolean): Boolean {
        val reallyLive = live && online()
        if (reallyLive == this.live) return false
        this.live = reallyLive
        if (reallyLive) connected = true else since = now()
        return true
    }

    /** Starts a new grace period, for a reconnect the app started itself. Returns whether anything changed. */
    fun restart(): Boolean {
        if (live) return false
        since = now()
        return true
    }

    /** How long until the stage changes by itself, or null when it will not. */
    fun untilNextStage(): Duration? {
        if (live) return null
        val elapsed = elapsed()
        return listOf(SLOW_AFTER, LOST_AFTER).firstOrNull { it > elapsed }?.minus(elapsed)
    }

    private fun elapsed(): Duration = (now() - since).milliseconds

    companion object {
        val SLOW_AFTER = 4.seconds
        val LOST_AFTER = 15.seconds
    }
}
