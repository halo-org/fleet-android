package org.halo.fleet.notifications

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import org.halo.fleet.MainActivity
import org.halo.fleet.R
import java.util.concurrent.ConcurrentHashMap

/**
 * Shows Fleet's notifications: at most one per agent, which a later one
 * replaces, and none for the agent open on screen. Opening one shows its
 * agent.
 */
class AgentNotifications(private val context: Context) {

    private val manager by lazy { context.getSystemService(NotificationManager::class.java) }

    /** The agents with a notification showing, read from the system once. */
    private val posted by lazy {
        ConcurrentHashMap.newKeySet<String>().apply {
            manager.activeNotifications.mapNotNullTo(this) { shown ->
                shown.tag?.takeIf { it.startsWith(AGENT_TAG) }?.removePrefix(AGENT_TAG)
            }
        }
    }

    @Volatile private var showing: String? = null

    /** Shows a message from Fleet, or a general notification when it could not be read. */
    fun receive(message: ByteArray?) {
        val notice = readNotice(message)
        if (notice.agent != null && notice.agent == showing) return
        if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.notification_channel), NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = context.getString(R.string.notification_channel_description)
            },
        )
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(notice.title)
            .setContentText(notice.body)
            .setStyle(Notification.BigTextStyle().bigText(notice.body))
            .setContentIntent(open(notice.agent))
            .setAutoCancel(true)
            .setShowWhen(true)
            .build()
        val tag = notice.agent?.let { AGENT_TAG + it } ?: GENERAL_TAG
        manager.notify(tag, ID, notification)
        notice.agent?.let(posted::add)
    }

    /** Notes the agent open in the foreground, or null, and closes its notification. */
    fun showing(agent: String?) {
        showing = agent
        if (agent != null) dismiss(listOf(agent))
    }

    fun dismiss(agents: Collection<String>) {
        for (agent in agents) {
            if (posted.remove(agent)) manager.cancel(AGENT_TAG + agent, ID)
        }
    }

    /** Closes the notifications of agents that [settled] says have been settled. */
    fun dismissSettled(settled: (String) -> Boolean) {
        if (posted.isEmpty()) return
        dismiss(posted.filter(settled))
    }

    private fun open(agent: String?): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        // Each agent's intent differs by its data, so each keeps its own PendingIntent.
        if (agent != null) intent.data = agentUri(agent)
        return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    companion object {
        private const val CHANNEL = "agents"
        private const val AGENT_TAG = "agent-"
        private const val GENERAL_TAG = "fleet"
        private const val ID = 1

        fun agentUri(agent: String): Uri = Uri.Builder().scheme("fleet").authority("agent").appendPath(agent).build()

        /** The agent an intent from a notification opens, if it names one. */
        fun agentOf(intent: Intent?): String? {
            val data = intent?.data ?: return null
            if (data.scheme != "fleet" || data.authority != "agent") return null
            return data.pathSegments.singleOrNull()?.takeIf { id -> id.length in 1..40 && id.all { it in '0'..'9' } }
        }
    }
}
