package org.halo.fleet.sync

import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonContentPolymorphicSerializer
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * An event in an agent's history. [raw] is the object as Fleet sent it, for
 * inspecting events whatever their type. A deleted event has no payload.
 */
@Serializable(with = EventSerializer::class)
data class Event(
    val cursor: String,
    val status: String,
    val payload: EventPayload?,
    val raw: JsonObject,
    /**
     * How many agents each tool call of a model response had created, as an
     * events page reports them at its read revision. Calls that created none
     * are left out, and events of the update stream never have any.
     */
    val subagents: Map<String, Long> = emptyMap(),
) {
    val isDeleted: Boolean get() = status == DELETED

    companion object {
        const val SETTLED = "settled"
        const val DELETED = "deleted"

        /** Reads an event, keeping a payload that cannot be read as [EventPayload.Unknown]. */
        fun from(raw: JsonObject, json: Json = FleetJson): Event {
            val cursor = raw.string("cursor") ?: throw SerializationException("An event has no cursor")
            val payload = raw["payload"] as? JsonObject
            return Event(cursor, raw.string("status") ?: SETTLED, payload?.let { payload(it, json) }, raw, subagents(raw["subagents"]))
        }

        private fun subagents(raw: JsonElement?): Map<String, Long> {
            if (raw !is JsonObject) return emptyMap()
            return buildMap {
                for ((call, count) in raw) (count as? JsonPrimitive)?.longOrNull?.takeIf { it > 0 }?.let { put(call, it) }
            }
        }

        private fun payload(raw: JsonObject, json: Json): EventPayload {
            val type = raw.string("type").orEmpty()
            val strategy: DeserializationStrategy<EventPayload> = when (type) {
                EventPayload.INPUT -> EventPayload.Input.serializer()
                EventPayload.MODEL_RESPONSE -> EventPayload.ModelResponse.serializer()
                EventPayload.TOOL_RESULT -> EventPayload.ToolResult.serializer()
                EventPayload.TOOL_CALL_DETACHED -> EventPayload.ToolCallDetached.serializer()
                EventPayload.COMPACTION -> EventPayload.Compaction.serializer()
                EventPayload.TURN_END -> EventPayload.TurnEnd.serializer()
                else -> return EventPayload.Unknown(type)
            }
            return try {
                json.decodeFromJsonElement(strategy, raw)
            } catch (_: SerializationException) {
                EventPayload.Unknown(type)
            } catch (_: IllegalArgumentException) {
                EventPayload.Unknown(type)
            }
        }
    }
}

/** What happened in an event. Types this app does not know are [Unknown]. */
sealed interface EventPayload {
    val type: String

    /** A message the agent received. */
    @Serializable
    data class Input(
        @SerialName("message_id") val messageId: String = "",
        val content: List<ContentBlock> = emptyList(),
        /** Where the message came from. An older Fleet sends none, for a message from a client. */
        val origin: MessageOrigin? = null,
    ) : EventPayload {
        override val type: String get() = INPUT
    }

    @Serializable
    data class ModelResponse(
        val output: List<OutputBlock> = emptyList(),
        val usage: Usage? = null,
        val provenance: Provenance? = null,
        @SerialName("continuation_token") val continuationToken: String? = null,
    ) : EventPayload {
        override val type: String get() = MODEL_RESPONSE
    }

    @Serializable
    data class ToolResult(
        @SerialName("call_id") val callId: String = "",
        val output: ToolOutput = ToolOutput(),
    ) : EventPayload {
        override val type: String get() = TOOL_RESULT
    }

    /**
     * A blocking call went on in the background, giving the model [output]
     * for now. Its result arrives later as a `tool_result` with the same [callId].
     */
    @Serializable
    data class ToolCallDetached(
        @SerialName("call_id") val callId: String = "",
        val output: ToolOutput = ToolOutput(),
    ) : EventPayload {
        override val type: String get() = TOOL_CALL_DETACHED
    }

    /** The model's context was compacted through [lastEvent]. */
    @Serializable
    data class Compaction(
        @SerialName("last_event") val lastEvent: String = "0",
        /** The replacement model input, kept as JSON for inspection. */
        val input: List<JsonObject> = emptyList(),
        @SerialName("pending_tool_calls") val pendingToolCalls: List<OutputBlock.ToolCall> = emptyList(),
        val usage: Usage? = null,
    ) : EventPayload {
        override val type: String get() = COMPACTION
    }

    /** A turn boundary. A refusal carries the provider's message and model. */
    @Serializable
    data class TurnEnd(
        val reason: String = "",
        val message: String = "",
        val provenance: Provenance? = null,
    ) : EventPayload {
        override val type: String get() = TURN_END

        companion object {
            const val COMPLETED = "completed"
            const val TOOL_REQUESTED = "tool_requested"
            const val INTERRUPTED = "interrupted"
            const val REFUSED = "refused"
        }
    }

    data class Unknown(override val type: String) : EventPayload

    companion object {
        const val INPUT = "input"
        const val MODEL_RESPONSE = "model_response"
        const val TOOL_RESULT = "tool_result"
        const val TOOL_CALL_DETACHED = "tool_call_detached"
        const val COMPACTION = "compaction"
        const val TURN_END = "turn_end"
    }
}

/**
 * Where a message came from: a client, such as this app, or one of the
 * agent's own tool calls, such as a monitor reporting what it saw.
 */
@Serializable
data class MessageOrigin(
    val type: String = CLIENT,
    @SerialName("call_id") val callId: String? = null,
) {
    companion object {
        const val CLIENT = "client"
        const val TOOL_CALL = "tool_call"
    }
}

/** Whether one of the agent's own tool calls sent the message. Older Fleets omit the origin. */
val MessageOrigin?.fromTask: Boolean get() = this?.type == MessageOrigin.TOOL_CALL

/** The call that sent a message, or null for a message from a client or from an older Fleet. */
val MessageOrigin?.call: String? get() = this?.callId?.takeIf { fromTask }

/** A block of message or tool result content. */
@Serializable(with = ContentBlockSerializer::class)
sealed interface ContentBlock {
    val type: String

    @Serializable
    data class Text(val text: String = "") : ContentBlock {
        override val type: String get() = "text"
    }

    /** An image stored as a blob at `/blobs/{blobId}`. */
    @Serializable
    data class Image(@SerialName("blob_id") val blobId: String = "") : ContentBlock {
        override val type: String get() = "image"
    }

    @Serializable
    data class Attachment(
        @SerialName("blob_id") val blobId: String,
        @SerialName("media_type") val mediaType: String,
        val name: String? = null,
    ) : ContentBlock {
        override val type: String get() = "attachment"
    }

    @Serializable(with = UnknownContentBlockSerializer::class)
    data class Unknown(override val type: String, val raw: JsonObject) : ContentBlock
}

/** [block] as Fleet takes it in a message's content. */
internal fun contentJson(block: ContentBlock): JsonObject = when (block) {
    is ContentBlock.Text -> buildJsonObject {
        put("type", "text")
        put("text", block.text)
    }
    is ContentBlock.Image -> buildJsonObject {
        put("type", "image")
        put("blob_id", block.blobId)
    }
    is ContentBlock.Attachment -> buildJsonObject {
        put("type", "attachment")
        put("blob_id", block.blobId)
        put("media_type", block.mediaType)
        block.name?.let { put("name", it) }
    }
    is ContentBlock.Unknown -> block.raw
}

/** A block of a model's output. */
@Serializable(with = OutputBlockSerializer::class)
sealed interface OutputBlock {
    val type: String

    @Serializable
    data class Text(val text: String = "") : OutputBlock {
        override val type: String get() = "text"
    }

    /** Reasoning, readable in [content] (or [text]) unless the provider only gives [redactedContent]. */
    @Serializable
    data class Reasoning(
        val content: String? = null,
        val text: String? = null,
        @SerialName("redacted_content") val redactedContent: String? = null,
        val attestation: String? = null,
    ) : OutputBlock {
        override val type: String get() = "reasoning"
    }

    /** A call to a Fleet tool, whose result arrives as a later `tool_result` event. */
    @Serializable
    data class ToolCall(
        val id: String = "",
        /** The toolkit alias, absent for a tool of the role. */
        val toolkit: String? = null,
        val tool: String = "",
        @SerialName("is_async") val isAsync: Boolean = false,
        val input: JsonObject = JsonObject(emptyMap()),
    ) : OutputBlock {
        override val type: String get() = "tool_call"
    }

    /** A tool the model provider ran itself. It has no Fleet result. */
    @Serializable
    data class ProviderToolCall(
        @SerialName("call_id") val callId: String = "",
        val name: String = "",
        val content: String? = null,
        val payload: String? = null,
    ) : OutputBlock {
        override val type: String get() = "provider_tool_call"
    }

    @Serializable(with = UnknownOutputBlockSerializer::class)
    data class Unknown(override val type: String, val raw: JsonObject) : OutputBlock
}

@Serializable
data class ToolOutput(
    val content: List<ContentBlock> = emptyList(),
    @SerialName("structured_content") val structuredContent: JsonElement? = null,
    @SerialName("is_error") val isError: Boolean = false,
)

/** Token usage of a model call. */
@Serializable
data class Usage(
    val input: Long = 0,
    val output: Long = 0,
    @SerialName("cache_read") val cacheRead: Long = 0,
    @SerialName("cache_write") val cacheWrite: Long = 0,
)

/** The model that produced a response. */
@Serializable
data class Provenance(
    @SerialName("provider_id") val providerId: String = "",
    @SerialName("model_id") val modelId: String = "",
)

internal fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

internal object EventSerializer : KSerializer<Event> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("org.halo.fleet.sync.Event")

    override fun deserialize(decoder: Decoder): Event {
        val input = decoder as? JsonDecoder ?: throw SerializationException("Events are read from JSON")
        val raw = input.decodeJsonElement() as? JsonObject ?: throw SerializationException("An event is not an object")
        return Event.from(raw, input.json)
    }

    override fun serialize(encoder: Encoder, value: Event) {
        val output = encoder as? JsonEncoder ?: throw SerializationException("Events are written as JSON")
        output.encodeJsonElement(value.raw)
    }
}

internal object ContentBlockSerializer : JsonContentPolymorphicSerializer<ContentBlock>(ContentBlock::class) {
    override fun selectDeserializer(element: JsonElement): DeserializationStrategy<ContentBlock> =
        when ((element as? JsonObject)?.string("type")) {
            "text" -> ContentBlock.Text.serializer()
            "image" -> ContentBlock.Image.serializer()
            "attachment" -> ContentBlock.Attachment.serializer()
            else -> UnknownContentBlockSerializer
        }
}

internal object OutputBlockSerializer : JsonContentPolymorphicSerializer<OutputBlock>(OutputBlock::class) {
    override fun selectDeserializer(element: JsonElement): DeserializationStrategy<OutputBlock> =
        when ((element as? JsonObject)?.string("type")) {
            "text" -> OutputBlock.Text.serializer()
            "reasoning" -> OutputBlock.Reasoning.serializer()
            "tool_call" -> OutputBlock.ToolCall.serializer()
            "provider_tool_call" -> OutputBlock.ProviderToolCall.serializer()
            else -> UnknownOutputBlockSerializer
        }
}

/** Keeps an unknown block as the object Fleet sent. */
internal abstract class RawObjectSerializer<T : Any>(name: String) : KSerializer<T> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor(name)

    abstract fun create(type: String, raw: JsonObject): T

    abstract fun raw(value: T): JsonObject

    override fun deserialize(decoder: Decoder): T {
        val input = decoder as? JsonDecoder ?: throw SerializationException("Blocks are read from JSON")
        val raw = input.decodeJsonElement() as? JsonObject ?: throw SerializationException("A block is not an object")
        return create(raw.string("type").orEmpty(), raw)
    }

    override fun serialize(encoder: Encoder, value: T) {
        val output = encoder as? JsonEncoder ?: throw SerializationException("Blocks are written as JSON")
        output.encodeJsonElement(raw(value))
    }
}

internal object UnknownContentBlockSerializer :
    RawObjectSerializer<ContentBlock.Unknown>("org.halo.fleet.sync.ContentBlock.Unknown") {
    override fun create(type: String, raw: JsonObject) = ContentBlock.Unknown(type, raw)

    override fun raw(value: ContentBlock.Unknown) = value.raw
}

internal object UnknownOutputBlockSerializer :
    RawObjectSerializer<OutputBlock.Unknown>("org.halo.fleet.sync.OutputBlock.Unknown") {
    override fun create(type: String, raw: JsonObject) = OutputBlock.Unknown(type, raw)

    override fun raw(value: OutputBlock.Unknown) = value.raw
}
