package org.halo.fleet.ui

import android.content.res.Resources
import org.halo.fleet.R
import org.halo.fleet.sync.StallNotice
import org.halo.fleet.sync.StallReason
import org.halo.fleet.ui.trace.toolLabel

/**
 * A stall reason as a sentence, or null when this app does not know its kind
 * or a name it needs is missing. Fleet sends a kind and names, never text.
 * [until] words a stall with a deadline, as a time or “then” beside a title
 * that names it.
 */
fun stallReason(resources: Resources, reason: StallReason, until: String? = null): String? {
    val role = reason.role
    fun sentence(id: Int, vararg names: String?): String? =
        if (names.any { it == null }) null else resources.getString(id, *names)
    fun recoverable(fixed: Int, waiting: Int, name: String?): String? =
        if (until != null) sentence(waiting, name, until) else sentence(fixed, name)
    return when (reason.kind) {
        "role_not_found" -> sentence(R.string.stall_role_not_found, role)
        "model_not_found" -> sentence(R.string.stall_model_not_found, role, reason.model)
        "tool_not_found" -> sentence(R.string.stall_tool_not_found, role, reason.tool)
        "toolkit_not_found" -> sentence(R.string.stall_toolkit_not_found, role, reason.toolkit)
        "invalid_model_parameters" -> sentence(R.string.stall_invalid_model_parameters, role)
        "invalid_tool_parameters" -> sentence(R.string.stall_invalid_tool_parameters, role)
        "invalid_toolkit_parameters" -> sentence(R.string.stall_invalid_toolkit_parameters, role)
        "invalid_extension_parameters" -> sentence(R.string.stall_invalid_extension_parameters, role)
        "model_error" -> recoverable(R.string.stall_model_error, R.string.stall_model_error_until, reason.model)
        "tool_error" -> recoverable(R.string.stall_tool_error, R.string.stall_tool_error_until, reason.tool)
        "toolkit_error" -> recoverable(R.string.stall_toolkit_error, R.string.stall_toolkit_error_until, reason.toolkit)
        "tools_error" -> recoverable(R.string.stall_tools_error, R.string.stall_tools_error_until, role)
        "unknown_tool_error" -> recoverable(
            R.string.stall_unknown_tool_error,
            R.string.stall_unknown_tool_error_until,
            reason.alias?.let { toolLabel(reason.toolkit, it) },
        )
        else -> null
    }
}

/** A stall notice in words: its title and the reason that leads, if this app knows its kind. */
data class StallNoticeText(val title: String, val reason: String?)

/**
 * Words [notice] as Fleet Web does. [deadline] writes a deadline as a short
 * local time, such as “14:05”. A deadline only speaks for everything stalled
 * when it is the agent's own with nothing below, or the one subagent's.
 */
fun stallNoticeText(resources: Resources, notice: StallNotice, deadline: (Long) -> String): StallNoticeText {
    val below = notice.below.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    val until = notice.until
    if (until == null) {
        val title = when {
            notice.own && below > 0 -> resources.getQuantityString(R.plurals.stall_notice_own_and_below, below, below)
            notice.own -> resources.getString(R.string.stall_notice_own)
            below == 1 -> resources.getString(R.string.stall_notice_subagent)
            else -> resources.getQuantityString(R.plurals.stall_notice_subagents, below, below)
        }
        return StallNoticeText(title, notice.reason?.let { stallReason(resources, it) })
    }
    val time = deadline(until)
    val then = notice.reason?.let { stallReason(resources, it, resources.getString(R.string.stall_then)) }
    return when {
        notice.own && below > 0 -> StallNoticeText(
            resources.getQuantityString(R.plurals.stall_notice_waiting_and_below, below, time, below),
            then,
        )
        notice.own -> StallNoticeText(resources.getString(R.string.stall_notice_waiting, time), then)
        below == 1 -> StallNoticeText(resources.getString(R.string.stall_notice_subagent_waiting, time), then)
        // One subagent's deadline does not speak for the others.
        else -> StallNoticeText(
            resources.getQuantityString(R.plurals.stall_notice_subagents, below, below),
            notice.reason?.let { stallReason(resources, it, time) } ?: resources.getString(R.string.stall_notice_one_waiting, time),
        )
    }
}
