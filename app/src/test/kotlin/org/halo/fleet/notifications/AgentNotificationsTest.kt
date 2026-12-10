package org.halo.fleet.notifications

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.ShortcutManager
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import kotlinx.serialization.json.Json
import org.halo.fleet.shortcuts.AgentShortcuts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class AgentNotificationsTest {

    private val application = ApplicationProvider.getApplicationContext<Application>()
    private val manager = application.getSystemService(NotificationManager::class.java)
    private val notifications = AgentNotifications(application, AgentShortcuts(application))

    @Before
    fun allow() = shadowOf(application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

    private fun finished(agent: String, body: String = "Done.") =
        """{"web_push":8030,"notification":{"title":"Agent $agent","body":"$body","navigate":"https://fleet.example/#agent/$agent","tag":"agent-$agent"}}"""
            .encodeToByteArray()

    private fun shown() = manager.activeNotifications.map { it.tag to it.notification.extras.getString("android.text") }

    @Test
    fun eachAgentHasOneNotification() {
        notifications.receive(finished("1", "First."), SERVER)
        notifications.receive(finished("2"), SERVER)
        notifications.receive(finished("1", "Second."), SERVER)
        assertEquals(setOf("agent-1" to "Second.", "agent-2" to "Done."), shown().toSet())
    }

    @Test
    fun theAgentOnScreenIsNotNotified() {
        notifications.showing("1")
        notifications.receive(finished("1"), SERVER)
        notifications.receive(finished("2"), SERVER)
        assertEquals(listOf("agent-2"), shown().map { it.first })
    }

    @Test
    fun openingAnAgentClosesItsNotification() {
        notifications.receive(finished("1"), SERVER)
        notifications.receive(finished("2"), SERVER)
        notifications.showing("1")
        notifications.showing(null)
        assertEquals(listOf("agent-2"), shown().map { it.first })
    }

    @Test
    fun deletedAndSettledAgentsLoseTheirNotifications() {
        notifications.receive(finished("1"), SERVER)
        notifications.receive(finished("2"), SERVER)
        notifications.receive(finished("3"), SERVER)
        notifications.dismiss(listOf("1"))
        notifications.dismissSettled { it == "3" }
        assertEquals(listOf("agent-2"), shown().map { it.first })
    }

    @Test
    fun anUnreadableMessageShowsTheGeneralNotification() {
        notifications.receive(null, SERVER)
        val notification = manager.activeNotifications.single()
        assertEquals("fleet", notification.tag)
        assertEquals("Fleet", notification.notification.extras.getString("android.title"))
        assertEquals("An agent finished", notification.notification.extras.getString("android.text"))
    }

    @Test
    fun aNotificationOpensItsAgent() {
        notifications.receive(finished("123"), SERVER)
        val intent = shadowOf(manager.activeNotifications.single().notification.contentIntent).savedIntent
        assertEquals("123", AgentNotifications.agentOf(intent))
    }

    @Test
    fun onlyAgentLinksAreOpened() {
        assertEquals("7", AgentNotifications.agentOf(Intent(Intent.ACTION_VIEW, AgentNotifications.agentUri("7"))))
        assertNull(AgentNotifications.agentOf(Intent(Intent.ACTION_VIEW, Uri.parse("https://fleet.example/#agent/7"))))
        assertNull(AgentNotifications.agentOf(Intent(Intent.ACTION_VIEW, Uri.parse("fleet://agent/7/x"))))
        assertNull(AgentNotifications.agentOf(Intent(Intent.ACTION_VIEW, Uri.parse("fleet://agent/abc"))))
        assertNull(AgentNotifications.agentOf(Intent(Intent.ACTION_MAIN)))
    }

    @Test
    fun anAgentCanBeAnsweredOnceThePhoneIsUnlocked() {
        notifications.receive(finished("123"), SERVER)
        val reply = manager.activeNotifications.single().notification.actions.single()
        assertEquals("Reply", reply.title)
        assertEquals(ReplyReceiver.KEY_TEXT, reply.remoteInputs.single().resultKey)
        assertTrue(reply.isAuthenticationRequired)
        assertEquals(ReplyReceiver.ACTION_REPLY, shadowOf(reply.actionIntent).savedIntent.action)
    }

    @Test
    fun theGeneralNotificationCannotBeAnswered() {
        notifications.receive(null, SERVER)
        assertNull(manager.activeNotifications.single().notification.actions)
    }

    @Test
    fun aNotificationThatCameWhileSignedOutCannotBeAnswered() {
        notifications.receive(finished("123"), server = null)
        assertNull(manager.activeNotifications.single().notification.actions)
    }

    @Test
    fun aReplyFleetMayHaveOffersToRepeatTheSameRequest() {
        val reply = replyOperation(SERVER, "123", "Ship it")
        notifications.replyFailed("123", "Agent 123", reply, "Could not reach Fleet.", retry = true)
        val shown = manager.activeNotifications.single()
        assertEquals("agent-123", shown.tag)
        assertEquals("Couldn’t confirm your reply. Could not reach Fleet.", shown.notification.extras.getString("android.text"))
        val retry = shown.notification.actions.single()
        assertEquals("Retry", retry.title)
        val intent = shadowOf(retry.actionIntent).savedIntent
        assertEquals(ReplyReceiver.ACTION_RETRY, intent.action)
        assertEquals(reply, Json.decodeFromString<ReplyOperation>(intent.getStringExtra(ReplyReceiver.EXTRA_REPLY)!!))
    }

    @Test
    fun eachRetryKeepsItsOwnRequest() {
        val first = replyOperation(SERVER, "123", "first")
        notifications.replyFailed("123", "Agent 123", first, "Could not reach Fleet.", retry = true)
        val kept = manager.activeNotifications.single().notification.actions.single().actionIntent
        notifications.replyFailed("123", "Agent 123", replyOperation(SERVER, "123", "second"), "Could not reach Fleet.", retry = true)
        assertEquals(first, Json.decodeFromString<ReplyOperation>(shadowOf(kept).savedIntent.getStringExtra(ReplyReceiver.EXTRA_REPLY)!!))
    }

    @Test
    fun aRejectedReplyIsNotRetried() {
        notifications.replyFailed("123", "Agent 123", replyOperation(SERVER, "123", "Ship it"), "Agent not found.", retry = false)
        val shown = manager.activeNotifications.single().notification
        assertEquals("Reply not sent. Agent not found.", shown.extras.getString("android.text"))
        assertTrue(shown.extras.getCharSequence("android.bigText").toString().endsWith("Your reply: Ship it"))
        assertNull(shown.actions)
    }

    @Test
    fun aSentReplyClosesOnlyTheNotificationItAnswered() {
        notifications.receive(finished("123", "First."), SERVER)
        val first = manager.activeNotifications.single().notification.`when`
        notifications.replied("123", first)
        assertTrue(manager.activeNotifications.isEmpty())

        notifications.receive(finished("123", "Second."), SERVER)
        notifications.replied("123", first - 1)
        assertEquals(listOf("agent-123" to "Second."), shown())
    }

    @Test
    fun aFinishedAgentIsOfferedForSharing() {
        notifications.receive(finished("123"), SERVER)
        assertEquals(listOf("agent-123"), application.getSystemService(ShortcutManager::class.java).dynamicShortcuts.map { it.id })
    }

    @Test
    fun signingOutClosesEveryNotification() {
        notifications.receive(finished("1"), SERVER)
        notifications.receive(null, SERVER)
        notifications.dismissAll()
        assertTrue(manager.activeNotifications.isEmpty())
    }

    private companion object {
        const val SERVER = "https://fleet.example.com"
    }
}
