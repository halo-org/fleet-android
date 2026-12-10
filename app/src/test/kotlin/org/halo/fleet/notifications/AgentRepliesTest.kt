package org.halo.fleet.notifications

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.halo.fleet.api.FleetApi
import org.halo.fleet.api.TestServer
import org.halo.fleet.session.Session
import org.halo.fleet.session.SessionStore
import org.halo.fleet.session.StandInCipher
import org.halo.fleet.shortcuts.AgentShortcuts
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class AgentRepliesTest {

    private val application = ApplicationProvider.getApplicationContext<Application>()
    private val manager = application.getSystemService(NotificationManager::class.java)
    private val server = TestServer()
    private val sessions = SessionStore(application, StandInCipher)
    private val notifications = AgentNotifications(application, AgentShortcuts(application))
    private val replies = AgentReplies(sessions, FleetApi(lazyOf(OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).build())), notifications)

    @Before
    fun signIn() {
        shadowOf(application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        runBlocking { sessions.save(Session(server.address, "0123456789abcdef0123456789abcdef")) }
    }

    @After
    fun close() = server.close()

    private val finished =
        """{"web_push":8030,"notification":{"title":"Agent 7","body":"Done.","navigate":"https://fleet.example/#agent/7","tag":"agent-7"}}"""
            .encodeToByteArray()

    @Test
    fun aReplyIsQueuedUnderItsKeyAndClosesTheNotification() = runBlocking {
        notifications.receive(finished, server.address.toString())
        val posted = manager.activeNotifications.single().notification.`when`
        val reply = replyOperation(server.address.toString(), "7", "Ship it")
        val sending = async(Dispatchers.IO) { replies.send("7", "Agent 7", reply, posted) }
        val exchange = server.take()
        assertEquals("POST /agents/7/messages", "${exchange.method} ${exchange.path}")
        assertEquals(reply.operation.key, exchange.headers["idempotency-key"])
        val body = Json.parseToJsonElement(exchange.body().decodeToString()).jsonObject
        assertEquals(reply.operation.body, body)
        assertEquals("queue", body["mode"]!!.jsonPrimitive.content)
        assertEquals(Json.parseToJsonElement("""[{"type":"text","text":"Ship it"}]"""), body["content"])
        exchange.respond(201)
        sending.await()
        assertTrue(manager.activeNotifications.isEmpty())
    }

    @Test
    fun aRejectedReplySaysWhyAndKeepsItsText() = runBlocking {
        val sending = async(Dispatchers.IO) { replies.send("7", "Agent 7", replyOperation(server.address.toString(), "7", "Ship it"), 0) }
        server.take().respond(404, """{"error":{"message":"Agent not found."}}""")
        sending.await()
        val shown = manager.activeNotifications.single().notification
        assertEquals("Agent 7", shown.extras.getString("android.title"))
        assertTrue(shown.extras.getString("android.text")!!.startsWith("Reply not sent."))
        assertNull(shown.actions)
    }

    @Test
    fun aReplyWrittenForAnotherFleetIsNotSent() = runBlocking {
        replies.send("7", "Agent 7", replyOperation("https://other.example.com", "7", "Ship it"), 0)
        assertNull(server.poll(200))
        val shown = manager.activeNotifications.single().notification
        assertEquals("Reply not sent. Fleet is now signed in to another server.", shown.extras.getString("android.text"))
        assertNull(shown.actions)
    }

    @Test
    fun aRedirectLeavesTheReplyToRetry() = runBlocking {
        val sending = async(Dispatchers.IO) { replies.send("7", "Agent 7", replyOperation(server.address.toString(), "7", "Ship it"), 0) }
        server.take().respond(303, headers = mapOf("Location" to "/elsewhere"))
        sending.await()
        assertEquals("Retry", manager.activeNotifications.single().notification.actions.single().title)
    }
}
