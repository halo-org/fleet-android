package org.halo.fleet.shortcuts

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import org.halo.fleet.MainActivity
import org.halo.fleet.R
import org.halo.fleet.notifications.AgentNotifications
import org.halo.fleet.sync.AgentListState
import org.halo.fleet.sync.Inbox
import org.halo.fleet.sync.agentTitle

/**
 * Shortcuts to the agents waiting for the user, which show in the share
 * sheet and the launcher's menu. An agent that stops waiting loses its
 * shortcut everywhere, and a deleted agent's pinned shortcut is disabled.
 * Changes are made one at a time, off the main thread.
 */
class AgentShortcuts(private val context: Context) {

    private val manager by lazy { context.getSystemService(ShortcutManager::class.java) }

    /** The agents last published by [show], or null when the shortcuts may since differ. */
    private var shown: List<Pair<String, String>>? = null

    /** Publishes [agent], titled [title], ahead of the others, as an agent that has just finished. */
    @Synchronized
    fun push(agent: String, title: String) {
        shown = null
        try {
            manager.pushDynamicShortcut(shortcut(agent, title, rank = 0))
        } catch (_: IllegalStateException) {
            // The phone has not been unlocked since it started, and the list catches up later.
        }
    }

    /**
     * Keeps shortcuts for exactly the [waiting] agents, as IDs and titles,
     * the most recent first. Removing them as long-lived takes them from
     * the share sheet too, which keeps a dynamic shortcut's cached copy.
     */
    @Synchronized
    fun show(waiting: List<Pair<String, String>>) {
        if (waiting == shown) return
        val wanted = waiting.take(manager.maxShortcutCountPerActivity - STATIC_SHORTCUTS)
            .mapIndexed { rank, (agent, title) -> shortcut(agent, title, rank) }
        val kept = wanted.mapTo(HashSet()) { it.id }
        val stale = published().filterNot { it in kept }
        if (stale.isNotEmpty()) manager.removeLongLivedShortcuts(stale)
        // Android limits how often an app in the background may publish, so a refused change is tried again later.
        shown = if (manager.setDynamicShortcuts(wanted)) waiting else null
    }

    /** Removes the shortcuts of deleted [agents], and disables any pinned to the home screen. */
    @Synchronized
    fun deleted(agents: List<String>) {
        shown = null
        val ids = agents.map(::shortcutId)
        manager.removeLongLivedShortcuts(ids)
        manager.disableShortcuts(ids, context.getString(R.string.agent_deleted_shortcut))
    }

    /** Removes every agent's shortcut but those pinned, as signing out does. */
    @Synchronized
    fun clear() {
        shown = null
        val ids = published()
        if (ids.isNotEmpty()) manager.removeLongLivedShortcuts(ids)
    }

    private fun published(): List<String> =
        manager.getShortcuts(ShortcutManager.FLAG_MATCH_DYNAMIC or ShortcutManager.FLAG_MATCH_CACHED)
            .map { it.id }
            .filter { it.startsWith(PREFIX) }

    private fun shortcut(agent: String, title: String, rank: Int): ShortcutInfo {
        val label = title.ifBlank { context.getString(R.string.agent_shortcut_untitled, agent.takeLast(6)) }
        return ShortcutInfo.Builder(context, shortcutId(agent))
            .setShortLabel(label)
            .setLongLabel(label)
            .setIcon(Icon.createWithResource(context, R.drawable.ic_shortcut_agent))
            .setIntent(Intent(Intent.ACTION_VIEW, AgentNotifications.agentUri(agent), context, MainActivity::class.java))
            .setCategories(setOf(SHARE_CATEGORY))
            .setLongLived(true)
            .setRank(rank)
            .build()
    }

    companion object {
        private const val PREFIX = "agent-"
        private const val STATIC_SHORTCUTS = 1

        /** The share target category in `shortcuts.xml`. */
        const val SHARE_CATEGORY = "org.halo.fleet.category.AGENT"

        fun shortcutId(agent: String) = PREFIX + agent

        /** The agent a shortcut ID names, as a share to it carries. */
        fun agentOf(shortcutId: String?): String? =
            shortcutId?.removePrefix(PREFIX)?.takeIf { shortcutId.startsWith(PREFIX) && it.length in 1..40 && it.all { c -> c in '0'..'9' } }
    }
}

/** The root agents waiting for the user, as IDs and titles, the most recent first. */
fun waitingAgents(state: AgentListState, roleTitles: Map<String, String>): List<Pair<String, String>> =
    state.agents.roots
        .filter { it.inbox == Inbox.PENDING }
        .sortedByDescending { it.since }
        .map { it.id to agentTitle(it, roleTitles[it.role] ?: it.role) }
