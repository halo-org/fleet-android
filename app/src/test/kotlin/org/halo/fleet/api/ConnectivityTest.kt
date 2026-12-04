package org.halo.fleet.api

import org.halo.fleet.api.Connectivity.Companion.LOST_AFTER
import org.halo.fleet.api.Connectivity.Companion.SLOW_AFTER
import org.halo.fleet.api.Connectivity.Problem
import org.halo.fleet.api.Connectivity.Stage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

class ConnectivityTest {

    private var now = 0L
    private var online = true
    private val connectivity = Connectivity({ now }, { online })

    private fun tick(duration: Duration) {
        now += duration.inWholeMilliseconds
    }

    @Test
    fun `a brief interruption never leaves the grace period`() {
        connectivity.set(true)
        connectivity.set(false)
        tick(SLOW_AFTER - 1.milliseconds)
        assertEquals(Stage.Grace, connectivity.stage)
        connectivity.set(true)
        tick(LOST_AFTER)
        assertEquals(Stage.Live, connectivity.stage)
    }

    @Test
    fun `a lasting interruption escalates and says when each step comes`() {
        connectivity.set(true)
        connectivity.set(false)
        assertEquals(SLOW_AFTER, connectivity.untilNextStage())
        tick(SLOW_AFTER)
        assertEquals(Stage.Slow, connectivity.stage)
        assertEquals(LOST_AFTER - SLOW_AFTER, connectivity.untilNextStage())
        tick(LOST_AFTER - SLOW_AFTER)
        assertEquals(Stage.Lost, connectivity.stage)
        assertNull(connectivity.untilNextStage())
    }

    @Test
    fun `reconnect attempts do not restart an ongoing outage`() {
        connectivity.set(false)
        tick(LOST_AFTER)
        assertFalse(connectivity.set(false))
        assertEquals(Stage.Lost, connectivity.stage)
        assertFalse(connectivity.connected)
    }

    @Test
    fun `a restart gives an app-triggered reconnect a new grace period`() {
        tick(LOST_AFTER)
        connectivity.restart()
        assertEquals(Stage.Grace, connectivity.stage)
        tick(SLOW_AFTER)
        assertEquals(Stage.Slow, connectivity.stage)
    }

    @Test
    fun `an offline device is reported once the grace period ends`() {
        online = false
        tick(SLOW_AFTER - 1.milliseconds)
        assertEquals(Stage.Grace, connectivity.stage)
        tick(1.milliseconds)
        assertEquals(Stage.Offline, connectivity.stage)
        online = true
        assertEquals(Stage.Slow, connectivity.stage)
    }

    @Test
    fun `a device that goes offline interrupts a connection that still looks live`() {
        connectivity.set(true)
        online = false
        connectivity.set(true)
        assertEquals(Stage.Grace, connectivity.stage)
        tick(SLOW_AFTER)
        assertEquals(Stage.Offline, connectivity.stage)
    }

    @Test
    fun `a working connection has nothing to report`() {
        assertNull(connectivity.problem)
        connectivity.set(true)
        assertNull(connectivity.problem)
        connectivity.set(false)
        assertNull(connectivity.problem)
    }

    @Test
    fun `a lasting interruption is reported until the connection returns`() {
        tick(SLOW_AFTER)
        assertEquals(Problem.Connecting, connectivity.problem)
        connectivity.set(true)
        connectivity.set(false)
        tick(SLOW_AFTER)
        assertEquals(Problem.Reconnecting, connectivity.problem)
        tick(LOST_AFTER)
        assertEquals(Problem.Lost, connectivity.problem)
        online = false
        assertEquals(Problem.Offline, connectivity.problem)
        online = true
        connectivity.set(true)
        assertNull(connectivity.problem)
    }
}
