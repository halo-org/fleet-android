package org.halo.fleet.notifications

import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import org.halo.fleet.FleetApplication

/**
 * Sends a reply written in an agent's notification, or retries one that
 * may not have reached Fleet. A reply's intent is mutable, so that the
 * system can add the text, and only that text is added: everything else
 * read from it was set when the notification was posted. A retry's intent
 * is immutable and carries the request to repeat.
 */
class ReplyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val agent = AgentNotifications.agentOf(intent) ?: return
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        val posted = intent.getLongExtra(EXTRA_POSTED, 0)
        val reply = when (intent.action) {
            ACTION_REPLY -> {
                val server = intent.getStringExtra(EXTRA_SERVER)
                val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_TEXT)?.toString()?.trim()
                if (server == null || text.isNullOrEmpty()) null else replyOperation(server, agent, text)
            }
            ACTION_RETRY -> intent.getStringExtra(EXTRA_REPLY)?.let { Json.decodeFromString<ReplyOperation>(it) }
            else -> null
        } ?: return
        val replies = (context.applicationContext as FleetApplication).container.replies
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                replies.send(agent, title, reply, posted)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_REPLY = "org.halo.fleet.action.REPLY"
        const val ACTION_RETRY = "org.halo.fleet.action.RETRY_REPLY"
        const val KEY_TEXT = "text"
        const val EXTRA_TITLE = "org.halo.fleet.extra.TITLE"
        const val EXTRA_SERVER = "org.halo.fleet.extra.SERVER"
        const val EXTRA_POSTED = "org.halo.fleet.extra.POSTED"
        const val EXTRA_REPLY = "org.halo.fleet.extra.REPLY"
    }
}
