package org.halo.fleet.sync

import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonContentPolymorphicSerializer
import kotlinx.serialization.json.JsonElement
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
    const val STASHED = "stashed"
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

/**
 * An agent in the collection (`GET /agents` and `/agents/subscription`): a
 * root agent in the inbox, or a subagent with a lifecycle state. Fleet sends
 * `parent` only for subagents, which decides the kind.
 */
@Serializable(with = AgentSummarySerializer::class)
sealed interface AgentSummary : AgentMetadata, StallReport {
    /** Orders this summary against other reads of the same agent. */
    val version: String

    /** When the agent entered its inbox or lifecycle state, in Unix milliseconds. */
    val since: Long

    val interruptPending: Boolean

    /** `<inbox or state>:<order>:<id>`, the agent's place in the collection. */
    val position: String
}

/** A root agent, with its place in the inbox. */
@Serializable
data class RootSummary(
    override val id: String,
    override val role: String = "",
    override val title: String? = null,
    /** When the agent was pinned, in Unix milliseconds. */
    val pinned: Long? = null,
    @SerialName("metadata_version") override val metadataVersion: String = "0",
    override val version: String = "0",
    val inbox: String = Inbox.PENDING,
    override val since: Long = 0,
    /** When a snoozed agent wakes, in Unix milliseconds. */
    val until: Long? = null,
    @SerialName("interrupt_pending") override val interruptPending: Boolean = false,
    override val stalled: StallReason? = null,
    @Serializable(with = StallDeadlineSerializer::class)
    @SerialName("stalled_until") override val stalledUntil: Long? = null,
    @SerialName("stalled_descendants") override val stalledDescendants: Long = 0,
    override val position: String = "",
) : AgentSummary {
    override val parent: AgentParent? get() = null
}

/**
 * A subagent. It lives as long as the tool call that created it: [state] is
 * working or idle while that call's scope is open, and ended for good once
 * the scope has closed and its work has stopped.
 */
@Serializable
data class ChildSummary(
    override val id: String,
    override val parent: AgentParent,
    override val role: String = "",
    override val title: String? = null,
    @SerialName("metadata_version") override val metadataVersion: String = "0",
    override val version: String = "0",
    val state: ChildState = ChildState.Idle,
    override val since: Long = 0,
    @SerialName("interrupt_pending") override val interruptPending: Boolean = false,
    override val stalled: StallReason? = null,
    @Serializable(with = StallDeadlineSerializer::class)
    @SerialName("stalled_until") override val stalledUntil: Long? = null,
    @SerialName("stalled_descendants") override val stalledDescendants: Long = 0,
    override val position: String = "",
) : AgentSummary

/** A subagent's lifecycle state. A state this app does not know reads as idle. */
@Serializable
enum class ChildState {
    /** Waiting for or executing a turn. */
    @SerialName("working")
    Working,

    /** Alive, but not working. */
    @SerialName("idle")
    Idle,

    /** Its creating call's scope closed and its work stopped. Permanent. */
    @SerialName("ended")
    Ended,
    ;

    /** Working or idle: the call that created it is still open. */
    val live: Boolean get() = this != Ended
}

/** Reads a summary as a subagent when it names a parent, and as a root agent otherwise. */
internal object AgentSummarySerializer : JsonContentPolymorphicSerializer<AgentSummary>(AgentSummary::class) {
    override fun selectDeserializer(element: JsonElement): DeserializationStrategy<AgentSummary> =
        if ((element as? JsonObject)?.get("parent") is JsonObject) ChildSummary.serializer() else RootSummary.serializer()
}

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
    /** When the agent was pinned, in Unix milliseconds. Subagents are never pinned. */
    val pinned: Long? = null,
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
    const val STASHED = "stashed"
}

/**
 * Pending and stashed messages share IDs, positions and content fields.
 * Only pending messages have a delivery mode. Tombstones carry just status and ID.
 */
@Serializable
data class MessageRecord(
    val status: String,
    val id: String,
    /** The message's place in the queue, which changes when the queue is reordered. */
    val position: String? = null,
    /** `steer` or `queue`. */
    val mode: String? = null,
    val content: List<ContentBlock> = emptyList(),
    /** Where the message came from. An older Fleet sends none, for a message from a client. */
    val origin: MessageOrigin? = null,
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
    /** How many agents the call has created, pending or resolved. */
    val subagents: Long = 0,
)

/** The changes of one revision of an agent (`/agents/{id}/subscription`). */
@Serializable
data class AgentUpdate(
    val agent: AgentDetails? = null,
    val messages: List<MessageRecord> = emptyList(),
    val activity: Activity? = null,
    @SerialName("tool_calls") val toolCalls: List<ToolCallRecord> = emptyList(),
    val events: List<Event> = emptyList(),
    val stash: List<MessageRecord> = emptyList(),
)
