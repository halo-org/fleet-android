package org.halo.fleet.ui.actions

import androidx.compose.runtime.Immutable
import org.halo.fleet.sync.Activity
import org.halo.fleet.sync.AgentDetails
import org.halo.fleet.sync.AgentSummary
import org.halo.fleet.sync.ChildSummary
import org.halo.fleet.sync.Inbox
import org.halo.fleet.sync.RootSummary
import org.halo.fleet.sync.newestMetadata
import java.time.Instant
import java.time.ZoneId

/**
 * What an agent's status menu shows, as Fleet Web's `renderInboxStatus`
 * decides. [inbox] is null while the agent's place in the list is unknown,
 * as for a settled agent opened before Settled loaded, whose menu reads
 * **More** and can only rename.
 */
@Immutable
data class StatusMenu(
    val inbox: String?,
    /** When a snoozed agent wakes. */
    val until: Long?,
    val pinned: Boolean,
    val rename: Boolean,
    /** **Pin** or **Unpin**, by [pinned]. */
    val pin: Boolean,
    /** **Restore**, or **Wake now** for a snoozed agent. */
    val restore: Boolean,
    val settle: Boolean,
    val snooze: Boolean,
    val stopBackground: Boolean,
    val delete: Boolean,
    /** Whether the agent shows Trace, which the menu offers to switch, or null when it offers no view. */
    val trace: Boolean? = null,
    /** Whether the menu offers **Subagents**, which it does once the agent is known to have one. */
    val subagents: Boolean = false,
    val searchMessages: Boolean = false,
) {
    companion object {
        /** A subagent's menu, which only switches between chat and Trace and opens its own subagents. */
        fun viewOnly(trace: Boolean, subagents: Boolean = false) = StatusMenu(
            inbox = null,
            until = null,
            pinned = false,
            rename = false,
            pin = false,
            restore = false,
            settle = false,
            snooze = false,
            stopBackground = false,
            delete = false,
            trace = trace,
            subagents = subagents,
        )
    }
}

/**
 * The status menu of a root agent, or null for a subagent or while nothing
 * is known about it. [details] is the agent's own metadata, which renaming
 * waits for unless [renamable] says the summary will do, as in the list.
 * [background] says async tool calls are running, and [stopping] that this
 * client is already stopping them.
 */
fun statusMenu(
    summary: AgentSummary?,
    details: AgentDetails?,
    activity: Activity? = null,
    background: Boolean = false,
    stopping: Boolean = false,
    renamable: Boolean = details != null,
): StatusMenu? {
    if (newestMetadata(summary, details) == null) return null
    // An agent's parent never changes, so either feed can say it is a subagent.
    if (summary is ChildSummary || details?.parent != null) return null
    val root = summary as RootSummary?
    val inbox = root?.inbox
    val idle = summary != null && inbox != Inbox.BUSY
    return StatusMenu(
        inbox = inbox,
        until = root?.until?.takeIf { inbox == Inbox.SNOOZED },
        pinned = root != null && pinnedAt(root, details) != null,
        rename = renamable,
        pin = summary != null && inbox != Inbox.SETTLED,
        restore = idle && inbox != Inbox.PENDING,
        settle = idle && inbox != Inbox.SETTLED,
        snooze = idle,
        stopBackground = summary != null && background && activity?.interruptIncludesAsyncToolCalls != true && !stopping,
        delete = summary != null,
    )
}

/** When a root agent was pinned, from whichever of its summary and its own metadata is newer, or null if it is not. */
fun pinnedAt(summary: RootSummary, details: AgentDetails?): Long? =
    when (val newest = newestMetadata(summary, details?.takeIf { it.id == summary.id })) {
        is RootSummary -> newest.pinned
        is AgentDetails -> newest.pinned
        else -> null
    }

/** The snooze presets: an hour, three hours, and 9:00 tomorrow, local time. */
enum class SnoozeChoice {
    Hour,
    ThreeHours,
    TomorrowMorning,
    ;

    /** When an agent snoozed now wakes, in Unix milliseconds. */
    fun until(now: Long, zone: ZoneId): Long = when (this) {
        Hour -> now + 60 * MINUTE
        ThreeHours -> now + 180 * MINUTE
        TomorrowMorning -> Instant.ofEpochMilli(now).atZone(zone).toLocalDate().plusDays(1)
            .atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
    }

    private companion object {
        const val MINUTE = 60_000L
    }
}

/** The start of the next full hour after [now], where **Choose a time…** starts. */
fun nextFullHour(now: Long, zone: ZoneId): Long =
    Instant.ofEpochMilli(now).atZone(zone).plusHours(1).withMinute(0).withSecond(0).withNano(0).toInstant().toEpochMilli()
