package org.halo.fleet.providers

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.halo.fleet.api.FleetApi
import org.halo.fleet.api.TestServer
import org.halo.fleet.session.Session
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

/**
 * Sign-ins against a local server standing in for Fleet: starting,
 * polling, completing, failing, expiring and finishing with a pasted
 * address, and the connection writes beside them. Polling runs in virtual
 * time, so eleven minutes pass at once.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SignInsTest {

    private val server = TestServer()

    /** Requests as Fleet saw them, with their bodies. */
    private val seen: MutableList<String> = CopyOnWriteArrayList()

    /** Null drops the connection without a response. */
    @Volatile private var answer: TestServer.Exchange.(String, Int) -> Pair<Int, String>? = { _, _ -> 200 to "[]" }
    @Volatile private var polls = 0

    private val canPoll = MutableStateFlow(true)
    private var pollTimeout = 40.seconds
    private val opened = mutableListOf<String>()
    private val alerts = mutableListOf<String?>()
    private val pollTimes = mutableListOf<Long>()

    init {
        thread(isDaemon = true, name = "Fleet") {
            while (true) {
                val exchange = try {
                    server.poll(60_000) ?: continue
                } catch (_: Exception) {
                    break
                }
                val request = "${exchange.method} ${exchange.path}"
                val body = exchange.body().decodeToString()
                seen += if (body.isEmpty()) request else "$request $body"
                val poll = request.startsWith("GET /connections/") && "/authorizations/" in request
                if (poll) polls++
                val (status, text) = when {
                    request == "GET /providers" -> 200 to """[{"name": "linear", "plugin": "mcp", "status": "loaded"}]"""
                    request == "GET /connections" || request == "GET /plugins" -> 200 to "[]"
                    else -> exchange.answer(request, polls) ?: run {
                        exchange.end()
                        continue
                    }
                }
                exchange.respond(status, text)
            }
        }
    }

    @After
    fun close() = server.close()

    private val oauth = SignInMethod("oauth", "Sign in", "oauth", redirectUri = "http://127.0.0.1:0/callback")
    private val resource = SignInMethod("resource", "Sign in to the resource", "oauth", resource = "https://mcp.example.com/resource")
    private val key = SignInMethod("key", "API key", "api_key")
    private val linear = Connection("linear:account", "linear", "Linear", methods = listOf(oauth, resource, key))

    private val attemptPath = "/connections/linear%3Aaccount/authorizations"
    private val started = """{"id": "a1", "url": "https://auth.example.com/authorize?state=a1", "redirect_uri": "http://127.0.0.1:43123/callback", "status": "pending"}"""

    private fun pollAnswer(status: String, error: String? = null) =
        200 to """{"id": "a1", "url": "https://auth.example.com/authorize?state=a1", "status": "$status", "error": ${error?.let { "\"$it\"" } ?: "null"}}"""

    private var inFlight = 0

    private fun TestScope.registry(): ProviderRegistry {
        val api = FleetApi(lazyOf(OkHttpClient()))
        val session = Session(server.address, "0123456789abcdef0123456789abcdef")
        return ProviderRegistry(backgroundScope) { request ->
            val poll = "/authorizations/" in request.path && request.method == "GET"
            if (poll) pollTimes += testScheduler.currentTime
            inFlight++
            try {
                with(request) { api.request(session, path, method, body, null, version, create, if (poll) minOf(timeout, pollTimeout) else timeout) }
            } finally {
                inFlight--
            }
        }
    }

    private fun TestScope.signIns(): SignIns {
        val registry = registry()
        registry.showing("linear") { alerts += it }
        return SignIns(registry, openPage = { opened += it; true }, timeSource = testScheduler.timeSource, canPoll = canPoll)
    }

    /** Advance the poll clock, but don't run straight to expiry while real HTTP is in flight. */
    private fun TestScope.until(condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (true) {
            testScheduler.runCurrent()
            if (condition()) return
            check(System.currentTimeMillis() < end) { "Timed out; Fleet saw $seen" }
            if (inFlight > 0) Thread.sleep(1) else testScheduler.advanceTimeBy(1000)
        }
    }

    @Test
    fun `a sign-in opens its page and polls every second until it completes`() = runTest {
        answer = { request, polls ->
            when {
                request == "POST $attemptPath" -> 201 to started
                polls < 3 -> pollAnswer("pending")
                else -> pollAnswer("complete")
            }
        }
        val signIns = signIns()
        signIns.signIn(linear, oauth)
        assertEquals(false, signIns.attempt(linear.id)!!.started)

        until { signIns.attempt(linear.id)?.started == true }
        assertEquals(listOf("https://auth.example.com/authorize?state=a1"), opened)
        assertTrue(signIns.attempt(linear.id)!!.offersPaste)
        assertTrue(signIns.awaitingAddress)

        until { signIns.attempt(linear.id) == null && seen.count { it == "GET /connections" } == 2 }
        assertEquals("""POST $attemptPath {"method":"oauth"}""", seen.first { it.startsWith("POST") })
        assertEquals(3, seen.count { it == "GET $attemptPath/a1" })
        assertEquals(listOf(1000L, 1000L), pollTimes.zipWithNext { a, b -> b - a })
        assertFalse(signIns.awaitingAddress)
        assertEquals(listOf<String?>(null), alerts)
    }

    @Test
    fun `a disconnect and timeout leave the same attempt and pasted address ready to finish`() = runTest {
        val timedOut = AtomicBoolean()
        pollTimeout = 250.milliseconds
        answer = { request, poll ->
            when {
                request == "POST $attemptPath" -> 201 to started
                request.endsWith("/callback") -> 200 to ""
                poll == 1 -> null
                poll == 2 -> {
                    timedOut.set(awaitClientClose(2000))
                    null
                }
                poll == 3 -> pollAnswer("pending")
                else -> pollAnswer("complete")
            }
        }
        val signIns = signIns()
        signIns.signIn(linear, oauth)
        until { signIns.awaitingAddress }
        val attempt = signIns.attempt(linear.id)!!
        val address = "http://localhost:43123/callback?code=c&state=a1"
        signIns.prefill(attempt, address)
        until { polls == 3 && inFlight == 0 || !signIns.awaitingAddress }
        assertTrue(timedOut.get())
        assertSame(attempt, signIns.attempt(linear.id))
        assertEquals(address, signIns.address(attempt).text.toString())
        assertEquals(listOf(1000L, 2000L, 3000L), pollTimes)
        assertTrue(signIns.awaitingAddress)
        signIns.finish(attempt)
        until { signIns.attempt(linear.id) == null }
        assertEquals(1, opened.size)
        assertEquals(2, seen.count { it.startsWith("POST") })
        assertEquals(1, seen.count { it.startsWith("POST $attemptPath/a1/callback") })
        assertTrue(alerts.all { it == null })
    }

    @Test
    fun `leaving cancels an in-flight GET and returning checks once immediately`() = runTest {
        val cancelled = AtomicBoolean()
        answer = { request, poll ->
            when {
                request.startsWith("POST") -> 201 to started
                poll == 1 -> {
                    cancelled.set(awaitClientClose(5000))
                    null
                }
                poll == 2 -> pollAnswer("pending")
                else -> pollAnswer("complete")
            }
        }
        val signIns = signIns()
        signIns.signIn(linear, oauth)
        until { polls == 1 }
        canPoll.value = false
        until { inFlight == 0 }
        testScheduler.advanceTimeBy(2.minutes)
        assertEquals(listOf(1000L), pollTimes)
        assertTrue(signIns.awaitingAddress)
        assertEquals("linear", signIns.receive("http://localhost/callback?state=a1"))
        canPoll.value = true
        until { polls == 2 && inFlight == 0 }
        assertTrue(cancelled.get())
        assertEquals(121_000L, pollTimes.last())
        assertEquals("http://localhost/callback?state=a1", signIns.address(signIns.attempt(linear.id)!!).text.toString())
        canPoll.value = false
        testScheduler.runCurrent()
        testScheduler.advanceTimeBy(10.seconds)
        canPoll.value = true
        until { signIns.attempt(linear.id) == null }
        assertEquals(listOf(1000L, 121_000L, 131_000L), pollTimes)
        assertEquals(1, seen.count { it.startsWith("POST") })
        assertEquals(1, opened.size)
        assertTrue(alerts.all { it == null })
    }

    @Test
    fun `an HTTP error ends polling with Fleet's reason even after a disconnect`() = runTest {
        answer = { request, poll ->
            when {
                request.startsWith("POST") -> 201 to started
                poll == 1 -> null
                else -> 404 to """{"error":{"message":"Authorization not found."}}"""
            }
        }
        val signIns = signIns()
        signIns.signIn(linear, oauth)
        until { signIns.attempt(linear.id) == null }
        assertEquals(listOf(null, "Authorization not found."), alerts)
        assertFalse(signIns.awaitingAddress)
        assertEquals(2, polls)
    }

    @Test
    fun `the transport does not retry HTTP errors or lose the status to a broken error body`() = runTest {
        for (code in listOf(408, 503, 404)) {
            answer = { request, _ ->
                when {
                    request.startsWith("POST") -> 201 to started
                    code == 408 -> 408 to ""
                    else -> {
                        val length = if (code == 404) 100 else 0
                        write("HTTP/1.1 $code Error\r\nRetry-After: 0\r\nContent-Length: $length\r\n\r\n")
                        null
                    }
                }
            }
            val before = polls
            val signIns = signIns()
            signIns.signIn(linear, oauth)
            until { signIns.attempt(linear.id) == null }
            assertEquals("Request failed ($code).", alerts.last())
            assertEquals(before + 1, polls)
        }
    }

    @Test
    fun `a failed sign-in shows Fleet's error on the provider's page`() = runTest {
        answer = { request, _ -> if (request.startsWith("POST")) 201 to started else pollAnswer("failed", "The user denied access.") }
        val signIns = signIns()
        signIns.signIn(linear, oauth)
        until { alerts.size == 2 }
        assertEquals(listOf(null, "The user denied access."), alerts)
        assertNull(signIns.attempt(linear.id))
    }

    @Test
    fun `a failure without a reason says sign-in failed`() = runTest {
        answer = { request, _ -> if (request.startsWith("POST")) 201 to started else pollAnswer("failed") }
        val signIns = signIns()
        signIns.signIn(linear, oauth)
        until { alerts.size == 2 }
        assertEquals("Sign-in failed. Please try again.", alerts.last())
    }

    @Test
    fun `a sign-in that never finishes expires after eleven minutes`() = runTest {
        answer = { request, _ -> if (request.startsWith("POST")) 201 to started else pollAnswer("pending") }
        val signIns = signIns()
        signIns.signIn(linear, oauth)
        until { alerts.size == 2 }
        assertEquals("Sign-in expired. Please try again.", alerts.last())
        assertNull(signIns.attempt(linear.id))
        assertEquals(659_000L, pollTimes.last())
        assertEquals(660_000L, testScheduler.currentTime)
    }

    @Test
    fun `time away counts toward expiry even when the scheduler sleeps`() = runTest {
        answer = { _, _ -> 201 to started }
        val clock = TestTimeSource()
        val registry = registry()
        registry.showing("linear") { alerts += it }
        val online = MutableStateFlow(true)
        val signIns = SignIns(
            registry,
            openPage = { true },
            timeSource = clock,
            canPoll = combine(canPoll, online) { foreground, connected -> foreground && connected },
        )
        signIns.signIn(linear, oauth)
        until { signIns.awaitingAddress && inFlight == 0 }
        canPoll.value = false
        testScheduler.runCurrent()
        online.value = false
        testScheduler.runCurrent()
        clock += 12.minutes
        canPoll.value = true
        testScheduler.runCurrent()
        assertNull(signIns.attempt(linear.id))
        assertEquals("Sign-in expired. Please try again.", alerts.last())
        assertTrue(pollTimes.isEmpty())
    }

    @Test
    fun `a paused sign-in still expires at the original deadline`() = runTest {
        answer = { request, _ -> if (request.startsWith("POST")) 201 to started else null }
        val signIns = signIns()
        signIns.signIn(linear, oauth)
        until { polls == 1 && inFlight == 0 }
        canPoll.value = false
        testScheduler.advanceTimeBy(659.seconds)
        testScheduler.runCurrent()
        assertNull(signIns.attempt(linear.id))
        assertEquals("Sign-in expired. Please try again.", alerts.last())
        assertEquals(1, polls)
    }

    @Test
    fun `ending the session while paused drops the attempt without an error or restart`() = runTest {
        canPoll.value = false
        answer = { _, _ -> 201 to started }
        val signIns = signIns()
        signIns.signIn(linear, oauth)
        until { signIns.awaitingAddress && inFlight == 0 }
        backgroundScope.cancel()
        testScheduler.runCurrent()
        canPoll.value = true
        testScheduler.advanceTimeBy(12.minutes)
        assertNull(signIns.attempt(linear.id))
        assertFalse(signIns.awaitingAddress)
        assertTrue(pollTimes.isEmpty())
        assertTrue(alerts.all { it == null })
    }

    @Test
    fun `a request timeout response does not replay the start POST`() = runTest {
        answer = { _, _ -> 408 to "" }
        val signIns = signIns()
        signIns.signIn(linear, oauth)
        until { alerts.size == 2 }
        assertEquals("Request failed (408).", alerts.last())
        assertEquals(1, seen.count { it.startsWith("POST") })
        assertTrue(opened.isEmpty())
        assertNull(signIns.attempt(linear.id))
    }

    @Test
    fun `a start Fleet refuses opens nothing and shows why`() = runTest {
        answer = { _, _ -> 400 to """{"error": {"code": "invalid_authentication", "message": "Sign-in to this server is not allowed."}}""" }
        val signIns = signIns()
        signIns.signIn(linear, oauth)
        until { alerts.size == 2 }
        assertEquals("Sign-in to this server is not allowed.", alerts.last())
        assertEquals(emptyList<String>(), opened)
        assertNull(signIns.attempt(linear.id))
    }

    @Test
    fun `a resource sign-in reads the lists first, names its servers and waits to be opened`() = runTest {
        answer = { request, _ ->
            if (request.startsWith("POST")) {
                201 to """{"id": "a1", "url": "https://auth.example.com/authorize?state=a1", "issuer": "https://auth.example.com", "redirect_uri": "https://fleet.example.com/oauth/callback", "status": "pending"}"""
            } else {
                pollAnswer("pending")
            }
        }
        val signIns = signIns()
        signIns.signIn(linear, resource)
        until { signIns.attempt(linear.id)?.started == true }
        val attempt = signIns.attempt(linear.id)!!
        assertEquals("Sign in at auth.example.com to connect mcp.example.com.", attempt.text)
        assertFalse(attempt.offersPaste)
        assertEquals(emptyList<String>(), opened)
        assertTrue(seen.indexOf("GET /connections") < seen.indexOfFirst { it.startsWith("POST") })
        signIns.open(attempt)
        assertEquals(listOf("https://auth.example.com/authorize?state=a1"), opened)

        // Signing out ends even a paused attempt quietly.
        canPoll.value = false
        answer = { request, _ -> if (request.startsWith("DELETE")) 200 to """{"revocation_confirmed": true}""" else pollAnswer("pending") }
        signIns.signOut(linear.copy(connected = true))
        until { signIns.attempt(linear.id) == null && !signIns.signingOut(linear.id) }
        canPoll.value = true
        testScheduler.advanceTimeBy(12.minutes)
        assertTrue(pollTimes.isEmpty())
        assertEquals(listOf<String?>(null, null), alerts)
    }

    @Test
    fun `a missing authorization during sign-out does not leave a failure after the DELETE succeeds`() = runTest {
        val api = registry()
        val deleted = CompletableDeferred<Unit>()
        val registry = ProviderRegistry(backgroundScope) { request ->
            if (request.method == "DELETE") deleted.await()
            api.send(request)
        }
        registry.showing("linear") { alerts += it }
        answer = { request, _ ->
            when {
                request.startsWith("POST") -> 201 to started
                request.startsWith("DELETE") -> 200 to """{"revocation_confirmed":true}"""
                else -> 404 to ""
            }
        }
        val signIns = SignIns(registry, openPage = { true }, timeSource = testScheduler.timeSource)
        signIns.signIn(linear, oauth)
        until { signIns.awaitingAddress }
        signIns.signOut(linear.copy(connected = true))
        until { signIns.attempt(linear.id) == null }
        deleted.complete(Unit)
        until { !signIns.signingOut(linear.id) }
        assertTrue(alerts.all { it == null })
    }

    @Test
    fun `a pasted address finishes the sign-in, and the field clears`() = runTest {
        var finished = false
        answer = { request, _ ->
            when {
                request == "POST $attemptPath" -> 201 to started
                request.startsWith("POST $attemptPath/a1/callback") -> {
                    finished = true
                    200 to """{"id": "a1", "url": "", "status": "complete"}"""
                }
                finished -> pollAnswer("complete")
                else -> pollAnswer("pending")
            }
        }
        val signIns = signIns()
        signIns.signIn(linear, oauth)
        until { signIns.attempt(linear.id)?.started == true }
        val attempt = signIns.attempt(linear.id)!!
        val address = "http://127.0.0.1:43123/callback?code=c&state=a1"
        signIns.address(attempt).setTextAndPlaceCursorAtEnd(address)
        signIns.finish(attempt)
        until { signIns.attempt(linear.id) == null }
        assertTrue("""POST $attemptPath/a1/callback {"url":"$address"}""" in seen)
        assertEquals("", signIns.address(attempt).text.toString())
        assertEquals(listOf<String?>(null, null), alerts)
    }

    @Test
    fun `a lost callback response is not replayed and completion clears its error`() = runTest {
        answer = { request, _ ->
            when {
                request == "POST $attemptPath" -> 201 to started
                request.endsWith("/callback") -> null
                else -> pollAnswer("complete")
            }
        }
        val signIns = signIns()
        signIns.signIn(linear, oauth)
        until { signIns.awaitingAddress }
        val attempt = signIns.attempt(linear.id)!!
        signIns.prefill(attempt, "http://localhost/callback?code=c&state=a1")
        signIns.finish(attempt)
        until { !signIns.finishing(attempt) }
        assertEquals("Could not reach Fleet.", alerts.last())
        assertTrue(signIns.address(attempt).text.isNotEmpty())
        until { signIns.attempt(linear.id) == null }
        assertNull(alerts.last())
        assertEquals(1, seen.count { it.startsWith("POST $attemptPath/a1/callback") })
    }

    @Test
    fun `a pasted address Fleet refuses stays in the field with Fleet's error`() = runTest {
        answer = { request, _ ->
            when {
                request == "POST $attemptPath" -> 201 to started
                request.startsWith("POST") -> 400 to """{"error": {"code": "invalid_authentication", "message": "The address is not this sign-in's callback."}}"""
                else -> pollAnswer("pending")
            }
        }
        val signIns = signIns()
        signIns.signIn(linear, oauth)
        until { signIns.attempt(linear.id)?.started == true }
        val attempt = signIns.attempt(linear.id)!!
        signIns.address(attempt).setTextAndPlaceCursorAtEnd("http://127.0.0.1:9/elsewhere")
        signIns.finish(attempt)
        until { alerts.size == 3 && !signIns.finishing(attempt) }
        assertEquals("The address is not this sign-in's callback.", alerts.last())
        assertEquals("http://127.0.0.1:9/elsewhere", signIns.address(attempt).text.toString())
        assertTrue(signIns.attempt(linear.id) != null)
    }

    @Test
    fun `a shared or copied address fills the field of the attempt it names`() = runTest {
        answer = { request, _ -> if (request.startsWith("POST")) 201 to started else pollAnswer("pending") }
        val signIns = signIns()
        assertNull(signIns.receive("http://127.0.0.1:43123/callback?code=c&state=a1"))
        signIns.signIn(linear, oauth)
        until { signIns.attempt(linear.id)?.started == true }
        val attempt = signIns.attempt(linear.id)!!

        signIns.prefill(attempt, "http://127.0.0.1:43123/callback?code=c&state=other")
        assertEquals("", signIns.address(attempt).text.toString())
        signIns.prefill(attempt, "http://127.0.0.1:43123/callback?code=c&state=a1")
        assertEquals("http://127.0.0.1:43123/callback?code=c&state=a1", signIns.address(attempt).text.toString())

        assertEquals("linear", signIns.receive("Can't reach this page http://localhost:43123/callback?code=d&state=a1"))
        assertEquals("http://localhost:43123/callback?code=d&state=a1", signIns.address(attempt).text.toString())
        assertNull(signIns.receive("no address"))
    }

    @Test
    fun `an API key is saved, and its field clears only if it still holds the key sent`() = runTest {
        answer = { _, _ -> 204 to "" }
        val signIns = signIns()
        val field = TextFieldState("sk-1")
        signIns.saveKey(linear, key, field)
        assertTrue(signIns.savingKey(linear.id, key.name))
        until { !signIns.savingKey(linear.id, key.name) && seen.count { it == "GET /connections" } == 1 }
        assertEquals("""PUT /connections/linear%3Aaccount/credential {"method":"key","key":"sk-1"}""", seen.first())
        assertEquals("", field.text.toString())

        answer = { _, _ -> 500 to """{"error": {"code": "internal", "message": "Store unavailable"}}""" }
        field.setTextAndPlaceCursorAtEnd("sk-2")
        signIns.saveKey(linear, key, field)
        field.setTextAndPlaceCursorAtEnd("sk-3")
        until { !signIns.savingKey(linear.id, key.name) }
        assertEquals("sk-3", field.text.toString())
        assertEquals(listOf(null, null, "Store unavailable"), alerts)
    }

    @Test
    fun `signing out says when the service did not confirm it`() = runTest {
        answer = { _, _ -> 200 to """{"revocation_confirmed": false}""" }
        val signIns = signIns()
        signIns.signOut(linear.copy(connected = true))
        until { !signIns.signingOut(linear.id) }
        assertEquals(
            "Signed out locally. Remote revocation could not be confirmed. You can disconnect the app in your provider’s settings.",
            alerts.last(),
        )
        assertEquals("DELETE /connections/linear%3Aaccount/credential", seen.first())
    }

    @Test
    fun `errors wait for the provider's page when it is not showing`() = runTest {
        answer = { request, _ -> if (request.startsWith("POST")) 201 to started else pollAnswer("failed", "Denied.") }
        val registry = registry()
        val signIns = SignIns(registry, openPage = { true }, timeSource = testScheduler.timeSource)
        val page: (String?) -> Unit = { alerts += it }
        registry.showing("linear", page)
        registry.hidden(page)
        signIns.signIn(linear, oauth)
        until { signIns.attempt(linear.id) == null }
        assertEquals(emptyList<String?>(), alerts)
        assertNull(registry.takeAlert("other"))
        assertEquals("Denied.", registry.takeAlert("linear"))
    }
}
