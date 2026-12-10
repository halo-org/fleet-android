package org.halo.fleet.notifications

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.net.Uri
import org.halo.fleet.MainActivity
import org.halo.fleet.R
import org.halo.fleet.shortcuts.AgentShortcuts
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap

/**
 * Shows Fleet's notifications: at most one per agent, which a later one
 * replaces, and none for the agent open on screen. Opening one shows its
 * agent, and its agent can be answered from it once the phone is unlocked.
 */
class AgentNotifications(private val context: Context, private val shortcuts: AgentShortcuts) {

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

    /**
     * Shows a message from Fleet, or a general notification when it could
     * not be read. It can be answered only when it names an agent and came
     * while signed in to [server], where the reply then goes.
     */
    fun receive(message: ByteArray?, server: String?) {
        val notice = readNotice(message)
        if (notice.agent != null && notice.agent == showing) return
        val posted = System.currentTimeMillis()
        val builder = builder(notice.title, notice.body, notice.agent, posted) ?: return
        if (notice.agent != null && server != null) builder.addAction(replyAction(notice.agent, notice.title, server, posted))
        post(notice.agent, builder.build())
        // A finished agent waits for the user, so it is offered where things are shared.
        if (notice.agent != null && server != null) shortcuts.push(notice.agent, notice.title)
    }

    /**
     * Shows that [reply] to [agent] was not sent, and why. With [retry],
     * Fleet may have it, and **Retry** repeats the same request. It takes
     * the place of a newer notification of the agent too, since the user
     * needs to know their reply may be lost more than the app does.
     */
    fun replyFailed(agent: String, title: String, reply: ReplyOperation, reason: String, retry: Boolean) {
        val text = context.getString(if (retry) R.string.reply_unconfirmed else R.string.reply_not_sent, reason)
        val posted = System.currentTimeMillis()
        val builder = builder(title, text, agent, posted, bigText = context.getString(R.string.reply_not_sent_with_text, text, reply.text)) ?: return
        if (retry) builder.addAction(retryAction(agent, title, reply, posted))
        post(agent, builder.build())
    }

    /** Closes [agent]'s notification after a reply from it, unless a newer one has taken the place of the one [posted] then. */
    fun replied(agent: String, posted: Long) {
        val shown = manager.activeNotifications.firstOrNull { it.tag == AGENT_TAG + agent && it.id == ID } ?: return
        if (shown.notification.`when` == posted) dismiss(listOf(agent))
    }

    /** Closes every notification, as signing out does, so none can answer an agent on another Fleet. */
    fun dismissAll() {
        for (shown in manager.activeNotifications) {
            val tag = shown.tag ?: continue
            if (shown.id == ID && (tag.startsWith(AGENT_TAG) || tag == GENERAL_TAG)) manager.cancel(tag, ID)
        }
        posted.clear()
    }

    private fun builder(title: String, text: String, agent: String?, posted: Long, bigText: String = text): Notification.Builder? {
        if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return null
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.notification_channel), NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = context.getString(R.string.notification_channel_description)
            },
        )
        return Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(bigText))
            .setContentIntent(open(agent))
            .setAutoCancel(true)
            .setWhen(posted)
            .setShowWhen(true)
    }

    private fun post(agent: String?, notification: Notification) {
        manager.notify(agent?.let { AGENT_TAG + it } ?: GENERAL_TAG, ID, notification)
        agent?.let(posted::add)
    }

    /**
     * Answers [agent] on [server] from the notification [posted] then. The
     * system adds the text, so the intent is mutable, but extras set here
     * win over any added later.
     */
    private fun replyAction(agent: String, title: String, server: String, posted: Long): Notification.Action {
        val intent = replyIntent(agent, title, ReplyReceiver.ACTION_REPLY, posted).putExtra(ReplyReceiver.EXTRA_SERVER, server)
        val pending = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val input = RemoteInput.Builder(ReplyReceiver.KEY_TEXT).setLabel(context.getString(R.string.reply_hint)).build()
        return Notification.Action.Builder(Icon.createWithResource(context, R.drawable.ic_reply), context.getString(R.string.reply), pending)
            .addRemoteInput(input)
            .setSemanticAction(Notification.Action.SEMANTIC_ACTION_REPLY)
            .setAllowGeneratedReplies(false)
            .setAuthenticationRequired(true)
            .build()
    }

    /** Repeats [reply], whose key makes its intent its own, so a later failure cannot change what this one sends. */
    private fun retryAction(agent: String, title: String, reply: ReplyOperation, posted: Long): Notification.Action {
        val intent = replyIntent(agent, title, ReplyReceiver.ACTION_RETRY, posted)
            .setIdentifier(reply.operation.key)
            .putExtra(ReplyReceiver.EXTRA_REPLY, Json.encodeToString(reply))
        val pending = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Action.Builder(Icon.createWithResource(context, R.drawable.ic_reply), context.getString(R.string.retry), pending)
            .setSemanticAction(Notification.Action.SEMANTIC_ACTION_NONE)
            .setAuthenticationRequired(true)
            .build()
    }

    // Each agent's intent differs by its data, so each keeps its own PendingIntent.
    private fun replyIntent(agent: String, title: String, action: String, posted: Long) =
        Intent(context, ReplyReceiver::class.java)
            .setAction(action)
            .setData(agentUri(agent))
            .putExtra(ReplyReceiver.EXTRA_TITLE, title)
            .putExtra(ReplyReceiver.EXTRA_POSTED, posted)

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
