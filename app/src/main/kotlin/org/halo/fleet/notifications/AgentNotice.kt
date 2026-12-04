package org.halo.fleet.notifications

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/**
 * What a notification from Fleet says, and the agent it is about. A
 * notification is never more than this: its links are not followed.
 */
data class AgentNotice(val title: String, val body: String, val agent: String?) {
    companion object {
        /** Shown for a message that cannot be read. */
        val General = AgentNotice("Fleet", "An agent finished", agent = null)
    }
}

/**
 * Reads a Declarative Web Push message, `{web_push: 8030, notification:
 * {title, body, navigate, tag}}`. The agent comes from a tag `agent-<id>`, or
 * else from `#agent/<id>` in `navigate`. Anything that is not such a
 * message, including one that could not be decrypted, reads as
 * [AgentNotice.General].
 */
fun readNotice(message: ByteArray?): AgentNotice {
    val root = message?.let {
        try {
            Json.parseToJsonElement(it.decodeToString(throwOnInvalidSequence = true)) as? JsonObject
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: CharacterCodingException) {
            null
        }
    }
    if ((root?.get("web_push") as? JsonPrimitive)?.intOrNull != DECLARATIVE_PUSH) return AgentNotice.General
    val notification = root["notification"] as? JsonObject ?: return AgentNotice.General
    val title = notification.text("title") ?: return AgentNotice.General
    val navigate = notification.text("navigate") ?: return AgentNotice.General
    val agent = notification.text("tag")?.let { TAG.matchEntire(it)?.groupValues?.get(1) }
        ?: NAVIGATE.matchEntire(navigate.substringAfter('#', ""))?.groupValues?.get(1)
    return AgentNotice(title.take(MAX_TITLE), notification.text("body").orEmpty().take(MAX_BODY), agent)
}

private fun JsonObject.text(name: String): String? = (get(name) as? JsonPrimitive)?.takeIf { it.isString }?.content

private const val DECLARATIVE_PUSH = 8030
private const val MAX_TITLE = 200
private const val MAX_BODY = 2000
private val TAG = Regex("agent-([0-9]{1,40})")
private val NAVIGATE = Regex("agent/([0-9]{1,40})(\\?.*)?")
