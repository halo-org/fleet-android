package org.halo.fleet.api

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.halo.fleet.api.SubscriptionStatus.Connecting
import org.halo.fleet.api.SubscriptionStatus.Live
import org.halo.fleet.api.SubscriptionStatus.Offline
import org.halo.fleet.session.Session
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class SubscriptionTest {

    private val server = TestServer()
    private val session = Session(server.address, "0123456789abcdef0123456789abcdef")
    private val reconnects = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val rejected = mutableListOf<Session>()

    @After
    fun closeServer() = server.close()

    private fun TestScope.subscribe(after: String? = "0", idleTimeout: Duration = 45.seconds): Channel<SubscriptionUpdate> {
        val api = FleetApi(lazyOf(OkHttpClient()), { rejected += it }, reconnects, idleTimeout)
        val updates = Channel<SubscriptionUpdate>(Channel.UNLIMITED)
        backgroundScope.launch {
            api.subscribe(session, "/agents/subscription", after).collect { updates.send(it) }
            updates.close()
        }
        return updates
    }

    private suspend fun take() = withContext(Dispatchers.IO) { server.take() }

    private fun status(status: SubscriptionStatus) = SubscriptionUpdate.Status(status)

    private suspend fun Channel<SubscriptionUpdate>.expect(vararg expected: SubscriptionUpdate) =
        assertEquals(expected.toList(), List(expected.size) { receive() })

    @Test
    fun `resumes a dropped stream after the last event`() = runTest {
        val updates = subscribe(after = "0")

        val first = take()
        assertEquals("GET /agents/subscription HTTP/1.1", first.requestLine)
        assertEquals("0", first.headers["last-event-id"])
        assertEquals("text/event-stream", first.headers["accept"])
        assertEquals("Bearer ${session.token}", first.headers["authorization"])
        first.stream()
        first.write("id: 1\nevent: update\ndata: {}\n\ndata: no id\n\n")
        updates.expect(status(Connecting), status(Live), ServerSentEvent("update", "{}", "1"), ServerSentEvent("message", "no id", null))
        first.end()
        updates.expect(status(Offline), status(Connecting))

        val second = take()
        assertEquals("1", second.headers["last-event-id"])
    }

    @Test
    fun `reports a reset and stops`() = runTest {
        val updates = subscribe()

        take().respond(404, """{"error":{"code":"not_found","message":"No such agent"}}""")

        updates.expect(status(Connecting), SubscriptionUpdate.Reset(404))
        assertNull(updates.receiveCatching().getOrNull())
    }

    @Test
    fun `signs out and stops when the token is rejected`() = runTest {
        val updates = subscribe()

        take().respond(401, """{"error":{"code":"sign_in_required","message":"A valid admin token is required"}}""")

        updates.expect(status(Connecting))
        assertNull(updates.receiveCatching().getOrNull())
        assertEquals(listOf(session), rejected)
    }

    @Test
    fun `backs off while failing and starts over after connecting`() = runTest {
        val updates = subscribe()
        val connectedAt = mutableListOf<Long>()
        suspend fun attempt(): TestServer.Exchange {
            updates.expect(status(Connecting))
            connectedAt += currentTime
            return take()
        }

        attempt().respond(503)
        updates.expect(status(Offline))
        attempt().respond(200, "<html>", "text/html")
        updates.expect(status(Offline))
        attempt().respond(500)
        updates.expect(status(Offline))
        attempt().run {
            stream()
            end()
        }
        updates.expect(status(Live), status(Offline))
        attempt().respond(503)

        assertEquals(listOf(0L, 500L, 1500L, 3500L, 4000L), connectedAt)
    }

    @Test
    fun `reconnects at once when asked`() = runTest {
        val updates = subscribe()
        val first = take()
        first.stream()
        first.write("id: 5\ndata: {}\n\n")
        updates.expect(status(Connecting), status(Live), ServerSentEvent("message", "{}", "5"))

        reconnects.emit(Unit)

        updates.expect(status(Offline), status(Connecting))
        assertTrue(withContext(Dispatchers.IO) { first.awaitClientClose(5_000) })
        assertEquals("5", take().headers["last-event-id"])
    }

    @Test
    fun `skips the wait when asked to reconnect`() = runTest {
        val updates = subscribe()
        take().respond(503)
        updates.expect(status(Connecting), status(Offline))
        val start = currentTime

        reconnects.emit(Unit)

        updates.expect(status(Connecting))
        assertEquals(start, currentTime)
        take()
    }

    @Test
    fun `drops a stream that goes quiet, but not one with heartbeats`() = runTest {
        val updates = subscribe(idleTimeout = 600.milliseconds)
        val first = take()
        first.stream()
        updates.expect(status(Connecting), status(Live))
        repeat(3) {
            Thread.sleep(300)
            first.write(": keep-alive\n\n")
        }
        assertNull(withContext(Dispatchers.IO) { server.poll(0) })

        updates.expect(status(Offline), status(Connecting))
        assertEquals("0", take().headers["last-event-id"])
    }

    @Test
    fun `closes the connection when the collector stops`() = runTest {
        val api = FleetApi(lazyOf(OkHttpClient()))
        val job = backgroundScope.launch { api.subscribe(session, "/agents/subscription", null).collect {} }
        val exchange = take()
        assertNull(exchange.headers["last-event-id"])
        exchange.stream()

        job.cancel()

        assertTrue(withContext(Dispatchers.IO) { exchange.awaitClientClose(5_000) })
    }
}
