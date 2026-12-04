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
    agents.filter { it.parent == null && (it.needsAttention || it.id == held) }.mapTo(LinkedHashSet()) { it.id }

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
