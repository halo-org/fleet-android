package org.halo.fleet.notifications

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.halo.fleet.api.FleetApi
import org.halo.fleet.api.TestServer
import org.halo.fleet.session.ServerAddress
import org.halo.fleet.session.Session
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/** The notification requests as they reach a server. */
class DeviceRequestsTest {

    private val server = TestServer()
    private val session = Session(server.address, "0123456789abcdef0123456789abcdef")
    private val api = FleetApi(lazyOf(OkHttpClient()))

    @After
    fun close() = server.close()

    @Test
    fun readsTheServerKey() = runTest {
        val key = async(Dispatchers.IO) { api.serverKey(session) }
        val exchange = server.take()
        assertEquals("GET /notifications", "${exchange.method} ${exchange.path}")
        assertEquals("Bearer 0123456789abcdef0123456789abcdef", exchange.headers["authorization"])
        exchange.respond(200, """{"web_push":{"public_key":"BPk"}}""")
        assertEquals("BPk", key.await())
    }

    @Test
    fun registersTheDeviceAsTheServersOwnOrigin() = runTest {
        val put = async(Dispatchers.IO) { api.putDevice(session, "123", "Fleet on Pixel 9", PushSubscription("https://push.example/up/1", "BPublic", "secret")) }
        val exchange = server.take()
        assertEquals("PUT /notifications/devices/123", "${exchange.method} ${exchange.path}")
        assertEquals(server.address.origin, exchange.headers["origin"])
        assertEquals("application/json", exchange.headers["content-type"])
        assertEquals(
            Json.parseToJsonElement(
                """{"transport":"web_push","label":"Fleet on Pixel 9","endpoint":"https://push.example/up/1",""" +
                    """"keys":{"p256dh":"BPublic","auth":"secret"}}""",
            ),
            Json.parseToJsonElement(exchange.body().decodeToString()),
        )
        exchange.respond(204)
        put.await()
    }

    @Test
    fun removesTheDevice() = runTest {
        val delete = async(Dispatchers.IO) { api.deleteDevice(session, "123") }
        val exchange = server.take()
        assertEquals("DELETE /notifications/devices/123", "${exchange.method} ${exchange.path}")
        exchange.respond(204)
        delete.await()
    }

    @Test
    fun theOriginIsTheServersSchemeHostAndPort() {
        fun origin(address: String) = (ServerAddress.parse(address) as ServerAddress.Parsed.Valid).address.origin
        assertEquals("https://fleet.example.com", origin("https://fleet.example.com/api"))
        assertEquals("https://fleet.example.com:8443", origin("fleet.example.com:8443/api/v1"))
        assertEquals("http://[::1]:1337", origin("http://[::1]:1337"))
    }
}
