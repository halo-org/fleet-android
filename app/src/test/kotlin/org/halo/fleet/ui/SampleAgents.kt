package org.halo.fleet.ui

import org.halo.fleet.sync.AgentParent
import org.halo.fleet.sync.AgentSummary
import org.halo.fleet.sync.Inbox
import org.halo.fleet.sync.StallReason
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import org.halo.fleet.sync.RootSummary
import org.halo.fleet.sync.under

/** A list with something of everything, for screenshots. */
object SampleAgents {
    // Noon on 3 December 2026 in Los Angeles.
    private const val NOW = 1796328000000L
    private const val MINUTE = 60_000L
    private const val HOUR = 60 * MINUTE
    private const val DAY = 24 * HOUR

    const val READY = "100000000000000000000000000000000001"
    const val STALLED = "100000000000000000000000000000000005"

    val clock: Clock = Clock.fixed(Instant.ofEpochMilli(NOW), ZoneId.of("America/Los_Angeles"))

    val roleTitles = mapOf("assistant" to "Assistant", "researcher" to "Researcher", "reviewer" to "Code reviewer")

    private var order = 0L

    private fun agent(
        id: String,
        inbox: String,
        since: Long,
        title: String?,
        role: String = "assistant",
        changes: RootSummary.() -> AgentSummary = { this },
    ): AgentSummary {
        order++
        return RootSummary(
            id = id,
            role = role,
            title = title,
            version = "10",
            inbox = inbox,
            since = since,
            position = "$inbox:$order:$id",
        ).changes()
    }

    val all: List<AgentSummary> = listOf(
        agent("100000000000000000000000000000000011", Inbox.BUSY, NOW - 3 * HOUR, "Release checklist for 2.4") {
            copy(pinned = 1)
        },
        agent("100000000000000000000000000000000012", Inbox.PENDING, NOW - 2 * DAY, "Weekly metrics report", "researcher") {
            copy(pinned = 2)
        },
        agent("100000000000000000000000000000000002", Inbox.PENDING, NOW - 45 * MINUTE, null, "reviewer"),
        agent("100000000000000000000000000000000003", Inbox.PENDING, NOW - 20_000, "Draft the launch email") {
            copy(interruptPending = true)
        },
        agent("100000000000000000000000000000000004", Inbox.PENDING, NOW - 2 * HOUR, "Fetch nightly benchmarks", "researcher") {
            copy(stalled = StallReason(kind = "model_error", model = "openai:gpt"), stalledUntil = NOW + 2 * HOUR + 5 * MINUTE)
        },
        agent(READY, Inbox.PENDING, NOW - 5 * MINUTE, "Summarize customer feedback from the last three sprint reviews"),
        agent("100000000000000000000000000000000006", Inbox.PENDING, NOW - 3 * HOUR, "Check the mirror sync", "researcher") {
            copy(stalled = StallReason(kind = "tool_error", tool = "web:fetch"), stalledUntil = NOW + 2 * DAY + 5 * HOUR)
        },
        agent(STALLED, Inbox.BUSY, NOW - 12 * MINUTE, "Migrate billing to the v2 API") {
            copy(stalled = StallReason(kind = "tool_not_found", role = "assistant", tool = "billing:migrate"))
        },
        agent("100000000000000000000000000000000021", Inbox.BUSY, NOW - HOUR, "Index the design docs", "researcher"),
        agent("100000000000000000000000000000000022", Inbox.BUSY, NOW - 7 * MINUTE, null),
        agent("100000000000000000000000000000000023", Inbox.BUSY, NOW - 9 * MINUTE, "Subagent", "researcher") {
            under(AgentParent("100000000000000000000000000000000021", "delegate"))
        },
        agent("100000000000000000000000000000000031", Inbox.SNOOZED, NOW - DAY, "Follow up with the vendor") {
            copy(until = NOW + 3 * HOUR)
        },
        agent("100000000000000000000000000000000032", Inbox.SNOOZED, NOW - DAY, "Renew the certificates", "reviewer") {
            copy(until = NOW + 2 * DAY)
        },
        agent("100000000000000000000000000000000041", Inbox.SETTLED, NOW - 3 * DAY, "Plan the offsite agenda"),
        agent("100000000000000000000000000000000042", Inbox.SETTLED, NOW - 9 * DAY, "Triage open issues", "reviewer"),
    )
}
