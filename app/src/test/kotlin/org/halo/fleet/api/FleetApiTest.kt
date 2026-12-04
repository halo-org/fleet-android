package org.halo.fleet.api

import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.halo.fleet.session.ServerAddress
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class FleetApiTest {

    private val server = (ServerAddress.parse("https://fleet.example.com/api") as ServerAddress.Parsed.Valid).address
    private val token = "0123456789abcdef0123456789abcdef"
    private var sent: Request? = null

    private fun check(respond: (Request) -> Response): SignInCheck {
        val client = OkHttpClient.Builder()
            .followRedirects(false)
            .addInterceptor(Interceptor { chain -> respond(chain.request().also { sent = it }) })
            .build()
        var result: SignInCheck? = null
        runTest { result = FleetApi(lazyOf(client)).checkSignIn(server, token) }
        return result!!
    }

    private fun fail(e: IOException): SignInCheck = check { throw e }

    private fun Request.reply(code: Int, body: String = "", type: String = "application/json", location: String? = null) =
        Response.Builder()
            .request(this)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("")
            .apply { if (location != null) header("Location", location) }
            .body(body.toResponseBody(type.toMediaType()))
            .build()

    @Test
    fun `sends the token to the role list under the address`() {
        assertEquals(SignInCheck.Accepted, check { it.reply(200, "[]") })
        assertEquals("https://fleet.example.com/api/roles", sent!!.url.toString())
        assertEquals("Bearer $token", sent!!.header("Authorization"))
    }

    @Test
    fun `reports a rejected token`() {
        val body = """{"error":{"code":"sign_in_required","message":"A valid admin token is required"}}"""
        assertEquals(SignInCheck.TokenRejected, check { it.reply(401, body) })
    }

    @Test
    fun `recognises an address that is not a Fleet API`() {
        assertEquals(SignInCheck.NotFleet, check { it.reply(200, "<!doctype html>", "text/html") })
        assertEquals(SignInCheck.NotFleet, check { it.reply(404, "Not found.", "text/plain") })
    }

    @Test
    fun `reports a redirect instead of following it`() {
        val location = "https://fleet.example.com/login.html"
        assertEquals(SignInCheck.Redirected(location), check { it.reply(302, location = location) })
    }

    @Test
    fun `passes on Fleet's error message`() {
        val body = """{"error":{"code":"internal","message":"The store is unavailable"}}"""
        assertEquals(SignInCheck.ServerError(503, "The store is unavailable"), check { it.reply(503, body) })
        assertEquals(SignInCheck.ServerError(502, null), check { it.reply(502, "Bad gateway", "text/plain") })
    }

    @Test
    fun `tells apart why a server is unreachable`() {
        assertEquals(SignInCheck.Unreachable(SignInCheck.Unreachable.Reason.UnknownHost), fail(UnknownHostException()))
        assertEquals(SignInCheck.Unreachable(SignInCheck.Unreachable.Reason.Refused), fail(ConnectException()))
        assertEquals(SignInCheck.Unreachable(SignInCheck.Unreachable.Reason.TimedOut), fail(SocketTimeoutException()))
        assertEquals(SignInCheck.Unreachable(SignInCheck.Unreachable.Reason.Other), fail(IOException()))
    }
}
