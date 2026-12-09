package org.halo.fleet.sync

import android.text.format.DateFormat
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** What Fleet reports about stalls in and below an agent, in its summary or its activity. */
sealed interface StallReport {
    val stalled: StallReason?

    /** When Fleet resumes the agent's own stall by itself, in Unix milliseconds, as sent. */
    val stalledUntil: Long?

    /** How many agents below this one are stalled. Fleet does not say whether they have deadlines. */
    val stalledDescendants: Long
}

/** Whether the agent or anything below it is stalled. */
val StallReport.isStalled: Boolean
    get() = stalled != null || stalledDescendants > 0

/**
 * When Fleet resumes the agent's own stall by itself, or null when the stall
 * waits for a person or the agent is not stalled. A time no date can hold is
 * no deadline either.
 */
val StallReport.deadline: Long?
    get() = stalledUntil?.takeIf { stalled != null && it in -MAX_DATE..MAX_DATE }

/** Whether the agent's stall, or one below it, may wait for a person. */
val StallReport.needsAttention: Boolean
    get() = (stalled != null && deadline == null) || stalledDescendants > 0

/**
 * Root agents to mark in the list: those with a stall that may wait for a
 * person. [held] is the open agent's root, kept while its stall notice shows,
 * so that a retry that stalls again does not blink.
 */
fun stalledRoots(agents: List<AgentSummary>, held: String? = null): Set<String> =
    agents.filter { it is RootSummary && (it.needsAttention || it.id == held) }.mapTo(LinkedHashSet()) { it.id }

/**
 * The conversation's stall notice, before it is worded. [stalled] is the
 * report whose reason leads: the agent's own, or a stalled agent found below
 * it, or null while none has been found. [own] says the agent itself is
 * stalled, and [below] counts the stalled agents under it.
 */
data class StallNotice(
    val own: Boolean,
    val below: Long,
    val reason: StallReason?,
    /** When the stall that leads ends by itself. */
    val until: Long?,
) {
    /** Everything stalled has a deadline, so the notice needs nobody: no red dot, and **Retry now**. */
    val waiting: Boolean
        get() = until != null && (if (own) below == 0L else below == 1L)
}

/**
 * The notice for an agent's [activity], or null when nothing in its tree is
 * stalled. The agent's own reason leads; otherwise that of [descendant], a
 * stalled agent found below it, once one has been found.
 */
fun stallNotice(activity: StallReport, descendant: StallReport? = null): StallNotice? {
    if (!activity.isStalled) return null
    val stalled = if (activity.stalled != null) activity else descendant
    return StallNotice(
        own = activity.stalled != null,
        below = activity.stalledDescendants.coerceAtLeast(0),
        reason = stalled?.stalled,
        until = stalled?.deadline,
    )
}

/**
 * Finds a stalled agent below [id], nearest first. [children] reads an
 * agent's children on stalled branches, as `stalled=true` scans them. Only
 * branches that report stalled agents are visited, so a search that races
 * with a cleared stall finds nothing.
 */
suspend fun findStalled(id: String, children: suspend (String) -> List<AgentSummary>): AgentSummary? {
    val queue = ArrayDeque(listOf(id))
    val seen = mutableSetOf(id)
    while (queue.isNotEmpty()) {
        val agents = children(queue.removeFirst())
        agents.firstOrNull { it.stalled != null }?.let { return it }
        for (agent in agents) {
            if (agent.stalledDescendants > 0 && seen.add(agent.id)) queue.addLast(agent.id)
        }
    }
    return null
}

/**
 * A deadline as a short local time, such as “14:05”, with its day when that is
 * not today, such as “5 Dec, 17:30”.
 */
fun deadlineTime(until: Long, now: Long, zone: ZoneId, locale: Locale, is24Hour: Boolean): String {
    val deadline = Instant.ofEpochMilli(until).atZone(zone)
    val today = deadline.toLocalDate() == Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val skeleton = (if (today) "" else "MMMd") + (if (is24Hour) "Hm" else "hm")
    return DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale).format(deadline)
}

/** JavaScript's limit for dates, which Fleet Web uses to tell a deadline from nonsense. */
private const val MAX_DATE = 8_640_000_000_000_000L

/**
 * Reads `stalled_until` as Fleet Web does: a number is a time, and anything
 * else, such as a string, means no deadline rather than an unreadable agent.
 */
internal object StallDeadlineSerializer : KSerializer<Long?> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("org.halo.fleet.sync.StallDeadline", PrimitiveKind.LONG)

    override fun deserialize(decoder: Decoder): Long? {
        val input = decoder as? JsonDecoder ?: throw SerializationException("Deadlines are read from JSON")
        val value = input.decodeJsonElement() as? JsonPrimitive ?: return null
        if (value.isString) return null
        return value.longOrNull ?: value.doubleOrNull?.takeIf { it.isFinite() && it in -MAX_DATE.toDouble()..MAX_DATE.toDouble() }?.toLong()
    }

    override fun serialize(encoder: Encoder, value: Long?) {
        Long.serializer().nullable.serialize(encoder, value)
    }
}
