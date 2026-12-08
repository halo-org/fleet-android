package org.halo.fleet.sync

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Small builders for merging tests, shaped like Fleet's JSON. */

fun summary(version: String, inbox: String = Inbox.PENDING) =
    RootSummary(id = "7", version = version, inbox = inbox, role = "test", position = "$inbox:10:7")

fun event(cursor: String, type: String, status: String = Event.SETTLED): Event = Event.from(
    buildJsonObject {
        put("status", status)
        put("cursor", cursor)
        put("payload", buildJsonObject { put("type", type) })
    },
)

fun input(cursor: String, messageId: String = cursor): Event = Event.from(
    buildJsonObject {
        put("status", Event.SETTLED)
        put("cursor", cursor)
        put(
            "payload",
            buildJsonObject {
                put("type", EventPayload.INPUT)
                put("message_id", messageId)
                put("content", kotlinx.serialization.json.JsonArray(emptyList()))
            },
        )
    },
)

fun deleted(cursor: String): Event = Event.from(
    JsonObject(mapOf("status" to JsonPrimitive(Event.DELETED), "cursor" to JsonPrimitive(cursor))),
)

fun pendingMessage(id: String, position: String? = null) =
    MessageRecord(status = RecordStatus.PENDING, id = id, position = position)

fun resource(name: String): String =
    checkNotNull(Fixtures::class.java.getResourceAsStream(name)) { "No fixture $name" }.reader().use { it.readText() }

private object Fixtures

/** [this] summary as a subagent of [parent]: working if it was busy, and idle otherwise. */
fun RootSummary.under(
    parent: AgentParent,
    state: ChildState = if (inbox == Inbox.BUSY) ChildState.Working else ChildState.Idle,
) = ChildSummary(
    id = id,
    parent = parent,
    role = role,
    title = title,
    metadataVersion = metadataVersion,
    version = version,
    state = state,
    since = since,
    interruptPending = interruptPending,
    stalled = stalled,
    stalledUntil = stalledUntil,
    stalledDescendants = stalledDescendants,
    position = position,
)
