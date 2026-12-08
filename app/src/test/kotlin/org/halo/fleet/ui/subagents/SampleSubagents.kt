package org.halo.fleet.ui.subagents

import org.halo.fleet.sync.AgentParent
import org.halo.fleet.sync.ChildState
import org.halo.fleet.sync.ChildSummary
import org.halo.fleet.sync.StallReason
import org.halo.fleet.ui.SampleAgents

/** One agent's subagents in every state, for screenshots. */
object SampleSubagents {
    // As SampleAgents' clock: noon on 3 December 2026 in Los Angeles.
    private const val NOW = 1796328000000L
    private const val MINUTE = 60_000L
    private const val HOUR = 60 * MINUTE

    private var next = 0

    private fun child(
        title: String?,
        role: String,
        state: ChildState,
        since: Long,
        changes: ChildSummary.() -> ChildSummary = { this },
    ): ChildSummary {
        next++
        val id = "2000000000000000000000000000000000${next.toString().padStart(2, '0')}"
        return ChildSummary(
            id = id,
            parent = AgentParent(SampleAgents.READY, "call_$next"),
            role = role,
            title = title,
            version = "10",
            state = state,
            since = since,
            position = "${state.name.lowercase()}:$since:$id",
        ).changes()
    }

    val working = listOf(
        child("Check queries", "reviewer", ChildState.Working, NOW - 2 * MINUTE),
        child("Check token service", "reviewer", ChildState.Working, NOW - 9 * MINUTE) {
            copy(stalled = StallReason("tool_not_found", role = "reviewer", tool = "semgrep"))
        },
        child(null, "researcher", ChildState.Working, NOW - 14 * MINUTE) { copy(interruptPending = true) },
        child("Fetch nightly benchmarks", "researcher", ChildState.Working, NOW - 40 * MINUTE) {
            copy(stalled = StallReason("model_error", model = "openai:gpt"), stalledUntil = NOW + 2 * HOUR + 5 * MINUTE)
        },
    )

    val idle = listOf(
        child("Summarize the release notes", "assistant", ChildState.Idle, NOW - 20 * MINUTE),
        child("Plan the migration", "assistant", ChildState.Idle, NOW - 3 * HOUR) { copy(stalledDescendants = 2) },
        child(null, "reviewer", ChildState.Idle, NOW - 5 * HOUR),
    )

    val ended = listOf(
        child("Check auth", "reviewer", ChildState.Ended, NOW - 6 * MINUTE),
        child("Draft the changelog", "assistant", ChildState.Ended, NOW - 2 * HOUR),
        child(null, "researcher", ChildState.Ended, NOW - 26 * HOUR),
        child("Index the design docs", "researcher", ChildState.Ended, NOW - 3 * 24 * HOUR),
    )

    val live = SubagentRows(working + idle, loaded = true, more = true)

    val endedRows = SubagentRows(ended, loaded = true)
}
