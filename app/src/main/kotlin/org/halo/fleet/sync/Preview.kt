package org.halo.fleet.sync

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/**
 * A model response in progress, or a compaction (`/agents/{id}/preview/subscription`).
 * It is never stored with the agent's events.
 */
@Serializable
data class Preview(
    /** `streaming`, `compacting` or `idle`. */
    val status: String,
    /** The last event the response answers, or the compaction includes. */
    @SerialName("input_cursor") val inputCursor: String = "",
    /** Blocks streamed so far, in arrival order. Sort by [PreviewBlock.index] to show them. */
    val output: List<PreviewBlock> = emptyList(),
) {
    companion object {
        const val STREAMING = "streaming"
        const val COMPACTING = "compacting"
        const val IDLE = "idle"
    }
}

/**
 * A partial output block. Text and reasoning grow in [text], a tool call's
 * partial JSON arguments in [input] and a provider tool's readable output in
 * [content].
 */
@Serializable
data class PreviewBlock(
    val index: Int,
    /** `text`, `reasoning`, `tool_call`, `provider_tool_call`, or a type added later. */
    val type: String = "",
    val text: String = "",
    val input: String = "",
    val content: String = "",
    /** A tool call's ID. */
    val id: String? = null,
    /** A tool call's toolkit alias, absent for a tool of the role. */
    val toolkit: String? = null,
    /** A tool call's tool alias. */
    val tool: String? = null,
    /** A provider tool's call ID. */
    @SerialName("call_id") val callId: String? = null,
    /** A provider tool's name. */
    val name: String? = null,
) {
    /** The block with [fragment] appended to the field that grows for its type. */
    fun append(fragment: String): PreviewBlock = when (type) {
        "tool_call" -> copy(input = input + fragment)
        "provider_tool_call" -> copy(content = content + fragment)
        else -> copy(text = text + fragment)
    }
}

/** An event of the preview subscription. */
sealed interface PreviewEvent {
    /** Replaces the preview. */
    data class Replace(val preview: Preview) : PreviewEvent

    /** Selects the block at [index] for text that follows, first starting [start] there if given. */
    data class Select(val index: Int, val start: PreviewBlock?) : PreviewEvent

    /** Raw text for the selected block. */
    data class Text(val text: String) : PreviewEvent

    companion object {
        /** Reads an SSE event, or returns null for a type this app does not handle. */
        fun decode(type: String, data: String, json: Json = FleetJson): PreviewEvent? = when (type) {
            "preview" -> Replace(json.decodeFromString(Preview.serializer(), data))
            "preview_block" -> select(json.parseToJsonElement(data) as? JsonObject, json)
            "preview_text" -> Text(data)
            else -> null
        }

        private fun select(data: JsonObject?, json: Json): Select {
            val index = (data?.get("index") as? JsonPrimitive)?.intOrNull
                ?: throw SerializationException("A preview block has no index")
            val start = if (data.containsKey("type")) {
                json.decodeFromJsonElement(PreviewBlock.serializer(), data).copy(text = "", input = "", content = "")
            } else {
                null
            }
            return Select(index, start)
        }
    }
}
