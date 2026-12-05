package org.halo.fleet.providers

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import org.halo.fleet.api.FleetApi
import org.halo.fleet.session.ServerAddress
import org.halo.fleet.session.Session
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

/**
 * Signs in to the sandbox's account with its registered OAuth method, as on
 * a phone: the sign-in page is fetched as a browser would, but its redirect
 * to Fleet's loopback listener is not followed. Its address is pasted back
 * instead. Set FLEET_SANDBOX_URL and FLEET_SANDBOX_TOKEN to run it. An
 * account that was signed out before is signed out again at the end.
 */
class SignInSandboxTest {

    private val url: String? = System.getenv("FLEET_SANDBOX_URL")

    @Test
    fun `a sign-in finishes with the address its page ended on`() = runBlocking {
        assumeTrue("FLEET_SANDBOX_URL is not set", url != null)
        val server = (ServerAddress.parse(url!!) as ServerAddress.Parsed.Valid).address
        val session = Session(server, System.getenv("FLEET_SANDBOX_TOKEN").orEmpty())
        val api = FleetApi(lazyOf(OkHttpClient()))
        val registry = ProviderRegistry(this) { request -> with(request) { api.request(session, path, method, body, null, version, create, timeout) } }
        val alerts = mutableListOf<String?>()
        registry.showing("sandbox") { alerts += it }
        val opened = mutableListOf<String>()
        val signIns = SignIns(registry, openPage = { opened += it; true })

        val account = registry.refresh().connections.first { it.id == "sandbox:account" }
        val method = account.methods.first { it.name == "oauth" }
        withTimeout(30.seconds) {
            signIns.signIn(account, method)
            while (signIns.attempt(account.id)?.started != true) delay(20)
            val attempt = signIns.attempt(account.id)!!
            assertEquals(listOf(attempt.url), opened)
            assertTrue(attempt.offersPaste)

            // The browser follows the sign-in page to a loopback address the phone can't reach.
            val browser = OkHttpClient.Builder().followRedirects(false).build()
            val finishedAt = browser.newCall(Request.Builder().url(attempt.url!!).build()).execute().use { response ->
                assertEquals(302, response.code)
                response.header("Location")!!
            }
            assertTrue(finishedAt, attempt.finishedAt(finishedAt))
            signIns.address(attempt).setTextAndPlaceCursorAtEnd(finishedAt)
            signIns.finish(attempt)
            while (signIns.attempt(account.id) != null) delay(50)
        }
        assertEquals(listOf<String?>(null, null), alerts)
        val connected = registry.refresh().connections.first { it.id == account.id }
        assertTrue(connected.connected)
        assertEquals(null, providerStatus(registry.lists!!.provider("sandbox")!!, registry.lists!!.connections).attention)

        if (!account.connected) {
            signIns.signOut(connected)
            withTimeout(15.seconds) { while (signIns.signingOut(account.id)) delay(20) }
            assertTrue(!registry.refresh().connections.first { it.id == account.id }.connected)
        }
    }
}
