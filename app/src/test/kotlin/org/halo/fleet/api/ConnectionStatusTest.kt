package org.halo.fleet.api

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** The pill's wording follows the connection over time, without anyone asking again. */
@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionStatusTest {

    private val online = MutableStateFlow(true)

    private fun TestScope.status() =
        ConnectionStatus(backgroundScope, Connectivity(now = { testScheduler.currentTime }, online = { online.value }), online)

    private val ConnectionStatus.problem get() = state.value.problem

    @Test
    fun `a problem is named once it lasts, and serious once it lasts longer`() = runTest {
        val status = status()
        advanceTimeBy(3_999)
        assertEquals(null, status.problem)
        advanceTimeBy(2)
        assertEquals(Connectivity.Problem.Connecting, status.problem)
        advanceTimeBy(11_000)
        assertEquals(Connectivity.Problem.Lost, status.problem)

        status.set(true)
        assertEquals(Connectivity.Stage.Live, status.state.value.stage)
        status.set(false)
        advanceTimeBy(4_001)
        assertEquals(Connectivity.Problem.Reconnecting, status.problem)
    }

    @Test
    fun `losing the network goes offline after the grace period, and a restart gives a new one`() = runTest {
        val status = status()
        status.set(true)
        runCurrent()
        online.value = false
        runCurrent()
        assertEquals(Connectivity.Stage.Grace, status.state.value.stage)
        advanceTimeBy(4_001)
        assertEquals(Connectivity.Problem.Offline, status.problem)

        status.restart()
        assertEquals(null, status.problem)
        advanceTimeBy(4_001)
        assertEquals(Connectivity.Problem.Offline, status.problem)
    }
}
