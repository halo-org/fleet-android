package org.halo.fleet.shortcuts

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.os.PersistableBundle
import org.halo.fleet.MainActivity
import org.halo.fleet.R
import org.halo.fleet.notifications.AgentNotifications
import org.halo.fleet.sync.AgentListState
import org.halo.fleet.sync.Inbox
import org.halo.fleet.sync.RootSummary
import org.halo.fleet.sync.agentTitle
import org.halo.fleet.sync.stalledRoots

/** An agent in Ready, as its shortcut names it, and whether it is pinned there. */
data class ReadyAgent(val id: String, val title: String, val pinned: Boolean)

/**
 * Shortcuts to the agents in Ready, in its order, which show in the share
 * sheet and the launcher's menu. Pinned agents come first, since they are
 * the targets the user keeps. An agent that leaves Ready loses its
 * shortcut everywhere, and a deleted agent's shortcut pinned to the home
 * screen is disabled. Changes are made one at a time, off the main thread.
 */
class AgentShortcuts(private val context: Context) {

    private val manager by lazy { context.getSystemService(ShortcutManager::class.java) }

    /** The agents last published by [show], or null when the shortcuts may since differ. */
    private var shown: List<ReadyAgent>? = null

    /**
     * Publishes [agent], titled [title], as one that has just finished: after
     * the pinned agents and ahead of the others, as Ready lists it. A pinned
     * agent keeps its place, and when pins fill every place, Android would
     * drop the last of them for it, so it is left out.
     */
    @Synchronized
    fun push(agent: String, title: String) {
        shown = null
        try {
            val published = manager.dynamicShortcuts
            val own = published.firstOrNull { it.id == shortcutId(agent) }
            val pinned = own?.isPinnedAgent == true
            val pins = published.count { it.isPinnedAgent }
            if (own == null && pins >= places) return
            val rank = if (own != null && pinned) own.rank else pins
            manager.pushDynamicShortcut(shortcut(ReadyAgent(agent, title, pinned), rank))
        } catch (_: IllegalStateException) {
            // The phone has not been unlocked since it started, and the list catches up later.
        }
    }

    /**
     * Keeps shortcuts for exactly the [ready] agents, in order. Removing
     * them as long-lived takes them from the share sheet too, which keeps
     * a dynamic shortcut's cached copy.
     */
    @Synchronized
    fun show(ready: List<ReadyAgent>) {
        if (ready == shown) return
        val wanted = ready.take(places)
            .mapIndexed { rank, agent -> shortcut(agent, rank) }
        val kept = wanted.mapTo(HashSet()) { it.id }
        val stale = published().filterNot { it in kept }
        if (stale.isNotEmpty()) manager.removeLongLivedShortcuts(stale)
        // Android limits how often an app in the background may publish, so a refused change is tried again later.
        shown = if (manager.setDynamicShortcuts(wanted)) ready else null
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

    /** How many agents' shortcuts Android takes beside the manifest's. */
    private val places: Int get() = manager.maxShortcutCountPerActivity - STATIC_SHORTCUTS

    private fun published(): List<String> =
        manager.getShortcuts(ShortcutManager.FLAG_MATCH_DYNAMIC or ShortcutManager.FLAG_MATCH_CACHED)
            .map { it.id }
            .filter { it.startsWith(PREFIX) }

    private fun shortcut(agent: ReadyAgent, rank: Int): ShortcutInfo {
        val label = agent.title.ifBlank { context.getString(R.string.agent_shortcut_untitled, agent.id.takeLast(6)) }
        return ShortcutInfo.Builder(context, shortcutId(agent.id))
            .setShortLabel(label)
            .setLongLabel(label)
            .setIcon(Icon.createWithResource(context, R.drawable.ic_shortcut_agent))
            .setIntent(Intent(Intent.ACTION_VIEW, AgentNotifications.agentUri(agent.id), context, MainActivity::class.java))
            .setCategories(setOf(SHARE_CATEGORY))
            .setLongLived(true)
            .setRank(rank)
            .setExtras(PersistableBundle().apply { putBoolean(PINNED, agent.pinned) })
            .build()
    }

    companion object {
        private const val PREFIX = "agent-"
        private const val STATIC_SHORTCUTS = 1
        private const val PINNED = "pinned"

        private val ShortcutInfo.isPinnedAgent: Boolean get() = extras?.getBoolean(PINNED) == true

        /** The share target category in `shortcuts.xml`. */
        const val SHARE_CATEGORY = "org.halo.fleet.category.AGENT"

        fun shortcutId(agent: String) = PREFIX + agent

        /** The agent a shortcut ID names, as a share to it carries. */
        fun agentOf(shortcutId: String?): String? =
            shortcutId?.removePrefix(PREFIX)?.takeIf { shortcutId.startsWith(PREFIX) && it.length in 1..40 && it.all { c -> c in '0'..'9' } }
    }
}

/** The agents in Ready, in the order it lists them: pinned agents, then stalled ones, then the rest, newest first. */
fun readyAgents(state: AgentListState, roleTitles: Map<String, String>): List<ReadyAgent> {
    val agents = state.agents
    fun ready(agent: RootSummary, pinned: Boolean) = ReadyAgent(agent.id, agentTitle(agent, roleTitles[agent.role] ?: agent.role), pinned)
    return agents.pinned().map { ready(it, pinned = true) } +
        agents.section(Inbox.PENDING, stalledRoots(agents.all)).map { ready(it, pinned = false) }
}
