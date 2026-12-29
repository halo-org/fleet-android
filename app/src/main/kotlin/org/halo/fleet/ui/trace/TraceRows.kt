package org.halo.fleet.ui.trace

import androidx.compose.runtime.Immutable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import org.halo.fleet.sync.Activity
import org.halo.fleet.sync.ContentBlock
import org.halo.fleet.sync.Event
import org.halo.fleet.sync.EventPayload
import org.halo.fleet.sync.FleetJson
import org.halo.fleet.sync.OutputBlock
import org.halo.fleet.sync.Preview
import org.halo.fleet.sync.PreviewBlock
import org.halo.fleet.sync.RecordStatus
import org.halo.fleet.sync.ToolCallRecord
import org.halo.fleet.sync.call
import org.halo.fleet.sync.compareDecimal

/** What a Trace row shows. */
enum class TraceKind { Input, Text, Reasoning, Tool, ProviderTool, Compaction, TurnEnd, Unknown }

/** Where a tool call, or a provider's tool, has got to. */
enum class TraceStatus {
    /** The model is still writing the call. */
    Generating,

    /** A provider's tool runs while its response streams. */
    Running,

    /** Fleet reports the call pending. */
    Pending,
    Stopping,
    Complete,
    Error,

    /** No result is loaded and Fleet reports nothing pending. */
    Unavailable,

    /** A provider's tool ran with the response. */
    Provider,
}

/** Fixed wording for a row whose content gives no summary. */
enum class RowNote {
    Writing, EmptyResponse, NoVisibleOutput, Thinking, ReasoningHidden, NoReasoningText,
    EmptyMessage, EarlierCallNotLoaded, TurnCompleted, ToolRequested, Interrupted, Refused, ContextCompacted,
}

/** A tool call's arguments: as sent, as they stream in, or outside the loaded history. */
@Immutable
sealed interface CallInput {
    data class Arguments(val value: JsonObject) : CallInput

    /** Partial JSON, as the model writes it. */
    data class Streaming(val text: String) : CallInput

    data object NotLoaded : CallInput
}

@Immutable
data class TraceCall(
    val id: String,
    val toolkit: String?,
    val tool: String,
    val isAsync: Boolean,
    val input: CallInput,
)

/**
 * One line of Trace. [key] stays the same while the row changes: a tool row
 * keeps `tool:<call id>` from its preview to its result, and a committed
 * row's [previewKey] names the preview row it replaces.
 */
@Immutable
data class TraceRow(
    val key: String,
    val kind: TraceKind,
    /** The content on one line, or empty when [note] says it instead. */
    val summary: String = "",
    val note: RowNote? = null,
    val previewKey: String? = null,
    /** A tool's label, as `linear · create_issue`, or a provider tool's name. */
    val name: String? = null,
    val status: TraceStatus? = null,
    val streaming: Boolean = false,
    /** The full content of a text, reasoning, provider tool, refusal or unknown row. */
    val text: String = "",
    val event: Event? = null,
    /** A tool call's detach, whose interim output stands until [result]. */
    val detach: Event? = null,
    /** A tool call's result. */
    val result: Event? = null,
    val call: TraceCall? = null,
    val providerCall: String? = null,
    /** How many agents this row's call has created, as Fleet counts them. */
    val subagents: Long = 0,
    /** The compaction's numbers, for its line. */
    val compaction: Compacted? = null,
    /** For a message from a background task, the tool call that sent it. */
    val sentBy: SendingCall? = null,
) {
    /** The cursor of the event this row stands at, for keeping a place across views. */
    val cursor: String? get() = event?.cursor ?: detach?.cursor ?: result?.cursor

    /** The same for a preview row and the committed row that replaces it. */
    val identity: String get() = previewKey ?: key
}

@Immutable
data class Compacted(val lastEvent: String, val retainedInputs: Int)

/**
 * The tool call that sent a message, named as Trace names calls: its tool
 * and its arguments on one line once the call is loaded, or its tool alone
 * while it runs outside the loaded history. Otherwise only its ID is known.
 */
@Immutable
data class SendingCall(val id: String, val name: String? = null, val summary: String = "")

/** A tool row's outcome: its result's summary, or a fixed wording. */
@Immutable
sealed interface Outcome {
    data class Text(val text: String) : Outcome

    data object Empty : Outcome

    data object EmptyList : Outcome

    data object EmptyText : Outcome

    data object ToolError : Outcome

    data object NoOutput : Outcome
}

/** A tool's label, with its toolkit's alias first. */
fun toolLabel(toolkit: String?, tool: String): String = if (toolkit.isNullOrEmpty()) tool else "$toolkit · $tool"

/** A call's arguments on one line, from the most telling field or else as `name value` pairs. */
fun inputSummary(input: CallInput): String = when (input) {
    is CallInput.Arguments -> inputSummary(input.value)
    is CallInput.Streaming -> streamingSummary(input.text)
    CallInput.NotLoaded -> ""
}

fun inputSummary(input: JsonElement?): String {
    if (input == null || input.isFalsy()) return ""
    if (input is JsonPrimitive && input.isString) return streamingSummary(input.content)
    if (input is JsonObject) {
        for (key in FAMILIAR_ARGUMENTS) input[key]?.let { return compactText(briefValue(it)) }
    }
    return compactText(briefEntries(input))
}

private fun streamingSummary(text: String): String = try {
    inputSummary(FleetJson.parseToJsonElement(text))
} catch (_: SerializationException) {
    compactText(text)
} catch (_: IllegalArgumentException) {
    compactText(text)
}

private fun JsonElement.isFalsy(): Boolean = this is JsonNull ||
    this is JsonPrimitive && (
        (isString && content.isEmpty()) || booleanOrNull == false || (!isString && doubleOrNull == 0.0)
    )

/** Text blocks as written, and other blocks named by type, as in “[document]”. */
fun contentText(content: List<ContentBlock>): String = content.joinToString("\n\n") { block ->
    if (block is ContentBlock.Text) block.text else "[${block.type}]"
}

/** A tool result on one line. */
fun outputSummary(output: org.halo.fleet.sync.ToolOutput): Outcome {
    compactText(contentText(output.content)).takeIf { it.isNotEmpty() }?.let { return Outcome.Text(it) }
    val structured = output.structuredContent?.takeUnless { it is JsonNull }
    if (structured != null) return structuredSummary(structured)
    return if (output.isError) Outcome.ToolError else Outcome.NoOutput
}

/** Structured output on a line. Empty output is still output, and is named as such. */
private fun structuredSummary(value: JsonElement): Outcome {
    if (value is JsonPrimitive && value.isString && value.content.isEmpty()) return Outcome.EmptyText
    val summary = compactText(briefEntries(value)).ifEmpty { briefValue(value) }
    return when (summary) {
        "empty" -> Outcome.Empty
        "empty list" -> Outcome.EmptyList
        else -> Outcome.Text(summary)
    }
}

/** An async call still running, for the list at the end of Trace. */
@Immutable
data class BackgroundCall(
    val id: String,
    val name: String,
    /** The arguments on one line, empty when the call is not loaded. */
    val summary: String,
    val loaded: Boolean,
    /** How many agents the call has created, as Fleet counts them. */
    val subagents: Long = 0,
)

/**
 * Async calls Fleet reports pending, oldest first. Calls outside the loaded
 * history come first, without arguments. A loaded result means the call
 * has finished.
 */
fun backgroundCalls(
    events: List<Event>,
    tools: List<ToolCallRecord>,
    subagents: Map<String, Long> = emptyMap(),
): List<BackgroundCall> {
    class Loaded(val block: OutputBlock.ToolCall, val cursor: String, val index: Int)
    val calls = HashMap<String, Loaded>()
    val finished = HashSet<String>()
    for (event in events) {
        when (val payload = event.payload) {
            is EventPayload.ModelResponse -> payload.output.forEachIndexed { index, block ->
                if (block is OutputBlock.ToolCall) calls[block.id] = Loaded(block, event.cursor, index)
            }
            is EventPayload.ToolResult -> finished += payload.callId
            else -> Unit
        }
    }
    val order = Comparator<ToolCallRecord> { a, b ->
        val x = calls[a.id]
        val y = calls[b.id]
        when {
            x != null && y != null -> compareDecimal(x.cursor, y.cursor).takeIf { it != 0 } ?: (x.index - y.index)
            x != null -> 1
            y != null -> -1
            else -> a.id.compareTo(b.id)
        }
    }
    return tools
        .filter { it.status == RecordStatus.PENDING && it.isAsync && it.id !in finished }
        .sortedWith(order)
        .map { tool ->
            val loaded = calls[tool.id]
            BackgroundCall(
                id = tool.id,
                name = toolLabel(tool.toolkit, tool.tool),
                summary = loaded?.let { inputSummary(it.block.input) }.orEmpty(),
                loaded = loaded != null,
                subagents = subagents[tool.id] ?: 0,
            )
        }
}

/**
 * Trace's rows for a conversation: [historyRows] then [previewRows]. A display
 * projection only, which never changes the events it reads.
 */
fun traceRows(
    events: List<Event>,
    tools: List<ToolCallRecord> = emptyList(),
    preview: Preview? = null,
    subagents: Map<String, Long> = emptyMap(),
    activity: Activity = Activity(),
): List<TraceRow> {
    val history = TraceProjection(events, tools, subagents, activity)
    return history.rows + history.previewRows(preview)
}

/**
 * The rows of loaded events and pending calls, with what it takes to add a
 * preview's rows to them, so that a streamed token only rebuilds those.
 */
class TraceProjection(
    events: List<Event>,
    tools: List<ToolCallRecord>,
    private val subagents: Map<String, Long>,
    private val activity: Activity,
) {
    private val ordered = events.filter { !it.isDeleted && it.payload != null }.sortedWith { a, b -> compareDecimal(a.cursor, b.cursor) }
    private val pending = tools.filter { it.status == RecordStatus.PENDING }.associateBy { it.id }
    private val calls = HashMap<String, OutputBlock.ToolCall>()
    private val detaches = HashMap<String, Event>()
    private val results = HashMap<String, Event>()
    private val orphans = HashSet<String>()

    val rows: List<TraceRow>
    private val keys: Set<String>

    init {
        for (event in ordered) {
            when (val payload = event.payload) {
                is EventPayload.ModelResponse -> payload.output.forEach { if (it is OutputBlock.ToolCall) calls.putIfAbsent(it.id, it) }
                is EventPayload.ToolCallDetached -> detaches.putIfAbsent(payload.callId, event)
                is EventPayload.ToolResult -> results[payload.callId] = event
                else -> Unit
            }
        }
        rows = historyRows()
        keys = rows.mapTo(HashSet()) { it.key }
    }

    /** Rows of a streaming preview that no loaded event has made obsolete, leaving out rows already shown. */
    fun previewRows(preview: Preview?): List<TraceRow> {
        if (preview == null || preview.status != Preview.STREAMING || isObsolete(preview)) return emptyList()
        return preview.output.sortedBy { it.index }
            .map { previewRow(it, preview.inputCursor) }
            .filter { it.key !in keys }
    }

    private fun isObsolete(preview: Preview): Boolean = ordered.any { event ->
        compareDecimal(event.cursor, preview.inputCursor) > 0 && event.payload?.type in COMMITTING
    }

    private fun historyRows(): List<TraceRow> {
        val rows = ArrayList<TraceRow>()
        var previousCursor: String? = null
        for (event in ordered) {
            val key = "event:${event.cursor}"
            when (val payload = event.payload) {
                is EventPayload.ModelResponse ->
                    if (payload.output.isEmpty()) {
                        rows += TraceRow(key, TraceKind.Text, note = RowNote.NoVisibleOutput, event = event)
                    } else {
                        payload.output.forEachIndexed { index, block -> rows += outputRow(block, index, event, previousCursor) }
                    }
                // A history page can start between a call and its detach or result. Keep them visible
                // in one row: the same key moves to the call's place when it loads.
                is EventPayload.ToolCallDetached -> if (payload.callId !in calls && orphans.add(payload.callId)) rows += orphanRow(payload.callId)
                is EventPayload.ToolResult -> if (payload.callId !in calls && orphans.add(payload.callId)) rows += orphanRow(payload.callId)
                is EventPayload.Input -> {
                    val text = contentText(payload.content)
                    val sentBy = payload.origin.call?.let(::sendingCall)
                    rows += TraceRow(
                        key,
                        TraceKind.Input,
                        compactText(text),
                        note = RowNote.EmptyMessage.takeIf { text.isBlankSummary() },
                        name = sentBy?.name,
                        text = text,
                        event = event,
                        sentBy = sentBy,
                    )
                }
                is EventPayload.TurnEnd -> rows += TraceRow(
                    key,
                    TraceKind.TurnEnd,
                    note = when (payload.reason) {
                        EventPayload.TurnEnd.TOOL_REQUESTED -> RowNote.ToolRequested
                        EventPayload.TurnEnd.INTERRUPTED -> RowNote.Interrupted
                        EventPayload.TurnEnd.REFUSED -> RowNote.Refused
                        else -> RowNote.TurnCompleted
                    },
                    text = if (payload.reason == EventPayload.TurnEnd.REFUSED) payload.message else "",
                    event = event,
                )
                is EventPayload.Compaction -> rows += TraceRow(
                    key,
                    TraceKind.Compaction,
                    note = RowNote.ContextCompacted,
                    event = event,
                    compaction = Compacted(payload.lastEvent, payload.input.size),
                )
                else -> rows += TraceRow(
                    key,
                    TraceKind.Unknown,
                    summary = payload?.type.orEmpty(),
                    text = PrettyJson.encodeToString(JsonElement.serializer(), event.raw["payload"] ?: JsonNull),
                    event = event,
                )
            }
            previousCursor = event.cursor
        }
        // Pending calls may predate the loaded history. Their arguments and start are not invented,
        // and async ones are listed with the other running async calls instead.
        for (tool in pending.values) {
            if (tool.id !in calls && tool.id !in orphans && !tool.isAsync) {
                rows += toolRow(TraceCall(tool.id, tool.toolkit, tool.tool, tool.isAsync, CallInput.NotLoaded), event = null, streaming = false)
            }
        }
        return rows
    }

    private fun orphanRow(callId: String): TraceRow {
        val record = pending[callId]
        return toolRow(
            TraceCall(callId, record?.toolkit, record?.tool.orEmpty(), record?.isAsync ?: false, CallInput.NotLoaded),
            event = null,
            streaming = false,
        )
    }

    private fun outputRow(block: OutputBlock, index: Int, event: Event, inputCursor: String?): TraceRow {
        val previewKey = "preview:${inputCursor.orEmpty()}:$index"
        val key = "event:${event.cursor}:$index"
        return when (block) {
            is OutputBlock.ToolCall -> toolRow(
                TraceCall(block.id, block.toolkit, block.tool, block.isAsync, CallInput.Arguments(block.input)),
                event,
                streaming = false,
            )
            is OutputBlock.ProviderToolCall -> providerRow(block.callId, block.name, block.content.orEmpty(), previewKey, event, streaming = false)
            is OutputBlock.Text -> textRow(key, previewKey, block.text, event, streaming = false)
            is OutputBlock.Reasoning -> reasoningRow(key, previewKey, block.content?.ifEmpty { null } ?: block.text.orEmpty(), !block.redactedContent.isNullOrEmpty(), event, streaming = false)
            is OutputBlock.Unknown -> TraceRow(
                key,
                TraceKind.Unknown,
                summary = block.type,
                previewKey = previewKey,
                text = PrettyJson.encodeToString(JsonObject.serializer(), block.raw),
                event = event,
            )
        }
    }

    private fun previewRow(block: PreviewBlock, inputCursor: String): TraceRow {
        val key = "preview:$inputCursor:${block.index}"
        return when (block.type) {
            TOOL_CALL -> toolRow(
                TraceCall(block.id.orEmpty(), block.toolkit, block.tool.orEmpty(), isAsync = false, CallInput.Streaming(block.input)),
                event = null,
                streaming = true,
            )
            PROVIDER_TOOL_CALL -> providerRow(block.callId.orEmpty(), block.name.orEmpty(), block.content, key, event = null, streaming = true)
            TEXT -> textRow(key, key, block.text, event = null, streaming = true)
            REASONING -> reasoningRow(key, key, block.text, redacted = false, event = null, streaming = true)
            else -> TraceRow(
                key,
                TraceKind.Unknown,
                summary = block.type,
                previewKey = key,
                streaming = true,
                text = PrettyJson.encodeToString(PreviewBlock.serializer(), block),
            )
        }
    }

    private fun toolRow(call: TraceCall, event: Event?, streaming: Boolean): TraceRow {
        val result = results[call.id]
        val record = pending[call.id]
        val named = if (call.tool.isNotEmpty()) call else record?.let { call.copy(toolkit = it.toolkit, tool = it.tool) }
        val summary = inputSummary(call.input)
        val status = when {
            result != null -> if ((result.payload as EventPayload.ToolResult).output.isError) TraceStatus.Error else TraceStatus.Complete
            streaming -> TraceStatus.Generating
            record != null -> if (record.isStopping()) TraceStatus.Stopping else TraceStatus.Pending
            else -> TraceStatus.Unavailable
        }
        return TraceRow(
            key = "tool:${call.id}",
            kind = TraceKind.Tool,
            summary = summary,
            note = RowNote.EarlierCallNotLoaded.takeIf { summary.isEmpty() && event == null && !streaming },
            name = named?.tool?.takeIf { it.isNotEmpty() }?.let { toolLabel(named.toolkit, it) },
            status = status,
            streaming = streaming,
            event = event,
            detach = detaches[call.id],
            result = result,
            call = call,
            subagents = subagents[call.id] ?: 0,
        )
    }

    private fun sendingCall(id: String): SendingCall {
        calls[id]?.let { return SendingCall(id, toolLabel(it.toolkit, it.tool), inputSummary(it.input)) }
        return pending[id]?.let { SendingCall(id, toolLabel(it.toolkit, it.tool)) } ?: SendingCall(id)
    }

    private fun ToolCallRecord.isStopping(): Boolean =
        interruptPending || (activity.interruptPending && (!isAsync || activity.interruptIncludesAsyncToolCalls))

    private fun providerRow(callId: String, name: String, content: String, previewKey: String, event: Event?, streaming: Boolean) = TraceRow(
        key = "provider:$callId",
        kind = TraceKind.ProviderTool,
        summary = compactText(content),
        previewKey = previewKey,
        name = name,
        status = if (streaming) TraceStatus.Running else TraceStatus.Provider,
        streaming = streaming,
        text = content,
        event = event,
        providerCall = callId,
    )

    private fun textRow(key: String, previewKey: String, text: String, event: Event?, streaming: Boolean): TraceRow {
        val summary = compactText(text)
        return TraceRow(
            key = key,
            kind = TraceKind.Text,
            summary = summary,
            note = if (summary.isNotEmpty()) null else if (streaming) RowNote.Writing else RowNote.EmptyResponse,
            previewKey = previewKey,
            streaming = streaming,
            text = text,
            event = event,
        )
    }

    private fun reasoningRow(key: String, previewKey: String, text: String, redacted: Boolean, event: Event?, streaming: Boolean): TraceRow {
        val summary = compactText(text)
        return TraceRow(
            key = key,
            kind = TraceKind.Reasoning,
            summary = summary,
            note = when {
                summary.isNotEmpty() -> null
                streaming -> RowNote.Thinking
                redacted -> RowNote.ReasoningHidden
                else -> RowNote.NoReasoningText
            },
            previewKey = previewKey,
            streaming = streaming,
            text = text,
            event = event,
        )
    }

    private fun String.isBlankSummary(): Boolean = compactText(this).isEmpty()

    private companion object {
        val COMMITTING = setOf(EventPayload.MODEL_RESPONSE, EventPayload.COMPACTION, EventPayload.TURN_END)
        const val TEXT = "text"
        const val REASONING = "reasoning"
        const val TOOL_CALL = "tool_call"
        const val PROVIDER_TOOL_CALL = "provider_tool_call"
    }
}

/** Arguments a call is best known by, in order of preference. */
private val FAMILIAR_ARGUMENTS = listOf("command", "cmd", "path", "file_path", "filename", "query", "url", "pattern", "title")

val PrettyJson: Json = Json {
    prettyPrint = true
    prettyPrintIndent = "  "
}
