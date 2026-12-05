package org.halo.fleet.sync

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * Decodes Fleet's JSON. Newer servers may add fields, and the models give
 * defaults so that a missing or null field does not fail a whole read.
 */
val FleetJson: Json = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
}

/** Inbox states. Kept as strings so a new state does not break decoding. */
object Inbox {
    const val PENDING = "pending"
    const val BUSY = "busy"
    const val SNOOZED = "snoozed"
    const val SETTLED = "settled"
}

/** What an agent's summary and its full metadata share, reconciled by [metadataVersion]. */
sealed interface AgentMetadata {
    val id: String
    val role: String
    val parent: AgentParent?
    val title: String?

    /** When the agent was pinned, in Unix milliseconds. */
    val pinned: Long?
    val metadataVersion: String
}

/**
 * The newer of two reads of an agent's metadata, such as its collection
 * summary and its own metadata, by metadata version. [metadata] wins a tie.
 */
fun newestMetadata(summary: AgentMetadata?, metadata: AgentMetadata?): AgentMetadata? = when {
    summary == null -> metadata
    metadata == null -> summary
    compareDecimal(summary.metadataVersion, metadata.metadataVersion) > 0 -> summary
    else -> metadata
}

/** The tool call that created a subagent. */
@Serializable
data class AgentParent(
    val agent: String,
    val call: String = "",
)

/** An agent in the collection (`GET /agents` and `/agents/subscription`). */
@Serializable
data class AgentSummary(
    override val id: String,
    override val role: String = "",
    override val parent: AgentParent? = null,
    override val title: String? = null,
    override val pinned: Long? = null,
    @SerialName("metadata_version") override val metadataVersion: String = "0",
    /** Orders this summary against other reads of the same agent. */
    val version: String = "0",
    val inbox: String = Inbox.PENDING,
    /** When the agent entered its inbox state, in Unix milliseconds. */
    val since: Long = 0,
    /** When a snoozed agent wakes, in Unix milliseconds. */
    val until: Long? = null,
    @SerialName("interrupt_pending") val interruptPending: Boolean = false,
    override val stalled: StallReason? = null,
    @Serializable(with = StallDeadlineSerializer::class)
    @SerialName("stalled_until") override val stalledUntil: Long? = null,
    @SerialName("stalled_descendants") override val stalledDescendants: Long = 0,
    /** `<inbox>:<order>:<id>`, the agent's place in the collection. */
    val position: String = "",
) : AgentMetadata, StallReport

/** A page of the collection. A non-null [next] position means more agents follow. */
@Serializable
data class AgentsPage(
    val agents: List<AgentSummary> = emptyList(),
    val next: String? = null,
)

/** A collection revision's changes. Its revision is the event's ID. */
@Serializable
data class AgentsUpdate(
    val agents: List<AgentSummary> = emptyList(),
    val removed: List<String> = emptyList(),
)

/** An agent's metadata (`GET /agents/{id}`). */
@Serializable
data class AgentDetails(
    override val id: String,
    override val role: String = "",
    val parameters: JsonObject = JsonObject(emptyMap()),
    override val parent: AgentParent? = null,
    override val title: String? = null,
    override val pinned: Long? = null,
    @SerialName("metadata_version") override val metadataVersion: String = "0",
) : AgentMetadata

/** Turn states. */
object Turn {
    const val ACTIVE = "active"
    const val IDLE = "idle"
}

/** What an agent is doing (`GET /agents/{id}/activity`). */
@Serializable
data class Activity(
    val turn: String = Turn.IDLE,
    @SerialName("interrupt_pending") val interruptPending: Boolean = false,
    @SerialName("interrupt_includes_async_tool_calls") val interruptIncludesAsyncToolCalls: Boolean = false,
    override val stalled: StallReason? = null,
    @Serializable(with = StallDeadlineSerializer::class)
    @SerialName("stalled_until") override val stalledUntil: Long? = null,
    @SerialName("stalled_descendants") override val stalledDescendants: Long = 0,
) : StallReport

/**
 * Why an agent is stalled. Fleet sends a kind and the names it involves, never
 * text. Unknown kinds keep their [kind] and have no names.
 */
@Serializable
data class StallReason(
    val kind: String,
    val role: String? = null,
    val model: String? = null,
    val tool: String? = null,
    val toolkit: String? = null,
    val alias: String? = null,
)

/** Record states for messages and tool calls. */
object RecordStatus {
    const val PENDING = "pending"
}

/**
 * A message's state (`GET /agents/{id}/messages`). Only `pending` records
 * carry a position, mode and content. Others are `consumed` or `deleted`.
 */
@Serializable
data class MessageRecord(
    val status: String,
    val id: String,
    /** The message's stable place in the queue. */
    val position: String? = null,
    /** `steer` or `queue`. */
    val mode: String? = null,
    val content: List<ContentBlock> = emptyList(),
)

/**
 * A tool call's state (`GET /agents/{id}/tool-calls`). Only `pending` records
 * name the tool. Others are `resolved`.
 */
@Serializable
data class ToolCallRecord(
    val status: String,
    val id: String,
    /** The toolkit alias, absent for a tool of the role. */
    val toolkit: String? = null,
    val tool: String = "",
    @SerialName("is_async") val isAsync: Boolean = false,
    /** Whether an interrupt is pending for this call alone. */
    @SerialName("interrupt_pending") val interruptPending: Boolean = false,
)

/** The changes of one revision of an agent (`/agents/{id}/subscription`). */
@Serializable
data class AgentUpdate(
    val agent: AgentDetails? = null,
    val messages: List<MessageRecord> = emptyList(),
    val activity: Activity? = null,
    @SerialName("tool_calls") val toolCalls: List<ToolCallRecord> = emptyList(),
    val events: List<Event> = emptyList(),
)
