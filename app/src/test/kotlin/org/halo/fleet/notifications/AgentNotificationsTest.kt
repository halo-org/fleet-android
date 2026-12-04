package org.halo.fleet.notifications

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class AgentNotificationsTest {

    private val application = ApplicationProvider.getApplicationContext<Application>()
    private val manager = application.getSystemService(NotificationManager::class.java)
    private val notifications = AgentNotifications(application)

    @Before
    fun allow() = shadowOf(application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

    private fun finished(agent: String, body: String = "Done.") =
        """{"web_push":8030,"notification":{"title":"Agent $agent","body":"$body","navigate":"https://fleet.example/#agent/$agent","tag":"agent-$agent"}}"""
            .encodeToByteArray()

    private fun shown() = manager.activeNotifications.map { it.tag to it.notification.extras.getString("android.text") }

    @Test
    fun eachAgentHasOneNotification() {
        notifications.receive(finished("1", "First."))
        notifications.receive(finished("2"))
        notifications.receive(finished("1", "Second."))
        assertEquals(setOf("agent-1" to "Second.", "agent-2" to "Done."), shown().toSet())
    }

    @Test
    fun theAgentOnScreenIsNotNotified() {
        notifications.showing("1")
        notifications.receive(finished("1"))
        notifications.receive(finished("2"))
        assertEquals(listOf("agent-2"), shown().map { it.first })
    }

    @Test
    fun openingAnAgentClosesItsNotification() {
        notifications.receive(finished("1"))
        notifications.receive(finished("2"))
        notifications.showing("1")
        notifications.showing(null)
        assertEquals(listOf("agent-2"), shown().map { it.first })
    }

    @Test
    fun deletedAndSettledAgentsLoseTheirNotifications() {
        notifications.receive(finished("1"))
        notifications.receive(finished("2"))
        notifications.receive(finished("3"))
        notifications.dismiss(listOf("1"))
        notifications.dismissSettled { it == "3" }
        assertEquals(listOf("agent-2"), shown().map { it.first })
    }

    @Test
    fun anUnreadableMessageShowsTheGeneralNotification() {
        notifications.receive(null)
        val notification = manager.activeNotifications.single()
        assertEquals("fleet", notification.tag)
        assertEquals("Fleet", notification.notification.extras.getString("android.title"))
        assertEquals("An agent finished", notification.notification.extras.getString("android.text"))
    }

    @Test
    fun aNotificationOpensItsAgent() {
        notifications.receive(finished("123"))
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
}
