package org.halo.fleet.notifications

import android.Manifest
import android.app.Application
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.halo.fleet.api.FleetApi
import org.halo.fleet.session.ServerAddress
import org.halo.fleet.session.Session
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.util.Collections

/** Turning notifications on and off, keeping them in step with Fleet, and signing out. */
@RunWith(RobolectricTestRunner::class)
class DeviceNotificationsTest {

    private val application = ApplicationProvider.getApplicationContext<Application>()
    private val session = Session(
        (ServerAddress.parse("https://fleet.example.com/api") as ServerAddress.Parsed.Valid).address,
        "0123456789abcdef0123456789abcdef",
    )
    private val sent: MutableList<Request> = Collections.synchronizedList(mutableListOf())
    private var serverKey = "BKey1"
    private var deviceStatus = 204
    private var clock = 0L

    private val api = FleetApi(
        lazyOf(
            OkHttpClient.Builder().addInterceptor(
                Interceptor { chain ->
                    val request = chain.request().also { sent += it }
                    when {
                        request.method == "GET" -> request.reply(200, """{"web_push":{"public_key":"$serverKey"}}""")
                        deviceStatus == 204 -> request.reply(204)
                        else -> request.reply(deviceStatus, """{"error":{"code":"invalid","message":"endpoint must be a public HTTPS URL"}}""")
                    }
                },
            ).build(),
        ),
    )

    private val transport = FakeTransport()

    private fun TestScope.notifications() =
        DeviceNotifications(application, transport, api, backgroundScope, label = "Fleet on Pixel 9", now = { clock })

    @Before
    fun allow() = shadowOf(application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

    @Test
    fun turningOnRegistersTheDeviceWithFleet() = runTest {
        val notifications = notifications()
        notifications.turnOn(session).join()

        assertEquals(listOf("BKey1"), transport.registered)
        assertEquals(listOf("GET /api/notifications", "PUT /api/notifications/devices/"), sent.map { it.summary() })
        val put = sent.last()
        assertEquals("https://fleet.example.com", put.header("Origin"))
        assertEquals(
            Json.parseToJsonElement(
                """{"transport":"web_push","label":"Fleet on Pixel 9","endpoint":"https://push.example/up/1",""" +
                    """"keys":{"p256dh":"BPublic","auth":"secret"}}""",
            ),
            put.json(),
        )
        assertTrue(put.url.pathSegments.last().matches(Regex("[0-9]+")))
        assertEquals(NotificationState(NotificationStatus.On), notifications.state.value)
    }

    @Test
    fun theDeviceKeepsItsIdWhileOn() = runTest {
        val notifications = notifications()
        notifications.turnOn(session).join()
        clock += HOUR
        notifications.sync(session).join()
        val puts = sent.filter { it.method == "PUT" }.map { it.url.pathSegments.last() }
        assertEquals(2, puts.size)
        assertEquals(puts[0], puts[1])
    }

    @Test
    fun aFailureLeavesTheDeviceUnsubscribed() = runTest {
        deviceStatus = 400
        val notifications = notifications()
        notifications.turnOn(session).join()

        assertEquals(1, transport.unregistered)
        assertEquals(
            NotificationState(NotificationStatus.Failed("Notifications could not be turned on. endpoint must be a public HTTPS URL")),
            notifications.state.value,
        )
    }

    @Test
    fun withoutAPushAppNothingIsSent() = runTest {
        transport.answer = PushRegistration.NoService
        val notifications = notifications()
        notifications.turnOn(session).join()

        assertEquals(listOf("GET /api/notifications"), sent.map { it.summary() })
        assertEquals(NotificationState(NotificationStatus.NoPushService), notifications.state.value)
    }

    @Test
    fun turningOffRemovesTheDeviceAndForgetsItsId() = runTest {
        val notifications = notifications()
        notifications.turnOn(session).join()
        val first = sent.last().url.pathSegments.last()
        notifications.turnOff(session).join()

        assertEquals("DELETE /api/notifications/devices/", sent.last().summary())
        assertEquals(first, sent.last().url.pathSegments.last())
        assertEquals(1, transport.unregistered)
        assertEquals(NotificationState(NotificationStatus.Off), notifications.state.value)

        notifications.turnOn(session).join()
        assertNotEquals(first, sent.last().url.pathSegments.last())
    }

    @Test
    fun signingOutRemovesTheDevice() = runTest {
        val notifications = notifications()
        notifications.turnOn(session).join()
        sent.clear()
        notifications.signOut(session)

        assertEquals(listOf("DELETE /api/notifications/devices/"), sent.map { it.summary() })
        assertEquals(1, transport.unregistered)
    }

    @Test
    fun signingOutGoesOnWhenFleetCannotBeReached() = runTest {
        val notifications = notifications()
        notifications.turnOn(session).join()
        deviceStatus = 503
        notifications.signOut(session)

        assertEquals(1, transport.unregistered)
        assertEquals(NotificationStatus.Off, notifications.state.value.status)
    }

    @Test
    fun returningRegistersAgainAtMostOnceAnHour() = runTest {
        val notifications = notifications()
        notifications.turnOn(session).join()
        sent.clear()
        clock += HOUR - 1
        notifications.sync(session).join()
        assertEquals(emptyList<String>(), sent.map { it.summary() })

        clock += 1
        notifications.sync(session).join()
        assertEquals(listOf("GET /api/notifications", "PUT /api/notifications/devices/"), sent.map { it.summary() })
    }

    @Test
    fun aNewServerKeyIsSubscribedTo() = runTest {
        val notifications = notifications()
        notifications.turnOn(session).join()
        serverKey = "BKey2"
        clock += HOUR
        notifications.sync(session).join()
        assertEquals(listOf("BKey1", "BKey2"), transport.registered)
    }

    @Test
    fun withoutPermissionTheDeviceIsRemoved() = runTest {
        val notifications = notifications()
        notifications.turnOn(session).join()
        shadowOf(application).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        notifications.sync(session).join()

        assertEquals("DELETE /api/notifications/devices/", sent.last().summary())
        assertEquals(1, transport.unregistered)
        assertEquals(NotificationState(NotificationStatus.Blocked), notifications.state.value)
    }

    @Test
    fun anEndedSubscriptionRemovesTheDevice() = runTest {
        val notifications = notifications()
        notifications.turnOn(session).join()
        notifications.subscriptionChanged(session, null).join()

        assertEquals("DELETE /api/notifications/devices/", sent.last().summary())
        assertEquals(NotificationStatus.Off, notifications.state.value.status)
    }

    @Test
    fun aNewEndpointIsRegistered() = runTest {
        val notifications = notifications()
        notifications.turnOn(session).join()
        notifications.subscriptionChanged(session, PushSubscription("https://push.example/up/2", "BPublic", "secret")).join()

        assertEquals("https://push.example/up/2", sent.last().json().jsonObject["endpoint"]?.jsonPrimitive?.content)
    }

    @Test
    fun refusingPermissionBlocksNotifications() = runTest {
        shadowOf(application).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val notifications = notifications()
        notifications.denied().join()
        assertEquals(NotificationState(NotificationStatus.Blocked), notifications.state.value)

        shadowOf(application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        notifications.publish()
        assertEquals(NotificationState(NotificationStatus.Off), notifications.state.value)
    }

    @Test
    fun theSwitchIsBusyUntilChangesHaveRun() = runTest {
        val notifications = notifications()
        // Turning off waits here, so that it is still running once turning on has finished.
        val held = CompletableDeferred<Unit>()
        transport.unregistering = held
        val on = notifications.turnOn(session)
        val off = notifications.turnOff(session)
        assertTrue(notifications.state.value.busy)
        on.join()
        assertTrue(notifications.state.value.busy)
        held.complete(Unit)
        off.join()
        assertEquals(NotificationState(NotificationStatus.Off), notifications.state.value)
    }

    @Test
    fun labelsNameTheDevice() {
        assertEquals("Fleet on Pixel 8", deviceLabel("Pixel 8"))
        assertEquals("Fleet on Android", deviceLabel(" "))
        assertEquals("Fleet on Android", deviceLabel(null))
        assertEquals("Fleet on Android", deviceLabel("x\u0000y"))
    }

    private class FakeTransport : PushTransport {
        val registered = mutableListOf<String>()
        var unregistered = 0
        var answer: PushRegistration = PushRegistration.Subscribed(PushSubscription("https://push.example/up/1", "BPublic", "secret"))
        private var subscribed = false

        override suspend fun register(serverKey: String): PushRegistration {
            registered += serverKey
            subscribed = answer is PushRegistration.Subscribed
            return answer
        }

        /** Holds [unregister] until completed. */
        var unregistering: CompletableDeferred<Unit>? = null

        override suspend fun unregister() {
            unregistering?.await()
            if (subscribed) unregistered++
            subscribed = false
        }
    }

    private fun Request.reply(code: Int, body: String = "") = Response.Builder()
        .request(this)
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message("")
        .body(body.toResponseBody("application/json".toMediaType()))
        .build()

    private fun Request.summary() = "$method ${url.encodedPath.replace(Regex("[0-9]+$"), "")}"

    private fun Request.json() = Json.parseToJsonElement(Buffer().also { body!!.writeTo(it) }.readUtf8()) as JsonObject

    private companion object {
        const val HOUR = 60 * 60 * 1000L
    }
}
