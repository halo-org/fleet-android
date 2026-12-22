package org.halo.fleet.nativelab

import java.io.Serializable

enum class Status(val action: String) {
    Ready("Settle"), Working("Finish"), Snoozed("Wake now"), Stalled("Retry"), Settled("Restore")
}

data class Agent(
    val id: Int,
    val title: String,
    val role: String,
    val minutes: Int,
    val status: Status = Status.Ready,
    val pin: Int? = null,
) : Serializable {
    val needsAttention get() = status == Status.Ready || status == Status.Stalled
    val time get() = when {
        status == Status.Snoozed -> "in ${minutes / 60}h"
        minutes == 0 -> "now"
        minutes < 60 -> "${minutes}m"
        minutes < 1440 -> "${minutes / 60}h"
        else -> "${minutes / 1440}d"
    }

    fun settle() = copy(status = Status.Settled, pin = null, minutes = 0)

    fun advance() = when (status) {
        Status.Ready -> settle()
        Status.Stalled -> copy(status = Status.Working, minutes = 0)
        else -> copy(status = Status.Ready, minutes = 0)
    }
}

class Inbox(agents: List<Agent>) {
    val pins = agents.filter { it.pin != null }.sortedBy { it.pin }
    val ready = agents.filter { it.needsAttention && it.pin == null }
        .sortedWith(compareBy({ it.status != Status.Stalled }, { it.minutes }))
    // Pins are shortcuts. A working pin is also one of the rows in the sheet.
    val working = agents.filter { it.status == Status.Working }.sortedBy { it.minutes }
    val snoozed = agents.filter { it.status == Status.Snoozed }.sortedBy { it.minutes }
    val settled = agents.filter { it.status == Status.Settled }.sortedBy { it.minutes }
    val noQueues get() = working.isEmpty() && snoozed.isEmpty()
}

private const val ANDROID = "Android developer"
private const val SERVER = "Backend developer"

fun sample(long: Boolean = false) = buildList {
    add(Agent(1, "Offline drafts", ANDROID, 12, Status.Working, pin = 1))
    add(Agent(2, "Push delivery", "Researcher", 35, pin = 2))
    add(Agent(3, "Reproduce the upload timeout", SERVER, 18, Status.Stalled))
    add(Agent(4, "Review the reconnect fix", "Code reviewer", 3))
    add(Agent(5, "Share audio from Files", ANDROID, 14))
    add(Agent(6, "Compare storage options", "Researcher", 42))
    add(Agent(7, "Update the setup guide", "Assistant", 96))
    add(Agent(8, "Check cursor ordering on resume", SERVER, 172))
    add(Agent(9, "Run the screenshot tests", ANDROID, 4, Status.Working))
    add(Agent(10, "Index the API docs", "Researcher", 26, Status.Working))
    add(Agent(11, "Check the nightly build", "Assistant", 120, Status.Snoozed))
    add(Agent(12, "Clean up old builds", SERVER, 192, Status.Settled))
    add(Agent(13, "Document the backup format", "Assistant", 480, Status.Settled))
    add(Agent(14, "Review tablet layouts", ANDROID, 1590, Status.Settled))
    if (long) {
        val areas = listOf("drafts", "uploads", "history", "audio", "notifications", "search", "sign-in", "roles")
        areas.forEachIndexed { i, area ->
            val id = 100 + i * 10
            add(Agent(id, "Check $area after rotation", ANDROID, 180 + i * 50))
            add(Agent(id + 1, "Review changes to $area", "Code reviewer", 190 + i * 50))
            add(Agent(id + 2, "Update the guide to $area", "Assistant", 210 + i * 50))
            add(Agent(id + 3, "Test $area in airplane mode", ANDROID, 33 + i * 4, Status.Working))
            add(Agent(id + 4, "Follow up on $area", "Assistant", 180 + i * 60, Status.Snoozed))
        }
    }
}
