package org.halo.fleet.providers

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.halo.fleet.api.ApiResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

/** Fleet Web's sign-in.test.mjs: which sign-in a connection offers, and starting an attempt. */
class SignInTest {

    private val registered = SignInMethod("registered", "Sign in", "oauth", redirectUri = "http://127.0.0.1:0/callback")
    private val resource = SignInMethod("resource", "Sign in to the resource", "oauth", resource = "https://mcp.example.com/resource")
    private val apiKey = SignInMethod("key", "Save key", "api_key")

    private fun connection(vararg methods: SignInMethod, connected: Boolean = false, scopes: List<String>? = null) =
        Connection("sandbox", "sandbox", connected = connected, requestedScopes = scopes, methods = methods.toList())

    private val started = """{"id": "attempt", "url": "https://auth.example.com/authorize", "status": "pending", "redirect_uri": "http://127.0.0.1:3000/callback"}"""

    @Test
    fun `starting sends only the method, since the app cannot take a loopback redirect`() = runTest {
        val sent = mutableListOf<FleetRequest>()
        val send: Send = { request -> sent += request; ApiResponse(Json.parseToJsonElement(started), null) }

        val attempt = startAuthorization(send, "sandbox", registered.name)
        startAuthorization(send, "sandbox:account", resource.name)

        assertEquals(
            listOf("POST /connections/sandbox/authorizations", "POST /connections/sandbox%3Aaccount/authorizations"),
            sent.map { "${it.method} ${it.path}" },
        )
        assertEquals(listOf("""{"method":"registered"}""", """{"method":"resource"}"""), sent.map { it.body.toString() })
        assertEquals(Authorization("attempt", "https://auth.example.com/authorize", "http://127.0.0.1:3000/callback"), attempt)
    }

    @Test
    fun `polling allows Fleet 40 seconds to answer`() = runTest {
        var sent: FleetRequest? = null
        readAuthorization({ sent = it; ApiResponse(Json.parseToJsonElement(started), null) }, "sandbox", "a/b")
        assertEquals("/connections/sandbox/authorizations/a%2Fb", sent!!.path)
        assertEquals(40.seconds, sent!!.timeout)
    }

    @Test
    fun `names the servers of a resource's sign-in when both are known`() {
        assertEquals("Complete sign-in in the browser.", attemptText(null, resource.resource))
        assertEquals("Complete sign-in in the browser.", attemptText("https://auth.example.com", null))
        assertEquals(
            "Sign in at auth.example.com:8443 to connect mcp.example.com.",
            attemptText("https://auth.example.com:8443/tenant", "https://mcp.example.com/resource"),
        )
        assertEquals("Sign in at 127.0.0.1:1337 to connect 127.0.0.1:1337.", attemptText("http://127.0.0.1:1337/sandbox/oauth", "http://127.0.0.1:1337/sandbox/oauth/resource"))
    }

    @Test
    fun `offers pasting only when the browser returns to a loopback address`() {
        assertTrue(offersPaste("http://127.0.0.1:43123/callback"))
        assertTrue(offersPaste("http://localhost:43123/callback"))
        assertTrue(offersPaste("http://[::1]:43123/callback"))
        assertFalse(offersPaste("https://fleet.example.com/api/oauth/callback"))
        assertTrue(offersPaste(null))
    }

    @Test
    fun `hides sign-in that is not offered`() {
        val unavailable = resource.copy(available = false)
        assertEquals(SignInChoices(null, listOf(apiKey)), signInChoices(connection(unavailable, apiKey)))
        assertEquals(SignInChoices("No sign-in offered.", emptyList()), signInChoices(connection(unavailable)))
        assertEquals(SignInChoices(null, listOf(resource.copy(available = true))), signInChoices(connection(resource.copy(available = true))))
        assertEquals(SignInChoices(null, listOf(apiKey.copy(available = false))), signInChoices(connection(apiKey.copy(available = false))))
        assertEquals(SignInChoices(null, emptyList()), signInChoices(connection(unavailable, connected = true)))
    }

    @Test
    fun `asks to grant requested access with the connection's OAuth methods`() {
        fun requested(vararg methods: SignInMethod) = signInChoices(connection(*methods, connected = true, scopes = listOf("write")))
        assertEquals(
            SignInChoices("This service asked for more access.", listOf(resource.copy(title = "Grant access"))),
            requested(resource, apiKey),
        )
        assertEquals(SignInChoices("This service asked for more access.", listOf(registered, resource)), requested(registered, resource))
        assertEquals(SignInChoices(null, emptyList()), signInChoices(connection(resource, connected = true)))
    }

    @Test
    fun `knows the address an attempt's sign-in page finished on`() {
        val attempt = SignInAttempt("sandbox", "sandbox", "registered", authorization = Authorization("a1", "https://auth.example.com/authorize"))
        assertTrue(attempt.finishedAt(" http://127.0.0.1:43123/callback?code=c&state=a1 "))
        assertTrue(attempt.finishedAt("http://localhost:43123/callback?error=access_denied&state=a1"))
        assertFalse(attempt.finishedAt("http://127.0.0.1:43123/callback?code=c&state=other"))
        assertFalse(attempt.finishedAt("https://127.0.0.1:43123/callback?code=c&state=a1"))
        assertFalse(attempt.finishedAt("http://evil.example.com/callback?code=c&state=a1"))
        assertFalse(attempt.finishedAt("not an address"))
    }

    @Test
    fun `finds the address in text a browser shares`() {
        assertEquals("http://127.0.0.1:43123/callback?code=c&state=a1", sharedAddress("Site can't be reached\nhttp://127.0.0.1:43123/callback?code=c&state=a1"))
        assertNull(sharedAddress("no address here"))
    }
}
